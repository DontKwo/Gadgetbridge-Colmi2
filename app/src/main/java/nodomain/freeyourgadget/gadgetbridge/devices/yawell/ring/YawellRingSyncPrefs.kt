package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import android.content.Context
import android.text.format.DateUtils
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import java.text.DateFormat
import java.util.Date

/**
 * Per-device sync, interval-mode, and last-sync tracking preferences for Yawell / Colmi rings.
 */
object YawellRingSyncPrefs {
    const val PREF_AUTO_SYNC_ON_CONNECT = "colmi_auto_sync_on_connect"
    const val PREF_INTERVAL_SYNC_ENABLED = "colmi_interval_sync_enabled"
    const val PREF_INTERVAL_SYNC_MINUTES = "colmi_interval_sync_minutes"
    const val PREF_INTERVAL_SYNC_RETRY_COUNT = "colmi_interval_sync_retry_count"
    const val PREF_LAST_SUCCESSFUL_SYNC_TS = "colmi_last_successful_sync_ts"
    const val PREF_LAST_SYNC_STATUS = "colmi_last_sync_status"
    const val PREF_LAST_SYNC_INFO = "colmi_last_sync_info"
    const val PREF_MANUAL_SYNC_NOW = "colmi_manual_sync_now"
    const val PREF_CAPABILITIES_SUMMARY = "colmi_capabilities_summary"

    const val ACTION_COLMI_SYNC_FINISHED = "nodomain.freeyourgadget.gadgetbridge.COLMI_SYNC_FINISHED"
    const val EXTRA_SYNC_SUCCESS = "extra_sync_success"

    @JvmStatic
    fun isAutoSyncOnConnectEnabled(device: GBDevice?): Boolean {
        if (device == null) return false
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return true
        return prefs.getBoolean(PREF_AUTO_SYNC_ON_CONNECT, true)
    }

    @JvmStatic
    fun isIntervalSyncEnabled(device: GBDevice?): Boolean {
        if (device == null) return false
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return false
        return prefs.getBoolean(PREF_INTERVAL_SYNC_ENABLED, false)
    }

    @JvmStatic
    fun getIntervalSyncMinutes(device: GBDevice?): Int {
        if (device == null) return 60
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return 60
        val raw = prefs.getString(PREF_INTERVAL_SYNC_MINUTES, "60") ?: "60"
        return raw.toIntOrNull()?.coerceAtLeast(15) ?: 60
    }

    @JvmStatic
    fun getIntervalRetryCount(device: GBDevice?): Int {
        if (device == null) return 2
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return 2
        return prefs.getInt(PREF_INTERVAL_SYNC_RETRY_COUNT, 2).coerceIn(0, 5)
    }

    @JvmStatic
    fun getLastSuccessfulSyncTimestamp(device: GBDevice?): Long {
        if (device == null) return 0L
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return 0L
        return prefs.getLong(PREF_LAST_SUCCESSFUL_SYNC_TS, 0L)
    }

    @JvmStatic
    fun getLastSyncStatus(device: GBDevice?): String {
        if (device == null) return ""
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return ""
        return prefs.getString(PREF_LAST_SYNC_STATUS, "") ?: ""
    }

    @JvmStatic
    fun recordSuccessfulSync(device: GBDevice?, timestampMs: Long = System.currentTimeMillis()) {
        if (device == null) return
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return
        prefs.edit()
            .putLong(PREF_LAST_SUCCESSFUL_SYNC_TS, timestampMs)
            .putString(PREF_LAST_SYNC_STATUS, "Synced OK")
            .apply()
    }

    @JvmStatic
    fun recordSyncAttemptStatus(device: GBDevice?, status: String) {
        if (device == null) return
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address) ?: return
        prefs.edit()
            .putString(PREF_LAST_SYNC_STATUS, status)
            .apply()
    }

    @JvmStatic
    fun formatLastSyncText(context: Context, device: GBDevice?): String {
        val ts = getLastSuccessfulSyncTimestamp(device)
        val status = getLastSyncStatus(device)
        if (ts <= 0L) {
            return if (status.isNotEmpty()) "Never synced ($status)" else "Never synced"
        }
        val formatted = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ts))
        return if (status.isNotEmpty() && status != "Synced OK") {
            "$formatted ($status)"
        } else {
            formatted
        }
    }

    @JvmStatic
    fun formatCompactSyncSuffix(context: Context, device: GBDevice?): String {
        val ts = getLastSuccessfulSyncTimestamp(device)
        if (ts <= 0L) {
            return if (isIntervalSyncEnabled(device)) "Interval ${getIntervalSyncMinutes(device)}m" else ""
        }
        val rel = DateUtils.formatDateTime(
            context,
            ts,
            DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL
        )
        return if (isIntervalSyncEnabled(device)) {
            "Synced $rel (Interval ${getIntervalSyncMinutes(device)}m)"
        } else {
            "Synced $rel"
        }
    }
}
