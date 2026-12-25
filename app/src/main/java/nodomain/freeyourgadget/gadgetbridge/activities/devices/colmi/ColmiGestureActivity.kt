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
import android.widget.LinearLayout
import android.widget.ScrollView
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
 * Interactive Gesture capability report, Test Mode (dry-run 0xA1 classifier monitor), and action verifier.
 */
class ColmiGestureActivity : AbstractGBActivity() {
    private lateinit var device: GBDevice
    private lateinit var stateText: TextView
    private lateinit var liveGText: TextView
    private lateinit var logText: TextView
    private lateinit var toggleTestBtn: MaterialButton

    private val eventLog = ArrayDeque<String>()
    private var testModeRunning = false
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
                    val dyn = intent.getDoubleExtra(YawellRingConstants.EXTRA_GESTURE_DYN_G, 0.0)
                    val summary = intent.getStringExtra(YawellRingConstants.EXTRA_GESTURE_ACTION_SUMMARY).orEmpty()
                    val ts = intent.getLongExtra(YawellRingConstants.EXTRA_RAW_TIMESTAMP, System.currentTimeMillis())

                    stateText.text = "State: $st ($ev)"
                    appendLog("${dateFormat.format(Date(ts))}  [$ev] dyn=${String.format(Locale.US, "%.2f", dyn)}g -> $summary")
                }

                YawellRingConstants.ACTION_COLMI_RAW_STREAM_STOPPED -> {
                    val addr = intent.getStringExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS)
                    if (addr != null && addr != device.address) return
                    val reason = intent.getStringExtra(YawellRingConstants.EXTRA_RAW_STOP_REASON) ?: "Stopped"
                    testModeRunning = false
                    toggleTestBtn.text = "Start Gesture Test Mode (dry-run 0xA1)"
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
            text = "Rate: -- Hz | Now: -- g | Sensitivity: ${ColmiGesturePrefs.getSensitivity(device).name}"
        }
        statusInner.addView(stateText)
        statusInner.addView(liveGText)
        statusCard.addView(statusInner)
        container.addView(statusCard)

        toggleTestBtn = MaterialButton(this).apply {
            text = "Start Gesture Test Mode (dry-run 0xA1)"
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
        guideBox.addView(TextView(this).apply {
            text = "1. Arm: 2 deliberate wrist twists/flicks (~0.3-1.3s apart) -> 1 buzz\n" +
                "2. Command: 1 firm twist/flick inside arm window -> 2 buzzes"
            textSize = 13.5f
        })
        val intervalNote = if (YawellRingSyncPrefs.isIntervalSyncEnabled(device)) {
            "Interval mode is ON: gestures automatically pause while disconnected between syncs."
        } else {
            "Interval mode (if enabled later) pauses gestures while disconnected between syncs."
        }
        val detailsText = TextView(this).apply {
            visibility = View.GONE
            textSize = 12.5f
            setPadding(0, (8 * dp).toInt(), 0, 0)
            text = "- No physical button (0x02) on ring; HID (0x1812) is restricted when unbonded.\n" +
                "- 0xA1 streams at ~5 Hz (~200 ms/sample), so slow/deliberate twists register much more reliably than sub-100 ms snaps.\n" +
                "- $intervalNote\n" +
                "- Battery warning: 0xA1 turns on fast green/red LEDs; stop Test Mode / keep background gestures OFF when done."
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
        val bundle = Bundle().apply {
            putString(
                YawellRingConstants.EXTRA_TEST_ACTION,
                if (enable) YawellRingConstants.TEST_ACTION_GESTURE_TEST_START else YawellRingConstants.TEST_ACTION_GESTURE_TEST_STOP,
            )
        }
        GBApplication.deviceService(device).onTestNewFunction(bundle)
        toggleTestBtn.text = if (enable) {
            "Stop Gesture Test Mode (0xA1 OFF)"
        } else {
            "Start Gesture Test Mode (dry-run 0xA1)"
        }
        stateText.text = if (enable) {
            "State: LISTENING (Dry-run: 2 flicks to Arm, 1 flick to Trigger)"
        } else {
            "State: IDLE (0xA1 stopped)"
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
