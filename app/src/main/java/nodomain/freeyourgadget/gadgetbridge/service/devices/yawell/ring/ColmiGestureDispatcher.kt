package nodomain.freeyourgadget.gadgetbridge.service.devices.yawell.ring

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGestureActionCatalog
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGestureClassifier
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGesturePrefs
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiHomeAssistantClient
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingConstants
import nodomain.freeyourgadget.gadgetbridge.externalevents.opentracks.OpenTracksController
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes
import org.slf4j.LoggerFactory
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Executes vibration feedback and no-code phone / app / Home Assistant / webhook / Tasker actions
 * (including multi-step action chains) when [ColmiGestureClassifier] emits ARMED / TRIGGERED events.
 */
object ColmiGestureDispatcher {
    private val LOG = LoggerFactory.getLogger(ColmiGestureDispatcher::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val torchEnabledState = AtomicBoolean(false)
    private var activeFindPhoneRingtone: Ringtone? = null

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
                // Keep background hardware-wave verification silent so walking never looks armed.
                return
            }

            ColmiGestureClassifier.EventType.ARMED -> {
                if (vibrate) {
                    vibratePulse(context, armed = true)
                }
                actionSummary = "Armed (${ColmiGesturePrefs.getArmWindowMs(device) / 1000}s window)"
            }

            ColmiGestureClassifier.EventType.DISARMED_TIMEOUT -> {
                if (output.debugSummary == "verify_timeout") {
                    return
                }
                actionSummary = "Disarmed (window expired)"
            }

            ColmiGestureClassifier.EventType.TRIGGERED -> {
                if (vibrate) {
                    vibratePulse(context, armed = false)
                }
                val suffix = if (dryRunTestMode && output.debugSummary.isNotEmpty()) " [${output.debugSummary}]" else ""
                actionSummary = if (dryRunTestMode) {
                    val friendly = ColmiGestureActionCatalog.describeBinding(action)
                    "Dry-run ${output.gesture.label} ($friendly)$suffix"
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
        val steps = ColmiGestureActionCatalog.parseBinding(action)
        if (steps.isEmpty()) {
            return "${gesture.label}: no action mapped"
        }
        val results = steps.map { step -> executeStep(context, device, step, gesture) }
        return results.joinToString(" | ")
    }

    private fun executeStep(
        context: Context,
        device: GBDevice,
        step: ColmiGestureActionCatalog.ActionStep,
        gesture: ColmiGestureClassifier.GestureType,
    ): String {
        val p = step.params
        return when (step.id) {
            ColmiGestureActionCatalog.ID_MEDIA_PLAY_PAUSE -> {
                dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                "Media Play/Pause"
            }
            ColmiGestureActionCatalog.ID_MEDIA_NEXT -> {
                dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
                "Media Next Track"
            }
            ColmiGestureActionCatalog.ID_MEDIA_PREVIOUS -> {
                dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                "Media Previous Track"
            }
            ColmiGestureActionCatalog.ID_MEDIA_STOP -> {
                dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_STOP)
                "Media Stopped"
            }
            ColmiGestureActionCatalog.ID_VOLUME_UP -> adjustStreamVolume(context, AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, "Media Volume Up")
            ColmiGestureActionCatalog.ID_VOLUME_DOWN -> adjustStreamVolume(context, AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, "Media Volume Down")
            ColmiGestureActionCatalog.ID_VOLUME_MUTE_TOGGLE -> adjustStreamVolume(context, AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, "Toggled Media Mute")
            ColmiGestureActionCatalog.ID_RING_VOLUME_UP -> adjustStreamVolume(context, AudioManager.STREAM_RING, AudioManager.ADJUST_RAISE, "Ring Volume Up")
            ColmiGestureActionCatalog.ID_RING_VOLUME_DOWN -> adjustStreamVolume(context, AudioManager.STREAM_RING, AudioManager.ADJUST_LOWER, "Ring Volume Down")
            ColmiGestureActionCatalog.ID_RINGER_CYCLE -> cycleRingerMode(context)
            ColmiGestureActionCatalog.ID_RINGER_SILENT -> setRingerMode(context, AudioManager.RINGER_MODE_VIBRATE, "Phone set to Vibrate")
            ColmiGestureActionCatalog.ID_RINGER_NORMAL -> setRingerMode(context, AudioManager.RINGER_MODE_NORMAL, "Phone set to Normal Ring")
            ColmiGestureActionCatalog.ID_DND_TOGGLE -> toggleDoNotDisturb(context)

            ColmiGestureActionCatalog.ID_TORCH_TOGGLE -> setTorch(context, !torchEnabledState.get())
            ColmiGestureActionCatalog.ID_TORCH_ON -> setTorch(context, true)
            ColmiGestureActionCatalog.ID_TORCH_OFF -> setTorch(context, false)
            ColmiGestureActionCatalog.ID_FIND_PHONE -> triggerFindMyPhone(context)
            ColmiGestureActionCatalog.ID_OPEN_CAMERA -> startSafeActivity(context, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), "Opened Camera")
            ColmiGestureActionCatalog.ID_CAMERA_SHUTTER -> {
                dispatchMediaKey(context, KeyEvent.KEYCODE_VOLUME_UP)
                "Camera Shutter Triggered"
            }
            ColmiGestureActionCatalog.ID_VOICE_ASSISTANT -> startSafeActivity(context, Intent(Intent.ACTION_VOICE_COMMAND), "Launched Voice Assistant")
            ColmiGestureActionCatalog.ID_WAKE_SCREEN -> wakeScreen(context)

            ColmiGestureActionCatalog.ID_CALL_ANSWER -> answerIncomingCall(context)
            ColmiGestureActionCatalog.ID_CALL_END -> endPhoneCall(context)
            ColmiGestureActionCatalog.ID_DIAL_NUMBER -> dialNumber(context, p["number"].orEmpty())
            ColmiGestureActionCatalog.ID_SEND_SMS -> sendSms(context, p["number"].orEmpty(), p["message"].orEmpty())

            ColmiGestureActionCatalog.ID_TIMER_SET -> startCountdownTimer(context, p["seconds"]?.toIntOrNull() ?: 60, p["label"].orEmpty())
            ColmiGestureActionCatalog.ID_ALARM_SET -> setQuickAlarm(context, p["hour"]?.toIntOrNull() ?: 7, p["minute"]?.toIntOrNull() ?: 0, p["label"].orEmpty())
            ColmiGestureActionCatalog.ID_OPEN_ALARMS -> startSafeActivity(context, Intent(AlarmClock.ACTION_SHOW_ALARMS), "Opened Alarms")
            ColmiGestureActionCatalog.ID_OPENTRACKS_TOGGLE -> {
                OpenTracksController.toggleRecording(context)
                "Toggled OpenTracks Workout"
            }
            ColmiGestureActionCatalog.ID_RING_SYNC_NOW -> {
                if (device.isInitialized) {
                    GBApplication.deviceService(device).onFetchRecordedData(RecordedDataTypes.TYPE_SYNC)
                    "Started Ring Sync"
                } else {
                    "Ring Sync skipped (disconnected)"
                }
            }
            ColmiGestureActionCatalog.ID_RING_MEASURE_HR -> {
                if (device.isInitialized) {
                    GBApplication.deviceService(device).onHeartRateTest()
                    "Measuring Ring Heart Rate"
                } else {
                    "HR Measure skipped (disconnected)"
                }
            }

            ColmiGestureActionCatalog.ID_LAUNCH_APP -> launchInstalledApp(context, p["package"].orEmpty(), p["app_name"].orEmpty())
            ColmiGestureActionCatalog.ID_OPEN_URL -> openUrlOrDeepLink(context, p["url"].orEmpty())
            ColmiGestureActionCatalog.ID_NAVIGATE_ADDRESS -> navigateToAddress(context, p["address"].orEmpty())

            ColmiGestureActionCatalog.ID_HA_SERVICE -> executeHomeAssistantService(
                domain = p["domain"].orEmpty(),
                service = p["service"].orEmpty(),
                entityId = p["entity_id"],
                dataJson = p["data_json"],
                friendlyLabel = step.label,
            )
            ColmiGestureActionCatalog.ID_HTTP_WEBHOOK -> executeHttpWebhook(
                method = p["method"].orEmpty().ifBlank { "POST" },
                url = p["url"].orEmpty(),
                body = p["body"].orEmpty(),
                auth = p["auth"].orEmpty(),
                label = step.label,
            )
            ColmiGestureActionCatalog.ID_TERMUX_COMMAND -> executeTermuxCommand(context, p["command"].orEmpty(), p["args"].orEmpty())
            ColmiGestureActionCatalog.ID_CUSTOM_BROADCAST -> executeCustomBroadcast(context, device, p, gesture)
            else -> "${gesture.label}: unknown action ${step.id}"
        }
    }

    private fun adjustStreamVolume(context: Context, stream: Int, direction: Int, okLabel: String): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "AudioManager unavailable"
        audio.adjustStreamVolume(stream, direction, AudioManager.FLAG_SHOW_UI)
        return okLabel
    }

    private fun cycleRingerMode(context: Context): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "AudioManager unavailable"
        val next = when (audio.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        return setRingerMode(context, next, when (next) {
            AudioManager.RINGER_MODE_NORMAL -> "Ringer: Normal"
            AudioManager.RINGER_MODE_VIBRATE -> "Ringer: Vibrate"
            else -> "Ringer: Silent"
        })
    }

    private fun setRingerMode(context: Context, mode: Int, label: String): String {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return "AudioManager unavailable"
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (mode == AudioManager.RINGER_MODE_SILENT && nm != null && !nm.isNotificationPolicyAccessGranted) {
            audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
            return "Ringer: Vibrate (grant DND access for full Silent)"
        }
        return try {
            audio.ringerMode = mode
            label
        } catch (_: SecurityException) {
            "Ringer change needs Do Not Disturb access"
        }
    }

    private fun toggleDoNotDisturb(context: Context): String {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return "NotificationManager unavailable"
        if (!nm.isNotificationPolicyAccessGranted) {
            startSafeActivity(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS), "")
            return "Grant Do Not Disturb access in Settings"
        }
        val enable = nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL
        nm.setInterruptionFilter(
            if (enable) NotificationManager.INTERRUPTION_FILTER_PRIORITY
            else NotificationManager.INTERRUPTION_FILTER_ALL
        )
        return if (enable) "Do Not Disturb ON" else "Do Not Disturb OFF"
    }

    private fun setTorch(context: Context, enable: Boolean): String {
        return try {
            val camMgr = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return "CameraManager unavailable"
            val backFlashId = camMgr.cameraIdList.firstOrNull { id ->
                val chars = camMgr.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            } ?: camMgr.cameraIdList.firstOrNull { id ->
                camMgr.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return "No camera flash found"
            camMgr.setTorchMode(backFlashId, enable)
            torchEnabledState.set(enable)
            if (enable) "Flashlight ON" else "Flashlight OFF"
        } catch (e: Exception) {
            LOG.warn("Failed toggling flashlight", e)
            "Flashlight error: ${e.message ?: "unavailable"}"
        }
    }

    private fun triggerFindMyPhone(context: Context): String {
        return try {
            val existing = activeFindPhoneRingtone
            if (existing != null && existing.isPlaying) {
                existing.stop()
                activeFindPhoneRingtone = null
                return "Find My Phone stopped"
            }
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val ringtone = RingtoneManager.getRingtone(context, uri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                ringtone.audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            }
            ringtone.play()
            activeFindPhoneRingtone = ringtone
            vibratePulse(context, armed = false)
            mainHandler.postDelayed({
                try {
                    if (activeFindPhoneRingtone === ringtone && ringtone.isPlaying) {
                        ringtone.stop()
                    }
                } catch (e: Exception) {
                    LOG.debug("Ringtone stop error", e)
                }
            }, 6000L)
            "Find My Phone ringing (6s)"
        } catch (e: Exception) {
            LOG.warn("Find My Phone failed", e)
            "Find My Phone unavailable"
        }
    }

    @Suppress("DEPRECATION")
    private fun wakeScreen(context: Context): String {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return "PowerManager unavailable"
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "Gadgetbridge:ColmiGestureWake",
            )
            wl.acquire(4000L)
            "Woke Phone Screen"
        } catch (_: Exception) {
            "Wake screen unavailable"
        }
    }

    @Suppress("DEPRECATION")
    private fun answerIncomingCall(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return "Answer call requires Android 8+"
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            return "Grant Answer Phone Calls permission"
        }
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager ?: return "Telecom unavailable"
        return try {
            tm.acceptRingingCall()
            "Answered Incoming Call"
        } catch (_: Exception) {
            "No ringing call to answer"
        }
    }

    @Suppress("DEPRECATION")
    private fun endPhoneCall(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return "End call requires Android 9+"
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            return "Grant Answer Phone Calls permission"
        }
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager ?: return "Telecom unavailable"
        return try {
            if (tm.endCall()) "Ended Call" else "No active call"
        } catch (_: Exception) {
            "Unable to end call"
        }
    }

    private fun dialNumber(context: Context, number: String): String {
        val clean = number.trim()
        if (clean.isEmpty()) return "Call skipped (blank number)"
        val hasCallPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val action = if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.parse("tel:${Uri.encode(clean)}"))
        return startSafeActivity(context, intent, if (hasCallPerm) "Calling $clean" else "Dialing $clean")
    }

    @Suppress("DEPRECATION")
    private fun sendSms(context: Context, number: String, message: String): String {
        val cleanNum = number.trim()
        val cleanMsg = message.trim()
        if (cleanNum.isEmpty() || cleanMsg.isEmpty()) return "SMS skipped (blank number or message)"
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            return "Grant Send SMS permission first"
        }
        return try {
            val sms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                SmsManager.getDefault()
            } ?: return "SmsManager unavailable"
            sms.sendTextMessage(cleanNum, null, cleanMsg, null, null)
            "Sent SMS to $cleanNum"
        } catch (e: Exception) {
            "SMS failed: ${e.message ?: "error"}"
        }
    }

    private fun startCountdownTimer(context: Context, seconds: Int, label: String): String {
        val clamped = seconds.coerceIn(5, 86_400)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, clamped)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (label.isNotBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
            }
        }
        val pretty = if (clamped >= 60 && clamped % 60 == 0) "${clamped / 60}m" else "${clamped}s"
        return startSafeActivity(context, intent, "Started $pretty timer")
    }

    private fun setQuickAlarm(context: Context, hour: Int, minute: Int, label: String): String {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, h)
            putExtra(AlarmClock.EXTRA_MINUTES, m)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (label.isNotBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
            }
        }
        return startSafeActivity(context, intent, String.format("Set alarm %02d:%02d", h, m))
    }

    private fun launchInstalledApp(context: Context, packageName: String, appName: String): String {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return "App launch skipped (blank package)"
        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: return "App not installed: ${appName.ifBlank { pkg }}"
        return startSafeActivity(context, launchIntent, "Opened ${appName.ifBlank { pkg }}")
    }

    private fun openUrlOrDeepLink(context: Context, rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return "Link skipped (blank URL)"
        val url = if (trimmed.contains("://") || trimmed.startsWith("tel:") || trimmed.startsWith("geo:")) {
            trimmed
        } else {
            "https://$trimmed"
        }
        return startSafeActivity(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)), "Opened $url")
    }

    private fun navigateToAddress(context: Context, address: String): String {
        val trimmed = address.trim()
        if (trimmed.isEmpty()) return "Navigation skipped (blank address)"
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$encoded"))
        if (navIntent.resolveActivity(context.packageManager) != null) {
            return startSafeActivity(context, navIntent, "Navigating to $trimmed")
        }
        val geoIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded"))
        return startSafeActivity(context, geoIntent, "Maps: $trimmed")
    }

    private fun executeHomeAssistantService(
        domain: String,
        service: String,
        entityId: String?,
        dataJson: String?,
        friendlyLabel: String,
    ): String {
        if (!ColmiHomeAssistantClient.isConfigured()) {
            return "HA not connected (link in Spells Studio)"
        }
        if (domain.isBlank() || service.isBlank()) {
            return "HA skipped (missing domain/service)"
        }
        ColmiHomeAssistantClient.callServiceAsync(domain, service, entityId, dataJson) { res ->
            LOG.info("Home Assistant gesture result: {}", res.message)
        }
        return "HA: ${friendlyLabel.ifBlank { "$domain.$service" }}"
    }

    private fun executeHttpWebhook(
        method: String,
        url: String,
        body: String,
        auth: String,
        label: String,
    ): String {
        if (url.isBlank()) return "Webhook skipped (blank URL)"
        ColmiHomeAssistantClient.sendWebhookAsync(method, url, body, auth) { res ->
            LOG.info("Webhook gesture result: {}", res.message)
        }
        return "Webhook: ${label.ifBlank { url }}"
    }

    private fun executeTermuxCommand(context: Context, commandPath: String, argsRaw: String): String {
        val path = commandPath.trim()
        if (path.isEmpty()) return "Termux skipped (blank command)"
        return try {
            val intent = Intent("com.termux.RUN_COMMAND").apply {
                setClassName("com.termux", "com.termux.app.RunCommandService")
                putExtra("com.termux.RUN_COMMAND_PATH", path)
                if (argsRaw.isNotBlank()) {
                    putExtra("com.termux.RUN_COMMAND_ARGUMENTS", argsRaw.trim().split(Regex("\\s+")).toTypedArray())
                }
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            "Termux: $path"
        } catch (e: Exception) {
            LOG.warn("Termux RUN_COMMAND failed", e)
            "Termux unavailable: ${e.message ?: "check permission"}"
        }
    }

    private fun executeCustomBroadcast(
        context: Context,
        device: GBDevice,
        params: Map<String, String>,
        gesture: ColmiGestureClassifier.GestureType,
    ): String {
        val intentAction = params["action"]?.trim().orEmpty().ifEmpty { ColmiGesturePrefs.getIntentAction(device) }
        if (intentAction.isEmpty()) {
            LOG.warn("Gesture triggered custom_broadcast but no intent action is configured")
            return "Custom intent skipped (blank action)"
        }
        val intent = Intent(intentAction)
        intent.putExtra(YawellRingConstants.EXTRA_GESTURE_TYPE, gesture.name)
        val extraKey = params["extra_key"]?.trim().orEmpty().ifEmpty { ColmiGesturePrefs.getIntentExtraKey(device) }
        val extraVal = params["extra_value"]?.trim().orEmpty().ifEmpty { ColmiGesturePrefs.getIntentExtraValue(device) }
        if (extraKey.isNotEmpty()) {
            intent.putExtra(extraKey, extraVal)
        }
        context.sendBroadcast(intent)
        LOG.info("Sent gesture broadcast action={} gesture={}", intentAction, gesture.name)
        return "Broadcast: $intentAction (${gesture.label})"
    }

    private fun startSafeActivity(context: Context, intent: Intent, okLabel: String): String {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            okLabel
        } catch (e: Exception) {
            LOG.warn("Unable to start activity for gesture action", e)
            "Action failed: no handler app"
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
