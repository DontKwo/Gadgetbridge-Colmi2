package nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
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
import kotlin.math.abs
import kotlin.math.sqrt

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

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                YawellRingConstants.ACTION_COLMI_RAW_SENSOR -> {
                    val subtype = intent.getIntExtra(YawellRingConstants.EXTRA_RAW_SUBTYPE, -1)
                    if (subtype != 0x03) return
                    val x = intent.getIntExtra(YawellRingConstants.EXTRA_RAW_X, 0) / ColmiPacketDecoder.ACCEL_COUNTS_PER_G
                    val y = intent.getIntExtra(YawellRingConstants.EXTRA_RAW_Y, 0) / ColmiPacketDecoder.ACCEL_COUNTS_PER_G
                    val z = intent.getIntExtra(YawellRingConstants.EXTRA_RAW_Z, 0) / ColmiPacketDecoder.ACCEL_COUNTS_PER_G
                    val magG = sqrt(x * x + y * y + z * z)
                    val dynG = abs(magG - 1.0)
                    liveGText.text = String.format(
                        Locale.US,
                        "Total: %.3f g | Dynamic peak delta: %.3f g (threshold %.2f g)",
                        magG,
                        dynG,
                        ColmiGesturePrefs.getSensitivity(device).dynamicGThreshold,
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

        val infoCard = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = gap }
        }
        val intervalNote = if (YawellRingSyncPrefs.isIntervalSyncEnabled(device)) {
            "Interval mode is currently ON: continuous gestures automatically pause when Interval mode disconnects the ring and resume only while connected."
        } else {
            "If you enable Interval mode later, gestures only run while Bluetooth is connected and pause between periodic syncs."
        }
        val infoText = TextView(this).apply {
            setPadding(pad, pad, pad, pad)
            text = "Hardware Findings (COLMI Ring 2):\n" +
                "- Physical button (0x02): not present; ring does not emit general gesture clicks.\n" +
                "- HID (0x1812): present unbonded; Android blocks app-level GATT access to HID reports.\n" +
                "- 0xA1 Accelerometer stream: verified ~1.0g at rest and used for two-stage gestures.\n\n" +
                "How gestures work:\n" +
                "1) Arm: perform 2 crisp wrist/hand flicks within ~0.9s (phone buzzes once).\n" +
                "2) Command: perform 1 flick inside the arm window (phone double-buzzes & runs mapped action).\n\n" +
                "$intervalNote\n" +
                "Battery warning: 0xA1 streaming activates optical LEDs and drains battery quickly. Keep background gestures OFF when not needed."
        }
        infoCard.addView(infoText)
        container.addView(infoCard)

        val statusCard = MaterialCardView(this).apply {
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
            text = "State: IDLE (Tap Start Test Mode below)"
        }
        liveGText = TextView(this).apply {
            setPadding(0, (6 * dp).toInt(), 0, 0)
            text = "Total: -- g | Sensitivity: ${ColmiGesturePrefs.getSensitivity(device).name}"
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
                if (!device.isInitialized) {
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
            text = "Test Configured Action Now (${ColmiGesturePrefs.getAction(device)})"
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

    private fun setTestMode(enable: Boolean) {
        testModeRunning = enable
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

    private fun appendLog(line: String) {
        eventLog.addFirst(line)
        while (eventLog.size > 15) {
            eventLog.removeLast()
        }
        logText.text = eventLog.joinToString("\n")
    }
}
