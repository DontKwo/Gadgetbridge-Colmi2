package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Pure calendar-based menstrual cycle calculator & local storage helper.
 *
 * Colmi rings do not detect menstruation from physiological sensors. QRing computes cycle
 * predictions on the phone and only optionally writes calendar reminder fields via CMD 0x2B when
 * firmware advertises `supportMenstruation`.
 */
object ColmiCycleCalculator {

    private const val PREF_START_DATES = "colmi_cycle_start_dates_ms"
    private const val PREF_DEFAULT_CYCLE_LEN = "colmi_cycle_default_length_days"
    private const val PREF_DEFAULT_PERIOD_LEN = "colmi_cycle_period_length_days"
    private const val PREF_REMINDER_ENABLED = "colmi_cycle_reminder_enabled"
    private const val PREF_REMINDER_HOUR = "colmi_cycle_reminder_hour"
    private const val PREF_REMINDER_MINUTE = "colmi_cycle_reminder_minute"

    data class CyclePrediction(
        val effectiveCycleLengthDays: Int,
        val periodLengthDays: Int,
        val lastPeriodStartMs: Long?,
        val nextPeriodStartMs: Long?,
        val nextPeriodEndMs: Long?,
        val ovulationDayMs: Long?,
        val fertileStartMs: Long?,
        val fertileEndMs: Long?,
        val currentCycleDay: Int?,
        val phaseLabel: String,
    )

    @JvmStatic
    fun normalizeToLocalMidnight(timestampMs: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = timestampMs
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    @JvmStatic
    fun addDays(midnightMs: Long, days: Int): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = midnightMs
        cal.add(Calendar.DAY_OF_MONTH, days)
        return normalizeToLocalMidnight(cal.timeInMillis)
    }

    @JvmStatic
    fun predict(
        sortedStartDatesMs: List<Long>,
        defaultCycleLengthDays: Int,
        periodLengthDays: Int,
        todayMs: Long = System.currentTimeMillis(),
    ): CyclePrediction {
        val safeDefaultCycle = defaultCycleLengthDays.coerceIn(21, 45)
        val safePeriodLen = periodLengthDays.coerceIn(2, 10)
        val normalized = sortedStartDatesMs.map(::normalizeToLocalMidnight).distinct().sorted()

        val observedCycles = normalized.zipWithNext { a, b ->
            TimeUnit.MILLISECONDS.toDays(b - a).toInt()
        }.filter { it in 18..60 }

        val effectiveCycle = if (observedCycles.isNotEmpty()) {
            observedCycles.average().toInt().coerceIn(21, 45)
        } else {
            safeDefaultCycle
        }

        val lastStart = normalized.lastOrNull()
        if (lastStart == null) {
            return CyclePrediction(
                effectiveCycleLengthDays = effectiveCycle,
                periodLengthDays = safePeriodLen,
                lastPeriodStartMs = null,
                nextPeriodStartMs = null,
                nextPeriodEndMs = null,
                ovulationDayMs = null,
                fertileStartMs = null,
                fertileEndMs = null,
                currentCycleDay = null,
                phaseLabel = "Log at least one period start date to calculate estimates",
            )
        }

        val todayMidnight = normalizeToLocalMidnight(todayMs)
        val dayIndexZeroBased = TimeUnit.MILLISECONDS.toDays(todayMidnight - lastStart).toInt()
        val cycleDay = (dayIndexZeroBased + 1).coerceAtLeast(1)

        val nextStart = addDays(lastStart, effectiveCycle)
        val nextEnd = addDays(nextStart, safePeriodLen - 1)
        val ovulationDay = addDays(nextStart, -14)
        val fertileStart = addDays(ovulationDay, -5)
        val fertileEnd = addDays(ovulationDay, 1)

        val phase = when {
            cycleDay <= safePeriodLen -> "Menstrual (Day $cycleDay of $safePeriodLen)"
            todayMidnight in fertileStart..fertileEnd -> "Estimated fertile window (Ovulation ~Day ${effectiveCycle - 14})"
            cycleDay < (effectiveCycle - 14) -> "Follicular phase"
            cycleDay <= effectiveCycle -> "Luteal phase"
            else -> "Period expected / overdue (+${cycleDay - effectiveCycle}d)"
        }

        return CyclePrediction(
            effectiveCycleLengthDays = effectiveCycle,
            periodLengthDays = safePeriodLen,
            lastPeriodStartMs = lastStart,
            nextPeriodStartMs = nextStart,
            nextPeriodEndMs = nextEnd,
            ovulationDayMs = ovulationDay,
            fertileStartMs = fertileStart,
            fertileEndMs = fertileEnd,
            currentCycleDay = cycleDay,
            phaseLabel = phase,
        )
    }

    @JvmStatic
    fun loadStartDates(device: GBDevice): List<Long> {
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return emptyList()
        val raw = prefs.getString(PREF_START_DATES, "") ?: ""
        return raw.split(',')
            .mapNotNull { it.trim().toLongOrNull() }
            .map(::normalizeToLocalMidnight)
            .distinct()
            .sorted()
    }

    @JvmStatic
    fun saveStartDates(device: GBDevice, datesMs: List<Long>) {
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return
        val encoded = datesMs.map(::normalizeToLocalMidnight).distinct().sorted().joinToString(",")
        prefs.edit().putString(PREF_START_DATES, encoded).apply()
    }

    @JvmStatic
    fun getDefaultCycleLength(device: GBDevice): Int =
        GBApplication.getDeviceSpecificSharedPrefs(device.address)?.getInt(PREF_DEFAULT_CYCLE_LEN, 28) ?: 28

    @JvmStatic
    fun getPeriodLength(device: GBDevice): Int =
        GBApplication.getDeviceSpecificSharedPrefs(device.address)?.getInt(PREF_DEFAULT_PERIOD_LEN, 5) ?: 5

    @JvmStatic
    fun saveSettings(device: GBDevice, cycleLen: Int, periodLen: Int, reminderEnabled: Boolean, hour: Int, minute: Int) {
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return
        prefs.edit()
            .putInt(PREF_DEFAULT_CYCLE_LEN, cycleLen.coerceIn(21, 45))
            .putInt(PREF_DEFAULT_PERIOD_LEN, periodLen.coerceIn(2, 10))
            .putBoolean(PREF_REMINDER_ENABLED, reminderEnabled)
            .putInt(PREF_REMINDER_HOUR, hour.coerceIn(0, 23))
            .putInt(PREF_REMINDER_MINUTE, minute.coerceIn(0, 59))
            .apply()
    }

    @JvmStatic
    fun isReminderEnabled(device: GBDevice): Boolean =
        GBApplication.getDeviceSpecificSharedPrefs(device.address)?.getBoolean(PREF_REMINDER_ENABLED, false) ?: false

    @JvmStatic
    fun getReminderHour(device: GBDevice): Int =
        GBApplication.getDeviceSpecificSharedPrefs(device.address)?.getInt(PREF_REMINDER_HOUR, 9) ?: 9

    @JvmStatic
    fun getReminderMinute(device: GBDevice): Int =
        GBApplication.getDeviceSpecificSharedPrefs(device.address)?.getInt(PREF_REMINDER_MINUTE, 0) ?: 0

    @JvmStatic
    fun exportCsv(context: Context, datesMs: List<Long>, cycleLen: Int, periodLen: Int): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val sb = StringBuilder("start_date,period_length_days,configured_cycle_length_days\n")
        datesMs.sorted().forEach { ts ->
            sb.append(sdf.format(Date(ts))).append(',').append(periodLen).append(',').append(cycleLen).append('\n')
        }
        return sb.toString()
    }
}
