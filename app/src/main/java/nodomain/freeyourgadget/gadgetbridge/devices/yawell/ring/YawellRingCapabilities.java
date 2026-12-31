package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;

/**
 * Decodes and caches hardware capability flags reported by Yawell / Colmi rings.
 */
public final class YawellRingCapabilities {
    public static final String PREF_CAP_PARSED = "colmi_cap_parsed";
    public static final String PREF_CAP_TEMPERATURE = "colmi_cap_temperature";
    public static final String PREF_CAP_PLATE = "colmi_cap_plate";
    public static final String PREF_CAP_MENSTRUATION = "colmi_cap_menstruation";
    public static final String PREF_CAP_SPO2 = "colmi_cap_spo2";
    public static final String PREF_CAP_ONE_KEY_CHECK = "colmi_cap_one_key_check";
    public static final String PREF_CAP_MANUAL_HR = "colmi_cap_manual_hr";
    public static final String PREF_CAP_PRESSURE = "colmi_cap_pressure";
    public static final String PREF_CAP_HRV = "colmi_cap_hrv";
    public static final String PREF_CAP_NEW_SLEEP = "colmi_cap_new_sleep";
    public static final String PREF_CAP_BIG_DATA_HR_0X75 = "colmi_cap_big_data_hr_0x75";
    public static final String PREF_TEMP_PROBE_SUCCEEDED = "colmi_temp_probe_succeeded";
    public static final String PREF_ALLOW_TEMP_PROBE = "colmi_allow_temp_probe";

    private YawellRingCapabilities() {
    }

    public static final class Snapshot {
        public final boolean supportsTemperature;
        public final boolean supportsPlate;
        public final boolean supportsMenstruation;
        public final boolean supportsBloodOxygen;
        public final boolean supportsOneKeyCheck;
        public final boolean supportsManualHeartRate;
        public final boolean supportsPressure;
        public final boolean supportsHrv;
        public final boolean useNewSleepProtocol;
        public final int displayWidth;
        public final int displayHeight;

        public Snapshot(
                boolean supportsTemperature,
                boolean supportsPlate,
                boolean supportsMenstruation,
                boolean supportsBloodOxygen,
                boolean supportsOneKeyCheck,
                boolean supportsManualHeartRate,
                boolean supportsPressure,
                boolean supportsHrv,
                boolean useNewSleepProtocol,
                int displayWidth,
                int displayHeight
        ) {
            this.supportsTemperature = supportsTemperature;
            this.supportsPlate = supportsPlate;
            this.supportsMenstruation = supportsMenstruation;
            this.supportsBloodOxygen = supportsBloodOxygen;
            this.supportsOneKeyCheck = supportsOneKeyCheck;
            this.supportsManualHeartRate = supportsManualHeartRate;
            this.supportsPressure = supportsPressure;
            this.supportsHrv = supportsHrv;
            this.useNewSleepProtocol = useNewSleepProtocol;
            this.displayWidth = displayWidth;
            this.displayHeight = displayHeight;
        }
    }

    @Nullable
    public static Snapshot parseSetDateTimeResponse(@Nullable byte[] value) {
        if (value == null || value.length < 15 || (value[0] & 0x7f) != YawellRingConstants.CMD_SET_DATE_TIME) {
            return null;
        }
        // Error responses set the MSB error bit on the command byte
        if ((value[0] & 0x80) != 0) {
            return null;
        }
        boolean supportsTemp = (value[1] & 0xff) != 0;
        boolean supportsPlate = (value[2] & 0xff) != 0;
        boolean supportsMenstruation = (value[3] & 0xff) != 0;
        int flags1 = value[4] & 0xff;
        int width = ((value[5] & 0xff) << 8) | (value[6] & 0xff);
        int height = ((value[7] & 0xff) << 8) | (value[8] & 0xff);
        boolean newSleep = (value[9] & 0xff) != 0;
        int flags3 = value[12] & 0xff;
        int flags4 = value[14] & 0xff;

        return new Snapshot(
                supportsTemp,
                supportsPlate,
                supportsMenstruation,
                (flags1 & 0x02) != 0,
                (flags1 & 0x10) != 0,
                (flags3 & 0x01) != 0,
                (flags4 & 0x10) != 0,
                (flags4 & 0x20) != 0,
                newSleep,
                width,
                height
        );
    }

    public static boolean parseBigDataHrFlag0x3c(@Nullable byte[] value) {
        return value != null && value.length > 8 && (value[0] & 0x7f) == 0x3c && (value[8] & 0x08) != 0;
    }

    public static void saveCapabilities(@NonNull GBDevice device, @NonNull Snapshot snapshot) {
        SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress());
        if (prefs == null) {
            return;
        }
        prefs.edit()
                .putBoolean(PREF_CAP_PARSED, true)
                .putBoolean(PREF_CAP_TEMPERATURE, snapshot.supportsTemperature)
                .putBoolean(PREF_CAP_PLATE, snapshot.supportsPlate)
                .putBoolean(PREF_CAP_MENSTRUATION, snapshot.supportsMenstruation)
                .putBoolean(PREF_CAP_SPO2, snapshot.supportsBloodOxygen)
                .putBoolean(PREF_CAP_ONE_KEY_CHECK, snapshot.supportsOneKeyCheck)
                .putBoolean(PREF_CAP_MANUAL_HR, snapshot.supportsManualHeartRate)
                .putBoolean(PREF_CAP_PRESSURE, snapshot.supportsPressure)
                .putBoolean(PREF_CAP_HRV, snapshot.supportsHrv)
                .putBoolean(PREF_CAP_NEW_SLEEP, snapshot.useNewSleepProtocol)
                .apply();
    }

    public static void saveBigDataHrFlag(@NonNull GBDevice device, boolean supported) {
        SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress());
        if (prefs != null) {
            prefs.edit().putBoolean(PREF_CAP_BIG_DATA_HR_0X75, supported).apply();
        }
    }

    public static void markTemperatureProbeResult(@NonNull GBDevice device, boolean succeeded) {
        SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress());
        if (prefs != null && succeeded) {
            prefs.edit().putBoolean(PREF_TEMP_PROBE_SUCCEEDED, true).apply();
        }
    }

    public static boolean supportsTemperature(@Nullable GBDevice device) {
        if (device == null) {
            return false;
        }
        SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress());
        if (prefs == null) {
            return false;
        }
        return prefs.getBoolean(PREF_CAP_TEMPERATURE, false)
                || prefs.getBoolean(PREF_TEMP_PROBE_SUCCEEDED, false)
                || prefs.getBoolean(PREF_ALLOW_TEMP_PROBE, true);
    }

    public static boolean supportsMenstruation(@Nullable GBDevice device) {
        if (device == null) {
            return false;
        }
        SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress());
        return prefs != null && prefs.getBoolean(PREF_CAP_MENSTRUATION, false);
    }

    public static boolean supportsBigDataHr0x75(@Nullable GBDevice device) {
        if (device == null) {
            return false;
        }
        SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress());
        return prefs != null && prefs.getBoolean(PREF_CAP_BIG_DATA_HR_0X75, false);
    }

    @NonNull
    public static String formatCapabilitySummary(@NonNull Context context, @Nullable GBDevice device) {
        if (device == null) {
            return "Unknown device";
        }
        SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress());
        if (prefs == null || !prefs.getBoolean(PREF_CAP_PARSED, false)) {
            return "Not probed yet (connect ring to read 0x01 capability flags)";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Temp=").append(prefs.getBoolean(PREF_CAP_TEMPERATURE, false));
        sb.append(", SpO2=").append(prefs.getBoolean(PREF_CAP_SPO2, false));
        sb.append(", HRV=").append(prefs.getBoolean(PREF_CAP_HRV, false));
        sb.append(", Stress/Pressure=").append(prefs.getBoolean(PREF_CAP_PRESSURE, false));
        sb.append(", Menstruation=").append(prefs.getBoolean(PREF_CAP_MENSTRUATION, false));
        sb.append(", ManualHR=").append(prefs.getBoolean(PREF_CAP_MANUAL_HR, false));
        sb.append(", BigDataHR=").append(prefs.getBoolean(PREF_CAP_BIG_DATA_HR_0X75, false));
        return sb.toString();
    }
}
