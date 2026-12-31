package nodomain.freeyourgadget.gadgetbridge.service.devices.yawell.ring

import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingSyncPrefs
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes
import org.slf4j.LoggerFactory

/**
 * Periodically connects to the ring, waits for data sync to complete, and disconnects
 * when Interval Mode is enabled.
 */
class ColmiIntervalSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val address = inputData.getString(KEY_DEVICE_ADDRESS) ?: return Result.failure()
        val device = GBApplication.app().deviceManager.getDeviceByAddress(address)
        if (device == null) {
            LOG.info("Device {} no longer paired, cancelling interval sync", address)
            ColmiIntervalSyncScheduler.cancel(applicationContext, address)
            return Result.success()
        }

        if (!YawellRingSyncPrefs.isIntervalSyncEnabled(device)) {
            LOG.info("Interval sync disabled for {}, skipping", address)
            return Result.success()
        }

        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null || !adapter.isEnabled) {
            YawellRingSyncPrefs.recordSyncAttemptStatus(device, "Waiting for Bluetooth")
            return Result.retry()
        }

        val maxRetries = YawellRingSyncPrefs.getIntervalRetryCount(device)
        val wasConnected = device.isInitialized || device.isConnected
        val syncDone = CompletableDeferred<Boolean>()
        val startedAt = System.currentTimeMillis()

        val lbm = androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(applicationContext)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    YawellRingSyncPrefs.ACTION_COLMI_SYNC_FINISHED -> {
                        val success = intent.getBooleanExtra(YawellRingSyncPrefs.EXTRA_SYNC_SUCCESS, false)
                        syncDone.complete(success)
                    }
                    GBDevice.ACTION_DEVICE_CHANGED -> {
                        val updated = intent.getParcelableExtra<GBDevice>(GBDevice.EXTRA_DEVICE)
                        if (updated?.address == address && updated.isInitialized && !updated.isBusy) {
                            if (YawellRingSyncPrefs.getLastSuccessfulSyncTimestamp(device) >= startedAt) {
                                syncDone.complete(true)
                            }
                        }
                    }
                }
            }
        }

        val filter = IntentFilter().apply {
            addAction(YawellRingSyncPrefs.ACTION_COLMI_SYNC_FINISHED)
            addAction(GBDevice.ACTION_DEVICE_CHANGED)
        }
        lbm.registerReceiver(receiver, filter)

        return try {
            val service = GBApplication.deviceService(device)
            if (device.isInitialized) {
                service.onFetchRecordedData(RecordedDataTypes.TYPE_SYNC)
            } else {
                service.connect()
            }

            val completed = withTimeoutOrNull(SYNC_WAIT_TIMEOUT_MS) {
                syncDone.await()
            }

            if (completed == true && !wasConnected) {
                // Allow any post-sync scheduled 0x69 / 0x25 auto-queries to finish if due
                val due = nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiSensorSchedulePrefs.getDueMetrics(device)
                if (due.isNotEmpty()) {
                    kotlinx.coroutines.delay(due.size.coerceAtMost(5) * 15_000L)
                }
            }

            // Disconnect after interval sync only if we initiated a fresh connection
            if (!wasConnected) {
                try {
                    GBApplication.deviceService(device).disconnect()
                } catch (e: Exception) {
                    LOG.warn("Error disconnecting after interval sync for {}", address, e)
                }
            }

            if (completed == true) {
                Result.success()
            } else {
                YawellRingSyncPrefs.recordSyncAttemptStatus(
                    device,
                    if (completed == null) "Timed out waiting for ring" else "Sync failed"
                )
                if (runAttemptCount < maxRetries) Result.retry() else Result.failure()
            }
        } catch (e: IllegalStateException) {
            // Android 12+ throws ForegroundServiceStartNotAllowedException from background
            LOG.warn("Background start restricted for {}: {}", address, e.message)
            YawellRingSyncPrefs.recordSyncAttemptStatus(
                device,
                "Blocked in background by Android battery/FGS policy"
            )
            if (runAttemptCount < maxRetries) Result.retry() else Result.failure()
        } catch (e: SecurityException) {
            LOG.warn("Bluetooth permission missing for interval sync on {}", address, e)
            YawellRingSyncPrefs.recordSyncAttemptStatus(device, "Bluetooth permission missing")
            Result.failure()
        } finally {
            try {
                lbm.unregisterReceiver(receiver)
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(ColmiIntervalSyncWorker::class.java)
        const val KEY_DEVICE_ADDRESS = "device_address"
        private const val SYNC_WAIT_TIMEOUT_MS = 50_000L
    }
}
