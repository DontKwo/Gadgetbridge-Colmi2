package nodomain.freeyourgadget.gadgetbridge.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import android.widget.Toast
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi.ColmiGestureActivity
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.AbstractYawellRingCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGesturePrefs
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.slf4j.LoggerFactory

/**
 * Pure state-transition logic for the COLMI Ring 2 gesture polling home-screen widget.
 */
object ColmiGestureWidgetLogic {
    data class ToggleState(
        val enabled: Boolean,
        val mode: String,
    )

    @JvmStatic
    fun nextStateOnToggle(currentlyEnabled: Boolean, currentMode: String): ToggleState {
        return if (currentlyEnabled) {
            ToggleState(enabled = false, mode = currentMode)
        } else {
            ToggleState(enabled = true, mode = ColmiGesturePrefs.MODE_ACCEL_A1)
        }
    }

    @JvmStatic
    fun isPollingActive(enabled: Boolean, mode: String): Boolean {
        return enabled && mode == ColmiGesturePrefs.MODE_ACCEL_A1
    }
}

/**
 * Home screen Android widget that toggles COLMI Ring 2 gestures ON in continuous 0xA1:03
 * accelerometer polling mode and OFF otherwise, keeping battery drain zero when toggled off.
 */
class ColmiGestureWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        for (appWidgetId in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, appWidgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_TOGGLE_GESTURES -> handleToggle(context)
            GBDevice.ACTION_DEVICE_CHANGED -> updateAllWidgets(context)
        }
    }

    private fun handleToggle(context: Context) {
        val device = resolveTargetRing(context)
        if (device == null) {
            GB.toast(context, context.getString(R.string.colmi_gesture_widget_no_ring), Toast.LENGTH_SHORT, GB.WARN)
            updateAllWidgets(context)
            return
        }
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address)
        if (prefs == null) {
            updateAllWidgets(context)
            return
        }
        val currentlyEnabled = ColmiGesturePrefs.isEnabled(device)
        val currentMode = ColmiGesturePrefs.getGestureMode(device)
        val next = ColmiGestureWidgetLogic.nextStateOnToggle(currentlyEnabled, currentMode)

        prefs.edit()
            .putBoolean(ColmiGesturePrefs.PREF_GESTURES_ENABLED, next.enabled)
            .putString(ColmiGesturePrefs.PREF_GESTURE_MODE, next.mode)
            .apply()

        try {
            val service = GBApplication.deviceService(device)
            if (device.isInitialized) {
                service.onSendConfiguration(ColmiGesturePrefs.PREF_GESTURE_MODE)
                service.onSendConfiguration(ColmiGesturePrefs.PREF_GESTURES_ENABLED)
                val msg = if (next.enabled) {
                    context.getString(R.string.colmi_gesture_widget_toast_on)
                } else {
                    context.getString(R.string.colmi_gesture_widget_toast_off)
                }
                GB.toast(context, msg, Toast.LENGTH_SHORT, GB.INFO)
            } else if (next.enabled) {
                service.connect()
                GB.toast(context, context.getString(R.string.colmi_gesture_widget_toast_connecting), Toast.LENGTH_SHORT, GB.INFO)
            } else {
                GB.toast(context, context.getString(R.string.colmi_gesture_widget_toast_off), Toast.LENGTH_SHORT, GB.INFO)
            }
        } catch (e: Exception) {
            LOG.warn("Failed dispatching gesture toggle to device service", e)
        }
        updateAllWidgets(context)
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(ColmiGestureWidgetProvider::class.java)
        const val ACTION_TOGGLE_GESTURES = "nodomain.freeyourgadget.gadgetbridge.COLMI_GESTURE_WIDGET_TOGGLE"

        @JvmStatic
        fun resolveTargetRing(context: Context): GBDevice? {
            return try {
                val devices = GBApplication.app().deviceManager.devices
                val rings = devices.filter { it.deviceCoordinator is AbstractYawellRingCoordinator }
                rings.firstOrNull { it.isInitialized }
                    ?: rings.firstOrNull { it.isConnected }
                    ?: rings.firstOrNull()
                    ?: GBApplication.app().deviceManager.selectedDevices.firstOrNull()
                    ?: devices.firstOrNull()
            } catch (_: Exception) {
                null
            }
        }

        @JvmStatic
        fun updateAllWidgets(context: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(context) ?: return
                val component = ComponentName(context, ColmiGestureWidgetProvider::class.java)
                val ids = mgr.getAppWidgetIds(component)
                if (ids.isEmpty()) return
                for (id in ids) {
                    updateSingleWidget(context, mgr, id)
                }
            } catch (e: Exception) {
                LOG.debug("Unable to update gesture widgets", e)
            }
        }

        @JvmStatic
        fun requestPinWidget(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
            val mgr = AppWidgetManager.getInstance(context) ?: return false
            if (!mgr.isRequestPinAppWidgetSupported) return false
            val component = ComponentName(context, ColmiGestureWidgetProvider::class.java)
            return mgr.requestPinAppWidget(component, null, null)
        }

        private fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
        ) {
            val views = RemoteViews(context.packageName, R.layout.colmi_gesture_widget)
            val device = resolveTargetRing(context)
            val enabled = device != null && ColmiGesturePrefs.isEnabled(device)
            val mode = if (device != null) ColmiGesturePrefs.getGestureMode(device) else ColmiGesturePrefs.MODE_ACCEL_A1
            val polling = ColmiGestureWidgetLogic.isPollingActive(enabled, mode)

            views.setInt(
                R.id.colmi_widget_root,
                "setBackgroundResource",
                if (enabled) R.drawable.colmi_gesture_widget_bg_on else R.drawable.colmi_gesture_widget_bg_off,
            )

            val title = device?.aliasOrName?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.colmi_gesture_widget_title)
            views.setTextViewText(R.id.colmi_widget_title, title)

            val subtitle = when {
                device == null -> context.getString(R.string.colmi_gesture_widget_no_ring)
                enabled && device.isInitialized && polling -> context.getString(R.string.colmi_gesture_widget_status_polling)
                enabled && device.isInitialized -> context.getString(R.string.colmi_gesture_widget_status_wave)
                enabled -> context.getString(R.string.colmi_gesture_widget_status_connecting)
                else -> context.getString(R.string.colmi_gesture_widget_status_off)
            }
            views.setTextViewText(R.id.colmi_widget_subtitle, subtitle)
            views.setTextViewText(
                R.id.colmi_widget_badge,
                context.getString(if (enabled) R.string.colmi_gesture_widget_on else R.string.colmi_gesture_widget_off),
            )

            val toggleIntent = Intent(context, ColmiGestureWidgetProvider::class.java).apply {
                setPackage(BuildConfig.APPLICATION_ID)
                action = ACTION_TOGGLE_GESTURES
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val togglePending = PendingIntent.getBroadcast(
                context,
                appWidgetId + 3100,
                toggleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.colmi_widget_toggle_area, togglePending)

            val studioIntent = if (device != null) {
                Intent(context, ColmiGestureActivity::class.java).apply {
                    putExtra(GBDevice.EXTRA_DEVICE, device)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
            } else {
                Intent(context, ControlCenterv2::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
            }
            val studioPending = PendingIntent.getActivity(
                context,
                appWidgetId + 4100,
                studioIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.colmi_widget_studio_btn, studioPending)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
