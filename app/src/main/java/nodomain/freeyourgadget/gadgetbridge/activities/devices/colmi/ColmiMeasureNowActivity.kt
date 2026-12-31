package nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import com.google.android.material.progressindicator.LinearProgressIndicator
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ColmiHealthRanges
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ColmiHealthRangesDialog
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
 * On-demand sensor measurement activity for Colmi / Yawell rings (CMD 0x69 / 0x6A & 0x25 temp sync).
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
    private val batchQueue = ArrayDeque<Int>()
    private val batchResults = mutableListOf<String>()
    private var batchTotal = 0
    private var batchTempPending = false

    private val measureAllSequence = listOf(
        YawellRingConstants.MEASURE_TYPE_HEART_RATE,
        YawellRingConstants.MEASURE_TYPE_SPO2,
        YawellRingConstants.MEASURE_TYPE_STRESS,
        YawellRingConstants.MEASURE_TYPE_HRV
    )

    private val timeoutRunnable = Runnable {
        if (activeType != 0) {
            val timedOutType = activeType
            stopActiveMeasurement(sendStopCommand = true, cancelBatch = false)
            if (batchTotal > 0) {
                batchResults.add("${labelForType(timedOutType)}: timed out")
                advanceBatchAfterDelay()
            } else {
                statusText.text = getString(R.string.colmi_measure_timeout, labelForType(timedOutType))
            }
        } else if (batchTempPending) {
            batchTempPending = false
            batchResults.add("Temp: no 0x25 reply")
            finishBatch()
        }
    }

    private val resultReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val address = intent.getStringExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS)
            if (address != null && address != device.address) return

            if (intent.action == YawellRingConstants.ACTION_COLMI_TEMP_SYNC_RESULT) {
                val sampleCount = intent.getIntExtra(YawellRingConstants.EXTRA_TEMP_SAMPLE_COUNT, 0)
                val packetLen = intent.getIntExtra(YawellRingConstants.EXTRA_TEMP_PACKET_LEN, 0)
                handler.removeCallbacks(timeoutRunnable)
                val summary = if (sampleCount > 0) {
                    "Temp: synced $sampleCount sample(s)"
                } else {
                    "Temp: empty 0x25 log (len=$packetLen)"
                }
                if (batchTempPending) {
                    batchTempPending = false
                    batchResults.add(summary)
                    finishBatch()
                } else if (activeType == 0 && batchTotal == 0) {
                    setBusyUi(false)
                    statusText.text = if (sampleCount > 0) {
                        "Temperature sync complete ($sampleCount sample(s) saved)"
                    } else {
                        "Temperature packet received (len=$packetLen) with 0 non-zero readings"
                    }
                    resultText.text = summary
                }
                refreshSavedReadings()
                return
            }

            val type = intent.getIntExtra(YawellRingConstants.EXTRA_MEASURE_TYPE, 0)
            val errorCode = intent.getIntExtra(YawellRingConstants.EXTRA_MEASURE_ERROR, 0)
            val value = intent.getIntExtra(YawellRingConstants.EXTRA_MEASURE_VALUE, 0)
            val timestamp = intent.getLongExtra(YawellRingConstants.EXTRA_MEASURE_TIMESTAMP, System.currentTimeMillis())

            if (activeType != 0 && type != activeType) return

            handler.removeCallbacks(timeoutRunnable)
            if (errorCode != 0) {
                val reason = when (errorCode) {
                    1 -> getString(R.string.smart_ring_measurement_error_worn_incorrectly)
                    2 -> "Ring busy or could not obtain a clean reading (code 2)"
                    else -> getString(R.string.smart_ring_measurement_error_unknown, errorCode)
                }
                activeType = 0
                if (batchTotal > 0) {
                    batchResults.add("${labelForType(type)}: err $errorCode")
                    resultText.text = batchResults.joinToString(" · ")
                    advanceBatchAfterDelay()
                } else {
                    setBusyUi(false)
                    statusText.text = "${labelForType(type)} error: $reason"
                }
                return
            }

            if (value > 0) {
                activeType = 0
                val formatted = formatValue(type, value)
                if (batchTotal > 0) {
                    batchResults.add("${labelForType(type)}: $formatted")
                    resultText.text = batchResults.joinToString(" · ")
                    refreshSavedReadings()
                    advanceBatchAfterDelay()
                } else {
                    setBusyUi(false)
                    val timeStr = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(timestamp))
                    resultText.text = "$formatted (saved at $timeStr)"
                    statusText.text = "${labelForType(type)} complete and saved"
                    refreshSavedReadings()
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
                "Select Measure All or an individual sensor below to trigger an on-demand reading."
            } else {
                "Ring is currently disconnected. Connect the ring first to measure."
            }
        }
        resultText = TextView(this).apply {
            textSize = 20f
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
                stopActiveMeasurement(sendStopCommand = true, cancelBatch = true)
                statusText.text = "Measurement stopped"
            }
        }
        statusInner.addView(statusText)
        statusInner.addView(resultText)
        statusInner.addView(progressBar)
        statusInner.addView(stopButton)
        statusCard.addView(statusInner)
        container.addView(statusCard)

        val measureAllBtn = MaterialButton(this).apply {
            text = getString(R.string.colmi_measure_all_button)
            minimumHeight = (50 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
            setOnClickListener { startMeasureAll() }
        }
        metricButtons.add(measureAllBtn)
        container.addView(measureAllBtn)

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
                setOnClickListener { startSingleMeasurement(type) }
            }
            metricButtons.add(btn)
            container.addView(btn)
        }

        val syncTempBtn = MaterialButton(this).apply {
            text = getString(R.string.colmi_sync_temp_button)
            minimumHeight = (48 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
            setOnClickListener { triggerTempSync() }
        }
        metricButtons.add(syncTempBtn)
        container.addView(syncTempBtn)

        val tempNote = TextView(this).apply {
            setPadding(0, (4 * dp).toInt(), 0, gap)
            text = "Skin temperature note: Colmi's 0x69 on-demand protocol does not define a live skin temperature trigger; temperature is logged periodically (0x3A) and downloaded via Sync (0x25). Detected temp flag: ${YawellRingCapabilities.supportsTemperature(device)}."
        }
        container.addView(tempNote)

        val historyTitle = TextView(this).apply {
            text = "Latest saved readings"
            textSize = 16f
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }
        savedReadingsText = TextView(this).apply {
            setPadding(0, 0, 0, gap)
        }
        container.addView(historyTitle)
        container.addView(savedReadingsText)

        val rangesBtn = MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            text = getString(R.string.colmi_health_ranges_menu)
            minimumHeight = (48 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                val topic = when (activeType) {
                    YawellRingConstants.MEASURE_TYPE_SPO2 -> ColmiHealthRanges.MetricTopic.SPO2
                    YawellRingConstants.MEASURE_TYPE_STRESS -> ColmiHealthRanges.MetricTopic.STRESS
                    YawellRingConstants.MEASURE_TYPE_HRV -> ColmiHealthRanges.MetricTopic.HRV
                    else -> ColmiHealthRanges.MetricTopic.HEART_RATE
                }
                ColmiHealthRangesDialog.show(this@ColmiMeasureNowActivity, topic, device)
            }
        }
        container.addView(rangesBtn)

        setContentView(root)
        refreshSavedReadings()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(YawellRingConstants.ACTION_COLMI_MEASURE_RESULT)
            addAction(YawellRingConstants.ACTION_COLMI_TEMP_SYNC_RESULT)
        }
        LocalBroadcastManager.getInstance(this).registerReceiver(resultReceiver, filter)
    }

    override fun onStop() {
        super.onStop()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(resultReceiver)
        stopActiveMeasurement(sendStopCommand = true, cancelBatch = true)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun startMeasureAll() {
        if (!device.isInitialized) {
            GB.toast(this, "Connect the ring first", Toast.LENGTH_SHORT, GB.WARN)
            return
        }
        batchQueue.clear()
        batchResults.clear()
        batchTempPending = false
        measureAllSequence.forEach { batchQueue.addLast(it) }
        batchTotal = batchQueue.size
        resultText.text = "..."
        setBusyUi(true)
        runNextBatchStep()
    }

    private fun runNextBatchStep() {
        val next = batchQueue.removeFirstOrNull()
        if (next != null) {
            val step = batchTotal - batchQueue.size
            activeType = next
            statusText.text = "Measure all ($step/$batchTotal): ${labelForType(next)} — keep finger still..."
            sendMeasureStart(next)
            handler.removeCallbacks(timeoutRunnable)
            handler.postDelayed(timeoutRunnable, 45_000L)
        } else if (YawellRingCapabilities.supportsTemperature(device)) {
            batchTempPending = true
            statusText.text = "Fetching 0x25 skin temperature log..."
            val args = Bundle().apply {
                putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_TEMP_SYNC)
            }
            GBApplication.deviceService(device).onTestNewFunction(args)
            handler.removeCallbacks(timeoutRunnable)
            handler.postDelayed(timeoutRunnable, 8_000L)
        } else {
            finishBatch()
        }
    }

    private fun advanceBatchAfterDelay() {
        handler.postDelayed({
            if (batchTotal > 0) {
                runNextBatchStep()
            }
        }, 700L)
    }

    private fun finishBatch() {
        batchTotal = 0
        batchTempPending = false
        activeType = 0
        setBusyUi(false)
        statusText.text = "Measure all complete"
        if (batchResults.isNotEmpty()) {
            resultText.text = batchResults.joinToString("\n")
        }
        refreshSavedReadings()
    }

    private fun startSingleMeasurement(type: Int) {
        if (!device.isInitialized) {
            GB.toast(this, "Connect the ring first", Toast.LENGTH_SHORT, GB.WARN)
            return
        }
        batchQueue.clear()
        batchResults.clear()
        batchTotal = 0
        batchTempPending = false
        activeType = type
        setBusyUi(true)
        resultText.text = "..."
        statusText.text = "Measuring ${labelForType(type)} — keep finger still on ring sensor..."
        sendMeasureStart(type)
        handler.removeCallbacks(timeoutRunnable)
        handler.postDelayed(timeoutRunnable, 45_000L)
    }

    private fun triggerTempSync() {
        if (!device.isInitialized) {
            GB.toast(this, "Connect the ring first", Toast.LENGTH_SHORT, GB.WARN)
            return
        }
        batchQueue.clear()
        batchResults.clear()
        batchTotal = 0
        activeType = 0
        batchTempPending = false
        setBusyUi(true)
        resultText.text = "..."
        statusText.text = "Requesting 0x25 skin temperature log..."
        val args = Bundle().apply {
            putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_TEMP_SYNC)
        }
        GBApplication.deviceService(device).onTestNewFunction(args)
        handler.removeCallbacks(timeoutRunnable)
        handler.postDelayed(timeoutRunnable, 8_000L)
    }

    private fun sendMeasureStart(type: Int) {
        val args = Bundle().apply {
            putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_MEASURE_START)
            putInt(YawellRingConstants.EXTRA_MEASURE_TYPE, type)
        }
        GBApplication.deviceService(device).onTestNewFunction(args)
    }

    private fun stopActiveMeasurement(sendStopCommand: Boolean, cancelBatch: Boolean) {
        val typeToStop = activeType
        activeType = 0
        handler.removeCallbacksAndMessages(null)
        if (cancelBatch) {
            batchQueue.clear()
            batchTotal = 0
            batchTempPending = false
            setBusyUi(false)
        }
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
