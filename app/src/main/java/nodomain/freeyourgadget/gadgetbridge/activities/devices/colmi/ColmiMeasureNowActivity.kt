package nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHeartRateSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHrvValueSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiSpo2SampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiStressSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiTemperatureSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingCapabilities
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingConstants
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureUnit
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getParcelableCompat
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * On-demand sensor measurement activity for Colmi / Yawell rings (CMD 0x69 / 0x6A).
 */
class ColmiMeasureNowActivity : AbstractGBActivity() {

    private lateinit var device: GBDevice
    private lateinit var statusText: TextView
    private lateinit var resultText: TextView
    private lateinit var savedReadingsText: TextView
    private lateinit var progressBar: LinearProgressIndicator
    private lateinit var stopButton: MaterialButton
    private val metricButtons = mutableListOf<MaterialButton>()

    private val handler = Handler(Looper.getMainLooper())
    private var activeType: Int = 0

    private val timeoutRunnable = Runnable {
        if (activeType != 0) {
            val timedOutType = activeType
            stopActiveMeasurement(sendStopCommand = true)
            statusText.text = getString(R.string.colmi_measure_timeout, labelForType(timedOutType))
        }
    }

    private val resultReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val address = intent.getStringExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS)
            if (address != null && address != device.address) return

            val type = intent.getIntExtra(YawellRingConstants.EXTRA_MEASURE_TYPE, 0)
            val errorCode = intent.getIntExtra(YawellRingConstants.EXTRA_MEASURE_ERROR, 0)
            val value = intent.getIntExtra(YawellRingConstants.EXTRA_MEASURE_VALUE, 0)
            val timestamp = intent.getLongExtra(YawellRingConstants.EXTRA_MEASURE_TIMESTAMP, System.currentTimeMillis())

            if (activeType != 0 && type != activeType) return

            handler.removeCallbacks(timeoutRunnable)
            if (errorCode != 0) {
                activeType = 0
                setBusyUi(false)
                val reason = when (errorCode) {
                    1 -> getString(R.string.smart_ring_measurement_error_worn_incorrectly)
                    2 -> "Ring busy or could not obtain a clean reading (code 2)"
                    else -> getString(R.string.smart_ring_measurement_error_unknown, errorCode)
                }
                statusText.text = "${labelForType(type)} error: $reason"
                return
            }

            if (value > 0) {
                activeType = 0
                setBusyUi(false)
                val timeStr = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(timestamp))
                resultText.text = "${formatValue(type, value)} (saved at $timeStr)"
                statusText.text = "${labelForType(type)} complete and saved"
                refreshSavedReadings()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        device = intent.getParcelableCompat(GBDevice.EXTRA_DEVICE) ?: run {
            finish()
            return
        }
        title = "${getString(R.string.colmi_measure_now_title)} — ${device.aliasOrName}"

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
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = gap }
        }
        val statusInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        statusText = TextView(this).apply {
            text = if (device.isInitialized) {
                "Select a metric below to trigger an on-demand measurement on the ring."
            } else {
                "Ring is currently disconnected. Connect the ring first to measure."
            }
        }
        resultText = TextView(this).apply {
            textSize = 22f
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
            text = "--"
        }
        progressBar = LinearProgressIndicator(this).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        stopButton = MaterialButton(this).apply {
            text = getString(R.string.cancel)
            visibility = View.GONE
            setOnClickListener {
                stopActiveMeasurement(sendStopCommand = true)
                statusText.text = "Measurement stopped"
            }
        }
        statusInner.addView(statusText)
        statusInner.addView(resultText)
        statusInner.addView(progressBar)
        statusInner.addView(stopButton)
        statusCard.addView(statusInner)
        container.addView(statusCard)

        val actions = listOf(
            YawellRingConstants.MEASURE_TYPE_HEART_RATE to "Measure Heart Rate (0x69 0x01)",
            YawellRingConstants.MEASURE_TYPE_SPO2 to "Measure SpO2 (0x69 0x03)",
            YawellRingConstants.MEASURE_TYPE_STRESS to "Measure Stress / Pressure (0x69 0x08)",
            YawellRingConstants.MEASURE_TYPE_HRV to "Measure HRV (0x69 0x0A)",
        )
        actions.forEach { (type, label) ->
            val btn = MaterialButton(this).apply {
                text = label
                minimumHeight = (48 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
                setOnClickListener { startMeasurement(type) }
            }
            metricButtons.add(btn)
            container.addView(btn)
        }

        val tempNote = TextView(this).apply {
            setPadding(0, (4 * dp).toInt(), 0, gap)
            text = "Skin temperature note: Colmi's 0x69 on-demand protocol does not define a live skin temperature trigger; temperature is logged periodically and fetched via Sync (0x25). Detected temp flag: ${YawellRingCapabilities.supportsTemperature(device)}."
        }
        container.addView(tempNote)

        val historyTitle = TextView(this).apply {
            text = "Latest saved readings"
            textSize = 16f
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }
        savedReadingsText = TextView(this)
        container.addView(historyTitle)
        container.addView(savedReadingsText)

        setContentView(root)
        refreshSavedReadings()
    }

    override fun onStart() {
        super.onStart()
        LocalBroadcastManager.getInstance(this).registerReceiver(
            resultReceiver,
            IntentFilter(YawellRingConstants.ACTION_COLMI_MEASURE_RESULT)
        )
    }

    override fun onStop() {
        super.onStop()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(resultReceiver)
        handler.removeCallbacks(timeoutRunnable)
    }

    private fun startMeasurement(type: Int) {
        if (!device.isInitialized) {
            GB.toast(this, "Connect the ring first", Toast.LENGTH_SHORT, GB.WARN)
            return
        }
        activeType = type
        setBusyUi(true)
        resultText.text = "..."
        statusText.text = "Measuring ${labelForType(type)} — keep finger still on ring sensor..."
        val args = Bundle().apply {
            putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_MEASURE_START)
            putInt(YawellRingConstants.EXTRA_MEASURE_TYPE, type)
        }
        GBApplication.deviceService(device).onTestNewFunction(args)
        handler.removeCallbacks(timeoutRunnable)
        handler.postDelayed(timeoutRunnable, 45_000L)
    }

    private fun stopActiveMeasurement(sendStopCommand: Boolean) {
        val typeToStop = activeType
        activeType = 0
        handler.removeCallbacks(timeoutRunnable)
        setBusyUi(false)
        if (sendStopCommand && typeToStop != 0 && device.isInitialized) {
            val args = Bundle().apply {
                putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_MEASURE_STOP)
                putInt(YawellRingConstants.EXTRA_MEASURE_TYPE, typeToStop)
            }
            GBApplication.deviceService(device).onTestNewFunction(args)
        }
    }

    private fun setBusyUi(busy: Boolean) {
        progressBar.visibility = if (busy) View.VISIBLE else View.GONE
        stopButton.visibility = if (busy) View.VISIBLE else View.GONE
        metricButtons.forEach { it.isEnabled = !busy }
    }

    private fun refreshSavedReadings() {
        val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val lines = mutableListOf<String>()
        try {
            GBApplication.acquireDB().use { db ->
                val session = db.daoSession
                val hr = ColmiHeartRateSampleProvider(device, session).latestSample
                lines.add("Heart rate: " + (hr?.let { "${it.heartRate} bpm (${df.format(Date(it.timestamp))})" } ?: "none yet"))

                val spo2 = ColmiSpo2SampleProvider(device, session).latestSample
                lines.add("SpO2: " + (spo2?.let { "${it.spo2}% (${df.format(Date(it.timestamp))})" } ?: "none yet"))

                val stress = ColmiStressSampleProvider(device, session).latestSample
                lines.add("Stress: " + (stress?.let { "${it.stress} (${df.format(Date(it.timestamp))})" } ?: "none yet"))

                val hrv = ColmiHrvValueSampleProvider(device, session).latestSample
                lines.add("HRV: " + (hrv?.let { "${it.value} ms (${df.format(Date(it.timestamp))})" } ?: "none yet"))

                val temp = ColmiTemperatureSampleProvider(device, session).latestSample
                lines.add(
                    "Skin temperature: " + (temp?.let {
                        val unit = GBApplication.getPrefs().temperatureUnit
                        val display = if (unit == TemperatureUnit.FAHRENHEIT) {
                            String.format(Locale.US, "%.1f °F", it.temperature * 9f / 5f + 32f)
                        } else {
                            String.format(Locale.US, "%.1f °C", it.temperature)
                        }
                        "$display (${df.format(Date(it.timestamp))})"
                    } ?: "none yet")
                )
            }
        } catch (e: Exception) {
            lines.add("Could not query saved readings: ${e.message}")
        }
        savedReadingsText.text = lines.joinToString("\n")
    }

    private fun labelForType(type: Int): String = when (type) {
        YawellRingConstants.MEASURE_TYPE_HEART_RATE -> "Heart Rate"
        YawellRingConstants.MEASURE_TYPE_SPO2 -> "SpO2"
        YawellRingConstants.MEASURE_TYPE_STRESS -> "Stress"
        YawellRingConstants.MEASURE_TYPE_HRV -> "HRV"
        else -> "Metric #$type"
    }

    private fun formatValue(type: Int, value: Int): String = when (type) {
        YawellRingConstants.MEASURE_TYPE_HEART_RATE -> "$value bpm"
        YawellRingConstants.MEASURE_TYPE_SPO2 -> "$value %"
        YawellRingConstants.MEASURE_TYPE_STRESS -> "Stress $value / 100"
        YawellRingConstants.MEASURE_TYPE_HRV -> "$value ms"
        else -> "$value"
    }
}
