package nodomain.freeyourgadget.gadgetbridge.service.devices.yawell.ring

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.KeyEvent
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGestureClassifier
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGesturePrefs
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingConstants
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import org.slf4j.LoggerFactory

/**
 * Executes vibration feedback, safe media key events, and Tasker / Home Assistant broadcasts
 * when [ColmiGestureClassifier] emits ARMED / TRIGGERED events.
 */
object ColmiGestureDispatcher {
    private val LOG = LoggerFactory.getLogger(ColmiGestureDispatcher::class.java)

    @JvmStatic
    fun onClassifierOutput(
        context: Context,
        device: GBDevice,
        output: ColmiGestureClassifier.Output,
        dryRunTestMode: Boolean,
        timestampMs: Long,
    ) {
        if (output.event == ColmiGestureClassifier.EventType.NONE) {
            return
        }

        val vibrate = ColmiGesturePrefs.isVibrateEnabled(device)
        val action = ColmiGesturePrefs.getActionForGesture(device, output.gesture)
        var actionSummary = "none"

        when (output.event) {
            ColmiGestureClassifier.EventType.VERIFY_STARTED -> {
                if (!dryRunTestMode) {
                    return
                }
                actionSummary = "Verifying snap (${output.debugSummary})"
            }

            ColmiGestureClassifier.EventType.ARMED -> {
                if (vibrate) {
                    vibratePulse(context, armed = true)
                }
                actionSummary = "Armed (${ColmiGesturePrefs.getArmWindowMs(device) / 1000}s window)"
            }

            ColmiGestureClassifier.EventType.DISARMED_TIMEOUT -> {
                if (!dryRunTestMode && output.debugSummary == "verify_timeout") {
                    return
                }
                actionSummary = if (output.debugSummary == "verify_timeout") {
                    "Verify timed out (walking / soft motion ignored)"
                } else {
                    "Disarmed (window expired)"
                }
            }

            ColmiGestureClassifier.EventType.TRIGGERED -> {
                if (vibrate) {
                    vibratePulse(context, armed = false)
                }
                val suffix = if (dryRunTestMode && output.debugSummary.isNotEmpty()) " [${output.debugSummary}]" else ""
                actionSummary = if (dryRunTestMode) {
                    "Dry-run ${output.gesture.label} ($action)$suffix"
                } else {
                    executeConfiguredAction(context, device, action, output.gesture)
                }
            }

            ColmiGestureClassifier.EventType.NONE -> return
        }

        val broadcast = Intent(YawellRingConstants.ACTION_COLMI_GESTURE_EVENT).apply {
            putExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS, device.address)
            putExtra(YawellRingConstants.EXTRA_GESTURE_EVENT, output.event.name)
            putExtra(YawellRingConstants.EXTRA_GESTURE_STATE, output.state.name)
            putExtra(YawellRingConstants.EXTRA_GESTURE_TYPE, output.gesture.label)
            putExtra(YawellRingConstants.EXTRA_GESTURE_DYN_G, output.dynamicG)
            putExtra(YawellRingConstants.EXTRA_GESTURE_ACTION_SUMMARY, actionSummary)
            putExtra(YawellRingConstants.EXTRA_RAW_TIMESTAMP, timestampMs)
        }
        LocalBroadcastManager.getInstance(context).sendBroadcast(broadcast)
    }

    @JvmStatic
    @JvmOverloads
    fun executeConfiguredAction(
        context: Context,
        device: GBDevice,
        action: String,
        gesture: ColmiGestureClassifier.GestureType = ColmiGestureClassifier.GestureType.WAVE_OR_FLICK,
    ): String {
        return when (action) {
            ColmiGesturePrefs.ACTION_MEDIA_PLAY_PAUSE -> {
                dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                "Media Play/Pause"
            }
            ColmiGesturePrefs.ACTION_MEDIA_NEXT -> {
                dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
                "Media Next Track"
            }
            ColmiGesturePrefs.ACTION_MEDIA_PREVIOUS -> {
                dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                "Media Previous Track"
            }
            ColmiGesturePrefs.ACTION_CUSTOM_BROADCAST -> {
                val intentAction = ColmiGesturePrefs.getIntentAction(device)
                if (intentAction.isEmpty()) {
                    LOG.warn("Gesture triggered custom_broadcast but no intent action is configured")
                    "Custom intent skipped (blank action)"
                } else {
                    val intent = Intent(intentAction)
                    intent.putExtra(YawellRingConstants.EXTRA_GESTURE_TYPE, gesture.name)
                    val extraKey = ColmiGesturePrefs.getIntentExtraKey(device)
                    val extraVal = ColmiGesturePrefs.getIntentExtraValue(device)
                    if (extraKey.isNotEmpty()) {
                        intent.putExtra(extraKey, extraVal)
                    }
                    context.sendBroadcast(intent)
                    LOG.info("Sent gesture broadcast action={} gesture={}", intentAction, gesture.name)
                    "Broadcast: $intentAction (${gesture.label})"
                }
            }
            else -> "${gesture.label}: no action mapped"
        }
    }

    private fun dispatchMediaKey(context: Context, keyCode: Int) {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    @JvmStatic
    @Suppress("DEPRECATION")
    fun vibratePulse(context: Context, armed: Boolean) {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (armed) {
                    vibrator.vibrate(VibrationEffect.createOneShot(40L, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0L, 45L, 55L, 75L), -1))
                }
            } else {
                if (armed) {
                    vibrator.vibrate(40L)
                } else {
                    vibrator.vibrate(longArrayOf(0L, 45L, 55L, 75L), -1)
                }
            }
        } catch (e: Exception) {
            LOG.debug("Unable to vibrate for gesture feedback", e)
        }
    }
}
