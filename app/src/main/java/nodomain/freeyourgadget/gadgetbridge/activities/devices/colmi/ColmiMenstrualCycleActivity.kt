package nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi

import android.app.DatePickerDialog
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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiCycleCalculator
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingCapabilities
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingConstants
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getParcelableCompat
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/**
 * Local menstrual cycle tracker & optional CMD 0x2B ring calendar reminder sync.
 */
class ColmiMenstrualCycleActivity : AbstractGBActivity() {

    private lateinit var device: GBDevice
    private lateinit var summaryText: TextView
    private lateinit var historyText: TextView
    private lateinit var ringStatusText: TextView
    private lateinit var cycleLenInput: TextInputEditText
    private lateinit var periodLenInput: TextInputEditText
    private lateinit var reminderSwitch: MaterialSwitch
    private lateinit var syncToRingButton: MaterialButton

    private val startDates = mutableListOf<Long>()

    private val createCsvLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            val csv = ColmiCycleCalculator.exportCsv(
                this,
                startDates,
                ColmiCycleCalculator.getDefaultCycleLength(device),
                ColmiCycleCalculator.getPeriodLength(device)
            )
            contentResolver.openOutputStream(uri)?.use { it.write(csv.toByteArray()) }
            GB.toast(this, "Exported cycle log CSV", Toast.LENGTH_SHORT, GB.INFO)
        } catch (e: Exception) {
            GB.toast(this, "Export failed: ${e.message}", Toast.LENGTH_LONG, GB.ERROR)
        }
    }

    private val ringReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val address = intent.getStringExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS)
            if (address != null && address != device.address) return
            val summary = intent.getStringExtra(YawellRingConstants.EXTRA_MENSTRUAL_SUMMARY) ?: return
            ringStatusText.text = summary
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        device = intent.getParcelableCompat(GBDevice.EXTRA_DEVICE) ?: run {
            finish()
            return
        }
        title = getString(R.string.colmi_cycle_tracker_title)
        startDates.addAll(ColmiCycleCalculator.loadStartDates(device))

        val dp = resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        val gap = (12 * dp).toInt()

        val root = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        root.addView(container)

        val disclaimerCard = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = gap }
        }
        val disclaimerText = TextView(this).apply {
            setPadding(pad, pad, pad, pad)
            text = "How Colmi cycle tracking works: Colmi rings do NOT detect menstruation from body sensors. QRing computes cycle predictions locally in the phone app and only writes calendar settings/reminders to CMD 0x2B when firmware advertises supportMenstruation (byte 3 of CMD 0x01)."
        }
        disclaimerCard.addView(disclaimerText)
        container.addView(disclaimerCard)

        summaryText = TextView(this).apply {
            setPadding(0, 0, 0, gap)
        }
        container.addView(summaryText)

        val logPeriodButton = MaterialButton(this).apply {
            text = "Log period start date"
            minimumHeight = (48 * dp).toInt()
            setOnClickListener { openDatePicker() }
        }
        container.addView(logPeriodButton)

        cycleLenInput = TextInputEditText(this).apply {
            hint = "Typical cycle length (days, e.g. 28)"
            setText(ColmiCycleCalculator.getDefaultCycleLength(device).toString())
        }
        periodLenInput = TextInputEditText(this).apply {
            hint = "Typical period length (days, e.g. 5)"
            setText(ColmiCycleCalculator.getPeriodLength(device).toString())
        }
        reminderSwitch = MaterialSwitch(this).apply {
            text = "Enable ring menstrual reminder (if supported)"
            isChecked = ColmiCycleCalculator.isReminderEnabled(device)
        }
        val saveButton = MaterialButton(this).apply {
            text = "Save cycle settings"
            minimumHeight = (48 * dp).toInt()
            setOnClickListener {
                val cLen = cycleLenInput.text?.toString()?.toIntOrNull() ?: 28
                val pLen = periodLenInput.text?.toString()?.toIntOrNull() ?: 5
                ColmiCycleCalculator.saveSettings(device, cLen, pLen, reminderSwitch.isChecked, 9, 0)
                refreshUi()
                GB.toast(this@ColmiMenstrualCycleActivity, "Saved cycle settings locally", Toast.LENGTH_SHORT, GB.INFO)
            }
        }
        container.addView(cycleLenInput)
        container.addView(periodLenInput)
        container.addView(reminderSwitch)
        container.addView(saveButton)

        val ringSupported = YawellRingCapabilities.supportsMenstruation(device)
        ringStatusText = TextView(this).apply {
            setPadding(0, gap, 0, (6 * dp).toInt())
            text = if (ringSupported) {
                "Firmware advertised supportMenstruation in CMD 0x01. You can read/sync CMD 0x2B calendar reminders when connected."
            } else {
                "Ring firmware did NOT advertise supportMenstruation (byte 3 == 0 in 0x01, or not yet connected). Keeping all tracking phone-only without sending 0x2B."
            }
        }
        syncToRingButton = MaterialButton(this).apply {
            text = "Sync reminder to ring (CMD 0x2B)"
            isEnabled = ringSupported && device.isInitialized
            setOnClickListener { sendCycleToRing() }
        }
        val exportButton = MaterialButton(this).apply {
            text = "Export cycle log (CSV)"
            setOnClickListener { createCsvLauncher.launch("colmi_cycle_log.csv") }
        }
        val clearLastButton = MaterialButton(this).apply {
            text = "Remove latest logged date"
            setOnClickListener {
                if (startDates.isNotEmpty()) {
                    startDates.removeAt(startDates.lastIndex)
                    ColmiCycleCalculator.saveStartDates(device, startDates)
                    refreshUi()
                }
            }
        }
        historyText = TextView(this).apply {
            setPadding(0, gap, 0, 0)
        }

        container.addView(ringStatusText)
        container.addView(syncToRingButton)
        container.addView(exportButton)
        container.addView(clearLastButton)
        container.addView(historyText)

        setContentView(root)
        refreshUi()
    }

    override fun onStart() {
        super.onStart()
        LocalBroadcastManager.getInstance(this).registerReceiver(
            ringReceiver,
            IntentFilter(YawellRingConstants.ACTION_COLMI_MENSTRUAL_SETTINGS)
        )
    }

    override fun onStop() {
        super.onStop()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(ringReceiver)
    }

    private fun openDatePicker() {
        val cal = Calendar.getInstance()
        DatePickerDialog(
            this,
            { _, year, month, dayOfMonth ->
                val chosen = Calendar.getInstance().apply {
                    set(year, month, dayOfMonth, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                startDates.add(chosen)
                ColmiCycleCalculator.saveStartDates(device, startDates)
                startDates.clear()
                startDates.addAll(ColmiCycleCalculator.loadStartDates(device))
                refreshUi()
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun sendCycleToRing() {
        if (!device.isInitialized || !YawellRingCapabilities.supportsMenstruation(device)) {
            GB.toast(this, "Ring not connected or does not support CMD 0x2B", Toast.LENGTH_SHORT, GB.WARN)
            return
        }
        val prediction = ColmiCycleCalculator.predict(
            startDates,
            ColmiCycleCalculator.getDefaultCycleLength(device),
            ColmiCycleCalculator.getPeriodLength(device)
        )
        val daysUntilNext = if (prediction.nextPeriodStartMs != null) {
            val diff = ((prediction.nextPeriodStartMs - ColmiCycleCalculator.normalizeToLocalMidnight(System.currentTimeMillis())) / 86_400_000L).toInt()
            diff.coerceIn(0, 60)
        } else {
            prediction.effectiveCycleLengthDays
        }

        val bundle = Bundle().apply {
            putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_MENSTRUAL_WRITE)
            putBoolean("enabled", prediction.lastPeriodStartMs != null)
            putInt("periodDays", prediction.periodLengthDays)
            putInt("cycleDays", prediction.effectiveCycleLengthDays)
            putInt("daysUntilNext", daysUntilNext)
            putBoolean("alarmEnabled", ColmiCycleCalculator.isReminderEnabled(device))
            putInt("alarmHour", ColmiCycleCalculator.getReminderHour(device))
            putInt("alarmMinute", ColmiCycleCalculator.getReminderMinute(device))
        }
        GBApplication.deviceService(device).onTestNewFunction(bundle)
        ringStatusText.text = "Sent CMD 0x2B settings (cycle=${prediction.effectiveCycleLengthDays}d, period=${prediction.periodLengthDays}d, nextIn=${daysUntilNext}d)"
    }

    private fun refreshUi() {
        val cLen = ColmiCycleCalculator.getDefaultCycleLength(device)
        val pLen = ColmiCycleCalculator.getPeriodLength(device)
        val prediction = ColmiCycleCalculator.predict(startDates, cLen, pLen)
        val df = DateFormat.getDateInstance(DateFormat.MEDIUM)

        val sb = StringBuilder()
        sb.append("Phase: ").append(prediction.phaseLabel).append('\n')
        sb.append("Effective cycle length: ").append(prediction.effectiveCycleLengthDays).append(" days\n")
        sb.append("Last period start: ").append(prediction.lastPeriodStartMs?.let { df.format(Date(it)) } ?: "none").append('\n')
        sb.append("Next estimated period: ").append(prediction.nextPeriodStartMs?.let { df.format(Date(it)) } ?: "none").append('\n')
        sb.append("Estimated fertile window: ")
        if (prediction.fertileStartMs != null && prediction.fertileEndMs != null) {
            sb.append(df.format(Date(prediction.fertileStartMs))).append(" – ").append(df.format(Date(prediction.fertileEndMs)))
        } else {
            sb.append("none")
        }
        summaryText.text = sb.toString()

        historyText.text = if (startDates.isEmpty()) {
            "Logged starts: none"
        } else {
            "Logged starts:\n" + startDates.reversed().joinToString("\n") { "• " + df.format(Date(it)) }
        }
    }
}
