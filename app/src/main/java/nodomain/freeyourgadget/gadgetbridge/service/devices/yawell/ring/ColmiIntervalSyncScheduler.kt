package nodomain.freeyourgadget.gadgetbridge.service.devices.yawell.ring

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingSyncPrefs
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import org.slf4j.LoggerFactory
import java.util.concurrent.TimeUnit

/**
 * Schedules or cancels WorkManager periodic interval sync for a Colmi / Yawell ring.
 */
object ColmiIntervalSyncScheduler {
    private val LOG = LoggerFactory.getLogger(ColmiIntervalSyncScheduler::class.java)

    private fun workName(address: String): String = "colmi_interval_sync_$address"

    @JvmStatic
    fun updateSchedule(context: Context, device: GBDevice?) {
        if (device == null) return
        if (YawellRingSyncPrefs.isIntervalSyncEnabled(device)) {
            val intervalMinutes = YawellRingSyncPrefs.getIntervalSyncMinutes(device)
            schedule(context, device.address, intervalMinutes)
        } else {
            cancel(context, device.address)
        }
    }

    @JvmStatic
    fun schedule(context: Context, address: String, intervalMinutes: Int) {
        val clampedMinutes = intervalMinutes.coerceAtLeast(15).toLong()
        val data = Data.Builder()
            .putString(ColmiIntervalSyncWorker.KEY_DEVICE_ADDRESS, address)
            .build()

        val request = PeriodicWorkRequestBuilder<ColmiIntervalSyncWorker>(
            clampedMinutes,
            TimeUnit.MINUTES
        )
            .setInputData(data)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            workName(address),
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
        LOG.info("Scheduled Colmi interval sync every {} min for {}", clampedMinutes, address)
    }

    @JvmStatic
    fun cancel(context: Context, address: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(address))
        LOG.info("Cancelled Colmi interval sync for {}", address)
    }
}
