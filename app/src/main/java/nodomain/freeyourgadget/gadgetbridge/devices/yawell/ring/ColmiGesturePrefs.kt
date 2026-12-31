package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import android.content.SharedPreferences
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice

/**
 * Per-device configuration helpers for COLMI Ring 2 accelerometer gestures.
 */
object ColmiGesturePrefs {
    const val PREF_GESTURES_ENABLED = "colmi_gestures_enabled"
    const val PREF_GESTURE_MODE = "colmi_gesture_mode"
    const val PREF_GESTURE_SENSITIVITY = "colmi_gesture_sensitivity"
    const val PREF_GESTURE_ARM_WINDOW_SEC = "colmi_gesture_arm_window_sec"
    const val PREF_GESTURE_COOLDOWN_SEC = "colmi_gesture_cooldown_sec"
    const val PREF_GESTURE_VIBRATE = "colmi_gesture_vibrate"
    const val PREF_GESTURE_ACTION = "colmi_gesture_action"
    const val PREF_GESTURE_ACTION_CIRCLE = "colmi_gesture_action_circle"
    const val PREF_GESTURE_ACTION_ZIGZAG = "colmi_gesture_action_zigzag"
    const val PREF_GESTURE_ACTION_FLIP = "colmi_gesture_action_flip"
    const val PREF_GESTURE_INTENT_ACTION = "colmi_gesture_intent_action"
    const val PREF_GESTURE_INTENT_EXTRA_KEY = "colmi_gesture_intent_extra_key"
    const val PREF_GESTURE_INTENT_EXTRA_VALUE = "colmi_gesture_intent_extra_value"
    const val PREF_CALIBRATED_PROFILE_JSON = "colmi_gesture_calibrated_profile_json"

    const val MODE_WAVE_02 = "wave_02"
    const val MODE_HYBRID_WAVE_ACCEL = "hybrid_wave_accel"
    const val MODE_ACCEL_A1 = "accel_a1"

    const val ACTION_NONE = "none"
    const val ACTION_MEDIA_PLAY_PAUSE = "media_play_pause"
    const val ACTION_MEDIA_NEXT = "media_next"
    const val ACTION_MEDIA_PREVIOUS = "media_previous"
    const val ACTION_CUSTOM_BROADCAST = "custom_broadcast"

    private fun prefs(device: GBDevice?): SharedPreferences? {
        val address = device?.address ?: return null
        return try {
            GBApplication.getDeviceSpecificSharedPrefs(address)
        } catch (_: Exception) {
            null
        }
    }

    @JvmStatic
    fun isEnabled(device: GBDevice?): Boolean {
        return prefs(device)?.getBoolean(PREF_GESTURES_ENABLED, false) ?: false
    }

    @JvmStatic
    fun getGestureMode(device: GBDevice?): String {
        return when (prefs(device)?.getString(PREF_GESTURE_MODE, MODE_WAVE_02)) {
            MODE_HYBRID_WAVE_ACCEL -> MODE_HYBRID_WAVE_ACCEL
            MODE_ACCEL_A1 -> MODE_ACCEL_A1
            else -> MODE_WAVE_02
        }
    }

    @JvmStatic
    fun isWaveMode(device: GBDevice?): Boolean = getGestureMode(device) == MODE_WAVE_02

    @JvmStatic
    fun isHybridMode(device: GBDevice?): Boolean = getGestureMode(device) == MODE_HYBRID_WAVE_ACCEL

    @JvmStatic
    fun usesWaveArm(device: GBDevice?): Boolean {
        val mode = getGestureMode(device)
        return mode == MODE_WAVE_02 || mode == MODE_HYBRID_WAVE_ACCEL
    }

    @JvmStatic
    fun usesContinuousAccel(device: GBDevice?): Boolean = getGestureMode(device) == MODE_ACCEL_A1

    @JvmStatic
    fun getSensitivity(device: GBDevice?): ColmiGestureClassifier.Sensitivity {
        val raw = prefs(device)?.getString(
            PREF_GESTURE_SENSITIVITY,
            ColmiGestureClassifier.Sensitivity.LOW.prefValue,
        )
        return ColmiGestureClassifier.Sensitivity.fromPref(raw)
    }

    @JvmStatic
    fun getArmWindowMs(device: GBDevice?): Long {
        val sec = prefs(device)?.getInt(PREF_GESTURE_ARM_WINDOW_SEC, 4) ?: 4
        return sec.coerceIn(2, 10) * 1000L
    }

    @JvmStatic
    fun getCooldownMs(device: GBDevice?): Long {
        val sec = prefs(device)?.getInt(PREF_GESTURE_COOLDOWN_SEC, 3) ?: 3
        return sec.coerceIn(1, 15) * 1000L
    }

    @JvmStatic
    fun isVibrateEnabled(device: GBDevice?): Boolean {
        return prefs(device)?.getBoolean(PREF_GESTURE_VIBRATE, true) ?: true
    }

    @JvmStatic
    fun getAction(device: GBDevice?): String {
        return prefs(device)?.getString(PREF_GESTURE_ACTION, ACTION_MEDIA_PLAY_PAUSE)
            ?: ACTION_MEDIA_PLAY_PAUSE
    }

    @JvmStatic
    fun getActionForGesture(device: GBDevice?, gesture: ColmiGestureClassifier.GestureType): String {
        val sp = prefs(device)
        return when (gesture) {
            ColmiGestureClassifier.GestureType.CIRCLE ->
                sp?.getString(PREF_GESTURE_ACTION_CIRCLE, ACTION_MEDIA_NEXT) ?: ACTION_MEDIA_NEXT
            ColmiGestureClassifier.GestureType.ZIGZAG ->
                sp?.getString(PREF_GESTURE_ACTION_ZIGZAG, ACTION_MEDIA_PREVIOUS) ?: ACTION_MEDIA_PREVIOUS
            ColmiGestureClassifier.GestureType.PALM_FLIP ->
                sp?.getString(PREF_GESTURE_ACTION_FLIP, ACTION_NONE) ?: ACTION_NONE
            ColmiGestureClassifier.GestureType.WAVE_OR_FLICK,
            ColmiGestureClassifier.GestureType.NONE -> getAction(device)
        }
    }

    @JvmStatic
    fun getIntentAction(device: GBDevice?): String {
        return prefs(device)?.getString(PREF_GESTURE_INTENT_ACTION, "")?.trim().orEmpty()
    }

    @JvmStatic
    fun getIntentExtraKey(device: GBDevice?): String {
        return prefs(device)?.getString(PREF_GESTURE_INTENT_EXTRA_KEY, "")?.trim().orEmpty()
    }

    @JvmStatic
    fun getIntentExtraValue(device: GBDevice?): String {
        return prefs(device)?.getString(PREF_GESTURE_INTENT_EXTRA_VALUE, "")?.trim().orEmpty()
    }

    @JvmStatic
    fun getCalibratedProfile(device: GBDevice?): ColmiNegativeCalibrator.CalibratedProfile? {
        val raw = prefs(device)?.getString(PREF_CALIBRATED_PROFILE_JSON, null)
        return ColmiNegativeCalibrator.CalibratedProfile.fromJson(raw)
    }

    @JvmStatic
    fun saveCalibratedProfile(device: GBDevice?, profile: ColmiNegativeCalibrator.CalibratedProfile) {
        prefs(device)?.edit()?.putString(PREF_CALIBRATED_PROFILE_JSON, profile.toJson())?.apply()
    }

    @JvmStatic
    fun clearCalibratedProfile(device: GBDevice?) {
        prefs(device)?.edit()?.remove(PREF_CALIBRATED_PROFILE_JSON)?.apply()
    }

    @JvmStatic
    fun setActionForGesture(device: GBDevice?, gesture: ColmiGestureClassifier.GestureType, serializedBinding: String) {
        val key = when (gesture) {
            ColmiGestureClassifier.GestureType.CIRCLE -> PREF_GESTURE_ACTION_CIRCLE
            ColmiGestureClassifier.GestureType.ZIGZAG -> PREF_GESTURE_ACTION_ZIGZAG
            ColmiGestureClassifier.GestureType.PALM_FLIP -> PREF_GESTURE_ACTION_FLIP
            ColmiGestureClassifier.GestureType.WAVE_OR_FLICK,
            ColmiGestureClassifier.GestureType.NONE -> PREF_GESTURE_ACTION
        }
        prefs(device)?.edit()?.putString(key, serializedBinding)?.apply()
    }
}
