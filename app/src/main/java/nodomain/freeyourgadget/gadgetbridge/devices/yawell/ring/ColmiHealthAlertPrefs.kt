package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import android.content.SharedPreferences
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice

/**
 * Per-device configuration and cooldown state for post-sync Colmi ring health alerts.
 */
object ColmiHealthAlertPrefs {

    const val PREF_ALERTS_ENABLED = "colmi_alerts_enabled"
    const val PREF_ALERT_DISCLAIMER = "colmi_alert_disclaimer"
    const val PREF_ALERT_HR_HIGH = "colmi_alert_hr_high"
    const val PREF_ALERT_HR_LOW = "colmi_alert_hr_low"
    const val PREF_ALERT_SPO2_LOW = "colmi_alert_spo2_low"
    const val PREF_ALERT_TEMP_HIGH_TENTHS = "colmi_alert_temp_high_tenths"
    const val PREF_ALERT_TEMP_LOW_TENTHS = "colmi_alert_temp_low_tenths"

    const val PREF_ALERT_BASELINE_ENABLED = "colmi_alert_baseline_enabled"
    const val PREF_ALERT_BASELINE_DAYS = "colmi_alert_baseline_days"
    const val PREF_ALERT_HR_BASELINE_DELTA = "colmi_alert_hr_baseline_delta"
    const val PREF_ALERT_SPO2_BASELINE_DELTA = "colmi_alert_spo2_baseline_delta"
    const val PREF_ALERT_TEMP_BASELINE_DELTA_TENTHS = "colmi_alert_temp_baseline_delta_tenths"

    const val PREF_ALERT_COOLDOWN_MINUTES = "colmi_alert_cooldown_minutes"
    const val PREF_ALERT_QUIET_HOURS_ENABLED = "colmi_alert_quiet_hours_enabled"
    const val PREF_ALERT_QUIET_START = "colmi_alert_quiet_start"
    const val PREF_ALERT_QUIET_END = "colmi_alert_quiet_end"

    private const val KEY_LAST_ALERT_PREFIX = "colmi_last_alert_ts_"

    data class Config(
        val enabled: Boolean = false,
        val hrHighBpm: Int = 130,
        val hrLowBpm: Int = 45,
        val spo2LowPct: Int = 90,
        val tempHighC: Float = 38.0f,
        val tempLowC: Float = 33.0f,
        val baselineEnabled: Boolean = false,
        val baselineDays: Int = 7,
        val hrBaselineDeltaBpm: Int = 25,
        val spo2BaselineDeltaPct: Int = 4,
        val tempBaselineDeltaC: Float = 1.0f,
        val cooldownMinutes: Int = 60,
        val quietHoursEnabled: Boolean = true,
        val quietStart: String = "22:00",
        val quietEnd: String = "07:00"
    )

    @JvmStatic
    fun isEnabled(device: GBDevice?): Boolean {
        val prefs = prefsFor(device) ?: return false
        return prefs.getBoolean(PREF_ALERTS_ENABLED, false)
    }

    @JvmStatic
    fun loadConfig(device: GBDevice?): Config {
        val prefs = prefsFor(device) ?: return Config()
        val baselineDays = prefs.getString(PREF_ALERT_BASELINE_DAYS, "7")?.toIntOrNull() ?: 7
        val cooldownMinutes = prefs.getString(PREF_ALERT_COOLDOWN_MINUTES, "60")?.toIntOrNull() ?: 60
        return Config(
            enabled = prefs.getBoolean(PREF_ALERTS_ENABLED, false),
            hrHighBpm = prefs.getInt(PREF_ALERT_HR_HIGH, 130),
            hrLowBpm = prefs.getInt(PREF_ALERT_HR_LOW, 45),
            spo2LowPct = prefs.getInt(PREF_ALERT_SPO2_LOW, 90),
            tempHighC = prefs.getInt(PREF_ALERT_TEMP_HIGH_TENTHS, 380) / 10.0f,
            tempLowC = prefs.getInt(PREF_ALERT_TEMP_LOW_TENTHS, 330) / 10.0f,
            baselineEnabled = prefs.getBoolean(PREF_ALERT_BASELINE_ENABLED, false),
            baselineDays = baselineDays.coerceIn(1, 30),
            hrBaselineDeltaBpm = prefs.getInt(PREF_ALERT_HR_BASELINE_DELTA, 25),
            spo2BaselineDeltaPct = prefs.getInt(PREF_ALERT_SPO2_BASELINE_DELTA, 4),
            tempBaselineDeltaC = prefs.getInt(PREF_ALERT_TEMP_BASELINE_DELTA_TENTHS, 10) / 10.0f,
            cooldownMinutes = cooldownMinutes.coerceAtLeast(1),
            quietHoursEnabled = prefs.getBoolean(PREF_ALERT_QUIET_HOURS_ENABLED, true),
            quietStart = prefs.getString(PREF_ALERT_QUIET_START, "22:00") ?: "22:00",
            quietEnd = prefs.getString(PREF_ALERT_QUIET_END, "07:00") ?: "07:00"
        )
    }

    @JvmStatic
    fun getLastAlertTimestamps(device: GBDevice?): Map<String, Long> {
        val prefs = prefsFor(device) ?: return emptyMap()
        val result = mutableMapOf<String, Long>()
        for (metric in ColmiHealthAlertEvaluator.ALL_METRICS) {
            val ts = prefs.getLong(KEY_LAST_ALERT_PREFIX + metric, 0L)
            if (ts > 0L) {
                result[metric] = ts
            }
        }
        return result
    }

    @JvmStatic
    fun recordAlertSent(device: GBDevice?, metricKey: String, timestampMs: Long) {
        val prefs = prefsFor(device) ?: return
        prefs.edit().putLong(KEY_LAST_ALERT_PREFIX + metricKey, timestampMs).apply()
    }

    private fun prefsFor(device: GBDevice?): SharedPreferences? {
        if (device == null) return null
        return GBApplication.getDeviceSpecificSharedPrefs(device.address)
    }
}
