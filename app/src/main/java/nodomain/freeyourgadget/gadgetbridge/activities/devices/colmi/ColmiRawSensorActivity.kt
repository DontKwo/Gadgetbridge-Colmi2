package nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.os.Bundle
import android.view.MenuItem
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiPacketDecoder
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingConstants
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getParcelableCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

/**
 * Live 0xA1 raw sensor inspector displaying raw counts, gravity-scaled g values (512 counts/g),
 * magnitude verification at rest (~1.0 g), pause/filter controls, CSV export, and battery warning.
 */
class ColmiRawSensorActivity : AbstractGBActivity() {

    private data class RecordedRow(
        val timestampMs: Long,
        val subtype: Int,
        val rawX: Int?,
        val rawY: Int?,
        val rawZ: Int?,
        val magnitudeG: Double?,
        val hex: String
    )

    private lateinit var device: GBDevice
    private lateinit var statusText: TextView
    private lateinit var liveReadoutText: TextView
    private lateinit var restCheckText: TextView
    private lateinit var historyText: TextView
    private lateinit var pauseButton: MaterialButton
    private lateinit var filterButton: MaterialButton

    private val recordedRows = ArrayList<RecordedRow>(1000)
    private var paused = false
    private var streamingRequested = false
    private var subtypeFilter = "ALL" // ALL, ACCEL_03, OTHER
    private var recentTimestamps = ArrayDeque<Long>()

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val df = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
            val sb = StringBuilder()
            sb.appendLine("timestamp,subtype,raw_x,raw_y,raw_z,gx,gy,gz,magnitude_g,hex")
            for (row in filteredRows()) {
                val gx = row.rawX?.let { String.format(Locale.US, "%.4f", it / ColmiPacketDecoder.ACCEL_COUNTS_PER_G) } ?: ""
                val gy = row.rawY?.let { String.format(Locale.US, "%.4f", it / ColmiPacketDecoder.ACCEL_COUNTS_PER_G) } ?: ""
                val gz = row.rawZ?.let { String.format(Locale.US, "%.4f", it / ColmiPacketDecoder.ACCEL_COUNTS_PER_G) } ?: ""
                val mag = row.magnitudeG?.let { String.format(Locale.US, "%.4f", it) } ?: ""
                sb.appendLine("${df.format(Date(row.timestampMs))},0x${row.subtype.toString(16)},${row.rawX ?: ""},${row.rawY ?: ""},${row.rawZ ?: ""},$gx,$gy,$gz,$mag,${row.hex}")
            }
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(sb.toString().toByteArray(Charsets.UTF_8))
            }
            GB.toast(this, "Exported ${filteredRows().size} raw samples", Toast.LENGTH_SHORT, GB.INFO)
        } catch (e: Exception) {
            GB.toast(this, "Export failed: ${e.message}", Toast.LENGTH_LONG, GB.ERROR)
        }
    }

    private val rawReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val ts = intent.getLongExtra(YawellRingConstants.EXTRA_RAW_TIMESTAMP, System.currentTimeMillis())
            val sub = intent.getIntExtra(YawellRingConstants.EXTRA_RAW_SUBTYPE, -1)
            val hex = intent.getStringExtra(YawellRingConstants.EXTRA_RAW_HEX) ?: ""

            val hasAccel = intent.hasExtra(YawellRingConstants.EXTRA_RAW_X)
            val rawX = if (hasAccel) intent.getIntExtra(YawellRingConstants.EXTRA_RAW_X, 0) else null
            val rawY = if (hasAccel) intent.getIntExtra(YawellRingConstants.EXTRA_RAW_Y, 0) else null
            val rawZ = if (hasAccel) intent.getIntExtra(YawellRingConstants.EXTRA_RAW_Z, 0) else null
            val mag = if (rawX != null && rawY != null && rawZ != null) {
                val gx = rawX / ColmiPacketDecoder.ACCEL_COUNTS_PER_G
                val gy = rawY / ColmiPacketDecoder.ACCEL_COUNTS_PER_G
                val gz = rawZ / ColmiPacketDecoder.ACCEL_COUNTS_PER_G
                sqrt(gx * gx + gy * gy + gz * gz)
            } else null

            if (recordedRows.size >= 1000) {
                recordedRows.removeAt(0)
            }
            recordedRows.add(RecordedRow(ts, sub, rawX, rawY, rawZ, mag, hex))

            if (sub == 0x03) {
                recentTimestamps.addLast(ts)
                while (recentTimestamps.isNotEmpty() && ts - recentTimestamps.first() > 2000L) {
                    recentTimestamps.removeFirst()
                }
            }

            if (!paused) {
                updateUiFromLatest()
            }
        }
    }

    private val stopReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val addr = intent.getStringExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS)
            if (addr != null && addr != device.address) return
            val reason = intent.getStringExtra(YawellRingConstants.EXTRA_RAW_STOP_REASON) ?: "Stopped"
            streamingRequested = false
            statusText.text = "0xA1 stopped ($reason)."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        device = intent.getParcelableCompat(GBDevice.EXTRA_DEVICE)
            ?: run {
                finish()
                return
            }

        val dp = resources.displayMetrics.density
        val pad = (16 * dp).toInt()

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        scroll.addView(root)

        val warningCard = MaterialCardView(this).apply {
            radius = 12 * dp
        }
        val warningText = TextView(this).apply {
            text = getString(R.string.colmi_raw_battery_warning)
            textSize = 13f
            setPadding(pad, pad, pad, pad)
        }
        warningCard.addView(warningText)
        root.addView(warningCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = (12 * dp).toInt()
        })

        statusText = TextView(this).apply {
            textSize = 14f
            text = "Stream idle. Expect STK8321 scale = 512 counts/g (magnitude ~1.00 g when still)."
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        root.addView(statusText)

        val controlRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val startBtn = MaterialButton(this).apply {
            text = "Start 0xA1"
            setOnClickListener { startStream() }
        }
        val stopBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Stop 0xA1"
            setOnClickListener { stopStream() }
        }
        listOf(startBtn, stopBtn).forEach { btn ->
            controlRow1.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6 * dp).toInt()
            })
        }
        root.addView(controlRow1)

        val controlRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (4 * dp).toInt(), 0, (12 * dp).toInt())
        }
        pauseButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Pause UI"
            setOnClickListener {
                paused = !paused
                text = if (paused) "Resume UI" else "Pause UI"
                if (!paused) updateUiFromLatest()
            }
        }
        filterButton = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Filter: ALL"
            setOnClickListener {
                subtypeFilter = when (subtypeFilter) {
                    "ALL" -> "ACCEL_03"
                    "ACCEL_03" -> "OTHER"
                    else -> "ALL"
                }
                text = "Filter: $subtypeFilter"
                updateUiFromLatest()
            }
        }
        val exportBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Export CSV"
            setOnClickListener {
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                exportLauncher.launch("colmi-raw-$stamp.csv")
            }
        }
        listOf(pauseButton, filterButton, exportBtn).forEach { btn ->
            controlRow2.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (4 * dp).toInt()
            })
        }
        root.addView(controlRow2)

        val readoutCard = MaterialCardView(this).apply { radius = 12 * dp }
        val readoutBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        liveReadoutText = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 14f
            text = "No raw 0xA1 samples yet"
        }
        restCheckText = TextView(this).apply {
            textSize = 13f
            setPadding(0, (6 * dp).toInt(), 0, 0)
            text = "Rest calibration check: waiting for sample"
        }
        readoutBox.addView(liveReadoutText)
        readoutBox.addView(restCheckText)
        readoutCard.addView(readoutBox)
        root.addView(readoutCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = (12 * dp).toInt()
        })

        val histTitle = TextView(this).apply {
            text = "Recent samples (newest first)"
            textSize = 15f
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }
        root.addView(histTitle)

        historyText = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
            text = "Waiting..."
        }
        root.addView(historyText)

        setContentView(scroll)
    }

    override fun onStart() {
        super.onStart()
        val lbm = LocalBroadcastManager.getInstance(this)
        lbm.registerReceiver(rawReceiver, IntentFilter(YawellRingConstants.ACTION_COLMI_RAW_SENSOR))
        lbm.registerReceiver(stopReceiver, IntentFilter(YawellRingConstants.ACTION_COLMI_RAW_STREAM_STOPPED))
    }

    override fun onStop() {
        super.onStop()
        val lbm = LocalBroadcastManager.getInstance(this)
        lbm.unregisterReceiver(rawReceiver)
        lbm.unregisterReceiver(stopReceiver)
        if (streamingRequested) {
            stopStream()
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun startStream() {
        if (!device.isInitialized) {
            statusText.text = getString(R.string.controlcenter_snackbar_connecting)
            GB.toast(this, "Connect and initialize ring before starting 0xA1 stream", Toast.LENGTH_SHORT, GB.WARN)
            return
        }
        streamingRequested = true
        val args = Bundle().apply {
            putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_RAW_SENSOR_START)
        }
        GBApplication.deviceService(device).onTestNewFunction(args)
        statusText.text = "Polling 0xA1 03 single-sample accelerometer (512 counts/g, no optical LEDs)..."
    }

    private fun stopStream() {
        streamingRequested = false
        val args = Bundle().apply {
            putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_RAW_SENSOR_STOP)
        }
        GBApplication.deviceService(device).onTestNewFunction(args)
        statusText.text = "Stopped 0xA1 03 accelerometer polling."
    }

    private fun filteredRows(): List<RecordedRow> = when (subtypeFilter) {
        "ACCEL_03" -> recordedRows.filter { it.subtype == 0x03 }
        "OTHER" -> recordedRows.filter { it.subtype != 0x03 }
        else -> recordedRows
    }

    private fun updateUiFromLatest() {
        val visible = filteredRows()
        val rateHz = if (recentTimestamps.size >= 2) {
            val spanMs = (recentTimestamps.last() - recentTimestamps.first()).coerceAtLeast(1L)
            (recentTimestamps.size - 1) * 1000.0 / spanMs
        } else 0.0

        val latestAccel = visible.lastOrNull { it.subtype == 0x03 && it.rawX != null }
        if (latestAccel != null) {
            val gx = latestAccel.rawX!! / ColmiPacketDecoder.ACCEL_COUNTS_PER_G
            val gy = latestAccel.rawY!! / ColmiPacketDecoder.ACCEL_COUNTS_PER_G
            val gz = latestAccel.rawZ!! / ColmiPacketDecoder.ACCEL_COUNTS_PER_G
            val mag = latestAccel.magnitudeG ?: 0.0
            liveReadoutText.text = String.format(
                Locale.US,
                "Rate: %.1f Hz   Total buffered: %d\nX: %5d  (%+.3f g)\nY: %5d  (%+.3f g)\nZ: %5d  (%+.3f g)\n|a|: %.3f g",
                rateHz, recordedRows.size,
                latestAccel.rawX, gx,
                latestAccel.rawY, gy,
                latestAccel.rawZ, gz,
                mag
            )
            if (mag in 0.85..1.15) {
                restCheckText.text = String.format(Locale.US, "Scale check OK: |a| = %.3f g (~1.00 g at rest)", mag)
                restCheckText.setTextColor(ContextCompat.getColor(this, R.color.colmi_status_ok))
            } else {
                restCheckText.text = String.format(Locale.US, "Moving or scale differs: |a| = %.3f g (expected ~1.00 g at rest)", mag)
                restCheckText.setTextColor(ContextCompat.getColor(this, R.color.colmi_status_warning))
            }
        } else if (visible.isNotEmpty()) {
            val last = visible.last()
            liveReadoutText.text = String.format(Locale.US, "Latest subtype=0x%02X\nHex: %s", last.subtype, last.hex)
            restCheckText.text = "Subtype 0x${last.subtype.toString(16)} is not 0x03 XYZ accel"
        }

        val df = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        historyText.text = visible.takeLast(25).asReversed().joinToString("\n") { row ->
            val t = df.format(Date(row.timestampMs))
            if (row.rawX != null && row.magnitudeG != null) {
                String.format(Locale.US, "%s [0x03] (%d,%d,%d) |a|=%.3fg", t, row.rawX, row.rawY, row.rawZ, row.magnitudeG)
            } else {
                "$t [0x${row.subtype.toString(16)}] ${row.hex}"
            }
        }.ifEmpty { "No matching samples for filter $subtypeFilter" }
    }
}
