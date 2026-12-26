package nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGestureClassifier
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGesturePrefs
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiPacketDecoder
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingConstants
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingSyncPrefs
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.devices.yawell.ring.ColmiGestureDispatcher
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getParcelableCompat
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Interactive Gesture capability report, Test Mode (0x02 wave interrupt & 0xA1:03 accel poll), and action verifier.
 */
class ColmiGestureActivity : AbstractGBActivity() {
    private lateinit var device: GBDevice
    private lateinit var stateText: TextView
    private lateinit var liveGText: TextView
    private lateinit var instructionsText: TextView
    private lateinit var logText: TextView
    private lateinit var toggleTestBtn: MaterialButton
    private lateinit var modeGroup: RadioGroup
    private lateinit var waveRadio: RadioButton
    private lateinit var hybridRadio: RadioButton
    private lateinit var accelRadio: RadioButton

    private val eventLog = ArrayDeque<String>()
    private var testModeRunning = false
    private var activeTestMode = ColmiGesturePrefs.MODE_WAVE_02
    private val dateFormat = DateFormat.getTimeInstance(DateFormat.MEDIUM)
    private var hasPrevSample = false
    private var prevGx = 0.0
    private var prevGy = 0.0
    private var prevGz = 0.0
    private var recentPeakSignal = 0.0
    private var recentPeakResetMs = 0L
    private val recentRateTimestamps = ArrayDeque<Long>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                YawellRingConstants.ACTION_COLMI_RAW_SENSOR -> {
                    val subtype = intent.getIntExtra(YawellRingConstants.EXTRA_RAW_SUBTYPE, -1)
                    if (subtype != 0x03) return
                    val nowMs = intent.getLongExtra(YawellRingConstants.EXTRA_RAW_TIMESTAMP, System.currentTimeMillis())
                    val x = intent.getIntExtra(YawellRingConstants.EXTRA_RAW_X, 0) / ColmiPacketDecoder.ACCEL_COUNTS_PER_G
                    val y = intent.getIntExtra(YawellRingConstants.EXTRA_RAW_Y, 0) / ColmiPacketDecoder.ACCEL_COUNTS_PER_G
                    val z = intent.getIntExtra(YawellRingConstants.EXTRA_RAW_Z, 0) / ColmiPacketDecoder.ACCEL_COUNTS_PER_G
                    val signal = ColmiGestureClassifier.computeSignal(x, y, z, prevGx, prevGy, prevGz, hasPrevSample)
                    hasPrevSample = true
                    prevGx = x
                    prevGy = y
                    prevGz = z
                    val signalG = signal.dynamicG
                    if (nowMs - recentPeakResetMs > 2500L || signalG > recentPeakSignal) {
                        recentPeakSignal = signalG
                        recentPeakResetMs = nowMs
                    }
                    recentRateTimestamps.addLast(nowMs)
                    while (recentRateTimestamps.isNotEmpty() && nowMs - recentRateTimestamps.first() > 2000L) {
                        recentRateTimestamps.removeFirst()
                    }
                    val hz = if (recentRateTimestamps.size >= 2) {
                        (recentRateTimestamps.size - 1) * 1000.0 / (recentRateTimestamps.last() - recentRateTimestamps.first()).coerceAtLeast(1L)
                    } else 0.0
                    val threshold = ColmiGesturePrefs.getSensitivity(device).dynamicGThreshold
                    liveGText.text = String.format(
                        Locale.US,
                        "Rate: %.1f Hz | Now: %.2fg | Peak(2.5s): %.2fg | Thresh: %.2fg",
                        hz,
                        signalG,
                        recentPeakSignal,
                        threshold,
                    )
                }

                YawellRingConstants.ACTION_COLMI_GESTURE_EVENT -> {
                    val addr = intent.getStringExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS)
                    if (addr != null && addr != device.address) return
                    val ev = intent.getStringExtra(YawellRingConstants.EXTRA_GESTURE_EVENT).orEmpty()
                    val st = intent.getStringExtra(YawellRingConstants.EXTRA_GESTURE_STATE).orEmpty()
                    val spell = intent.getStringExtra(YawellRingConstants.EXTRA_GESTURE_TYPE).orEmpty()
                    val dyn = intent.getDoubleExtra(YawellRingConstants.EXTRA_GESTURE_DYN_G, 0.0)
                    val summary = intent.getStringExtra(YawellRingConstants.EXTRA_GESTURE_ACTION_SUMMARY).orEmpty()
                    val ts = intent.getLongExtra(YawellRingConstants.EXTRA_RAW_TIMESTAMP, System.currentTimeMillis())

                    stateText.text = if (spell.isNotEmpty() && spell != "None") {
                        "State: $st ($ev · $spell)"
                    } else {
                        "State: $st ($ev)"
                    }
                    appendLog("${dateFormat.format(Date(ts))}  [$ev] dyn=${String.format(Locale.US, "%.2f", dyn)}g -> $summary")
                }

                YawellRingConstants.ACTION_COLMI_RAW_STREAM_STOPPED -> {
                    val addr = intent.getStringExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS)
                    if (addr != null && addr != device.address) return
                    val reason = intent.getStringExtra(YawellRingConstants.EXTRA_RAW_STOP_REASON) ?: "Stopped"
                    testModeRunning = false
                    updateToggleUi()
                    stateText.text = "State: IDLE ($reason)"
                    appendLog("${dateFormat.format(Date())}  [$reason]")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        device = intent.getParcelableCompat(GBDevice.EXTRA_DEVICE) ?: run {
            finish()
            return
        }
        title = getString(R.string.colmi_gestures_screen_title)

        val dp = resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        val gap = (12 * dp).toInt()

        val root = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        root.addView(container)

        activeTestMode = ColmiGesturePrefs.getGestureMode(device)

        val statusCard = MaterialCardView(this).apply {
            radius = 14 * dp
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = gap }
        }
        val statusInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        stateText = TextView(this).apply {
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            text = "State: IDLE (Tap Start Test Mode below)"
        }
        liveGText = TextView(this).apply {
            setPadding(0, (6 * dp).toInt(), 0, 0)
            text = idleLiveLabel()
        }
        statusInner.addView(stateText)
        statusInner.addView(liveGText)
        statusCard.addView(statusInner)
        container.addView(statusCard)

        val modeCard = MaterialCardView(this).apply {
            radius = 12 * dp
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        modeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            setPadding(pad, (8 * dp).toInt(), pad, (8 * dp).toInt())
        }
        waveRadio = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Built-in Wave (0x02 0x04 — lowest power, zero continuous polling)"
            minimumHeight = (44 * dp).toInt()
        }
        hybridRadio = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Low-Power Spells (Wave -> brief 0xA1:03 spell window, zero idle polling)"
            minimumHeight = (44 * dp).toInt()
        }
        accelRadio = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Continuous 3D Accel (0xA1 0x03 — double-flick arm -> spells)"
            minimumHeight = (44 * dp).toInt()
        }
        modeGroup.addView(waveRadio)
        modeGroup.addView(hybridRadio)
        modeGroup.addView(accelRadio)
        modeGroup.check(
            when (activeTestMode) {
                ColmiGesturePrefs.MODE_HYBRID_WAVE_ACCEL -> hybridRadio.id
                ColmiGesturePrefs.MODE_ACCEL_A1 -> accelRadio.id
                else -> waveRadio.id
            }
        )
        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            val selectedMode = when (checkedId) {
                hybridRadio.id -> ColmiGesturePrefs.MODE_HYBRID_WAVE_ACCEL
                accelRadio.id -> ColmiGesturePrefs.MODE_ACCEL_A1
                else -> ColmiGesturePrefs.MODE_WAVE_02
            }
            if (selectedMode != activeTestMode) {
                val wasRunning = testModeRunning
                if (wasRunning) {
                    setTestMode(false)
                }
                activeTestMode = selectedMode
                liveGText.text = idleLiveLabel()
                instructionsText.text = guideInstructionsText()
                updateToggleUi()
                if (wasRunning && device.isInitialized) {
                    setTestMode(true)
                }
            }
        }
        modeCard.addView(modeGroup)
        container.addView(modeCard)

        toggleTestBtn = MaterialButton(this).apply {
            minimumHeight = (48 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (8 * dp).toInt() }
            setOnClickListener {
                if (!testModeRunning && !device.isInitialized) {
                    GB.toast(this@ColmiGestureActivity, "Ring is disconnected", Toast.LENGTH_SHORT, GB.WARN)
                    return@setOnClickListener
                }
                setTestMode(!testModeRunning)
            }
        }
        updateToggleUi()
        container.addView(toggleTestBtn)

        val fireBtn = MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = "Test Configured Action Now (${formatActionLabel(ColmiGesturePrefs.getAction(device))})"
            minimumHeight = (48 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = gap }
            setOnClickListener {
                val res = ColmiGestureDispatcher.executeConfiguredAction(
                    this@ColmiGestureActivity,
                    device,
                    ColmiGesturePrefs.getAction(device),
                )
                appendLog("${dateFormat.format(Date())}  [MANUAL TEST] -> $res")
            }
        }
        container.addView(fireBtn)

        val quickGuideCard = MaterialCardView(this).apply {
            radius = 12 * dp
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = gap }
        }
        val guideBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * dp).toInt(), pad, (12 * dp).toInt())
        }
        instructionsText = TextView(this).apply {
            text = guideInstructionsText()
            textSize = 13.5f
        }
        guideBox.addView(instructionsText)
        val intervalNote = if (YawellRingSyncPrefs.isIntervalSyncEnabled(device)) {
            "Interval mode is ON: gestures automatically pause while disconnected between syncs."
        } else {
            "Interval mode (if enabled later) pauses gestures while disconnected between syncs."
        }
        val detailsText = TextView(this).apply {
            visibility = View.GONE
            textSize = 12.5f
            setPadding(0, (8 * dp).toInt(), 0, 0)
            text = "• Built-in Wave (0x02 0x04): Hardware motion interrupt on the ring. Lowest battery use, zero continuous BLE polling, zero LEDs (supports Wave -> Wave).\n" +
                "• Low-Power Spells (Wave -> 0xA1 0x03): Uses 0x02 0x04 while idle (zero polling). Only after you wave to arm does it poll 0xA1 0x03 during the arm window to tell apart Circle, Lightning Shake, Palm Flip, and Quick Flick — then stops immediately.\n" +
                "• Continuous 3D Accel (0xA1 0x03): Polls ~4-10 Hz continuously while connected (still zero optical LEDs), higher BLE radio battery use.\n" +
                "• $intervalNote\n" +
                "• Test Mode auto-stops after 3 minutes or immediately when leaving this screen."
        }
        val detailsToggle = TextView(this).apply {
            text = "Hardware & battery details (+)"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, (8 * dp).toInt(), 0, 0)
            setOnClickListener {
                val expand = detailsText.visibility != View.VISIBLE
                detailsText.visibility = if (expand) View.VISIBLE else View.GONE
                text = if (expand) "Hardware & battery details (-)" else "Hardware & battery details (+)"
            }
        }
        guideBox.addView(detailsToggle)
        guideBox.addView(detailsText)
        quickGuideCard.addView(guideBox)
        container.addView(quickGuideCard)

        val spellConfigCard = MaterialCardView(this).apply {
            radius = 12 * dp
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = gap }
        }
        val spellConfigOuter = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * dp).toInt(), pad, (12 * dp).toInt())
        }
        val spellConfigContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, (8 * dp).toInt(), 0, 0)
        }
        val actionValues = listOf(
            ColmiGesturePrefs.ACTION_NONE,
            ColmiGesturePrefs.ACTION_MEDIA_PLAY_PAUSE,
            ColmiGesturePrefs.ACTION_MEDIA_NEXT,
            ColmiGesturePrefs.ACTION_MEDIA_PREVIOUS,
            ColmiGesturePrefs.ACTION_CUSTOM_BROADCAST,
        )
        val actionLabels = actionValues.map { formatActionLabel(it) }
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address)
        fun addSpellRow(label: String, prefKey: String, defaultVal: String) {
            spellConfigContent.addView(TextView(this).apply {
                text = label
                textSize = 13f
                setPadding(0, (6 * dp).toInt(), 0, (2 * dp).toInt())
            })
            val spinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@ColmiGestureActivity, android.R.layout.simple_spinner_dropdown_item, actionLabels)
                val current = prefs?.getString(prefKey, defaultVal) ?: defaultVal
                setSelection(actionValues.indexOf(current).coerceAtLeast(0))
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                        prefs?.edit()?.putString(prefKey, actionValues[pos])?.apply()
                        instructionsText.text = guideInstructionsText()
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                }
            }
            spellConfigContent.addView(spinner)
        }
        addSpellRow("Circle (Orbit spell)", ColmiGesturePrefs.PREF_GESTURE_ACTION_CIRCLE, ColmiGesturePrefs.ACTION_MEDIA_NEXT)
        addSpellRow("Lightning Shake (Zig-Zag spell)", ColmiGesturePrefs.PREF_GESTURE_ACTION_ZIGZAG, ColmiGesturePrefs.ACTION_MEDIA_PREVIOUS)
        addSpellRow("Palm Flip (Twist spell)", ColmiGesturePrefs.PREF_GESTURE_ACTION_FLIP, ColmiGesturePrefs.ACTION_NONE)

        val customIntentInput = EditText(this).apply {
            hint = "Custom broadcast Intent action (Tasker / Home Assistant)"
            setText(ColmiGesturePrefs.getIntentAction(device))
            setPadding((4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt())
        }
        spellConfigContent.addView(customIntentInput)
        val saveIntentBtn = MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = "Save Custom Intent Action"
            minimumHeight = (44 * dp).toInt()
            setOnClickListener {
                prefs?.edit()?.putString(ColmiGesturePrefs.PREF_GESTURE_INTENT_ACTION, customIntentInput.text.toString().trim())?.apply()
                GB.toast(this@ColmiGestureActivity, "Saved custom Intent action", Toast.LENGTH_SHORT, GB.INFO)
            }
        }
        spellConfigContent.addView(saveIntentBtn)

        val spellConfigToggle = TextView(this).apply {
            text = "Spell actions & custom Intent (+)"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setOnClickListener {
                val expand = spellConfigContent.visibility != View.VISIBLE
                spellConfigContent.visibility = if (expand) View.VISIBLE else View.GONE
                text = if (expand) "Spell actions & custom Intent (-)" else "Spell actions & custom Intent (+)"
            }
        }
        spellConfigOuter.addView(spellConfigToggle)
        spellConfigOuter.addView(spellConfigContent)
        spellConfigCard.addView(spellConfigOuter)
        container.addView(spellConfigCard)

        logText = TextView(this).apply {
            text = "Gesture event log appears here during Test Mode."
        }
        container.addView(logText)

        setContentView(root)
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(YawellRingConstants.ACTION_COLMI_RAW_SENSOR)
            addAction(YawellRingConstants.ACTION_COLMI_GESTURE_EVENT)
            addAction(YawellRingConstants.ACTION_COLMI_RAW_STREAM_STOPPED)
        }
        LocalBroadcastManager.getInstance(this).registerReceiver(receiver, filter)
    }

    override fun onStop() {
        LocalBroadcastManager.getInstance(this).unregisterReceiver(receiver)
        if (testModeRunning) {
            setTestMode(false)
        }
        super.onStop()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun setTestMode(enable: Boolean) {
        testModeRunning = enable
        hasPrevSample = false
        recentPeakSignal = 0.0
        recentRateTimestamps.clear()
        val actionName = when (activeTestMode) {
            ColmiGesturePrefs.MODE_HYBRID_WAVE_ACCEL ->
                if (enable) YawellRingConstants.TEST_ACTION_HYBRID_TEST_START else YawellRingConstants.TEST_ACTION_HYBRID_TEST_STOP
            ColmiGesturePrefs.MODE_ACCEL_A1 ->
                if (enable) YawellRingConstants.TEST_ACTION_GESTURE_TEST_START else YawellRingConstants.TEST_ACTION_GESTURE_TEST_STOP
            else ->
                if (enable) YawellRingConstants.TEST_ACTION_WAVE_TEST_START else YawellRingConstants.TEST_ACTION_WAVE_TEST_STOP
        }
        val bundle = Bundle().apply {
            putString(YawellRingConstants.EXTRA_TEST_ACTION, actionName)
        }
        GBApplication.deviceService(device).onTestNewFunction(bundle)
        updateToggleUi()
        stateText.text = if (enable) {
            when (activeTestMode) {
                ColmiGesturePrefs.MODE_HYBRID_WAVE_ACCEL ->
                    "State: LISTENING (Wave once to Arm -> cast Circle, Lightning, Flip, or Flick)"
                ColmiGesturePrefs.MODE_ACCEL_A1 ->
                    "State: LISTENING (0xA1:03 poll: 2 flicks to Arm -> cast a Spell or Flick)"
                else ->
                    "State: LISTENING (0x02:04 wave: wave once to Arm, wave again to Trigger)"
            }
        } else {
            "State: IDLE (stopped)"
        }
    }

    private fun updateToggleUi() {
        toggleTestBtn.text = if (testModeRunning) {
            when (activeTestMode) {
                ColmiGesturePrefs.MODE_HYBRID_WAVE_ACCEL -> "Stop Spells Test Mode (0x02 0x06 / 0xA1 OFF)"
                ColmiGesturePrefs.MODE_ACCEL_A1 -> "Stop Accel Test Mode (0xA1:03 OFF)"
                else -> "Stop Wave Test Mode (0x02 0x06)"
            }
        } else {
            when (activeTestMode) {
                ColmiGesturePrefs.MODE_HYBRID_WAVE_ACCEL -> "Start Low-Power Spells Test (Wave -> 0xA1:03)"
                ColmiGesturePrefs.MODE_ACCEL_A1 -> "Start Accel Test Mode (dry-run 0xA1 0x03)"
                else -> "Start Wave Test Mode (dry-run 0x02 0x04)"
            }
        }
    }

    private fun idleLiveLabel(): String {
        return when (activeTestMode) {
            ColmiGesturePrefs.MODE_HYBRID_WAVE_ACCEL ->
                "Mode: Low-Power Spells (Wave arm -> 0xA1:03 window) | Zero idle polling"
            ColmiGesturePrefs.MODE_ACCEL_A1 ->
                "Mode: 0xA1 0x03 Continuous Poll | Sensitivity: ${ColmiGesturePrefs.getSensitivity(device).name}"
            else ->
                "Mode: Built-in Wave (0x02 0x04) | Lowest power, zero polling"
        }
    }

    private fun guideInstructionsText(): String {
        val spellList =
            "Spells inside arm window:\n" +
                "• Circle (draw a 1-1.5s air circle, then pause) -> ${formatActionLabel(ColmiGesturePrefs.getActionForGesture(device, ColmiGestureClassifier.GestureType.CIRCLE))}\n" +
                "• Lightning Shake (3 brisk zig-zags) -> ${formatActionLabel(ColmiGesturePrefs.getActionForGesture(device, ColmiGestureClassifier.GestureType.ZIGZAG))}\n" +
                "• Palm Flip (turn palm ~90-180° smoothly) -> ${formatActionLabel(ColmiGesturePrefs.getActionForGesture(device, ColmiGestureClassifier.GestureType.PALM_FLIP))}\n" +
                "• Quick Flick (1 sharp chop/wave) -> ${formatActionLabel(ColmiGesturePrefs.getAction(device))}"
        return when (activeTestMode) {
            ColmiGesturePrefs.MODE_HYBRID_WAVE_ACCEL ->
                "1. Arm: 1 wrist shake/wave (0x02 0x02 -> 1 buzz) wakes 3D capture\n2. Cast within arm window (then pause ~0.5s):\n$spellList"
            ColmiGesturePrefs.MODE_ACCEL_A1 ->
                "1. Arm: 2 deliberate wrist flicks (~0.3-1.3s apart -> 1 buzz)\n2. Cast within arm window (then pause ~0.5s):\n$spellList"
            else ->
                "1. Arm: 1 deliberate wrist shake/wave -> ring sends 0x02 0x02 (1 buzz)\n2. Command: 1 wave inside arm window -> triggers (2 buzzes)"
        }
    }

    private fun formatActionLabel(action: String): String {
        return when (action) {
            ColmiGesturePrefs.ACTION_MEDIA_PLAY_PAUSE -> "Media: Play / Pause"
            ColmiGesturePrefs.ACTION_MEDIA_NEXT -> "Media: Next track"
            ColmiGesturePrefs.ACTION_MEDIA_PREVIOUS -> "Media: Previous track"
            ColmiGesturePrefs.ACTION_CUSTOM_BROADCAST -> "Custom broadcast"
            ColmiGesturePrefs.ACTION_NONE -> "Disabled"
            else -> action
        }
    }

    private fun appendLog(line: String) {
        eventLog.addFirst(line)
        while (eventLog.size > 15) {
            eventLog.removeLast()
        }
        logText.text = eventLog.joinToString("\n")
    }
}
