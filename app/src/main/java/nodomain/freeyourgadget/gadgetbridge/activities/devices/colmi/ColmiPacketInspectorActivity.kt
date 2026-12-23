package nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiPacketLogger
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingConstants
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getParcelableCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Developer screen displaying all TX, RX, and READ BLE packets for the Colmi ring.
 */
class ColmiPacketInspectorActivity : AbstractGBActivity() {

    private var device: GBDevice? = null
    private lateinit var countText: TextView
    private lateinit var pauseButton: MaterialButton
    private lateinit var searchEdit: EditText
    private lateinit var recyclerView: RecyclerView

    private val adapter = PacketAdapter()
    private var paused = false
    private var modeFilter = "ALL" // ALL, TX, RX, UNKNOWN
    private var searchQuery = ""

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val content = ColmiPacketLogger.exportAsText(filteredEntries())
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
            }
            GB.toast(this, "Exported ${filteredEntries().size} packets", Toast.LENGTH_SHORT, GB.INFO)
        } catch (e: Exception) {
            GB.toast(this, "Export failed: ${e.message}", Toast.LENGTH_LONG, GB.ERROR)
        }
    }

    private val packetReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!paused) {
                refreshList()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        device = intent.getParcelableCompat(GBDevice.EXTRA_DEVICE)

        val dp = resources.displayMetrics.density
        val pad = (12 * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        countText = TextView(this).apply {
            textSize = 14f
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        root.addView(countText)

        searchEdit = EditText(this).apply {
            hint = getString(R.string.colmi_packet_filter_hint)
            setSingleLine(true)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    searchQuery = s?.toString()?.trim()?.lowercase(Locale.US) ?: ""
                    refreshList()
                }
            })
        }
        root.addView(searchEdit)

        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }
        listOf("ALL", "TX", "RX", "UNKNOWN").forEach { mode ->
            val btn = MaterialButton(this).apply {
                text = mode
                textSize = 11f
                setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0)
                setOnClickListener {
                    modeFilter = mode
                    refreshList()
                }
            }
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (4 * dp).toInt()
            }
            filterRow.addView(btn, lp)
        }
        root.addView(filterRow)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        pauseButton = MaterialButton(this).apply {
            text = "Pause"
            textSize = 11f
            setOnClickListener {
                paused = !paused
                text = if (paused) "Resume" else "Pause"
                if (!paused) refreshList()
            }
        }
        val probeHidBtn = MaterialButton(this).apply {
            text = "Probe HID"
            textSize = 11f
            setOnClickListener { triggerHidProbe() }
        }
        val clearBtn = MaterialButton(this).apply {
            text = "Clear"
            textSize = 11f
            setOnClickListener {
                ColmiPacketLogger.clear()
                refreshList()
            }
        }
        val exportBtn = MaterialButton(this).apply {
            text = "Export"
            textSize = 11f
            setOnClickListener {
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                exportLauncher.launch("colmi-packets-$stamp.tsv")
            }
        }
        listOf(pauseButton, probeHidBtn, clearBtn, exportBtn).forEach { btn ->
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (4 * dp).toInt()
            }
            actionRow.addView(btn, lp)
        }
        root.addView(actionRow)

        recyclerView = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@ColmiPacketInspectorActivity)
            adapter = this@ColmiPacketInspectorActivity.adapter
        }
        root.addView(
            recyclerView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        setContentView(root)
        refreshList()
    }

    override fun onStart() {
        super.onStart()
        LocalBroadcastManager.getInstance(this).registerReceiver(
            packetReceiver,
            IntentFilter(YawellRingConstants.ACTION_COLMI_PACKET_LOGGED)
        )
        refreshList()
    }

    override fun onStop() {
        super.onStop()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(packetReceiver)
    }

    private fun triggerHidProbe() {
        val target = device
        if (target == null || !target.isInitialized) {
            GB.toast(this, "Connect and initialize ring first to probe 0x1812 HID", Toast.LENGTH_SHORT, GB.WARN)
            return
        }
        val bundle = Bundle().apply {
            putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_PROBE_HID)
        }
        GBApplication.deviceService(target).onTestNewFunction(bundle)
        GB.toast(this, "Queued read-only HID (0x1812) probe", Toast.LENGTH_SHORT, GB.INFO)
    }

    private fun filteredEntries(): List<ColmiPacketLogger.Entry> {
        val all = ColmiPacketLogger.snapshot()
        return all.filter { entry ->
            val matchesMode = when (modeFilter) {
                "TX" -> entry.direction == "TX"
                "RX" -> entry.direction == "RX" || entry.direction == "READ"
                "UNKNOWN" -> !entry.known
                else -> true
            }
            val matchesQuery = searchQuery.isEmpty() ||
                entry.hex.lowercase(Locale.US).contains(searchQuery) ||
                entry.decodedSummary.lowercase(Locale.US).contains(searchQuery) ||
                entry.characteristicLabel.lowercase(Locale.US).contains(searchQuery)
            matchesMode && matchesQuery
        }
    }

    private fun refreshList() {
        val list = filteredEntries()
        countText.text = "Showing ${list.size} packets (filter: $modeFilter${if (paused) ", PAUSED" else ""})"
        adapter.submit(list)
    }

    private inner class PacketAdapter : RecyclerView.Adapter<PacketViewHolder>() {
        private var items: List<ColmiPacketLogger.Entry> = emptyList()
        private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

        fun submit(newItems: List<ColmiPacketLogger.Entry>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PacketViewHolder {
            val dp = parent.resources.displayMetrics.density
            val card = MaterialCardView(parent.context).apply {
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (6 * dp).toInt()
                }
                radius = 8 * dp
            }
            val box = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                val p = (10 * dp).toInt()
                setPadding(p, p, p, p)
            }
            val header = TextView(parent.context).apply {
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
            }
            val decoded = TextView(parent.context).apply {
                textSize = 13f
                setPadding(0, (2 * dp).toInt(), 0, (2 * dp).toInt())
            }
            val hex = TextView(parent.context).apply {
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
            }
            box.addView(header)
            box.addView(decoded)
            box.addView(hex)
            card.addView(box)
            return PacketViewHolder(card, header, decoded, hex, timeFormat)
        }

        override fun onBindViewHolder(holder: PacketViewHolder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount(): Int = items.size
    }

    private class PacketViewHolder(
        card: MaterialCardView,
        private val header: TextView,
        private val decoded: TextView,
        private val hex: TextView,
        private val timeFormat: SimpleDateFormat
    ) : RecyclerView.ViewHolder(card) {
        fun bind(entry: ColmiPacketLogger.Entry) {
            val ts = timeFormat.format(Date(entry.timestampMs))
            header.text = "$ts  [${entry.direction}]  ${entry.characteristicLabel}"
            decoded.text = entry.decodedSummary
            if (!entry.known) {
                decoded.setTextColor(Color.parseColor("#D97706"))
            } else {
                decoded.setTextColor(header.currentTextColor)
            }
            hex.text = entry.hex
        }
    }
}
