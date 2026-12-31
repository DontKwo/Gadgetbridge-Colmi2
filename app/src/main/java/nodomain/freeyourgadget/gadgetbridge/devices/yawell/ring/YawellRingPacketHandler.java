/*  Copyright (C) 2024-2026 Arjan Schrijver, Thomas Kuehne

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring;

import static nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils.formatIso8601;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences;
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHeartRateSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHrvValueSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiSleepSessionSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiSleepStageSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiSpo2SampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiStressSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiTemperatureSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.samples.ColmiActivitySampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.ColmiActivitySample;
import nodomain.freeyourgadget.gadgetbridge.entities.ColmiHeartRateSample;
import nodomain.freeyourgadget.gadgetbridge.entities.ColmiHrvValueSample;
import nodomain.freeyourgadget.gadgetbridge.entities.ColmiSleepSessionSample;
import nodomain.freeyourgadget.gadgetbridge.entities.ColmiSleepStageSample;
import nodomain.freeyourgadget.gadgetbridge.entities.ColmiSpo2Sample;
import nodomain.freeyourgadget.gadgetbridge.entities.ColmiStressSample;
import nodomain.freeyourgadget.gadgetbridge.entities.ColmiTemperatureSample;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind;
import nodomain.freeyourgadget.gadgetbridge.model.Alarm;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BLETypeConversions;
import nodomain.freeyourgadget.gadgetbridge.service.devices.yawell.ring.YawellRingDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.StringUtils;

public final class YawellRingPacketHandler {
    private static final Logger LOG = LoggerFactory.getLogger(YawellRingPacketHandler.class);

    private YawellRingPacketHandler() {
        throw new UnsupportedOperationException("only static members");
    }

    public static int decodeHrIntervalMinutes(@NonNull final byte[] value) {
        if (value.length < 4) {
            return 0;
        }
        boolean enabled = value[2] == 0x01;
        return enabled ? (value[3] & 0xff) : 0;
    }

    private static int stressExpectedLastPacket = 4;
    private static int hrvExpectedLastPacket = 4;

    private static boolean hasUserPreference(YawellRingDeviceSupport support, String key) {
        if (support == null || support.getDevice() == null) {
            return false;
        }
        SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(support.getDevice().getAddress());
        return prefs != null && prefs.contains(key);
    }

    public static void hrIntervalSettings(YawellRingDeviceSupport support, byte[] value) {
        if (value[1] == YawellRingConstants.PREF_WRITE) return;  // ignore empty response when writing setting
        boolean enabled = value[2] == 0x01;
        int minutes = enabled ? (value[3] & 0xff) : 0;
        LOG.info("Received HR interval preference: {} minutes, enabled={}", minutes, enabled);
        if (hasUserPreference(support, DeviceSettingsPreferenceConst.PREF_HEARTRATE_MEASUREMENT_INTERVAL)) {
            return;
        }
        GBDeviceEventUpdatePreferences eventUpdatePreferences = new GBDeviceEventUpdatePreferences();
        eventUpdatePreferences.withPreference(
                DeviceSettingsPreferenceConst.PREF_HEARTRATE_MEASUREMENT_INTERVAL,
                String.valueOf(minutes * 60)
        );
        support.evaluateGBDeviceEvent(eventUpdatePreferences);
    }

    public static void spo2Settings(YawellRingDeviceSupport support, byte[] value) {
        boolean enabled = value[2] == 0x01;
        LOG.info("Received SpO2 preference: {}", enabled ? "enabled" : "disabled");
        if (hasUserPreference(support, DeviceSettingsPreferenceConst.PREF_SPO2_ALL_DAY_MONITORING)) {
            return;
        }
        GBDeviceEventUpdatePreferences eventUpdatePreferences = new GBDeviceEventUpdatePreferences();
        eventUpdatePreferences.withPreference(
                DeviceSettingsPreferenceConst.PREF_SPO2_ALL_DAY_MONITORING,
                enabled
        );
        support.evaluateGBDeviceEvent(eventUpdatePreferences);
    }

    public static void stressSettings(YawellRingDeviceSupport support, byte[] value) {
        boolean enabled = value[2] == 0x01;
        LOG.info("Received stress preference: {}", enabled ? "enabled" : "disabled");
        if (hasUserPreference(support, DeviceSettingsPreferenceConst.PREF_HEARTRATE_STRESS_MONITORING)) {
            return;
        }
        GBDeviceEventUpdatePreferences eventUpdatePreferences = new GBDeviceEventUpdatePreferences();
        eventUpdatePreferences.withPreference(
                DeviceSettingsPreferenceConst.PREF_HEARTRATE_STRESS_MONITORING,
                enabled
        );
        support.evaluateGBDeviceEvent(eventUpdatePreferences);
    }

    public static void hrvSettings(YawellRingDeviceSupport support, byte[] value) {
        boolean enabled = value[2] == 0x01;
        LOG.info("Received HRV preference: {}", enabled ? "enabled" : "disabled");
        if (hasUserPreference(support, DeviceSettingsPreferenceConst.PREF_HRV_ALL_DAY_MONITORING)) {
            return;
        }
        GBDeviceEventUpdatePreferences eventUpdatePreferences = new GBDeviceEventUpdatePreferences();
        eventUpdatePreferences.withPreference(
                DeviceSettingsPreferenceConst.PREF_HRV_ALL_DAY_MONITORING,
                enabled
        );
        support.evaluateGBDeviceEvent(eventUpdatePreferences);
    }

    public static void tempSettings(YawellRingDeviceSupport support, byte[] value) {
        boolean enabled = value[3] == 0x01;
        LOG.info("Received temperature preference: {}", enabled ? "enabled" : "disabled");
        if (hasUserPreference(support, DeviceSettingsPreferenceConst.PREF_TEMPERATURE_ALL_DAY_MONITORING)) {
            return;
        }
        GBDeviceEventUpdatePreferences eventUpdatePreferences = new GBDeviceEventUpdatePreferences();
        eventUpdatePreferences.withPreference(
                DeviceSettingsPreferenceConst.PREF_TEMPERATURE_ALL_DAY_MONITORING,
                enabled
        );
        support.evaluateGBDeviceEvent(eventUpdatePreferences);
    }

    public static void goalsSettings(byte[] value) {
        int steps = BLETypeConversions.toUint32(value[2], value[3], value[4], (byte) 0);
        int calories = BLETypeConversions.toUint32(value[5], value[6], value[7], (byte) 0);
        int distance = BLETypeConversions.toUint32(value[8], value[9], value[10], (byte) 0);
        int sport = BLETypeConversions.toUint16(value[11], value[12]);
        int sleep = BLETypeConversions.toUint16(value[13], value[14]);
        LOG.info("Received goals preferences: {} steps, {} calories, {}m distance, {}min sport, {}min sleep", steps, calories, distance, sport, sleep);
    }

    public static final class ManualMeasureResult {
        public final int measureType;
        public final int errorCode;
        public final int value;

        public ManualMeasureResult(int measureType, int errorCode, int value) {
            this.measureType = measureType;
            this.errorCode = errorCode;
            this.value = value;
        }
    }

    @Nullable
    public static ManualMeasureResult decodeManualMeasurePacket(@Nullable final byte[] value) {
        if (value == null || value.length < 4 || value[0] != YawellRingConstants.CMD_MANUAL_HEART_RATE) {
            return null;
        }
        return new ManualMeasureResult(value[1] & 0xff, value[2] & 0xff, value[3] & 0xff);
    }

    public static void liveHeartRate(@NonNull final GBDevice device,
                                     @NonNull final Context context,
                                     @NonNull final byte[] value) {
        ManualMeasureResult result = decodeManualMeasurePacket(value);
        if (result == null) {
            return;
        }
        int measureType = result.measureType;
        int errorCode = result.errorCode;
        int measuredValue = result.value;
        long nowMs = Calendar.getInstance().getTimeInMillis();

        Intent resultIntent = new Intent(YawellRingConstants.ACTION_COLMI_MEASURE_RESULT);
        resultIntent.putExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS, device.getAddress());
        resultIntent.putExtra(YawellRingConstants.EXTRA_MEASURE_TYPE, measureType);
        resultIntent.putExtra(YawellRingConstants.EXTRA_MEASURE_ERROR, errorCode);
        resultIntent.putExtra(YawellRingConstants.EXTRA_MEASURE_VALUE, measuredValue);
        resultIntent.putExtra(YawellRingConstants.EXTRA_MEASURE_TIMESTAMP, nowMs);

        switch (errorCode) {
            case 0:
                LOG.info("Received manual measurement type=0x{} value={}", Integer.toHexString(measureType), measuredValue);
                break;
            case 1:
                GB.toast(context.getString(R.string.smart_ring_measurement_error_worn_incorrectly), Toast.LENGTH_LONG, GB.ERROR);
                LOG.warn("Manual measure type 0x{} error code {} received from ring", Integer.toHexString(measureType), errorCode);
                LocalBroadcastManager.getInstance(context).sendBroadcast(resultIntent);
                return;
            case 2:
                LOG.warn("Manual measure type 0x{} error 2 (temporary error / missing data) received", Integer.toHexString(measureType));
                LocalBroadcastManager.getInstance(context).sendBroadcast(resultIntent);
                return;
            default:
                GB.toast(String.format(context.getString(R.string.smart_ring_measurement_error_unknown), errorCode), Toast.LENGTH_LONG, GB.ERROR);
                LOG.warn("Manual measure type 0x{} error code {} received from ring", Integer.toHexString(measureType), errorCode);
                LocalBroadcastManager.getInstance(context).sendBroadcast(resultIntent);
                return;
        }

        if (measuredValue > 0) {
            try (DBHandler db = GBApplication.acquireDB()) {
                DaoSession session = db.getDaoSession();
                switch (measureType) {
                    case YawellRingConstants.MEASURE_TYPE_HEART_RATE: {
                        ColmiHeartRateSampleProvider sampleProvider = new ColmiHeartRateSampleProvider(device, session);
                        ColmiHeartRateSample gbSample = new ColmiHeartRateSample();
                        gbSample.setTimestamp(nowMs);
                        gbSample.setHeartRate(measuredValue);
                        sampleProvider.persistSamples(gbSample, context);
                        Intent liveIntent = new Intent(DeviceService.ACTION_REALTIME_SAMPLES);
                        liveIntent.putExtra(GBDevice.EXTRA_DEVICE, device);
                        liveIntent.putExtra(DeviceService.EXTRA_REALTIME_SAMPLE, gbSample);
                        LocalBroadcastManager.getInstance(context).sendBroadcast(liveIntent);
                        break;
                    }
                    case YawellRingConstants.MEASURE_TYPE_SPO2: {
                        ColmiSpo2SampleProvider spo2Provider = new ColmiSpo2SampleProvider(device, session);
                        ColmiSpo2Sample spo2Sample = new ColmiSpo2Sample();
                        spo2Sample.setTimestamp(nowMs);
                        spo2Sample.setSpo2(measuredValue);
                        spo2Provider.persistSamples(spo2Sample, context);
                        break;
                    }
                    case YawellRingConstants.MEASURE_TYPE_STRESS: {
                        ColmiStressSampleProvider stressProvider = new ColmiStressSampleProvider(device, session);
                        ColmiStressSample stressSample = new ColmiStressSample();
                        stressSample.setTimestamp(nowMs);
                        stressSample.setStress(measuredValue);
                        stressProvider.persistSamples(stressSample, context);
                        break;
                    }
                    case YawellRingConstants.MEASURE_TYPE_HRV: {
                        ColmiHrvValueSampleProvider hrvProvider = new ColmiHrvValueSampleProvider(device, session);
                        ColmiHrvValueSample hrvSample = new ColmiHrvValueSample();
                        hrvSample.setTimestamp(nowMs);
                        hrvSample.setValue(measuredValue);
                        hrvProvider.persistSamples(hrvSample, context);
                        break;
                    }
                    default:
                        LOG.info("Received unhandled manual measurement subtype 0x{}: {}", Integer.toHexString(measureType), measuredValue);
                        break;
                }
            } catch (Exception e) {
                LOG.error("Error acquiring database for recording manual measurement sample", e);
            }
        }
        LocalBroadcastManager.getInstance(context).sendBroadcast(resultIntent);
    }

    public static void realtimeHeartRate(@NonNull final GBDevice device,
                                         @NonNull final Context context,
                                         @NonNull final YawellRingLiveActivityContext hrmContext,
                                         @NonNull final byte[] value) {
        int hrResponse = value[1] & 0xff;
        LOG.info("Received realtime heart rate response: {} bpm", hrResponse);

        // Ignore realtime heart rate data if it arrives too fast
        Calendar calendar = Calendar.getInstance();
        int sampleTimestamp = (int)(calendar.getTimeInMillis() / 1000);
        if (sampleTimestamp <= hrmContext.getLastRealtimeHeartRateTimestamp()) {
            LOG.info("Ignoring realtime heart rate data with same timestamp as last packet");
            return;
        }

        hrmContext.setLastRealtimeHeartRateTimestamp(sampleTimestamp);

        if (hrResponse > 0) {
            // Build sample object, send intent and save in database
            try (DBHandler db = GBApplication.acquireDB()) {
                // Build heart rate sample object and save in database
                ColmiHeartRateSampleProvider heartRateSampleProvider = new ColmiHeartRateSampleProvider(device, db.getDaoSession());
                ColmiHeartRateSample heartRateSample = heartRateSampleProvider.createSample();
                heartRateSample.setTimestamp(calendar.getTimeInMillis());
                heartRateSample.setHeartRate(hrResponse);
                heartRateSampleProvider.persistSamples(heartRateSample, context);

                // Send local intent with sample for listeners like the live activity tab
                Intent intent = new Intent(DeviceService.ACTION_REALTIME_SAMPLES)
                        .putExtra(GBDevice.EXTRA_DEVICE, device)
                        .putExtra(DeviceService.EXTRA_REALTIME_SAMPLE, heartRateSample);
                LocalBroadcastManager.getInstance(context).sendBroadcast(intent);
            } catch (Exception e) {
                LOG.error("Error acquiring database for recording heart rate samples", e);
            }
        }
    }

    public static void liveActivity(GBDevice device, Context context, YawellRingLiveActivityContext liveActivityContext, byte[] value) {
        // Live activity will report cumulative values over the day
        int steps = BLETypeConversions.toUint32(value[4], value[3], value[2], (byte) 0);
        int calories = BLETypeConversions.toUint32(value[7], value[6], value[5], (byte) 0) / 10;
        int distance = BLETypeConversions.toUint32(value[10], value[9], value[8], (byte) 0);
        LOG.info("Received live activity notification: {} steps, {} calories, {}m distance", steps, calories, distance);


        // Calculate difference to last values
        if (liveActivityContext.getLastTotalSteps() == 0) liveActivityContext.setLastTotalSteps(steps);
        if (liveActivityContext.getLastTotalCalories() == 0) liveActivityContext.setLastTotalCalories(calories);
        if (liveActivityContext.getLastTotalDistance() == 0) liveActivityContext.setLastTotalDistance(distance);

        int deltaSteps = steps - liveActivityContext.getLastTotalSteps();
        int deltaCalories = calories - liveActivityContext.getLastTotalCalories();
        int deltaDistance = distance - liveActivityContext.getLastTotalDistance();

        liveActivityContext.setLastTotalSteps(steps);
        liveActivityContext.setLastTotalCalories(calories);
        liveActivityContext.setLastTotalDistance(distance);


        // Buffer live activity data
        liveActivityContext.setBufferedSteps(liveActivityContext.getBufferedSteps() + deltaSteps);
        liveActivityContext.setBufferedCalories(liveActivityContext.getBufferedCalories() + deltaCalories);
        liveActivityContext.setBufferedDistance(liveActivityContext.getBufferedDistance() + deltaDistance);

        LOG.info("Buffered live activity data: {} steps (+{}), {} calories (+{}), {}m distance (+{})", liveActivityContext.getBufferedSteps(), deltaSteps, liveActivityContext.getBufferedCalories(), deltaCalories, liveActivityContext.getBufferedDistance(), deltaDistance);
    }

    @NonNull
    public static Runnable liveActivityPulse(@NonNull final GBDevice device,
                                             @NonNull final Context context,
                                             @NonNull final YawellRingLiveActivityContext liveActivityContext) {
        return () -> {
            Calendar calendar = Calendar.getInstance();
            int sampleTimestamp = (int) (calendar.getTimeInMillis() / 1000);

            try (DBHandler db = GBApplication.acquireDB()) {
                Long userId = DBHelper.getUser(db.getDaoSession()).getId();
                Long deviceId = DBHelper.getDevice(device, db.getDaoSession()).getId();

                // Build activity sample object
                ColmiActivitySampleProvider sampleProvider = new ColmiActivitySampleProvider(device, db.getDaoSession());
                ColmiActivitySample activitySample = sampleProvider.createActivitySample();
                activitySample.setProvider(sampleProvider);
                activitySample.setDeviceId(deviceId);
                activitySample.setUserId(userId);
                activitySample.setRawKind(ActivityKind.ACTIVITY.getCode());
                activitySample.setTimestamp(sampleTimestamp);
                activitySample.setCalories(liveActivityContext.getBufferedCalories());
                activitySample.setSteps(liveActivityContext.getBufferedSteps());
                activitySample.setDistance(liveActivityContext.getBufferedDistance());

                // Send local intent with sample for listeners like the live activity tab
                Intent intent = new Intent(DeviceService.ACTION_REALTIME_SAMPLES)
                        .putExtra(GBDevice.EXTRA_DEVICE, device)
                        .putExtra(DeviceService.EXTRA_REALTIME_SAMPLE, activitySample);
                LocalBroadcastManager.getInstance(context).sendBroadcast(intent);
                LOG.info("Sent live activity notification: {} steps, {} calories, {}m distance", liveActivityContext.getBufferedSteps(), liveActivityContext.getBufferedCalories(), liveActivityContext.getBufferedDistance());

                // Reset buffered data
                liveActivityContext.setBufferedSteps(0);
                liveActivityContext.setBufferedCalories(0);
                liveActivityContext.setBufferedDistance(0);
            } catch (Exception e) {
                LOG.error("Error acquiring database for recording activity samples", e);
            }
        };
    }

    public static void historicalActivity(@NonNull final GBDevice device,
                                          @NonNull final Context context,
                                          @NonNull final byte[] value) {
        if ((value[1] & 0xff) == 0xff) {
            device.unsetBusyTask();
            device.sendDeviceUpdateIntent(context);
            LOG.info("Empty activity history, sync aborted");
        } else if ((value[1] & 0xff) == 0xf0) {
            // initial packet, doesn't contain anything interesting
        } else {
            // Unpack timestamp and data
            Calendar sampleCal = Calendar.getInstance();
            // The code below converts the raw hex value to a date. That seems wrong, but is correct,
            // because this date is for some reason transmitted as ints used as literal bytes:
            // A date like 2024-08-18 would be transmitted as 0x24 0x08 0x18.
            sampleCal.set(Calendar.YEAR, 2000 + Integer.valueOf(String.format("%02x", value[1])));
            sampleCal.set(Calendar.MONTH, Integer.valueOf(String.format("%02x", value[2])) - 1);
            sampleCal.set(Calendar.DAY_OF_MONTH, Integer.valueOf(String.format("%02x", value[3])));
            sampleCal.set(Calendar.HOUR_OF_DAY, activitySlotHour(value[4]));
            sampleCal.set(Calendar.MINUTE, activitySlotMinute(value[4]));
            sampleCal.set(Calendar.SECOND, 0);
            sampleCal.set(Calendar.MILLISECOND, 0);
            int calories = BLETypeConversions.toUint16(value[7], value[8]);
            int steps = BLETypeConversions.toUint16(value[9], value[10]);
            int distance = BLETypeConversions.toUint16(value[11], value[12]);
            LOG.info("Received activity sample: {} - {} calories, {} steps, {} distance", formatIso8601(sampleCal), calories, steps, distance);
            // Build sample object and save in database
            try (DBHandler db = GBApplication.acquireDB()) {
                ColmiActivitySampleProvider sampleProvider = new ColmiActivitySampleProvider(device, db.getDaoSession());
                ColmiActivitySample gbSample = sampleProvider.createActivitySample();
                gbSample.setRawKind(ActivityKind.ACTIVITY.getCode());
                gbSample.setTimestamp((int) (sampleCal.getTimeInMillis() / 1000));
                gbSample.setCalories(calories);
                gbSample.setSteps(steps);
                gbSample.setDistance(distance);
                sampleProvider.persistSamples(gbSample, context);
            } catch (Exception e) {
                LOG.error("Error acquiring database for recording activity samples", e);
            }
            // Determine if this sync is done
            int currentActivityPacket = value[5];
            int totalActivityPackets = value[6];
            if (currentActivityPacket == totalActivityPackets - 1) {
                device.unsetBusyTask();
                device.sendDeviceUpdateIntent(context);
            }
        }
    }

    public static void historicalStress(@NonNull final GBDevice device,
                                        @NonNull final Context context,
                                        @NonNull final byte[] value) {
        final ArrayList<ColmiStressSample> stressSamples = new ArrayList<>();
        int stressPacketNr = value[1] & 0xff;
        if (stressPacketNr == 0xff) {
            device.unsetBusyTask();
            device.sendDeviceUpdateIntent(context);
            LOG.info("Empty stress history, sync aborted");
        } else if (stressPacketNr == 0) {
            int total = value.length >= 3 ? (value[2] & 0xff) : 5;
            stressExpectedLastPacket = total > 1 ? total - 1 : 4;
            LOG.info("Received initial stress history response (totalPackets={})", total);
        } else {
            Calendar sampleCal = Calendar.getInstance();
            sampleCal.set(Calendar.SECOND, 0);
            sampleCal.set(Calendar.MILLISECOND, 0);
            int startValue = stressPacketNr == 1 ? 3 : 2;  // packet 1 data starts at byte 3, others at byte 2
            int minutesInPreviousPackets = 0;
            if (stressPacketNr > 1) {
                // 30 is the interval in minutes between values/measurements
                minutesInPreviousPackets = 12 * 30;  // 12 values in packet 1
                minutesInPreviousPackets += (stressPacketNr - 2) * 13 * 30;  // 13 values per packet
            }
            for (int i = startValue; i < value.length - 1; i++) {
                final int stress = value[i] & 0xFF;
                if (stress != 0x00) {
                    // Determine time of day
                    int minuteOfDay = minutesInPreviousPackets + (i - startValue) * 30;
                    sampleCal.set(Calendar.HOUR_OF_DAY, minuteOfDay / 60);
                    sampleCal.set(Calendar.MINUTE, minuteOfDay % 60);
                    LOG.info("Stress level is {} at {}", stress, formatIso8601(sampleCal));
                    // Build sample object and save in database
                    ColmiStressSample gbSample = new ColmiStressSample();
                    gbSample.setTimestamp(sampleCal.getTimeInMillis());
                    gbSample.setStress(stress);
                    stressSamples.add(gbSample);
                }
            }
            if (!stressSamples.isEmpty()) {
                try (DBHandler db = GBApplication.acquireDB()) {
                    ColmiStressSampleProvider sampleProvider = new ColmiStressSampleProvider(device, db.getDaoSession());
                    sampleProvider.persistSamples(stressSamples, context);
                } catch (Exception e) {
                    LOG.error("Error acquiring database for recording stress samples", e);
                }
            }
            if (stressPacketNr >= stressExpectedLastPacket) {
                device.unsetBusyTask();
                device.sendDeviceUpdateIntent(context);
            }
        }
    }

    public static void historicalSpo2(@NonNull final GBDevice device,
                                      @NonNull final Context context,
                                      @NonNull final byte[] value) {
        ArrayList<ColmiSpo2Sample> spo2Samples = new ArrayList<>();
        int length = BLETypeConversions.toUint16(value[2], value[3]);
        int index = 6; // start of data (day nr, followed by values)
        int spo2_days_ago = -1;
        while (spo2_days_ago != 0 && index - 6 < length) {
            spo2_days_ago = value[index];
            Calendar syncingDay = Calendar.getInstance();
            syncingDay.add(Calendar.DAY_OF_MONTH, 0 - spo2_days_ago);
            syncingDay.set(Calendar.MINUTE, 0);
            syncingDay.set(Calendar.SECOND, 0);
            syncingDay.set(Calendar.MILLISECOND, 0);
            index++;
            for (int hour=0; hour<=23; hour++) {
                syncingDay.set(Calendar.HOUR_OF_DAY, hour);
                float spo2_min = value[index];
                index++;
                float spo2_max = value[index];
                index++;
                if (spo2_min > 0 && spo2_max > 0) {
                    LOG.info("Received SpO2 data from {} days ago at {}:00: min={}, max={}", spo2_days_ago, hour, spo2_min, spo2_max);
                    ColmiSpo2Sample spo2Sample = new ColmiSpo2Sample();
                    spo2Sample.setTimestamp(syncingDay.getTimeInMillis());
                    spo2Sample.setSpo2(Math.round((spo2_min + spo2_max) / 2.0f));
                    spo2Samples.add(spo2Sample);
                }
                if (index - 6 >= length) {
                    break;
                }
            }
        }
        if (!spo2Samples.isEmpty()) {
            try (DBHandler db = GBApplication.acquireDB()) {
                ColmiSpo2SampleProvider sampleProvider = new ColmiSpo2SampleProvider(device, db.getDaoSession());
                sampleProvider.persistSamples(spo2Samples, context);
            } catch (Exception e) {
                LOG.error("Error acquiring database for recording SpO2 samples", e);
            }
        }
    }

    public static void historicalSleep(@NonNull final GBDevice gbDevice,
                                       @NonNull final Context context,
                                       @NonNull final byte[] value) {
        int packetLength = BLETypeConversions.toUint16(value[2], value[3]);
        if (packetLength < 2) {
            LOG.info("Received empty sleep data packet: {}", StringUtils.bytesToHex(value));
        } else {
            int daysInPacket = value[6];
            LOG.debug("Received sleep data packet for {} days: {}", daysInPacket, StringUtils.bytesToHex(value));
            int index = 7;
            for (int i = 1; i <= daysInPacket; i++) {
                // Parse sleep session
                int daysAgo = value[index];
                index++;
                int dayBytes = value[index];
                index++;
                // sleepStart is received as "minutes after midnight"
                int sleepStart = BLETypeConversions.toUint16(value[index], value[index + 1]);
                index += 2;
                // sleepEnd is received as "minutes after midnight"
                int sleepEnd = BLETypeConversions.toUint16(value[index], value[index + 1]);
                index += 2;
                // Calculate sleep start timestamp
                LOG.info("Sleep session daysAgo={}, dayBytes={}, sleepStart={}, sleepEnd={}", daysAgo, dayBytes, sleepStart, sleepEnd);
                Calendar sessionStart = Calendar.getInstance();
                sessionStart.add(Calendar.DAY_OF_MONTH, 0 - daysAgo);
                sessionStart.set(Calendar.HOUR_OF_DAY, 0);
                sessionStart.set(Calendar.MINUTE, 0);
                sessionStart.set(Calendar.SECOND, 0);
                sessionStart.set(Calendar.MILLISECOND, 0);
                if (sleepStart > sleepEnd) {
                    // Sleep started a day earlier, so before midnight
                    sessionStart.add(Calendar.MINUTE, sleepStart - 1440);
                } else {
                    // Sleep started this day, so after midnight
                    sessionStart.add(Calendar.MINUTE, sleepStart);
                }
                // Calculate sleep end timestamp
                Calendar sessionEnd = Calendar.getInstance();
                sessionEnd.add(Calendar.DAY_OF_MONTH, 0 - daysAgo);
                sessionEnd.set(Calendar.HOUR_OF_DAY, 0);
                sessionEnd.set(Calendar.MINUTE, sleepEnd);
                sessionEnd.set(Calendar.SECOND, 0);
                sessionEnd.set(Calendar.MILLISECOND, 0);
                LOG.info("Sleep session starts at {} and ends at {}", formatIso8601(sessionStart), formatIso8601(sessionEnd));
                // Build sample object to persist
                final ColmiSleepSessionSample sessionSample = new ColmiSleepSessionSample();
                sessionSample.setTimestamp(sessionStart.getTimeInMillis());
                sessionSample.setWakeupTime(sessionEnd.getTimeInMillis());
                // Handle sleep stages
                final List<ColmiSleepStageSample> stageSamples = new ArrayList<>();
                Calendar sleepStage = (Calendar) sessionStart.clone();
                for (int j = 4; j < dayBytes; j += 2) {
                    int sleepMinutes = value[index + 1];
                    final ColmiSleepStageSample sample = new ColmiSleepStageSample();
                    sample.setTimestamp(sleepStage.getTimeInMillis());
                    sample.setDuration(value[index + 1]);
                    sample.setStage(value[index]);
                    if (sleepMinutes > 0) {
                        LOG.info("Sleep stage type={} starts at {} and lasts for {} minutes", value[index], formatIso8601(sleepStage.getTime()), sleepMinutes);
                        if (sleepStage.getTimeInMillis() + sleepMinutes * 60 * 1000 > sessionEnd.getTimeInMillis()) {
                            LOG.warn("Warning: sleep stage exceeds end of sleep session, received data may be corrupt");
                        }
                        stageSamples.add(sample);
                        sleepStage.add(Calendar.MINUTE, sleepMinutes);
                    } else {
                        LOG.info("Ignoring sleep stage type={} starts at {} and lasts for {} minutes", value[index], formatIso8601(sleepStage.getTime()), sleepMinutes);
                    }
                    // Prepare for next sample
                    index += 2;
                }
                // Persist sleep session
                try (DBHandler handler = GBApplication.acquireDB()) {
                    final DaoSession session = handler.getDaoSession();

                    final ColmiSleepSessionSampleProvider sampleProvider = new ColmiSleepSessionSampleProvider(gbDevice, session);

                    LOG.debug("Will persist 1 sleep session sample from {} to {}", sessionSample.getTimestamp(), sessionSample.getWakeupTime());
                    sampleProvider.persistSamples(sessionSample, context);
                } catch (final Exception e) {
                    GB.toast(context, "Error saving sleep session sample", Toast.LENGTH_LONG, GB.ERROR, e);
                }
                // Persist sleep stages
                try (DBHandler handler = GBApplication.acquireDB()) {
                    final DaoSession session = handler.getDaoSession();
                    final ColmiSleepStageSampleProvider sampleProvider = new ColmiSleepStageSampleProvider(gbDevice, session);
                    sampleProvider.persistSamples(stageSamples, context);
                } catch (final Exception e) {
                    GB.toast(context, "Error saving sleep stage samples", Toast.LENGTH_LONG, GB.ERROR, e);
                }
            }
        }
    }

    public static void historicalHRV(@NonNull final GBDevice device,
                                     @NonNull final Context context,
                                     @NonNull final byte[] value,
                                     final int daysAgo) {
        LOG.info("Received HRV history sync packet: {}", StringUtils.bytesToHex(value));
        int hrvPacketNr = value[1] & 0xff;
        if (hrvPacketNr == 0xff) {
            LOG.info("Empty HRV history, sync aborted");
            device.unsetBusyTask();
            device.sendDeviceUpdateIntent(context);
        } else if (hrvPacketNr == 0) {
            int packetsTotalNr = value.length >= 3 ? (value[2] & 0xff) : 5;
            hrvExpectedLastPacket = packetsTotalNr > 1 ? packetsTotalNr - 1 : 4;
            LOG.info("HRV history packet {} out of total {}", hrvPacketNr, packetsTotalNr);
        } else {
            LOG.info("HRV history packet {}", hrvPacketNr);
            Calendar sampleCal = Calendar.getInstance();
            if (daysAgo != 0) {
                sampleCal.add(Calendar.DAY_OF_MONTH, 0 - daysAgo);
                sampleCal.set(Calendar.HOUR_OF_DAY, 0);
                sampleCal.set(Calendar.MINUTE, 0);
            }
            sampleCal.set(Calendar.SECOND, 0);
            sampleCal.set(Calendar.MILLISECOND, 0);
            int startValue = hrvPacketNr == 1 ? 3 : 2;  // packet 1 contains something in byte 2
            int minutesInPreviousPackets = 0;
            if (hrvPacketNr > 1) {
                minutesInPreviousPackets = 12 * 30;  // packet 1
                minutesInPreviousPackets += (hrvPacketNr - 2) * 13 * 30;
            }

            final List<ColmiHrvValueSample> samples = new ArrayList<>(value.length);
            for (int i = startValue; i < value.length - 1; i++) {
                final int hrv = value[i] & 0xff;
                if (hrv != 0x00) {
                    // Determine time of day
                    int minuteOfDay = minutesInPreviousPackets + (i - startValue) * 30;
                    sampleCal.set(Calendar.HOUR_OF_DAY, minuteOfDay / 60);
                    sampleCal.set(Calendar.MINUTE, minuteOfDay % 60);
                    LOG.info("Value {} is {} ms, time of day is {}", i, hrv, formatIso8601(sampleCal));
                    // Build sample object and save in database
                    ColmiHrvValueSample gbSample = new ColmiHrvValueSample();
                    gbSample.setTimestamp(sampleCal.getTimeInMillis());
                    gbSample.setValue(hrv);
                    samples.add(gbSample);
                }
            }

            // Save samples in database
            try (DBHandler db = GBApplication.acquireDB()) {
                ColmiHrvValueSampleProvider sampleProvider = new ColmiHrvValueSampleProvider(device, db.getDaoSession());
                sampleProvider.persistSamples(samples, context);
            } catch (Exception e) {
                LOG.error("Error acquiring database for recording HRV samples", e);
            }

            if (hrvPacketNr >= hrvExpectedLastPacket) {
                device.unsetBusyTask();
                device.sendDeviceUpdateIntent(context);
            }
        }
    }

    public static final class DecodedTemperatureSample {
        public final long timestampMs;
        public final float celsius;

        public DecodedTemperatureSample(long timestampMs, float celsius) {
            this.timestampMs = timestampMs;
            this.celsius = celsius;
        }
    }

    @NonNull
    public static List<DecodedTemperatureSample> decodeHistoricalTemperature(@NonNull final byte[] value,
                                                                           final long todayMidnightMs) {
        final List<DecodedTemperatureSample> decoded = new ArrayList<>();
        if (value.length < 6) {
            return decoded;
        }
        int length = BLETypeConversions.toUint16(value[2], value[3]);
        if (length < 50) {
            LOG.info("Received temperature data packet with length {} while expecting >= 50.", length);
            return decoded;
        }
        int end = Math.min(value.length, 6 + length);
        int index = 6;
        int daysAgo = -1;
        while (daysAgo != 0 && index + 2 <= end) {
            daysAgo = value[index] & 0xff;
            if (daysAgo > 30) {
                break;
            }
            Calendar syncingDay = Calendar.getInstance();
            syncingDay.setTimeInMillis(todayMidnightMs);
            syncingDay.add(Calendar.DAY_OF_MONTH, -daysAgo);
            syncingDay.set(Calendar.MINUTE, 0);
            syncingDay.set(Calendar.SECOND, 0);
            syncingDay.set(Calendar.MILLISECOND, 0);
            index += 2; // day nr + header/interval byte (typically 0x1e = 30 min)
            for (int hour = 0; hour <= 23 && index + 2 <= end; hour++) {
                syncingDay.set(Calendar.HOUR_OF_DAY, hour);
                syncingDay.set(Calendar.MINUTE, 0);
                int raw00 = value[index++] & 0xff;
                int raw30 = value[index++] & 0xff;
                if (raw00 > 0 && raw00 < 255) {
                    float celsius00 = (raw00 / 10.0f) + 20.0f;
                    decoded.add(new DecodedTemperatureSample(syncingDay.getTimeInMillis(), celsius00));
                }
                syncingDay.set(Calendar.MINUTE, 30);
                if (raw30 > 0 && raw30 < 255) {
                    float celsius30 = (raw30 / 10.0f) + 20.0f;
                    decoded.add(new DecodedTemperatureSample(syncingDay.getTimeInMillis(), celsius30));
                }
            }
        }
        return decoded;
    }

    public static int historicalTemperature(@NonNull final GBDevice device,
                                            @NonNull final Context context,
                                            @NonNull final byte[] value) {
        Calendar today = Calendar.getInstance();
        today.set(Calendar.HOUR_OF_DAY, 0);
        today.set(Calendar.MINUTE, 0);
        today.set(Calendar.SECOND, 0);
        today.set(Calendar.MILLISECOND, 0);
        final List<DecodedTemperatureSample> decoded = decodeHistoricalTemperature(value, today.getTimeInMillis());
        final ArrayList<ColmiTemperatureSample> temperatureSamples = new ArrayList<>(decoded.size());
        for (DecodedTemperatureSample d : decoded) {
            LOG.info("Received temperature data: {} °C at {}", d.celsius, formatIso8601(new java.util.Date(d.timestampMs)));
            ColmiTemperatureSample temperatureSample = new ColmiTemperatureSample();
            temperatureSample.setTimestamp(d.timestampMs);
            temperatureSample.setTemperature(d.celsius);
            temperatureSample.setTemperatureType(TemperatureSample.TYPE_SKIN);
            temperatureSample.setTemperatureLocation(TemperatureSample.LOCATION_FINGER);
            temperatureSamples.add(temperatureSample);
        }
        if (!temperatureSamples.isEmpty()) {
            try (DBHandler db = GBApplication.acquireDB()) {
                ColmiTemperatureSampleProvider sampleProvider = new ColmiTemperatureSampleProvider(device, db.getDaoSession());
                sampleProvider.persistSamples(temperatureSamples, context);
            } catch (Exception e) {
                LOG.error("Error acquiring database for recording temperature samples", e);
            }
        }
        return temperatureSamples.size();
    }

    /**
     * CRC-16/MODBUS (poly 0x8005 reflected = 0xA001, init 0xffff, no final xor) of a big-data-v2
     * payload. The result is transmitted little-endian right after the length field.
     */
    public static int activitySlotHour(byte rawSlot) {
        return (rawSlot & 0xff) / 4;
    }

    public static int activitySlotMinute(byte rawSlot) {
        return ((rawSlot & 0xff) % 4) * 15;
    }

    /**
     * Encodes the 4-byte 0x16 write payload for on-ring periodic heart-rate monitoring.
     */
    @NonNull
    public static byte[] encodeHeartRateIntervalPayload(final long hrIntervalSecs) {
        final long clampedSecs = Math.max(0L, hrIntervalSecs);
        // Round to nearest 5 minutes and limit to 60 minutes due to device constraints
        final long hrIntervalMins = Math.min(Math.round(clampedSecs / 60.0 / 5.0) * 5L, 60L);
        return new byte[]{
                YawellRingConstants.CMD_AUTO_HR_PREF,
                YawellRingConstants.PREF_WRITE,
                hrIntervalMins > 0 ? (byte) 0x01 : (byte) 0x02,
                (byte) hrIntervalMins
        };
    }

    public static final class DecodedBigDataHr {
        public final long timestampMs;
        public final int heartRate;

        public DecodedBigDataHr(long timestampMs, int heartRate) {
            this.timestampMs = timestampMs;
            this.heartRate = heartRate;
        }
    }

    @NonNull
    public static List<DecodedBigDataHr> decodeBigDataHeartRate(@NonNull final byte[] value,
                                                                final long todayMidnightMs,
                                                                final long nowMs) {
        final List<DecodedBigDataHr> result = new ArrayList<>();
        if (value.length < 8) {
            return result;
        }
        int length = BLETypeConversions.toUint16(value[2], value[3]);
        int end = Math.min(value.length, 6 + length);
        int idx = 6;
        if (idx + 2 > end) {
            return result;
        }
        int daysAgo = value[idx++] & 0xff;
        int intervalMins = value[idx++] & 0xff;
        if (intervalMins <= 0 || intervalMins > 60) {
            intervalMins = 5;
        }
        Calendar dayCal = Calendar.getInstance();
        dayCal.setTimeInMillis(todayMidnightMs);
        dayCal.add(Calendar.DAY_OF_MONTH, -daysAgo);
        long baseMs = dayCal.getTimeInMillis();
        int slot = 0;
        while (idx < end) {
            int hr = value[idx++] & 0xff;
            if (hr > 0 && hr < 255) {
                long ts = baseMs + (long) slot * intervalMins * 60_000L;
                if (ts <= nowMs) {
                    result.add(new DecodedBigDataHr(ts, hr));
                }
            }
            slot++;
        }
        return result;
    }

    public static void historicalHeartRateBigData(@NonNull final GBDevice device,
                                                  @NonNull final Context context,
                                                  @NonNull final byte[] value) {
        Calendar today = Calendar.getInstance();
        today.set(Calendar.HOUR_OF_DAY, 0);
        today.set(Calendar.MINUTE, 0);
        today.set(Calendar.SECOND, 0);
        today.set(Calendar.MILLISECOND, 0);
        List<DecodedBigDataHr> decoded = decodeBigDataHeartRate(value, today.getTimeInMillis(), System.currentTimeMillis());
        if (decoded.isEmpty()) {
            return;
        }
        List<ColmiHeartRateSample> samples = new ArrayList<>(decoded.size());
        for (DecodedBigDataHr d : decoded) {
            ColmiHeartRateSample s = new ColmiHeartRateSample();
            s.setTimestamp(d.timestampMs);
            s.setHeartRate(d.heartRate);
            samples.add(s);
        }
        try (DBHandler db = GBApplication.acquireDB()) {
            ColmiHeartRateSampleProvider provider = new ColmiHeartRateSampleProvider(device, db.getDaoSession());
            provider.persistSamples(samples, context);
        } catch (Exception e) {
            LOG.error("Error persisting 0x75 big-data HR samples", e);
        }
    }

    public static final class MenstrualSettings {
        public final boolean enabled;
        public final int periodDays;
        public final int cycleDays;
        public final int daysUntilNext;
        public final boolean alarmEnabled;
        public final int alarmBeforePeriodDays;
        public final int alarmBeforeOvulationDays;
        public final int alarmHour;
        public final int alarmMinute;

        public MenstrualSettings(boolean enabled, int periodDays, int cycleDays, int daysUntilNext,
                                 boolean alarmEnabled, int alarmBeforePeriodDays, int alarmBeforeOvulationDays,
                                 int alarmHour, int alarmMinute) {
            this.enabled = enabled;
            this.periodDays = periodDays;
            this.cycleDays = cycleDays;
            this.daysUntilNext = daysUntilNext;
            this.alarmEnabled = alarmEnabled;
            this.alarmBeforePeriodDays = alarmBeforePeriodDays;
            this.alarmBeforeOvulationDays = alarmBeforeOvulationDays;
            this.alarmHour = alarmHour;
            this.alarmMinute = alarmMinute;
        }
    }

    public static byte[] encodeMenstrualSettingsPayload(boolean enabled, int periodDays, int cycleDays,
                                                      int daysUntilNext, boolean alarmEnabled,
                                                      int alarmBeforePeriodDays, int alarmBeforeOvulationDays,
                                                      int alarmHour, int alarmMinute) {
        return new byte[]{
                YawellRingConstants.CMD_MENSTRUAL_PREF,
                YawellRingConstants.PREF_WRITE,
                (byte) (enabled ? 0x01 : 0x00),
                (byte) Math.max(1, Math.min(15, periodDays)),
                (byte) Math.max(15, Math.min(60, cycleDays)),
                (byte) Math.max(0, Math.min(60, daysUntilNext)),
                (byte) (alarmEnabled ? 0x01 : 0x00),
                (byte) Math.max(0, Math.min(15, alarmBeforePeriodDays)),
                (byte) Math.max(0, Math.min(15, alarmBeforeOvulationDays)),
                (byte) Math.max(0, Math.min(23, alarmHour)),
                (byte) Math.max(0, Math.min(59, alarmMinute))
        };
    }

    @Nullable
    public static MenstrualSettings decodeMenstrualSettingsPacket(@Nullable final byte[] value) {
        if (value == null || value.length < 11 || (value[0] & 0x7f) != YawellRingConstants.CMD_MENSTRUAL_PREF) {
            return null;
        }
        return new MenstrualSettings(
                value[2] == 0x01,
                value[3] & 0xff,
                value[4] & 0xff,
                value[5] & 0xff,
                value[6] == 0x01,
                value[7] & 0xff,
                value[8] & 0xff,
                value[9] & 0xff,
                value[10] & 0xff
        );
    }

    public static void menstrualSettings(@NonNull final GBDevice device,
                                         @NonNull final Context context,
                                         @NonNull final byte[] value) {
        MenstrualSettings settings = decodeMenstrualSettingsPacket(value);
        if (settings == null) {
            return;
        }
        Intent intent = new Intent(YawellRingConstants.ACTION_COLMI_MENSTRUAL_SETTINGS);
        intent.putExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS, device.getAddress());
        intent.putExtra(YawellRingConstants.EXTRA_MENSTRUAL_SUMMARY,
                String.format("Ring 0x2B: enabled=%s, cycle=%dd, period=%dd, nextIn=%dd, alarm=%s (%02d:%02d)",
                        settings.enabled, settings.cycleDays, settings.periodDays,
                        settings.daysUntilNext, settings.alarmEnabled, settings.alarmHour, settings.alarmMinute));
        LocalBroadcastManager.getInstance(context).sendBroadcast(intent);
    }

    public static int crc16Modbus(final byte[] data) {
        int crc = 0xffff;
        for (byte b : data) {
            crc ^= (b & 0xff);
            for (int i = 0; i < 8; i++) {
                if ((crc & 1) != 0) {
                    crc = (crc >>> 1) ^ 0xa001;
                } else {
                    crc >>>= 1;
                }
            }
        }
        return crc & 0xffff;
    }

    /**
     * Encodes the alarm list payload for a BIG_DATA_TYPE_ALARM write. The device has no
     * concept of a per-alarm id/slot: the full desired list is sent every time, and
     * an alarm is "deleted" simply by leaving it out.
     */
    public static byte[] encodeAlarmsPayload(final byte op, final List<? extends Alarm> alarms) {
        final List<byte[]> records = new ArrayList<>();
        for (final Alarm alarm : alarms) {
            if (alarm.getUnused()) continue;
            records.add(encodeAlarmRecord(alarm));
        }
        int totalLength = 2;
        for (final byte[] record : records) totalLength += record.length;
        final byte[] payload = new byte[totalLength];
        payload[0] = op;
        payload[1] = (byte) records.size();
        int index = 2;
        for (final byte[] record : records) {
            System.arraycopy(record, 0, payload, index, record.length);
            index += record.length;
        }
        return payload;
    }

    /**
     * Converts a Gadgetbridge repetition mask ({@link Alarm#ALARM_MON}=bit0 ...
     * {@link Alarm#ALARM_SUN}=bit6) to the device's weekday bitmask, where bit N is weekday N
     * counting from Sunday=0 (i.e. a left-rotate by 1: Gadgetbridge's Monday=bit0 becomes the
     * device's Monday=bit1, and Gadgetbridge's Sunday=bit6 wraps around to the device's bit0).
     */
    static int gbRepetitionToDeviceBits(final int gbRepetition) {
        return ((gbRepetition << 1) | (gbRepetition >>> 6)) & 0x7f;
    }

    /**
     * Inverse of {@link #gbRepetitionToDeviceBits}.
     */
    static int deviceBitsToGbRepetition(final int deviceBits) {
        return ((deviceBits >>> 1) | ((deviceBits & 0x01) << 6)) & 0x7f;
    }

    private static byte[] encodeAlarmRecord(final Alarm alarm) {
        final String title = alarm.getTitle() == null ? "" : alarm.getTitle();
        final byte[] nameBytes = StringUtils.truncateToBytes(title, 28);
        final int minutesSinceMidnight = alarm.getHour() * 60 + alarm.getMinute();

        byte flags = (byte) gbRepetitionToDeviceBits(alarm.getRepetition());
        if (alarm.getEnabled()) {
            flags |= YawellRingConstants.ALARM_FLAG_ENABLED;
        }

        final byte[] record = new byte[4 + nameBytes.length];
        record[0] = (byte) record.length;
        record[1] = flags;
        record[2] = (byte) (minutesSinceMidnight & 0xff);
        record[3] = (byte) ((minutesSinceMidnight >> 8) & 0xff);
        System.arraycopy(nameBytes, 0, record, 4, nameBytes.length);
        return record;
    }

    /**
     * @param repetition Gadgetbridge-convention mask, i.e. Alarm.ALARM_MON..ALARM_SUN
     */
    record DecodedAlarm(boolean enabled,
                        int repetition,
                        int hour,
                        int minute,
                        String title) {
    }

    /**
     * Parses a BIG_DATA_TYPE_ALARM notification's list of alarms, or returns {@code null} if the
     * notification is just the acknowledgement of a write/delete (a single op byte, no list).
     */
    static List<DecodedAlarm> decodeAlarmList(@NonNull final byte[] value) {
        final int packetLength = BLETypeConversions.toUint16(value[2], value[3]);
        if (packetLength < 2 || value[6] != YawellRingConstants.ALARM_OP_READ) {
            return null;
        }

        final int count = value[7] & 0xff;
        final List<DecodedAlarm> decodedAlarms = new ArrayList<>(count);
        int index = 8;
        for (int i = 0; i < count; i++) {
            final int recordLength = value[index] & 0xff;
            final byte flags = value[index + 1];
            final int minutesSinceMidnight = BLETypeConversions.toUint16(value[index + 2], value[index + 3]);
            final int nameLength = recordLength - 4;
            final String title = nameLength > 0 ? new String(value, index + 4, nameLength, StandardCharsets.UTF_8) : "";
            final boolean enabled = (flags & YawellRingConstants.ALARM_FLAG_ENABLED) != 0;
            final int repetition = deviceBitsToGbRepetition(flags & 0x7f);
            decodedAlarms.add(new DecodedAlarm(enabled, repetition, minutesSinceMidnight / 60, minutesSinceMidnight % 60, title));
            index += recordLength;
        }
        return decodedAlarms;
    }

    /**
     * Handles a BIG_DATA_TYPE_ALARM notification: either the acknowledgement of a write/delete
     * (a single op byte, nothing to parse), or the alarm list in response to an ALARM_OP_READ
     * request, which is imported into Gadgetbridge's alarm database.
     */
    public static void alarmsSettings(@NonNull final GBDevice device,
                                      @NonNull final Context context,
                                      @NonNull final byte[] value) {
        final List<DecodedAlarm> decodedAlarms = decodeAlarmList(value);
        if (decodedAlarms == null) {
            LOG.info("Received alarm write/delete acknowledgement: {}", StringUtils.bytesToHex(value));
            return;
        }

        LOG.info("Received alarm list with {} entries", decodedAlarms.size());
        persistAlarms(device, context, decodedAlarms);
    }

    private static void persistAlarms(@NonNull final GBDevice device,
                                      @NonNull final Context context,
                                      @NonNull final List<DecodedAlarm> decodedAlarms) {
        boolean changed = false;
        final List<nodomain.freeyourgadget.gadgetbridge.entities.Alarm> dbAlarms = DBHelper.getAlarmsWithDefaults(device);
        for (int position = 0; position < dbAlarms.size(); position++) {
            final nodomain.freeyourgadget.gadgetbridge.entities.Alarm dbAlarm = dbAlarms.get(position);
            if (position >= decodedAlarms.size()) {
                if (!dbAlarm.getUnused()) {
                    dbAlarm.setUnused(true);
                    DBHelper.store(dbAlarm);
                    changed = true;
                }
                continue;
            }
            final DecodedAlarm decodedAlarm = decodedAlarms.get(position);
            final String dbTitle = dbAlarm.getTitle() == null ? "" : dbAlarm.getTitle();
            if (!dbAlarm.getUnused()
                    && dbAlarm.getEnabled() == decodedAlarm.enabled
                    && dbAlarm.getHour() == decodedAlarm.hour
                    && dbAlarm.getMinute() == decodedAlarm.minute
                    && dbAlarm.getRepetition() == decodedAlarm.repetition
                    && dbTitle.equals(decodedAlarm.title)) {
                continue;
            }
            dbAlarm.setUnused(false);
            dbAlarm.setEnabled(decodedAlarm.enabled);
            dbAlarm.setHour(decodedAlarm.hour);
            dbAlarm.setMinute(decodedAlarm.minute);
            dbAlarm.setRepetition(decodedAlarm.repetition);
            dbAlarm.setTitle(decodedAlarm.title);
            DBHelper.store(dbAlarm);
            changed = true;
        }
        if (changed) {
            LocalBroadcastManager.getInstance(context).sendBroadcast(new Intent(DeviceService.ACTION_SAVE_ALARMS));
        }
    }
}
