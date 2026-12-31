package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice

/**
 * Per-sensor automatic query frequency preferences and due-task planner for Colmi / Yawell rings.
 *
 * Ring firmware only exposes a native minute interval for Heart Rate (0x16); SpO2 (0x2C),
 * Stress (0x36), HRV (0x38), and Skin Temperature (0x3A) are only firmware on/off toggles.
 * These settings drive periodic phone-initiated 0x69 on-demand readings and 0x25 temperature
 * history fetches while connected (or during Interval Sync wakeups).
 */
object ColmiSensorSchedulePrefs {

    enum class Metric(val prefKey: String, val lastRunKey: String, val measureType: Int, val label: String) {
        HEART_RATE("colmi_query_hr_minutes", "colmi_last_query_hr_ts", YawellRingConstants.MEASURE_TYPE_HEART_RATE, "Heart Rate"),
        SPO2("colmi_query_spo2_minutes", "colmi_last_query_spo2_ts", YawellRingConstants.MEASURE_TYPE_SPO2, "SpO2"),
        STRESS("colmi_query_stress_minutes", "colmi_last_query_stress_ts", YawellRingConstants.MEASURE_TYPE_STRESS, "Stress"),
        HRV("colmi_query_hrv_minutes", "colmi_last_query_hrv_ts", YawellRingConstants.MEASURE_TYPE_HRV, "HRV"),
        TEMPERATURE("colmi_query_temp_minutes", "colmi_last_query_temp_ts", 0, "Skin Temperature")
    }

    const val PREF_QUERY_HR_MINUTES = "colmi_query_hr_minutes"
    const val PREF_QUERY_SPO2_MINUTES = "colmi_query_spo2_minutes"
    const val PREF_QUERY_STRESS_MINUTES = "colmi_query_stress_minutes"
    const val PREF_QUERY_HRV_MINUTES = "colmi_query_hrv_minutes"
    const val PREF_QUERY_TEMP_MINUTES = "colmi_query_temp_minutes"

    @JvmStatic
    fun getIntervalMinutes(device: GBDevice?, metric: Metric): Int {
        if (device == null) return 0
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return 0
        val raw = prefs.getString(metric.prefKey, "0") ?: "0"
        return (raw.toIntOrNull() ?: 0).coerceAtLeast(0)
    }

    @JvmStatic
    fun getLastRunTimestamp(device: GBDevice?, metric: Metric): Long {
        if (device == null) return 0L
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return 0L
        return prefs.getLong(metric.lastRunKey, 0L)
    }

    @JvmStatic
    fun markQueried(device: GBDevice?, metric: Metric, timestampMs: Long = System.currentTimeMillis()) {
        if (device == null) return
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return
        prefs.edit().putLong(metric.lastRunKey, timestampMs).apply()
    }

    @JvmStatic
    fun computeDueMetrics(
        nowMs: Long,
        intervalsMinutes: Map<Metric, Int>,
        lastRunTimestamps: Map<Metric, Long>
    ): List<Metric> {
        val due = ArrayList<Metric>(Metric.entries.size)
        for (metric in Metric.entries) {
            val mins = intervalsMinutes[metric] ?: 0
            if (mins <= 0) continue
            val lastMs = lastRunTimestamps[metric] ?: 0L
            val intervalMs = mins * 60_000L
            if (lastMs <= 0L || nowMs - lastMs >= intervalMs) {
                due.add(metric)
            }
        }
        return due
    }

    @JvmStatic
    fun getDueMetrics(device: GBDevice?, nowMs: Long = System.currentTimeMillis()): List<Metric> {
        if (device == null) return emptyList()
        val intervals = HashMap<Metric, Int>(Metric.entries.size)
        val lastRuns = HashMap<Metric, Long>(Metric.entries.size)
        for (metric in Metric.entries) {
            intervals[metric] = getIntervalMinutes(device, metric)
            lastRuns[metric] = getLastRunTimestamp(device, metric)
        }
        return computeDueMetrics(nowMs, intervals, lastRuns)
    }

    @JvmStatic
    fun hasAnyScheduleEnabled(device: GBDevice?): Boolean {
        if (device == null) return false
        return Metric.entries.any { getIntervalMinutes(device, it) > 0 }
    }
}
