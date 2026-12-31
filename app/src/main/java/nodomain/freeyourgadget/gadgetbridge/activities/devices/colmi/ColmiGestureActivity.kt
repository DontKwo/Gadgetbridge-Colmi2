package nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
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
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGestureActionCatalog
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGestureClassifier
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGesturePrefs
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiHomeAssistantClient
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiNegativeCalibrator
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiPacketDecoder
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingConstants
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingSyncPrefs
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.devices.yawell.ring.ColmiGestureDispatcher
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getParcelableCompat
import nodomain.freeyourgadget.gadgetbridge.widgets.ColmiGestureWidgetProvider
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Interactive Gesture Studio: home-screen widget pinning, Home Assistant linking,
 * searchable no-code phone actions, infinite-time negative activity calibration,
 * and live dry-run test mode.
 */
class ColmiGestureActivity : AbstractGBActivity() {
    private lateinit var device: GBDevice
    private lateinit var stateText: TextView
    private lateinit var liveGText: TextView
    private lateinit var instructionsText: TextView
    private lateinit var logText: TextView
    private lateinit var haSummaryText: TextView
    private lateinit var toggleTestBtn: MaterialButton
    private lateinit var calibrationToggleBtn: MaterialButton
    private lateinit var calibrationStatusText: TextView
    private lateinit var calibrationProfileText: TextView
    private lateinit var calibrationResetBtn: MaterialButton
    private lateinit var calibrationTagSpinner: Spinner
    private lateinit var labRecordBtn: MaterialButton
    private lateinit var labStatusText: TextView
    private lateinit var labLabelSpinner: Spinner
    private lateinit var modeGroup: RadioGroup
    private lateinit var waveRadio: RadioButton
    private lateinit var hybridRadio: RadioButton
    private lateinit var accelRadio: RadioButton

    private val gestureActionSummaryViews = HashMap<ColmiGestureClassifier.GestureType, TextView>()
    private val eventLog = ArrayDeque<String>()
    private var testModeRunning = false
    private var calibrationRunning = false
    private var selectedCalibrationTag = ColmiNegativeCalibrator.DEFAULT_ACTIVITY_TAGS.first()
    private var labRecording = false
    private var labStartMs = 0L
    private var labSamples = 0
    private var labWaves = 0
    private var labSelectedLabel = "idle_walk"
    private val labHandler = Handler(Looper.getMainLooper())
    private val labTickRunnable = object : Runnable {
        override fun run() {
            if (!labRecording) return
            val elapsedMs = System.currentTimeMillis() - labStartMs
            val remainingSec = ((LAB_BATCH_DURATION_MS - elapsedMs) / 1000.0).coerceAtLeast(0.0)
            if (elapsedMs >= LAB_BATCH_DURATION_MS) {
                setLabRecording(false)
                return
            }
            labRecordBtn.text = String.format(Locale.US, "Stop Recording (%.0fs left)", remainingSec)
            labStatusText.text = "Recording [$labSelectedLabel]: $labSamples accel samples | $labWaves 0x02 waves"
            labHandler.postDelayed(this, 250L)
        }
    }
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
                    if (labRecording) {
                        labSamples++
                    }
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

                    if (ev == "LAB_WAVE" && labRecording) {
                        labWaves++
                        labStatusText.text = "Recording [$labSelectedLabel]: $labSamples accel samples | $labWaves 0x02 waves"
                        appendLog("${dateFormat.format(Date(ts))}  [LAB 0x02] $summary")
                        return
                    }

                    stateText.text = when {
                        ev == "VERIFY_STARTED" -> listeningStateText()
                        ev == "ARMED" -> "State: ARMED! Pause briefly, then do Circle / Shake / Flip"
                        spell.isNotEmpty() && spell != "None" -> "State: $st ($ev - $spell)"
                        st == "IDLE" && testModeRunning -> listeningStateText()
                        else -> "State: $st ($ev)"
                    }
                    appendLog("${dateFormat.format(Date(ts))}  [$ev] dyn=${String.format(Locale.US, "%.2f", dyn)}g -> $summary")
                }

                YawellRingConstants.ACTION_COLMI_CALIBRATION_STATUS -> {
                    val addr = intent.getStringExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS)
                    if (addr != null && addr != device.address) return
                    val running = intent.getBooleanExtra(YawellRingConstants.EXTRA_CALIBRATION_RUNNING, false)
                    val tag = intent.getStringExtra(YawellRingConstants.EXTRA_CALIBRATION_TAG).orEmpty()
                    val durMs = intent.getLongExtra(YawellRingConstants.EXTRA_CALIBRATION_DURATION_MS, 0L)
                    val samples = intent.getLongExtra(YawellRingConstants.EXTRA_CALIBRATION_SAMPLES, 0L)
                    val waves = intent.getIntExtra(YawellRingConstants.EXTRA_CALIBRATION_WAVES, 0)
                    val peakStep = intent.getDoubleExtra(YawellRingConstants.EXTRA_CALIBRATION_PEAK_STEP, 0.0)
                    val peakMd = intent.getDoubleExtra(YawellRingConstants.EXTRA_CALIBRATION_PEAK_MD, 0.0)
                    val falseCount = intent.getIntExtra(YawellRingConstants.EXTRA_CALIBRATION_FALSE_COUNT, 0)
                    val headline = intent.getStringExtra(YawellRingConstants.EXTRA_CALIBRATION_REPORT_HEADLINE).orEmpty()
                    val details = intent.getStringExtra(YawellRingConstants.EXTRA_CALIBRATION_REPORT_DETAILS).orEmpty()

                    calibrationRunning = running
                    updateCalibrationUi()
                    if (running) {
                        calibrationStatusText.text = String.format(
                            Locale.US,
                            "Recording (%s) [%s]\nSamples: %d | 0x02 Waves: %d | Peak: %.2fg step / %.2fg md | Near-misses caught: %d",
                            formatDuration(durMs),
                            tag.ifBlank { selectedCalibrationTag },
                            samples,
                            waves,
                            peakStep,
                            peakMd,
                            falseCount,
                        )
                    } else if (headline.isNotEmpty()) {
                        calibrationStatusText.text = "$headline\n$details"
                        appendLog("${dateFormat.format(Date())}  [CALIBRATION] $headline")
                        MaterialAlertDialogBuilder(this@ColmiGestureActivity)
                            .setTitle("False-Positive Shield Report")
                            .setMessage("$headline\n\n$details")
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    }
                }

                YawellRingConstants.ACTION_COLMI_RAW_STREAM_STOPPED -> {
                    val addr = intent.getStringExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS)
                    if (addr != null && addr != device.address) return
                    val reason = intent.getStringExtra(YawellRingConstants.EXTRA_RAW_STOP_REASON) ?: "Stopped"
                    testModeRunning = false
                    calibrationRunning = false
                    if (labRecording) {
                        labRecording = false
                        labHandler.removeCallbacks(labTickRunnable)
                    }
                    updateToggleUi()
                    updateCalibrationUi()
                    updateLabUi()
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

        // Quick Tools: Home Screen Polling Toggle Widget + Home Assistant Connection
        val toolsCard = MaterialCardView(this).apply {
            radius = 12 * dp
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = gap }
        }
        val toolsInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * dp).toInt(), pad, (12 * dp).toInt())
        }
        toolsInner.addView(TextView(this).apply {
            text = "Widget & Smart Home Integrations"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, (6 * dp).toInt())
        })
        haSummaryText = TextView(this).apply {
            textSize = 12.5f
            setPadding(0, 0, 0, (8 * dp).toInt())
        }
        refreshHomeAssistantSummary()
        toolsInner.addView(haSummaryText)

        val toolsBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val pinWidgetBtn = MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = "Add Home Widget"
            textSize = 12.5f
            minimumHeight = (48 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6 * dp).toInt()
            }
            setOnClickListener {
                val pinned = ColmiGestureWidgetProvider.requestPinWidget(this@ColmiGestureActivity)
                if (!pinned) {
                    GB.toast(
                        this@ColmiGestureActivity,
                        "Long-press your home screen -> Widgets -> Gadgetbridge -> Ring Gestures Toggle",
                        Toast.LENGTH_LONG,
                        GB.INFO,
                    )
                }
            }
        }
        val haConnectBtn = MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = "Home Assistant"
            textSize = 12.5f
            minimumHeight = (48 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                ColmiHomeAssistantSetupDialog.show(this@ColmiGestureActivity) {
                    refreshHomeAssistantSummary()
                }
            }
        }
        toolsBtnRow.addView(pinWidgetBtn)
        toolsBtnRow.addView(haConnectBtn)
        toolsInner.addView(toolsBtnRow)
        toolsCard.addView(toolsInner)
        container.addView(toolsCard)

        // No-Code Searchable Action Mapping Card (replaces fixed 5-item Tasker dropdowns)
        val actionsCard = MaterialCardView(this).apply {
            radius = 12 * dp
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = gap }
        }
        val actionsInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * dp).toInt(), pad, (12 * dp).toInt())
        }
        actionsInner.addView(TextView(this).apply {
            text = "Gesture Actions (Searchable No-Code Picker)"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, (4 * dp).toInt())
        })
        actionsInner.addView(TextView(this).apply {
            text = "Pick any phone action, installed app, Home Assistant light/scene, timer, webhook, or multi-step chain without writing code."
            textSize = 12.5f
            alpha = 0.8f
            setPadding(0, 0, 0, (8 * dp).toInt())
        })

        fun addGestureActionRow(title: String, gesture: ColmiGestureClassifier.GestureType) {
            val rowBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, (6 * dp).toInt(), 0, (6 * dp).toInt())
            }
            rowBox.addView(TextView(this).apply {
                text = title
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
            })
            val currentDesc = TextView(this).apply {
                textSize = 12.5f
                alpha = 0.85f
                text = formatActionLabel(ColmiGesturePrefs.getActionForGesture(device, gesture))
                setPadding(0, (2 * dp).toInt(), 0, (4 * dp).toInt())
            }
            gestureActionSummaryViews[gesture] = currentDesc
            rowBox.addView(currentDesc)

            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val pickBtn = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                text = "Choose Action..."
                textSize = 12f
                minimumHeight = (44 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (6 * dp).toInt()
                }
                setOnClickListener {
                    val currentRaw = ColmiGesturePrefs.getActionForGesture(device, gesture)
                    ColmiGestureActionPickerDialog.show(this@ColmiGestureActivity, title, currentRaw) { serialized ->
                        ColmiGesturePrefs.setActionForGesture(device, gesture, serialized)
                        refreshActionSummaries()
                        instructionsText.text = guideInstructionsText()
                        GB.toast(
                            this@ColmiGestureActivity,
                            "Saved: ${ColmiGestureActionCatalog.describeBinding(serialized)}",
                            Toast.LENGTH_SHORT,
                            GB.INFO,
                        )
                    }
                }
            }
            val testBtn = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            ).apply {
                text = "Test"
                textSize = 12f
                minimumHeight = (44 * dp).toInt()
                setOnClickListener {
                    val raw = ColmiGesturePrefs.getActionForGesture(device, gesture)
                    val res = ColmiGestureDispatcher.executeConfiguredAction(this@ColmiGestureActivity, device, raw, gesture)
                    appendLog("${dateFormat.format(Date())}  [TEST $title] -> $res")
                    GB.toast(this@ColmiGestureActivity, res, Toast.LENGTH_SHORT, GB.INFO)
                }
            }
            btnRow.addView(pickBtn)
            btnRow.addView(testBtn)
            rowBox.addView(btnRow)
            actionsInner.addView(rowBox)
        }

        addGestureActionRow("Quick Wave / Flick", ColmiGestureClassifier.GestureType.WAVE_OR_FLICK)
        addGestureActionRow("Circle (Orbit Spell)", ColmiGestureClassifier.GestureType.CIRCLE)
        addGestureActionRow("Lightning Shake (Zig-Zag)", ColmiGestureClassifier.GestureType.ZIGZAG)
        addGestureActionRow("Palm Flip (Twist)", ColmiGestureClassifier.GestureType.PALM_FLIP)

        actionsCard.addView(actionsInner)
        container.addView(actionsCard)

        // Infinite-Time Negative Activity Calibration ("False-Positive Shield")
        val calCard = MaterialCardView(this).apply {
            radius = 12 * dp
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = gap }
        }
        val calBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * dp).toInt(), pad, (12 * dp).toInt())
        }
        calBox.addView(TextView(this).apply {
            text = "False-Positive Shield (Infinite Calibration)"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, (4 * dp).toInt())
        })
        calBox.addView(TextView(this).apply {
            text = "Runs as long as you want (even with screen off). Walk, speedwalk, jog, type, grab coffee, or pick things up; when you stop, it analyzes every spike and locks out accidental triggers."
            textSize = 12.5f
            alpha = 0.85f
            setPadding(0, 0, 0, (8 * dp).toInt())
        })
        calibrationProfileText = TextView(this).apply {
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        calBox.addView(calibrationProfileText)

        calibrationTagSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@ColmiGestureActivity,
                android.R.layout.simple_spinner_dropdown_item,
                ColmiNegativeCalibrator.DEFAULT_ACTIVITY_TAGS,
            )
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    selectedCalibrationTag = ColmiNegativeCalibrator.DEFAULT_ACTIVITY_TAGS[pos]
                    if (calibrationRunning) {
                        val b = Bundle().apply {
                            putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_CALIBRATION_TAG)
                            putString(YawellRingConstants.EXTRA_CALIBRATION_TAG, selectedCalibrationTag)
                        }
                        GBApplication.deviceService(device).onTestNewFunction(b)
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        calBox.addView(calibrationTagSpinner)

        calibrationStatusText = TextView(this).apply {
            textSize = 12.5f
            setPadding(0, (6 * dp).toInt(), 0, (8 * dp).toInt())
            text = "Tap Start, go about everyday motions for as long as you like, then tap Stop & Apply."
        }
        calBox.addView(calibrationStatusText)

        calibrationToggleBtn = MaterialButton(this).apply {
            minimumHeight = (48 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = (6 * dp).toInt() }
            setOnClickListener {
                if (!calibrationRunning && !device.isInitialized) {
                    GB.toast(this@ColmiGestureActivity, "Ring is disconnected", Toast.LENGTH_SHORT, GB.WARN)
                    return@setOnClickListener
                }
                setInfiniteCalibration(!calibrationRunning)
            }
        }
        calBox.addView(calibrationToggleBtn)

        calibrationResetBtn = MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            text = "Reset Shield to Factory Defaults"
            minimumHeight = (44 * dp).toInt()
            setOnClickListener {
                ColmiGesturePrefs.clearCalibratedProfile(device)
                updateCalibrationUi()
                GB.toast(this@ColmiGestureActivity, "Reset calibration to factory defaults", Toast.LENGTH_SHORT, GB.INFO)
            }
        }
        calBox.addView(calibrationResetBtn)
        calCard.addView(calBox)
        container.addView(calCard)
        updateCalibrationUi()

        // Mode selector & Live Dry-Run Test Mode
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
            text = "Built-in Wave (0x02 0x04 - lowest power, zero continuous polling)"
            minimumHeight = (44 * dp).toInt()
        }
        hybridRadio = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Low-Power Spells (Wave -> brief 0xA1:03 spell window, zero idle polling)"
            minimumHeight = (44 * dp).toInt()
        }
        accelRadio = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Continuous 3D Accel Polling (0xA1 0x03 - double-flick arm -> spells)"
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
            ).apply { bottomMargin = gap }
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
            text = "- Built-in Wave (0x02 0x04): Hardware motion interrupt on the ring. Lowest battery use, zero continuous BLE polling, zero LEDs.\n" +
                "- Low-Power Spells (Wave -> 0xA1 0x03): Uses 0x02 0x04 while idle. Only after a wave does it poll 0xA1 0x03 during the arm window to tell apart Circle, Lightning Shake, and Palm Flip.\n" +
                "- Continuous 3D Accel Polling (0xA1 0x03): Polls ~4-10 Hz continuously while connected (still zero optical LEDs). Use the Home Screen Widget to flip this ON only when you want it.\n" +
                "- $intervalNote\n" +
                "- Dry-run Test Mode auto-stops after 3 minutes or when leaving this screen. Infinite Calibration stays running until you tap Stop."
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

        // Developer 20s Lab Batch Recorder (collapsed by default)
        val labCard = MaterialCardView(this).apply {
            radius = 12 * dp
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = gap }
        }
        val labBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (12 * dp).toInt(), pad, (12 * dp).toInt())
        }
        val labContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, (8 * dp).toInt(), 0, 0)
        }
        val labTitle = TextView(this).apply {
            text = "Developer Lab: Record 20s Logcat Batch (+)"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setOnClickListener {
                val expand = labContent.visibility != View.VISIBLE
                labContent.visibility = if (expand) View.VISIBLE else View.GONE
                text = if (expand) "Developer Lab: Record 20s Logcat Batch (-)" else "Developer Lab: Record 20s Logcat Batch (+)"
            }
        }
        val labLabels = listOf(
            "idle_walk" to "Walking / Normal Hand Use (Negative)",
            "wave_double" to "Double-Wave Arm (varied angles)",
            "flick" to "Quick Flick / Chop (varied angles)",
            "circle" to "Smooth Air Circle (varied angles)",
            "shake_zigzag" to "Lightning / Quick Shake (varied angles)",
            "palm_flip" to "Palm Flip + Pause (varied orientations)",
        )
        labLabelSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@ColmiGestureActivity,
                android.R.layout.simple_spinner_dropdown_item,
                labLabels.map { it.second },
            )
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    labSelectedLabel = labLabels[pos].first
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        labStatusText = TextView(this).apply {
            textSize = 12.5f
            setPadding(0, (4 * dp).toInt(), 0, (8 * dp).toInt())
        }
        labRecordBtn = MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle,
        ).apply {
            minimumHeight = (48 * dp).toInt()
            setOnClickListener {
                if (!labRecording && !device.isInitialized) {
                    GB.toast(this@ColmiGestureActivity, "Ring is disconnected", Toast.LENGTH_SHORT, GB.WARN)
                    return@setOnClickListener
                }
                setLabRecording(!labRecording)
            }
        }
        labContent.addView(labLabelSpinner)
        labContent.addView(labStatusText)
        labContent.addView(labRecordBtn)
        labBox.addView(labTitle)
        labBox.addView(labContent)
        labCard.addView(labBox)
        container.addView(labCard)
        updateLabUi()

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
            addAction(YawellRingConstants.ACTION_COLMI_CALIBRATION_STATUS)
        }
        LocalBroadcastManager.getInstance(this).registerReceiver(receiver, filter)
        refreshHomeAssistantSummary()
        refreshActionSummaries()
        updateCalibrationUi()
        if (device.isInitialized) {
            val query = Bundle().apply {
                putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_CALIBRATION_QUERY)
            }
            GBApplication.deviceService(device).onTestNewFunction(query)
        }
    }

    override fun onStop() {
        LocalBroadcastManager.getInstance(this).unregisterReceiver(receiver)
        if (testModeRunning) {
            setTestMode(false)
        }
        if (labRecording) {
            setLabRecording(false)
        }
        // Infinite calibration intentionally stays running in background until user taps Stop.
        super.onStop()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun refreshHomeAssistantSummary() {
        val count = ColmiHomeAssistantClient.getCachedEntities().size
        haSummaryText.text = if (ColmiHomeAssistantClient.isConfigured()) {
            "Home Assistant: Linked to ${ColmiHomeAssistantClient.getBaseUrl()} ($count controllable entities)"
        } else {
            "Home Assistant: Not linked. Tap Home Assistant to auto-discover your server and sync lights/scenes."
        }
    }

    private fun refreshActionSummaries() {
        for ((gesture, view) in gestureActionSummaryViews) {
            view.text = formatActionLabel(ColmiGesturePrefs.getActionForGesture(device, gesture))
        }
    }

    private fun setInfiniteCalibration(enable: Boolean) {
        if (enable && testModeRunning) {
            setTestMode(false)
        }
        if (enable && labRecording) {
            setLabRecording(false)
        }
        calibrationRunning = enable
        val bundle = Bundle().apply {
            putString(
                YawellRingConstants.EXTRA_TEST_ACTION,
                if (enable) YawellRingConstants.TEST_ACTION_CALIBRATION_START else YawellRingConstants.TEST_ACTION_CALIBRATION_STOP,
            )
            putString(YawellRingConstants.EXTRA_CALIBRATION_TAG, selectedCalibrationTag)
        }
        GBApplication.deviceService(device).onTestNewFunction(bundle)
        ColmiGestureDispatcher.vibratePulse(this, armed = enable)
        updateCalibrationUi()
        if (enable) {
            appendLog("${dateFormat.format(Date())}  [CALIBRATION START] Tag: $selectedCalibrationTag (unlimited)")
        }
    }

    private fun updateCalibrationUi() {
        val profile = ColmiGesturePrefs.getCalibratedProfile(device)
        calibrationProfileText.text = profile?.formatSummary()
            ?: "Shield status: Using default ${ColmiGesturePrefs.getSensitivity(device).name} sensitivity profile"
        calibrationResetBtn.visibility = if (profile != null && !calibrationRunning) View.VISIBLE else View.GONE
        calibrationToggleBtn.text = if (calibrationRunning) {
            "Stop Calibration, Analyze & Apply Shield"
        } else {
            "Start Infinite Everyday Calibration"
        }
    }

    private fun setTestMode(enable: Boolean) {
        if (enable && labRecording) {
            setLabRecording(false)
        }
        if (enable && calibrationRunning) {
            setInfiniteCalibration(false)
        }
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
        stateText.text = if (enable) listeningStateText() else "State: IDLE (stopped)"
    }

    private fun listeningStateText(): String {
        return when (activeTestMode) {
            ColmiGesturePrefs.MODE_HYBRID_WAVE_ACCEL ->
                "State: LISTENING (Brisk ~0.7s shake to Arm -> Circle, Shake, or Flip)"
            ColmiGesturePrefs.MODE_ACCEL_A1 ->
                "State: LISTENING (0xA1:03 poll: 2 crisp flicks to Arm -> cast a Spell)"
            else ->
                "State: LISTENING (Smart Wave: brisk shake / Flick-Flick triggers action)"
        }
    }

    private fun updateToggleUi() {
        toggleTestBtn.text = if (testModeRunning) {
            when (activeTestMode) {
                ColmiGesturePrefs.MODE_HYBRID_WAVE_ACCEL -> "Stop Spells Test Mode (0x02 0x06 / 0xA1 OFF)"
                ColmiGesturePrefs.MODE_ACCEL_A1 -> "Stop Accel Test Mode (0xA1:03 OFF)"
                else -> "Stop Smart Wave Test Mode (0x02 0x06 / 0xA1 OFF)"
            }
        } else {
            when (activeTestMode) {
                ColmiGesturePrefs.MODE_HYBRID_WAVE_ACCEL -> "Start Low-Power Spells Test (Shake Arm -> 0xA1)"
                ColmiGesturePrefs.MODE_ACCEL_A1 -> "Start Accel Test Mode (dry-run 0xA1 0x03)"
                else -> "Start Smart Wave Test (0x02 wake + shake verify)"
            }
        }
    }

    private fun idleLiveLabel(): String {
        return when (activeTestMode) {
            ColmiGesturePrefs.MODE_HYBRID_WAVE_ACCEL ->
                "Mode: Low-Power Spells | Zero idle polling, walk-proof shake arm"
            ColmiGesturePrefs.MODE_ACCEL_A1 ->
                "Mode: 0xA1 0x03 Continuous Poll | Sensitivity: ${ColmiGesturePrefs.getSensitivity(device).name}"
            else ->
                "Mode: Smart Wave | Zero idle polling, verifies brisk shake on wake"
        }
    }

    private fun guideInstructionsText(): String {
        val spellList =
            "Spells inside ARMED window (pause ~0.4s after buzz, then cast + hold):\n" +
                "- Circle (smooth ~1-1.5s air circle, any direction): ${formatActionLabel(ColmiGesturePrefs.getActionForGesture(device, ColmiGestureClassifier.GestureType.CIRCLE))}\n" +
                "- Lightning Shake (~0.7s rapid back-and-forth): ${formatActionLabel(ColmiGesturePrefs.getActionForGesture(device, ColmiGestureClassifier.GestureType.ZIGZAG))}\n" +
                "- Palm Flip (calm ~180 deg turn + hold still): ${formatActionLabel(ColmiGesturePrefs.getActionForGesture(device, ColmiGestureClassifier.GestureType.PALM_FLIP))}"
        return when (activeTestMode) {
            ColmiGesturePrefs.MODE_HYBRID_WAVE_ACCEL ->
                "1. Arm: Brisk ~0.7s shake (2-3 quick shakes -> 1 buzz ARMED). Walking stays silent.\n$spellList"
            ColmiGesturePrefs.MODE_ACCEL_A1 ->
                "1. Arm: 2 crisp wrist snaps (~0.3-1.8s apart -> 1 buzz)\n$spellList"
            else ->
                "1. Brisk ~0.7s wrist shake (or spaced Flick -> pause 0.5s -> Flick): triggers ${formatActionLabel(ColmiGesturePrefs.getAction(device))} (2 buzzes).\n2. Everyday walking stays silent and times out cleanly."
        }
    }

    private fun formatActionLabel(action: String): String {
        return ColmiGestureActionCatalog.describeBinding(action)
    }

    private fun formatDuration(durationMs: Long): String {
        val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    private fun setLabRecording(enable: Boolean) {
        if (enable && testModeRunning) {
            setTestMode(false)
        }
        if (enable && calibrationRunning) {
            setInfiniteCalibration(false)
        }
        labHandler.removeCallbacks(labTickRunnable)
        labRecording = enable
        val sessionId = (System.currentTimeMillis() % 1_000_000L).toString()
        val bundle = Bundle().apply {
            putString(
                YawellRingConstants.EXTRA_TEST_ACTION,
                if (enable) YawellRingConstants.TEST_ACTION_LAB_RECORD_START else YawellRingConstants.TEST_ACTION_LAB_RECORD_STOP,
            )
            putString(YawellRingConstants.EXTRA_LAB_LABEL, labSelectedLabel)
            putString(YawellRingConstants.EXTRA_LAB_SESSION_ID, sessionId)
        }
        GBApplication.deviceService(device).onTestNewFunction(bundle)
        if (enable) {
            labStartMs = System.currentTimeMillis()
            labSamples = 0
            labWaves = 0
            ColmiGestureDispatcher.vibratePulse(this, armed = true)
            appendLog("${dateFormat.format(Date())}  [LAB START] $labSelectedLabel (20s batch)")
            labHandler.postDelayed(labTickRunnable, 250L)
        } else {
            ColmiGestureDispatcher.vibratePulse(this, armed = false)
            appendLog("${dateFormat.format(Date())}  [LAB STOP] $labSelectedLabel -> $labSamples samples, $labWaves 0x02 waves")
        }
        updateLabUi()
    }

    private fun updateLabUi() {
        labLabelSpinner.isEnabled = !labRecording
        if (!labRecording) {
            labRecordBtn.text = "Record 20s Batch (Vibrate Start / Stop)"
            labStatusText.text = "Pick a motion, tap Record, do ~10 reps (~1s pause each), varying hand & ring orientation. Stops cleanly in 20s."
        }
    }

    private fun appendLog(line: String) {
        eventLog.addFirst(line)
        while (eventLog.size > 15) {
            eventLog.removeLast()
        }
        logText.text = eventLog.joinToString("\n")
    }

    companion object {
        private const val LAB_BATCH_DURATION_MS = 20_000L
    }
}
