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
package nodomain.freeyourgadget.gadgetbridge.service.devices.yawell.ring;

import static nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils.formatIso8601;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiHealthAlertEvaluator;
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiPacketDecoder;
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiPacketLogger;
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiSensorSchedulePrefs;
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingCapabilities;
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingSyncPrefs;
import nodomain.freeyourgadget.gadgetbridge.widgets.ColmiGestureWidgetProvider;
import nodomain.freeyourgadget.gadgetbridge.model.GenericItem;
import nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Queue;
import java.util.Timer;
import java.util.TimerTask;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.SettingsActivity;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventBatteryInfo;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventMusicControl;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventVersionInfo;
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHeartRateSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGestureClassifier;
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiGesturePrefs;
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.ColmiNegativeCalibrator;
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingLiveActivityContext;
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingConstants;
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.YawellRingPacketHandler;
import nodomain.freeyourgadget.gadgetbridge.entities.ColmiHeartRateSample;
import nodomain.freeyourgadget.gadgetbridge.externalevents.opentracks.OpenTracksController;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser;
import nodomain.freeyourgadget.gadgetbridge.model.Alarm;
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState;
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec;
import nodomain.freeyourgadget.gadgetbridge.model.DistanceUnit;
import nodomain.freeyourgadget.gadgetbridge.model.NotificationSpec;
import nodomain.freeyourgadget.gadgetbridge.service.btle.AbstractBTLESingleDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.service.btle.BLETypeConversions;
import nodomain.freeyourgadget.gadgetbridge.service.btle.GattCharacteristic;
import nodomain.freeyourgadget.gadgetbridge.service.btle.GattService;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;
import nodomain.freeyourgadget.gadgetbridge.service.btle.actions.FunctionAction;
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.IntentListener;
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.deviceinfo.DeviceInfo;
import nodomain.freeyourgadget.gadgetbridge.service.btle.profiles.deviceinfo.DeviceInfoProfile;
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.Prefs;
import nodomain.freeyourgadget.gadgetbridge.util.StringUtils;

public class YawellRingDeviceSupport extends AbstractBTLESingleDeviceSupport {
    private static final Logger LOG = LoggerFactory.getLogger(YawellRingDeviceSupport.class);
    private static final Logger LAB_LOG = LoggerFactory.getLogger("ColmiGestureLab");
    private final Handler backgroundTasksHandler = new Handler(Looper.getMainLooper());

    private final DeviceInfoProfile<YawellRingDeviceSupport> deviceInfoProfile;
    private String cachedFirmwareVersion = null;

    private int daysAgo;
    private int packetsTotalNr;
    private Calendar syncingDay;

    private static int currentButtonActionId = 0;
    private static int currentButtonPressCount = 0;
    private static long currentButtonPressTime = 0;
    private static long currentButtonTimerActivationTime = 0;
    private Timer buttonActionTimer = null;

    // The ring sometimes never answers a history request. Without a timeout the device stays
    // busy forever, and ServiceDeviceSupport then drops every call and notification.
    private static final int SYNC_TIMEOUT = 30000;
    private static final long AUTO_QUERY_CHECK_INTERVAL_MS = 60_000L;
    private static final long AUTO_QUERY_METRIC_TIMEOUT_MS = 45_000L;
    private static final long RAW_SENSOR_MAX_TEST_SESSION_MS = 180_000L;
    private static final long RAW_STOP_RETRY_INTERVAL_MS = 300L;
    private static final long RAW_STRAY_STOP_COOLDOWN_MS = 500L;
    private static final long RAW_STOP_SILENT_CONFIRM_DELAY_MS = 1800L;
    private static final long ACCEL_POLL_MIN_INTERVAL_MS = 20L;
    private static final long ACCEL_POLL_FALLBACK_MS = 450L;
    private static final int RAW_STOP_RETRY_COUNT = 5;
    private static final String PREF_RAW_STREAM_DIRTY = "colmi_raw_stream_dirty";
    private final Runnable syncTimeoutRunnable = this::onSyncTimeout;
    private final Runnable autoQueryTickerRunnable = this::onAutoQueryTick;
    private final Runnable autoQueryTimeoutRunnable = this::onAutoQueryMetricTimeout;
    private final Runnable rawStreamWatchdogRunnable = this::onRawStreamWatchdogTimeout;
    private final Runnable rawStopRetryRunnable = this::onRawStopRetryTick;
    private final Runnable rawStopConfirmRunnable = this::onRawStopConfirmTick;
    private final Runnable rawAccelPollRunnable = this::onRawAccelPollTick;
    private final Runnable rawAccelPollFallbackRunnable = this::onRawAccelPollFallback;
    private final Runnable hybridWindowTimeoutRunnable = this::onHybridWindowTimeout;
    private int rawStopRetriesRemaining = 0;
    private boolean syncInProgress = false;
    private boolean hrvSyncStageActive = false;
    private boolean standaloneTempSync = false;
    private volatile boolean rawSensorViewerActive = false;
    private volatile boolean gestureTestModeActive = false;
    private volatile boolean waveTestModeActive = false;
    private volatile boolean hybridTestModeActive = false;
    private volatile boolean labRecordModeActive = false;
    private volatile boolean calibrationModeActive = false;
    private volatile long lastCalibrationBroadcastMs = 0L;
    private volatile String labRecordLabel = "";
    private volatile String labRecordSessionId = "";
    private volatile long labRecordStartMs = 0L;
    private volatile int labSampleCount = 0;
    private volatile int labWaveCount = 0;
    private volatile boolean accelStreamActive = false;
    private volatile boolean waveGestureActive = false;
    private volatile boolean accelPollPending = false;
    private volatile long lastRawStopSentMs = 0L;
    private volatile long lastRawPacketReceivedMs = 0L;
    private volatile long lastAccelPollSentMs = 0L;
    private final ColmiGestureClassifier gestureClassifier = new ColmiGestureClassifier();
    private ColmiNegativeCalibrator negativeCalibrator = new ColmiNegativeCalibrator();
    private final Queue<ColmiSensorSchedulePrefs.Metric> autoQueryQueue = new ArrayDeque<>();
    @Nullable
    private ColmiSensorSchedulePrefs.Metric autoQueryActiveMetric = null;

    private int bigDataPacketSize;
    private ByteBuffer bigDataPacket;

    private static final int LIVE_ACTIVITY_BUFFER_INTERVAL = 2000;
    private final YawellRingLiveActivityContext liveActivityContext = new YawellRingLiveActivityContext();

    public YawellRingDeviceSupport() {
        super(LOG);
        addSupportedService(YawellRingConstants.CHARACTERISTIC_SERVICE_V1);
        addSupportedService(YawellRingConstants.CHARACTERISTIC_SERVICE_V2);
        addSupportedService(GattService.SERVICE_DEVICE_INFORMATION.uuid);

        IntentListener mListener = intent -> {
            String action = intent.getAction();
            if (DeviceInfoProfile.ACTION_DEVICE_INFO.equals(action)) {
                handleDeviceInfo(intent.getParcelableExtra(DeviceInfoProfile.EXTRA_DEVICE_INFO));
            }
        };

        deviceInfoProfile = new DeviceInfoProfile<>(this);
        deviceInfoProfile.addListener(mListener);
        addSupportedProfile(deviceInfoProfile);
    }

    private void flushPacketOnDispose(String taskName, byte[] pkt) {
        try {
            BluetoothGattCharacteristic writeChar = getCharacteristic(YawellRingConstants.CHARACTERISTIC_WRITE);
            if (writeChar != null) {
                CountDownLatch flushed = new CountDownLatch(1);
                ColmiPacketLogger.logTX(getContext(), writeChar.getUuid(), pkt, taskName);
                TransactionBuilder tb = createTransactionBuilder(taskName);
                tb.write(writeChar, pkt);
                tb.add(new FunctionAction(flushed::countDown));
                tb.queue();
                try {
                    flushed.await(250, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            } else {
                sendWrite(taskName, pkt);
            }
        } catch (Exception e) {
            LOG.debug("Failed to send {}", taskName, e);
        }
    }

    @Override
    public void dispose() {
        synchronized (ConnectionMonitor) {
            if (isRawStreamDirty() && isConnected()) {
                flushPacketOnDispose("rawSensorStopOnDispose", buildPacket(new byte[]{YawellRingConstants.CMD_RAW_SENSOR, 0x02}));
            }
            if (waveGestureActive && isConnected()) {
                flushPacketOnDispose("waveGestureDisableOnDispose", buildPacket(new byte[]{YawellRingConstants.CMD_BUTTON, YawellRingConstants.BUTTON_SUB_WAVE_DISABLE}));
            }
            rawSensorViewerActive = false;
            gestureTestModeActive = false;
            waveTestModeActive = false;
            hybridTestModeActive = false;
            accelStreamActive = false;
            waveGestureActive = false;
            accelPollPending = false;
            rawStopRetriesRemaining = 0;
            gestureClassifier.reset();
            autoQueryQueue.clear();
            autoQueryActiveMetric = null;
            backgroundTasksHandler.removeCallbacksAndMessages(null);

            LOG.info("Stopping live activity timeout scheduler");
            if (liveActivityContext.getRealtimeStepsScheduler() != null) {
                liveActivityContext.getRealtimeStepsScheduler().shutdown();
                liveActivityContext.setRealtimeStepsScheduler(null);
            }

            super.dispose();
        }
    }

    @Override
    public void setContext(GBDevice gbDevice, BluetoothAdapter btAdapter, Context context) {
        if (gbDevice.getFirmwareVersion() != null) {
            setCachedFirmwareVersion(gbDevice.getFirmwareVersion());
        }
        super.setContext(gbDevice, btAdapter, context);
    }

    public String getCachedFirmwareVersion() {
        return this.cachedFirmwareVersion;
    }

    public void setCachedFirmwareVersion(String version) {
        this.cachedFirmwareVersion = version;
    }

    private void handleDeviceInfo(DeviceInfo info) {
        LOG.debug("Device info: {}", info);

        GBDeviceEventVersionInfo versionCmd = new GBDeviceEventVersionInfo();
        versionCmd.hwVersion = info.getHardwareRevision();
        versionCmd.fwVersion = info.getFirmwareRevision();
        handleGBDeviceEvent(versionCmd);
    }

    @Override
    public boolean useAutoConnect() {
        return false;
    }

    @Override
    protected TransactionBuilder initializeDevice(TransactionBuilder builder) {
        builder.setDeviceState(GBDevice.State.INITIALIZING);

        if (getDevice().getFirmwareVersion() == null) {
            getDevice().setFirmwareVersion(getCachedFirmwareVersion() != null ? getCachedFirmwareVersion() : "N/A");
        }
        deviceInfoProfile.requestDeviceInfo(builder);

        builder.setDeviceState(GBDevice.State.INITIALIZED);

        builder.notify(YawellRingConstants.CHARACTERISTIC_NOTIFY_V1, true);
        builder.notify(YawellRingConstants.CHARACTERISTIC_NOTIFY_V2, true);

        // Delay initialization with 2 seconds to give the ring time to settle
        backgroundTasksHandler.removeCallbacksAndMessages(null);
        syncInProgress = false;
        backgroundTasksHandler.postDelayed(this::postConnectInitialization, 2000);

        return builder;
    }

    private void postConnectInitialization() {
        if (getCharacteristic(YawellRingConstants.CHARACTERISTIC_NOTIFY_V1) == null
                || getCharacteristic(YawellRingConstants.CHARACTERISTIC_WRITE) == null) {
            LOG.warn("Missing required UART V1 characteristics after connect; disconnecting to force clean discovery");
            disconnect();
            return;
        }
        // Stop any leftover legacy 0xA1:04 raw stream on connect before queuing sync traffic.
        if (isRawStreamDirty()) {
            sendRawSensorStop("rawSensorStopOnConnect", true);
        }
        setPhoneName();
        setDateTime();
        setUserPreferences();
        pushSavedHealthSettingsToRing();
        requestBatteryInfo();
        requestSettingsFromRing();
        if (getDevice().getDeviceCoordinator().getAlarmSlotCount(getDevice()) > 0) {
            fetchAlarms();
        }
        if (YawellRingSyncPrefs.isAutoSyncOnConnectEnabled(getDevice())) {
            backgroundTasksHandler.postDelayed(() -> {
                if (isInitialized() && !syncInProgress) {
                    LOG.info("Auto-syncing all recorded data after connect");
                    onFetchRecordedData(RecordedDataTypes.TYPE_SYNC);
                }
            }, 800);
        }
        scheduleNextAutoQueryTick();
        syncRawSensorStreamState();
    }

    private void pushSavedHealthSettingsToRing() {
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        if (prefs == null) {
            return;
        }
        final String[] healthKeys = new String[]{
                DeviceSettingsPreferenceConst.PREF_HEARTRATE_MEASUREMENT_INTERVAL,
                DeviceSettingsPreferenceConst.PREF_SPO2_ALL_DAY_MONITORING,
                DeviceSettingsPreferenceConst.PREF_HEARTRATE_STRESS_MONITORING,
                DeviceSettingsPreferenceConst.PREF_HRV_ALL_DAY_MONITORING,
                DeviceSettingsPreferenceConst.PREF_TEMPERATURE_ALL_DAY_MONITORING
        };
        for (String key : healthKeys) {
            if (prefs.contains(key)) {
                onSendConfiguration(key);
            }
        }
        if (ColmiSensorSchedulePrefs.getIntervalMinutes(getDevice(), ColmiSensorSchedulePrefs.Metric.TEMPERATURE) > 0
                && !prefs.contains(DeviceSettingsPreferenceConst.PREF_TEMPERATURE_ALL_DAY_MONITORING)) {
            byte[] tempPrefsPacket = buildPacket(new byte[]{
                    YawellRingConstants.CMD_AUTO_TEMP_PREF, 0x03, YawellRingConstants.PREF_WRITE, 0x01
            });
            LOG.info("Enabling 0x3A ring temperature logging for scheduled temp sync: {}", StringUtils.bytesToHex(tempPrefsPacket));
            sendWrite("tempPreferenceAutoEnable", tempPrefsPacket);
        }
    }

    @Override
    public boolean onCharacteristicChanged(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, byte[] value) {
        if (characteristic != null) {
            ColmiPacketLogger.logRX(getContext(), characteristic.getUuid(), value);
        }
        if (super.onCharacteristicChanged(gatt, characteristic, value)) {
            return true;
        }

        UUID characteristicUUID = characteristic.getUuid();

        LOG.debug("Characteristic {} changed, value: {}", characteristicUUID, StringUtils.bytesToHex(value));

        if (characteristicUUID.equals(YawellRingConstants.CHARACTERISTIC_NOTIFY_V1)) {
            switch (value[0]) {
                case YawellRingConstants.CMD_SET_DATE_TIME:
                    LOG.info("Received set date/time response: {}", StringUtils.bytesToHex(value));
                    YawellRingCapabilities.Snapshot snapshot = YawellRingCapabilities.parseSetDateTimeResponse(value);
                    if (snapshot != null) {
                        YawellRingCapabilities.saveCapabilities(getDevice(), snapshot);
                        getDevice().addDeviceInfo(new GenericItem(
                                "Ring capabilities",
                                YawellRingCapabilities.formatCapabilitySummary(getContext(), getDevice())
                        ));
                        getDevice().sendDeviceUpdateIntent(getContext());
                    }
                    break;
                case 0x3c:
                    LOG.info("Received feature flags (0x3c): {}", StringUtils.bytesToHex(value));
                    YawellRingCapabilities.saveBigDataHrFlag(
                            getDevice(),
                            YawellRingCapabilities.parseBigDataHrFlag0x3c(value)
                    );
                    break;
                case YawellRingConstants.CMD_BUTTON:
                    LOG.info("Received button/wave packet: {}", StringUtils.bytesToHex(value));
                    handleButtonOrWavePacket(value);
                    break;
                case YawellRingConstants.CMD_BATTERY:
                    int levelResponse = value[1];
                    boolean charging = value[2] == 1;
                    LOG.info("Received battery level response: {}% (charging: {})", levelResponse, charging);
                    GBDeviceEventBatteryInfo batteryEvent = createDeviceBatteryInfoEvent(levelResponse, charging);
                    evaluateGBDeviceEvent(batteryEvent);
                    break;
                case YawellRingConstants.CMD_PHONE_NAME:
                    LOG.info("Received phone name response: {}", StringUtils.bytesToHex(value));
                    break;
                case YawellRingConstants.CMD_PREFERENCES:
                    LOG.info("Received user preferences response: {}", StringUtils.bytesToHex(value));
                    break;
                case YawellRingConstants.CMD_SYNC_HEART_RATE:
                    LOG.info("Received HR history sync packet: {}", StringUtils.bytesToHex(value));
                    int hrPacketNr = value[1] & 0xff;
                    if (hrPacketNr == 0xff) {
                        LOG.info("Empty HR history, sync aborted");
                        getDevice().unsetBusyTask();
                        getDevice().sendDeviceUpdateIntent(getContext());
                    } else if (hrPacketNr == 0) {
                        packetsTotalNr = value[2];
                        LOG.info("HR history packet {} out of total {}", hrPacketNr, packetsTotalNr);
                    } else {
                        LOG.info("HR history packet {} out of total {} (data for {}:00-{}:00)", hrPacketNr, packetsTotalNr, hrPacketNr-1, hrPacketNr);
                        Calendar sampleCal = (Calendar) syncingDay.clone();
                        int startValue = hrPacketNr == 1 ? 6 : 2;  // packet 1 contains the sync-from timestamp in bytes 2-5
                        int minutesInPreviousPackets = 0;
                        if (hrPacketNr == 1) {
                            int timestamp = BLETypeConversions.toUint32(value[2], value[3], value[4], value[5]);
                            Date timestampDate = DateTimeUtils.parseTimeStamp(timestamp);
                            LOG.info("Receiving HR history sequence with timestamp {}", DateTimeUtils.formatIso8601UTC(timestampDate));
                        } else {
                            minutesInPreviousPackets = 9 * 5;  // packet 1
                            minutesInPreviousPackets += (hrPacketNr - 2) * 13 * 5;
                        }
                        final List<ColmiHeartRateSample> heartRateSamples = new ArrayList<>(value.length);
                        final Calendar now = Calendar.getInstance();
                        for (int i = startValue; i < value.length - 1; i++) {
                            final int heartRate = value[i] & 0xFF;
                            if (heartRate != 0x00) {
                                // Determine time of day
                                int minuteOfDay = minutesInPreviousPackets + (i - startValue) * 5;
                                sampleCal.set(Calendar.HOUR_OF_DAY, minuteOfDay / 60);
                                sampleCal.set(Calendar.MINUTE, minuteOfDay % 60);
                                sampleCal.set(Calendar.SECOND, 0);
                                if (sampleCal.after(now)) {
                                    // The ring's own per-time-of-day history buffer is not
                                    // reliably zeroed for a slot it has not measured yet -- it
                                    // can hold a leftover non-zero byte from that same clock
                                    // position on a PREVIOUS day, which would otherwise be
                                    // recorded here as if it were a real measurement from the
                                    // future. sampleCal carries the calendar date this sync
                                    // request targeted (syncingDay), with only the time of day
                                    // overwritten above, so this comparison is correct for a
                                    // past day too: sampleCal is then always before "now"
                                    // regardless of the hour, and this branch never fires.
                                    //
                                    // The independently reverse-engineered reference client
                                    // (tahnok/colmi_r02_client, hr.py) works around the same
                                    // firmware behaviour by explicitly zeroing every slot after
                                    // "now" when syncing today. Do the same here, per-sample.
                                    LOG.info("Value {} is {} bpm, but time of day {} is in the future -- skipping, likely stale data from the same slot on a previous day", i, heartRate, formatIso8601(sampleCal));
                                    continue;
                                }
                                LOG.info("Value {} is {} bpm, time of day is {}", i, heartRate, formatIso8601(sampleCal));
                                ColmiHeartRateSample gbSample = new ColmiHeartRateSample();
                                gbSample.setTimestamp(sampleCal.getTimeInMillis());
                                gbSample.setHeartRate(heartRate);
                                heartRateSamples.add(gbSample);
                            }
                        }
                        try (DBHandler db = GBApplication.acquireDB()) {
                            ColmiHeartRateSampleProvider sampleProvider = new ColmiHeartRateSampleProvider(getDevice(), db.getDaoSession());
                            sampleProvider.persistSamples(heartRateSamples, getContext());
                        } catch (Exception e) {
                            LOG.error("Error acquiring database for recording heart rate samples", e);
                        }

                        if (hrPacketNr == packetsTotalNr - 1) {
                            getDevice().unsetBusyTask();
                            getDevice().sendDeviceUpdateIntent(getContext());
                        }
                    }
                    if (syncInProgress && !getDevice().isBusy()) {
                        if (daysAgo < 7) {
                            daysAgo++;
                            fetchHistoryHR();
                        } else {
                            fetchHistoryStress();
                        }
                    }
                    break;
                case YawellRingConstants.CMD_AUTO_HR_PREF:
                    YawellRingPacketHandler.hrIntervalSettings(this, value);
                    break;
                case YawellRingConstants.CMD_MENSTRUAL_PREF:
                    YawellRingPacketHandler.menstrualSettings(getDevice(), getContext(), value);
                    break;
                case YawellRingConstants.CMD_GOALS:
                    YawellRingPacketHandler.goalsSettings(value);
                    break;
                case YawellRingConstants.CMD_AUTO_SPO2_PREF:
                    YawellRingPacketHandler.spo2Settings(this, value);
                    break;
                case YawellRingConstants.CMD_PACKET_SIZE:
                    LOG.info("Received packet size indicator: {} bytes", value[1] & 0xff);
                    break;
                case YawellRingConstants.CMD_AUTO_STRESS_PREF:
                    YawellRingPacketHandler.stressSettings(this, value);
                    break;
                case YawellRingConstants.CMD_AUTO_HRV_PREF:
                    YawellRingPacketHandler.hrvSettings(this, value);
                    break;
                case YawellRingConstants.CMD_AUTO_TEMP_PREF:
                    if (value[1] == 0x03) {  // so far always observed to be 0x03
                        YawellRingPacketHandler.tempSettings(this, value);
                    }
                    break;
                case YawellRingConstants.CMD_SYNC_STRESS:
                    YawellRingPacketHandler.historicalStress(getDevice(), getContext(), value);
                    if (syncInProgress && !getDevice().isBusy()) {
                        fetchHistorySpo2();
                    }
                    break;
                case YawellRingConstants.CMD_SYNC_ACTIVITY:
                    YawellRingPacketHandler.historicalActivity(getDevice(), getContext(), value);
                    if (syncInProgress && !getDevice().isBusy()) {
                        if (daysAgo < 7) {
                            daysAgo++;
                            fetchHistoryActivity();
                        } else {
                            daysAgo = 0;
                            fetchHistoryHR();
                        }
                    }
                    break;
                case YawellRingConstants.CMD_SYNC_HRV:
                    awaitingHrvResponse = false;
                    getDevice().setBusyTask(R.string.busy_task_fetch_hrv_data, getContext());
                    YawellRingPacketHandler.historicalHRV(getDevice(), getContext(), value, daysAgo);
                    if (!getDevice().isBusy()) {
                        if (daysAgo < 6) {
                            daysAgo++;
                            fetchHistoryHRV();
                        } else {
                            maybeFetchTemperatureOrFinish();
                        }
                    } else {
                        armSyncTimeout();
                    }
                    break;
                case YawellRingConstants.CMD_FIND_DEVICE:
                    LOG.info("Received find device response: {}", StringUtils.bytesToHex(value));
                    break;
                case YawellRingConstants.CMD_MANUAL_HEART_RATE:
                    YawellRingPacketHandler.liveHeartRate(getDevice(), getContext(), value);
                    onManualMeasurePacketForAutoQuery(value);
                    break;
                case YawellRingConstants.CMD_REALTIME_HEART_RATE:
                    YawellRingPacketHandler.realtimeHeartRate(getDevice(), getContext(), liveActivityContext, value);

                    // The realtime measurement has a timeout of 60 seconds.
                    // Send a "continue" command every 30 packets (= every 30 seconds)
                    liveActivityContext.setRealtimeHrmPacketCount((liveActivityContext.getRealtimeHrmPacketCount()+1) % 30);

                    if(liveActivityContext.isRealtimeHrm() && liveActivityContext.getRealtimeHrmPacketCount() == 0) {
                        byte[] measureHeartRatePacket = buildPacket(new byte[]{YawellRingConstants.CMD_REALTIME_HEART_RATE, 0x03});
                        LOG.info("Continue realtime HRM request sent: {}", StringUtils.bytesToHex(measureHeartRatePacket));
                        sendWrite("continueRealtimeHRMRequest", measureHeartRatePacket);
                    }

                    break;
                case YawellRingConstants.CMD_NOTIFICATION:
                    switch (value[1]) {
                        case YawellRingConstants.NOTIFICATION_NEW_HR_DATA:
                            LOG.info("Received notification from ring that new HR data is available to sync");
                            triggerBackgroundMetricRefresh(false);
                            break;
                        case YawellRingConstants.NOTIFICATION_NEW_SPO2_DATA:
                            LOG.info("Received notification from ring that new SpO2 data is available to sync");
                            triggerBackgroundMetricRefresh(true);
                            break;
                        case YawellRingConstants.NOTIFICATION_NEW_STEPS_DATA:
                            LOG.info("Received notification from ring that new steps data is available to sync");
                            triggerBackgroundMetricRefresh(true);
                            break;
                        case YawellRingConstants.NOTIFICATION_BATTERY_LEVEL:
                            int levelNotif = value[2];
                            charging = value[3] == 1;
                            LOG.info("Received battery level notification: {}% (charging: {})", levelNotif, charging);
                            GBDeviceEventBatteryInfo batteryNotifEvent = createDeviceBatteryInfoEvent(levelNotif, charging);
                            evaluateGBDeviceEvent(batteryNotifEvent);
                            break;
                        case YawellRingConstants.NOTIFICATION_LIVE_ACTIVITY:
                            YawellRingPacketHandler.liveActivity(getDevice(), getContext(), liveActivityContext, value);
                            break;
                        default:
                            LOG.info("Received unrecognized notification: {}", StringUtils.bytesToHex(value));
                            break;
                    }
                    break;
                case YawellRingConstants.CMD_RAW_SENSOR: {
                    long sampleNow = System.currentTimeMillis();
                    lastRawPacketReceivedMs = sampleNow;
                    int subtype = value.length >= 2 ? (value[1] & 0xff) : -1;
                    if (!wantAccelPoll()) {
                        accelPollPending = false;
                        backgroundTasksHandler.removeCallbacks(rawAccelPollFallbackRunnable);
                        accelStreamActive = false;
                        // Ignore a single trailing 0xA1 0x03 response shortly after our own poll.
                        boolean likelyUnsolicitedStream = isRawStreamDirty()
                                || (sampleNow - lastAccelPollSentMs > 1500L);
                        if (likelyUnsolicitedStream && sampleNow - lastRawStopSentMs > RAW_STRAY_STOP_COOLDOWN_MS && isConnected()) {
                            sendRawSensorStop("rawSensorStrayStop", true);
                        }
                        break;
                    }
                    ColmiPacketDecoder.RawAccelSample accel = ColmiPacketDecoder.decodeRawSensor0xA1(value);
                    Intent rawIntent = new Intent(YawellRingConstants.ACTION_COLMI_RAW_SENSOR);
                    rawIntent.putExtra(YawellRingConstants.EXTRA_RAW_SUBTYPE, subtype);
                    rawIntent.putExtra(YawellRingConstants.EXTRA_RAW_HEX, ColmiPacketDecoder.formatHex(value));
                    rawIntent.putExtra(YawellRingConstants.EXTRA_RAW_TIMESTAMP, sampleNow);
                    if (accel != null) {
                        rawIntent.putExtra(YawellRingConstants.EXTRA_RAW_X, accel.getRawX());
                        rawIntent.putExtra(YawellRingConstants.EXTRA_RAW_Y, accel.getRawY());
                        rawIntent.putExtra(YawellRingConstants.EXTRA_RAW_Z, accel.getRawZ());
                        boolean hybridOrSmartWaveSession = isWaveOrHybridClassifierSessionActive()
                                && (gestureClassifier.getState() == ColmiGestureClassifier.State.VERIFYING
                                    || gestureClassifier.getState() == ColmiGestureClassifier.State.ARMED);
                        boolean continuousAccel = (gestureTestModeActive && !waveTestModeActive && !hybridTestModeActive && !labRecordModeActive && !calibrationModeActive)
                                || (!labRecordModeActive && !calibrationModeActive && ColmiGesturePrefs.isEnabled(getDevice()) && ColmiGesturePrefs.usesContinuousAccel(getDevice()));
                        if (calibrationModeActive) {
                            negativeCalibrator.onSample(sampleNow, accel.getGx(), accel.getGy(), accel.getGz());
                            if (sampleNow - lastCalibrationBroadcastMs >= 500L) {
                                lastCalibrationBroadcastMs = sampleNow;
                                broadcastCalibrationStatus(true, null);
                            }
                        } else if (labRecordModeActive) {
                            labSampleCount++;
                            long dt = sampleNow - labRecordStartMs;
                            LAB_LOG.info(String.format(
                                    Locale.US,
                                    "ACC session=%s label=%s dt=%d x=%.4f y=%.4f z=%.4f rx=%d ry=%d rz=%d",
                                    labRecordSessionId,
                                    labRecordLabel,
                                    dt,
                                    accel.getGx(),
                                    accel.getGy(),
                                    accel.getGz(),
                                    accel.getRawX(),
                                    accel.getRawY(),
                                    accel.getRawZ()
                            ));
                        } else if (hybridOrSmartWaveSession || continuousAccel) {
                            boolean allowSpells = !hybridOrSmartWaveSession || isHybridSessionActive();
                            ColmiGestureClassifier.Output gestureOut = gestureClassifier.onSample(
                                    sampleNow,
                                    accel.getGx(),
                                    accel.getGy(),
                                    accel.getGz(),
                                    ColmiGesturePrefs.getSensitivity(getDevice()),
                                    ColmiGesturePrefs.getArmWindowMs(getDevice()),
                                    ColmiGesturePrefs.getCooldownMs(getDevice()),
                                    allowSpells,
                                    ColmiGesturePrefs.getCalibratedProfile(getDevice())
                            );
                            ColmiGestureDispatcher.onClassifierOutput(
                                    getContext(),
                                    getDevice(),
                                    gestureOut,
                                    isAnyGestureTestModeActive(),
                                    sampleNow
                            );
                            if (gestureOut.getEvent() != ColmiGestureClassifier.EventType.NONE) {
                                if (gestureClassifier.getState() == ColmiGestureClassifier.State.ARMED) {
                                    backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                                    backgroundTasksHandler.postDelayed(
                                            hybridWindowTimeoutRunnable,
                                            ColmiGesturePrefs.getArmWindowMs(getDevice()) + 120L
                                    );
                                } else {
                                    backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                                }
                                syncRawSensorStreamState();
                            }
                        }
                    }
                    LocalBroadcastManager.getInstance(getContext()).sendBroadcast(rawIntent);
                    if (subtype == 0x03) {
                        accelPollPending = false;
                        backgroundTasksHandler.removeCallbacks(rawAccelPollFallbackRunnable);
                        scheduleNextAccelPoll(0L);
                    }
                    break;
                }
                default:
                    LOG.info("Received unrecognized packet: {}", StringUtils.bytesToHex(value));
                    break;
            }
        }
        if (characteristicUUID.equals(YawellRingConstants.CHARACTERISTIC_NOTIFY_V2)) {
            // Big data responses can arrive in multiple packets that need to be concatenated
            if (bigDataPacket != null) {
                LOG.debug("Received {} bytes on big data characteristic while waiting for follow-up data", value.length);
                bigDataPacket.rewind();
                ByteBuffer concatenated = ByteBuffer
                        .allocate(bigDataPacket.limit() + value.length)
                        .put(bigDataPacket)
                        .put(value);
                bigDataPacket = concatenated;
                if (bigDataPacket.limit() < bigDataPacketSize + 6) {
                    // If the received data is smaller than the expected packet size (+ 6 bytes header),
                    // wait for the next packet and append it
                    LOG.debug("Big data packet is not complete yet, got {} bytes while expecting {}+6. Waiting for more...", bigDataPacket.limit(), bigDataPacketSize);
                    return true;
                } else {
                    value = bigDataPacket.array();
                    bigDataPacket = null;
                    LOG.debug("Big data packet complete, got {} bytes while expecting {}+6", value.length, bigDataPacketSize);
                }
            }
            switch (value[0]) {
                case YawellRingConstants.CMD_BIG_DATA_V2:
                    int packetLength = BLETypeConversions.toUint16(value[2], value[3]);
                    if (value.length < packetLength + 6) {
                        // If the received packet is smaller than the expected packet size (+ 6 bytes header),
                        // wait for the next packet and append it
                        LOG.debug("Big data packet is not complete yet, got {} bytes while expecting {}+6. Waiting for more...", value.length, packetLength);
                        bigDataPacketSize = packetLength;
                        bigDataPacket = ByteBuffer.wrap(value);
                        return true;
                    }
                    switch (value[1]) {
                        case YawellRingConstants.BIG_DATA_TYPE_TEMPERATURE: {
                            int tempLen = BLETypeConversions.toUint16(value[2], value[3]);
                            int savedTempSamples = YawellRingPacketHandler.historicalTemperature(getDevice(), getContext(), value);
                            if (tempLen >= 50 || savedTempSamples > 0) {
                                YawellRingCapabilities.markTemperatureProbeResult(getDevice(), true);
                            }
                            Intent tempIntent = new Intent(YawellRingConstants.ACTION_COLMI_TEMP_SYNC_RESULT);
                            tempIntent.putExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS, getDevice().getAddress());
                            tempIntent.putExtra(YawellRingConstants.EXTRA_TEMP_SAMPLE_COUNT, savedTempSamples);
                            tempIntent.putExtra(YawellRingConstants.EXTRA_TEMP_PACKET_LEN, tempLen);
                            LocalBroadcastManager.getInstance(getContext()).sendBroadcast(tempIntent);
                            if (syncInProgress) {
                                fetchRecordedDataFinished(true);
                            } else if (standaloneTempSync) {
                                standaloneTempSync = false;
                                getDevice().unsetBusyTask();
                                getDevice().sendDeviceUpdateIntent(getContext());
                                ColmiHealthAlertEvaluator.evaluateAfterSync(getContext(), getDevice());
                                onTemperatureFinishedForAutoQuery();
                            }
                            break;
                        }
                        case YawellRingConstants.BIG_DATA_TYPE_SLEEP:
                            YawellRingPacketHandler.historicalSleep(getDevice(), getContext(), value);

                            if (syncInProgress) {
                                daysAgo = 0;
                                fetchHistoryHRV();
                            }
                            break;
                        case YawellRingConstants.BIG_DATA_TYPE_SPO2:
                            YawellRingPacketHandler.historicalSpo2(getDevice(), getContext(), value);
                            if (syncInProgress) {
                                fetchHistorySleep();
                            }
                            break;
                        case YawellRingConstants.BIG_DATA_TYPE_ALARM:
                            YawellRingPacketHandler.alarmsSettings(getDevice(), getContext(), value);
                            break;
                        case YawellRingConstants.BIG_DATA_TYPE_HEART_RATE:
                            YawellRingPacketHandler.historicalHeartRateBigData(getDevice(), getContext(), value);
                            if (syncInProgress) {
                                getDevice().unsetBusyTask();
                                getDevice().sendDeviceUpdateIntent(getContext());
                                fetchHistoryStress();
                            }
                            break;
                        default:
                            LOG.info("Received unrecognized big data packet: {}", StringUtils.bytesToHex(value));
                            break;
                    }
                    break;
                default:
                    LOG.info("Received unrecognized notify v2 packet: {}", StringUtils.bytesToHex(value));
                    break;
            }
            return true;
        }

        return false;
    }

    @NonNull
    private static GBDeviceEventBatteryInfo createDeviceBatteryInfoEvent(int levelResponse, boolean charging) {
        GBDeviceEventBatteryInfo batteryEvent = new GBDeviceEventBatteryInfo();
        batteryEvent.level = levelResponse;
        batteryEvent.state = charging ? BatteryState.BATTERY_CHARGING : BatteryState.BATTERY_NORMAL;
        return batteryEvent;
    }

    private byte[] buildPacket(byte[] contents) {
        ByteBuffer buffer = ByteBuffer.allocate(16);
        if (contents.length <= 15) {
            buffer.put(contents);
            int checksum = 0;
            for (byte content : contents) {
                checksum = (byte) (checksum + content) & 0xff;
            }
            buffer.put(15, (byte) checksum);
        } else {
            LOG.warn("Packet content too long!");
        }
        return buffer.array();
    }

    private byte[] buildBigDataV2Packet(final byte type, final byte[] payload) {
        ByteBuffer buffer = ByteBuffer.allocate(6 + payload.length);
        buffer.order(ByteOrder.LITTLE_ENDIAN);
        buffer.put(YawellRingConstants.CMD_BIG_DATA_V2);
        buffer.put(type);
        buffer.putShort((short) payload.length);
        buffer.putShort((short) YawellRingPacketHandler.crc16Modbus(payload));
        buffer.put(payload);
        return buffer.array();
    }

    @Override
    public boolean onCharacteristicRead(BluetoothGatt gatt, BluetoothGattCharacteristic characteristic, byte[] value, int status) {
        if (characteristic != null) {
            ColmiPacketLogger.logRead(getContext(), characteristic.getUuid(), status, value);
        }
        return super.onCharacteristicRead(gatt, characteristic, value, status);
    }

    private void sendWrite(String taskName, byte[] contents) {
        TransactionBuilder builder = createTransactionBuilder(taskName);
        BluetoothGattCharacteristic characteristic = getCharacteristic(YawellRingConstants.CHARACTERISTIC_WRITE);
        if (characteristic != null) {
            ColmiPacketLogger.logTX(getContext(), characteristic.getUuid(), contents, taskName);
            builder.write(characteristic, contents);
            builder.queue();
        }
    }

    private void sendCommand(String taskName, byte[] contents) {
        TransactionBuilder builder = createTransactionBuilder(taskName);
        BluetoothGattCharacteristic characteristic = getCharacteristic(YawellRingConstants.CHARACTERISTIC_COMMAND);
        if (characteristic != null) {
            ColmiPacketLogger.logTX(getContext(), characteristic.getUuid(), contents, taskName);
            builder.write(characteristic, contents);
            builder.queue();
        }
    }

    private void requestBatteryInfo() {
        byte[] batteryRequestPacket = buildPacket(new byte[]{YawellRingConstants.CMD_BATTERY});
        LOG.info("Battery request sent: {}", StringUtils.bytesToHex(batteryRequestPacket));
        sendWrite("batteryRequest", batteryRequestPacket);
    }

    private void setPhoneName() {
        byte[] setPhoneNamePacket = buildPacket(new byte[]{
                YawellRingConstants.CMD_PHONE_NAME,
                0x02, // Client major version
                0x0a, // Client minor version
                'G',
                'B'
        });
        LOG.info("Phone name sent: {}", StringUtils.bytesToHex(setPhoneNamePacket));
        sendWrite("phoneNameRequest", setPhoneNamePacket);
    }

    private void setDateTime() {
        Calendar now = GregorianCalendar.getInstance();
        byte[] setDateTimePacket = buildPacket(new byte[]{
                YawellRingConstants.CMD_SET_DATE_TIME,
                Byte.parseByte(String.valueOf(now.get(Calendar.YEAR) % 2000), 16),
                Byte.parseByte(String.valueOf(now.get(Calendar.MONTH) + 1), 16),
                Byte.parseByte(String.valueOf(now.get(Calendar.DAY_OF_MONTH)), 16),
                Byte.parseByte(String.valueOf(now.get(Calendar.HOUR_OF_DAY)), 16),
                Byte.parseByte(String.valueOf(now.get(Calendar.MINUTE)), 16),
                Byte.parseByte(String.valueOf(now.get(Calendar.SECOND)), 16)
        });
        LOG.info("Set date/time request sent: {}", StringUtils.bytesToHex(setDateTimePacket));
        sendWrite("dateTimeRequest", setDateTimePacket);
    }

    @Override
    public void onSetTime() {
        setDateTime();
    }

    @Override
    public void onSetHeartRateMeasurementInterval(int seconds) {
        if (!isInitialized()) {
            return;
        }
        sendHeartRateIntervalPreference(seconds);
    }

    private void sendHeartRateIntervalPreference(long hrIntervalSecs) {
        byte[] hrIntervalPacket = buildPacket(YawellRingPacketHandler.encodeHeartRateIntervalPayload(hrIntervalSecs));
        LOG.info("HR interval preference request sent: {}", StringUtils.bytesToHex(hrIntervalPacket));
        sendWrite("hrIntervalPreferenceRequest", hrIntervalPacket);
    }

    @Override
    public void onSendConfiguration(String config) {
        final Prefs prefs = getDevicePrefs();
        switch (config) {
            case SettingsActivity.PREF_UNIT_DISTANCE:
                setUserPreferences();
                break;
            case DeviceSettingsPreferenceConst.PREF_HEARTRATE_MEASUREMENT_INTERVAL:
                sendHeartRateIntervalPreference(
                        prefs.getLong(DeviceSettingsPreferenceConst.PREF_HEARTRATE_MEASUREMENT_INTERVAL, 0)
                );
                break;
            case DeviceSettingsPreferenceConst.PREF_SPO2_ALL_DAY_MONITORING:
                final boolean spo2Enabled = prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_SPO2_ALL_DAY_MONITORING, false);
                byte[] spo2PrefsPacket = buildPacket(new byte[]{YawellRingConstants.CMD_AUTO_SPO2_PREF, YawellRingConstants.PREF_WRITE, (byte) (spo2Enabled ? 0x01 : 0x00)});
                LOG.info("SpO2 preference request sent: {}", StringUtils.bytesToHex(spo2PrefsPacket));
                sendWrite("spo2PreferenceRequest", spo2PrefsPacket);
                break;
            case DeviceSettingsPreferenceConst.PREF_HEARTRATE_STRESS_MONITORING:
                final boolean stressEnabled = prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_HEARTRATE_STRESS_MONITORING, false);
                byte[] stressPrefsPacket = buildPacket(new byte[]{YawellRingConstants.CMD_AUTO_STRESS_PREF, YawellRingConstants.PREF_WRITE, (byte) (stressEnabled ? 0x01 : 0x00)});
                LOG.info("Stress preference request sent: {}", StringUtils.bytesToHex(stressPrefsPacket));
                sendWrite("stressPreferenceRequest", stressPrefsPacket);
                break;
            case DeviceSettingsPreferenceConst.PREF_HRV_ALL_DAY_MONITORING:
                final boolean hrvEnabled = prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_HRV_ALL_DAY_MONITORING, false);
                byte[] hrvPrefsPacket = buildPacket(new byte[]{YawellRingConstants.CMD_AUTO_HRV_PREF, YawellRingConstants.PREF_WRITE, (byte) (hrvEnabled ? 0x01 : 0x00)});
                LOG.info("HRV preference request sent: {}", StringUtils.bytesToHex(hrvPrefsPacket));
                sendWrite("hrvPreferenceRequest", hrvPrefsPacket);
                break;
            case DeviceSettingsPreferenceConst.PREF_TEMPERATURE_ALL_DAY_MONITORING:
                final boolean tempEnabled = prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_TEMPERATURE_ALL_DAY_MONITORING, false);
                byte[] tempPrefsPacket = buildPacket(new byte[]{YawellRingConstants.CMD_AUTO_TEMP_PREF, 0x03, YawellRingConstants.PREF_WRITE, (byte) (tempEnabled ? 0x01 : 0x00)});
                LOG.info("Temperature preference request sent: {}", StringUtils.bytesToHex(tempPrefsPacket));
                sendWrite("tempPreferenceRequest", tempPrefsPacket);
                break;
            case ColmiSensorSchedulePrefs.PREF_QUERY_TEMP_MINUTES:
                if (ColmiSensorSchedulePrefs.getIntervalMinutes(getDevice(), ColmiSensorSchedulePrefs.Metric.TEMPERATURE) > 0) {
                    byte[] enableTempPacket = buildPacket(new byte[]{
                            YawellRingConstants.CMD_AUTO_TEMP_PREF, 0x03, YawellRingConstants.PREF_WRITE, 0x01
                    });
                    sendWrite("tempPreferenceAutoEnable", enableTempPacket);
                }
                // fall through
            case ColmiSensorSchedulePrefs.PREF_QUERY_HR_MINUTES:
            case ColmiSensorSchedulePrefs.PREF_QUERY_SPO2_MINUTES:
            case ColmiSensorSchedulePrefs.PREF_QUERY_STRESS_MINUTES:
            case ColmiSensorSchedulePrefs.PREF_QUERY_HRV_MINUTES:
                scheduleNextAutoQueryTick();
                enqueueDueAutoQueriesIfIdle();
                break;
            case ColmiGesturePrefs.PREF_GESTURES_ENABLED:
            case ColmiGesturePrefs.PREF_GESTURE_MODE:
                // Post to main looper so AndroidX OnPreferenceChangeListener finishes persisting the
                // new preference into SharedPreferences before syncRawSensorStreamState() reads it.
                gestureClassifier.reset();
                backgroundTasksHandler.post(this::syncRawSensorStreamState);
                break;
            case DeviceSettingsPreferenceConst.PREF_DISPLAY_ENABLED:
            case DeviceSettingsPreferenceConst.PREF_WEARLOCATION:
            case DeviceSettingsPreferenceConst.PREF_SCREEN_BRIGHTNESS:
            case DeviceSettingsPreferenceConst.PREF_DISPLAY_ENABLED_ALL_DAY:
            case DeviceSettingsPreferenceConst.PREF_DISPLAY_ON_START:
            case DeviceSettingsPreferenceConst.PREF_DISPLAY_ON_END:
                final boolean displayEnabled = prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_DISPLAY_ENABLED, false);
                final String wearLocation = prefs.getString(DeviceSettingsPreferenceConst.PREF_WEARLOCATION, "left");
                int brightness = prefs.getInt(DeviceSettingsPreferenceConst.PREF_SCREEN_BRIGHTNESS, 2);
                if (brightness < 0 || brightness > 4) brightness = 2;
                final boolean displayEnabledAllDay = prefs.getBoolean(DeviceSettingsPreferenceConst.PREF_DISPLAY_ENABLED_ALL_DAY, false);
                final String displayOnStart = prefs.getString(DeviceSettingsPreferenceConst.PREF_DISPLAY_ON_START, "07:00");
                final int displayOnStartHour = Integer.parseInt(displayOnStart.split(":")[0]);
                final int displayOnStartMin = Integer.parseInt(displayOnStart.split(":")[1]);
                final String displayOnEnd = prefs.getString(DeviceSettingsPreferenceConst.PREF_DISPLAY_ON_END, "22:00");
                final int displayOnEndHour = Integer.parseInt(displayOnEnd.split(":")[0]);
                final int displayOnEndMin = Integer.parseInt(displayOnEnd.split(":")[1]);
                byte[] displayPrefsPacket = buildPacket(new byte[]{
                    YawellRingConstants.CMD_DISPLAY_PREF,
                    0x04,
                    (byte) (displayEnabled ? 0x01 : 0x02),
                    (byte) (Objects.equals(wearLocation, "left") ? 0x01 : 0x02),
                    (byte) (brightness + 1),
                    0x05,
                    (byte) (displayEnabledAllDay ? 0x02 : 0x01),
                    (byte) displayOnStartHour,
                    (byte) displayOnStartMin,
                    (byte) displayOnEndHour,
                    (byte) displayOnEndMin
                });
                LOG.info("Display preferences request sent: {}", StringUtils.bytesToHex(displayPrefsPacket));
                sendWrite("displayPreferencesRequest", displayPrefsPacket);
                break;
        }
    }

    private void setUserPreferences() {
        final ActivityUser user = new ActivityUser();
        final DistanceUnit distanceUnit = GBApplication.getPrefs().getDistanceUnit();
        byte userGender;
        switch (user.getGender()) {
            case ActivityUser.GENDER_FEMALE:
                userGender = 0x01;
                break;
            case ActivityUser.GENDER_MALE:
                userGender = 0x00;
                break;
            default:
                userGender = 0x02;
                break;
        }
        byte[] userPrefsPacket = buildPacket(new byte[]{
                YawellRingConstants.CMD_PREFERENCES,
                YawellRingConstants.PREF_WRITE,
                0x00,  // 24h format, 0x01 is 12h format
                (byte) (distanceUnit == DistanceUnit.METRIC ? 0x00 : 0x01),
                userGender,
                (byte) user.getAge(),
                (byte) user.getHeightCm(),
                (byte) user.getWeightKg(),
                0x00,  // systolic blood pressure (e.g. 120)
                0x00,  // diastolic blood pressure (e.g. 90)
                0x00  // heart rate value warning threshold: (e.g. 160)
        });
        LOG.info("User preferences request sent: {}", StringUtils.bytesToHex(userPrefsPacket));
        sendWrite("userPreferenceRequest", userPrefsPacket);
    }

    private void requestSettingsFromRing() {
        byte[] request = buildPacket(new byte[]{YawellRingConstants.CMD_AUTO_HR_PREF, YawellRingConstants.PREF_READ});
        LOG.info("Request HR measurement interval from ring: {}", StringUtils.bytesToHex(request));
        sendWrite("hrIntervalRequest", request);
        request = buildPacket(new byte[]{YawellRingConstants.CMD_AUTO_STRESS_PREF, YawellRingConstants.PREF_READ});
        LOG.info("Request stress measurement setting from ring: {}", StringUtils.bytesToHex(request));
        sendWrite("stressSettingRequest", request);
        request = buildPacket(new byte[]{YawellRingConstants.CMD_AUTO_SPO2_PREF, YawellRingConstants.PREF_READ});
        LOG.info("Request SpO2 measurement setting from ring: {}", StringUtils.bytesToHex(request));
        sendWrite("spo2SettingRequest", request);
        request = buildPacket(new byte[]{YawellRingConstants.CMD_AUTO_HRV_PREF, YawellRingConstants.PREF_READ});
        LOG.info("Request HRV measurement setting from ring: {}", StringUtils.bytesToHex(request));
        sendWrite("hrvSettingRequest", request);
        request = buildPacket(new byte[]{YawellRingConstants.CMD_AUTO_TEMP_PREF, 0x03, YawellRingConstants.PREF_READ});
        LOG.info("Request temperature measurement setting from ring: {}", StringUtils.bytesToHex(request));
        sendWrite("tempSettingRequest", request);
        request = buildPacket(new byte[]{YawellRingConstants.CMD_GOALS, YawellRingConstants.PREF_READ});
        LOG.info("Request goals from ring: {}", StringUtils.bytesToHex(request));
        sendWrite("goalsSettingRequest", request);
    }

    @Override
    public void onPowerOff() {
        byte[] poweroffPacket = buildPacket(new byte[]{YawellRingConstants.CMD_POWER_OFF, 0x01});
        LOG.info("Poweroff request sent: {}", StringUtils.bytesToHex(poweroffPacket));
        sendWrite("poweroffRequest", poweroffPacket);
    }

    @Override
    public void onFactoryReset() {
        byte[] resetPacket = buildPacket(new byte[]{YawellRingConstants.CMD_FACTORY_RESET, 0x66, 0x66});
        LOG.info("Factory reset request sent: {}", StringUtils.bytesToHex(resetPacket));
        sendWrite("resetRequest", resetPacket);
    }

    @Override
    public void onFindDevice(boolean start) {
        if (!start) return;

        byte[] findDevicePacket = buildPacket(new byte[]{YawellRingConstants.CMD_FIND_DEVICE, 0x55, (byte) 0xAA});
        LOG.info("Find device request sent: {}", StringUtils.bytesToHex(findDevicePacket));
        sendWrite("findDeviceRequest", findDevicePacket);
    }

    @Override
    public void onNotification(NotificationSpec notificationSpec) {
        if (!getCoordinator().supportsAppNotifications(getDevice())) return;

        String from = notificationSpec.getSender() != null ? notificationSpec.getSender() : notificationSpec.getTitle();
        String text = StringUtils.join(":", from, notificationSpec.getBody()).toString();
        // The firmware only buzzes once per message, so repeat it to make it noticeable
        int count = getDevicePrefs().getInt(YawellRingConstants.PREF_NOTIFICATION_VIBRATION_COUNT, 3);

        // The device has no screen, so each repeat is just another buzz. Send them as separate
        // transactions instead of sleeping in one, so that other BLE traffic is not blocked.
        for (int i = 0; i < count; i++) {
            backgroundTasksHandler.postDelayed(() -> {
                sendPushMessage(YawellRingConstants.PUSH_TYPE_SMS, "pushNotification", text);
            }, i * 1000L);
        }
    }

    @Override
    public void onSetCallState(CallSpec callSpec) {
        if (!getCoordinator().supportsPhoneCalls(getDevice())) return;

        byte type;
        switch (callSpec.getCommand()) {
            case CallSpec.CALL_INCOMING:
                type = YawellRingConstants.PUSH_TYPE_CALL_INCOMING;
                break;
            case CallSpec.CALL_ACCEPT:
            case CallSpec.CALL_REJECT:
            case CallSpec.CALL_START:
            case CallSpec.CALL_END:
                type = YawellRingConstants.PUSH_TYPE_CALL_STOP;
                break;
            default:
                return;
        }

        String caller = callSpec.getName() != null ? callSpec.getName() : callSpec.getNumber();
        sendPushMessage(type, "pushCallState", caller);
    }

    private void handleButtonOrWavePacket(byte[] value) {
        int sub = value.length >= 2 ? (value[1] & 0xFF) : -1;
        if (sub == (YawellRingConstants.BUTTON_SUB_ACK & 0xFF)) {
            LOG.info("Wave gesture setting ACK (0x02 0x00)");
            return;
        }
        if (sub == (YawellRingConstants.BUTTON_SUB_WAVE_DETECTED & 0xFF) && wantWaveGesture()) {
            long now = System.currentTimeMillis();
            if (calibrationModeActive) {
                negativeCalibrator.onWavePulse(now);
                broadcastCalibrationStatus(true, null);
                return;
            }
            if (labRecordModeActive) {
                labWaveCount++;
                long dt = now - labRecordStartMs;
                LAB_LOG.info("WAVE session={} label={} dt={} count={}", labRecordSessionId, labRecordLabel, dt, labWaveCount);
                Intent labWave = new Intent(YawellRingConstants.ACTION_COLMI_GESTURE_EVENT);
                labWave.putExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS, getDevice().getAddress());
                labWave.putExtra(YawellRingConstants.EXTRA_GESTURE_EVENT, "LAB_WAVE");
                labWave.putExtra(YawellRingConstants.EXTRA_GESTURE_STATE, "RECORDING");
                labWave.putExtra(YawellRingConstants.EXTRA_GESTURE_TYPE, labRecordLabel);
                labWave.putExtra(YawellRingConstants.EXTRA_GESTURE_DYN_G, 1.0);
                labWave.putExtra(YawellRingConstants.EXTRA_GESTURE_ACTION_SUMMARY, "0x02 wave #" + labWaveCount + " @ " + dt + "ms");
                labWave.putExtra(YawellRingConstants.EXTRA_RAW_TIMESTAMP, now);
                LocalBroadcastManager.getInstance(getContext()).sendBroadcast(labWave);
                return;
            }
            boolean hybridActive = isHybridSessionActive();
            long armWindowMs = ColmiGesturePrefs.getArmWindowMs(getDevice());
            ColmiGestureClassifier.Output gestureOut = gestureClassifier.onWavePulse(
                    now,
                    armWindowMs,
                    ColmiGesturePrefs.getCooldownMs(getDevice()),
                    hybridActive,
                    true
            );
            ColmiGestureDispatcher.onClassifierOutput(
                    getContext(),
                    getDevice(),
                    gestureOut,
                    isAnyGestureTestModeActive(),
                    now
            );
            if (gestureOut.getEvent() == ColmiGestureClassifier.EventType.VERIFY_STARTED) {
                backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                backgroundTasksHandler.postDelayed(hybridWindowTimeoutRunnable, ColmiGestureClassifier.VERIFY_WINDOW_MS + 120L);
                syncRawSensorStreamState();
            } else if (hybridActive && gestureOut.getEvent() == ColmiGestureClassifier.EventType.ARMED) {
                backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                backgroundTasksHandler.postDelayed(hybridWindowTimeoutRunnable, armWindowMs + 120L);
                syncRawSensorStreamState();
            }
            return;
        }
        handleButtonEvent();
    }

    private void handleButtonEvent() {

        // If disabled we return from function immediately
        Prefs prefs = new Prefs(GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()));
        if (!prefs.getBoolean(YawellRingConstants.PREF_BUTTON_ACTION_ENABLE, false)) {
            return;
        }

        int buttonPressMaxDelay = prefs.getInt(YawellRingConstants.PREF_BUTTON_ACTION_PRESS_MAX_INTERVAL, 2000);
        int requiredButtonPressCount = prefs.getInt(YawellRingConstants.PREF_BUTTON_ACTION_PRESS_COUNT, 0);

        if (requiredButtonPressCount > 0) {
            long timeSinceLastPress = System.currentTimeMillis() - currentButtonPressTime;

            if ((currentButtonPressTime == 0) || (timeSinceLastPress < buttonPressMaxDelay)) {
                currentButtonPressCount++;
            } else {
                currentButtonPressCount = 1;
                currentButtonActionId = 0;
            }
            if (buttonActionTimer != null){
                buttonActionTimer.cancel();
            }

            currentButtonPressTime = System.currentTimeMillis();
            if (currentButtonPressCount == requiredButtonPressCount) {
                currentButtonTimerActivationTime = currentButtonPressTime;
                LOG.info("Activating button timer");
                buttonActionTimer = new Timer("Button Action Timer");
                buttonActionTimer.schedule(new TimerTask() {
                    @Override
                    public void run() {
                        processButtonAction();
                        buttonActionTimer.cancel();
                    }
                }, buttonPressMaxDelay, buttonPressMaxDelay);

                currentButtonActionId++;
                currentButtonPressCount = 0;
            }
        }
    }

    private void processButtonAction() {
        if (currentButtonTimerActivationTime != currentButtonPressTime) {
            return;
        }
        //handle user events settings. 0 is long press, rest are button_id 1-3
        switch (currentButtonActionId) {
            case 0:
                executeButtonAction("button_long_press_action_selection");
                break;
            case 1:
                executeButtonAction("button_single_press_action_selection");
                break;
            case 2:
                executeButtonAction("button_double_press_action_selection");
                break;
            case 3:
                executeButtonAction("button_triple_press_action_selection");
                break;
            default:
                break;
        }

        currentButtonActionId = 0;
        currentButtonPressCount = 0;
        currentButtonPressTime = System.currentTimeMillis();
    }

    private void executeButtonAction(String buttonKey) {
        String buttonPreference = getDevicePrefs().getString(buttonKey, YawellRingConstants.PREF_BUTTON_ACTION_SELECTION_OFF);

        if (buttonPreference.equals(YawellRingConstants.PREF_BUTTON_ACTION_SELECTION_OFF)) {
            return;
        }
        if (getDevicePrefs().getBoolean(YawellRingConstants.PREF_BUTTON_ACTION_VIBRATE, false)) {
            vibrateOnce();
        }
        switch (buttonPreference) {
            case YawellRingConstants.PREF_BUTTON_ACTION_SELECTION_BROADCAST:
                sendSystemBroadcastWithButtonId();
                break;
            case YawellRingConstants.PREF_BUTTON_ACTION_SELECTION_FITNESS_APP_START:
                OpenTracksController.startRecording(this.getContext());
                break;
            case YawellRingConstants.PREF_BUTTON_ACTION_SELECTION_FITNESS_APP_STOP:
                OpenTracksController.stopRecording(this.getContext());
                break;
            case YawellRingConstants.PREF_BUTTON_ACTION_SELECTION_FITNESS_APP_TOGGLE:
                OpenTracksController.toggleRecording(this.getContext());
                break;
            default:
                handleMediaButton(buttonPreference);
        }
    }

    private void vibrateOnce() {
        sendPushMessage(YawellRingConstants.PUSH_TYPE_SMS, "vibrateOne", "Vibrate");
    }

    private void sendPushMessage(byte type, String taskName, String text) {
        BluetoothGattCharacteristic characteristic = getCharacteristic(YawellRingConstants.CHARACTERISTIC_WRITE);
        if (characteristic == null) return;
        TransactionBuilder builder = createTransactionBuilder(taskName);
        writePushMessage(builder, characteristic, type, text);
        builder.queue();
    }

    private void sendSystemBroadcastWithButtonId() {
        Prefs prefs = new Prefs(GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress()));
        String requiredButtonPressMessage = prefs.getString(YawellRingConstants.PREF_BUTTON_ACTION_BROADCAST,
                this.getContext().getString(R.string.mi2_prefs_button_press_broadcast_default_value));
        Intent in = new Intent();
        in.setAction(requiredButtonPressMessage);
        in.putExtra("button_id", currentButtonActionId);
        LOG.info("Sending " + requiredButtonPressMessage + " with button_id " + currentButtonActionId);
        this.getContext().getApplicationContext().sendBroadcast(in);
    }

    private void handleMediaButton(String mediaAction) {
        if (mediaAction.equals(YawellRingConstants.PREF_BUTTON_ACTION_SELECTION_OFF)) {
            return;
        }
        GBDeviceEventMusicControl deviceEventMusicControl = new GBDeviceEventMusicControl();
        deviceEventMusicControl.event = GBDeviceEventMusicControl.Event.valueOf(mediaAction);
        evaluateGBDeviceEvent(deviceEventMusicControl);
    }

    /**
     * A push message is split into chunks of 11 bytes of UTF-8 text, each sent as
     * {CMD_PUSH_MESSAGE, type, total chunks, chunk index (1-based), text...}.
     */
    private void writePushMessage(TransactionBuilder builder, BluetoothGattCharacteristic characteristic, byte type, String text) {
        byte[] textBytes = StringUtils.truncateToBytes(text, YawellRingConstants.PUSH_CHUNK_SIZE * YawellRingConstants.PUSH_MAX_CHUNKS);
        int chunks = Math.max(1, (textBytes.length + YawellRingConstants.PUSH_CHUNK_SIZE - 1) / YawellRingConstants.PUSH_CHUNK_SIZE);
        for (int i = 0; i < chunks; i++) {
            int start = i * YawellRingConstants.PUSH_CHUNK_SIZE;
            int length = Math.min(YawellRingConstants.PUSH_CHUNK_SIZE, textBytes.length - start);
            ByteBuffer contents = ByteBuffer.allocate(4 + length);
            contents.put(YawellRingConstants.CMD_PUSH_MESSAGE);
            contents.put(type);
            contents.put((byte) chunks);
            contents.put((byte) (i + 1));
            contents.put(textBytes, start, length);
            byte[] packet = buildPacket(contents.array());
            LOG.debug("Push message chunk sent: {}", StringUtils.bytesToHex(packet));
            builder.write(characteristic, packet);
        }
    }

    @Override
    public void onHeartRateTest() {
        byte[] measureHeartRatePacket = buildPacket(new byte[]{YawellRingConstants.CMD_MANUAL_HEART_RATE, 0x01, 0x01});
        LOG.info("Measure HR request sent: {}", StringUtils.bytesToHex(measureHeartRatePacket));
        sendWrite("measureHRRequest", measureHeartRatePacket);
    }

    @Override
    public void onTestNewFunction(@Nullable Bundle options) {
        if (options == null) {
            return;
        }
        String action = options.getString(YawellRingConstants.EXTRA_TEST_ACTION);
        if (action == null) {
            return;
        }
        switch (action) {
            case YawellRingConstants.TEST_ACTION_MEASURE_START: {
                int type = options.getInt(YawellRingConstants.EXTRA_MEASURE_TYPE, YawellRingConstants.MEASURE_TYPE_HEART_RATE);
                byte[] pkt = buildPacket(new byte[]{YawellRingConstants.CMD_MANUAL_HEART_RATE, (byte) type, 0x01});
                LOG.info("Starting manual measurement type=0x{}: {}", Integer.toHexString(type), StringUtils.bytesToHex(pkt));
                sendWrite("measureStart_" + type, pkt);
                break;
            }
            case YawellRingConstants.TEST_ACTION_MEASURE_STOP: {
                int type = options.getInt(YawellRingConstants.EXTRA_MEASURE_TYPE, YawellRingConstants.MEASURE_TYPE_HEART_RATE);
                byte[] pkt = buildPacket(new byte[]{YawellRingConstants.CMD_MANUAL_MEASURE_STOP, (byte) type, 0x00, 0x00});
                LOG.info("Stopping manual measurement type=0x{}: {}", Integer.toHexString(type), StringUtils.bytesToHex(pkt));
                sendWrite("measureStop_" + type, pkt);
                break;
            }
            case YawellRingConstants.TEST_ACTION_MENSTRUAL_READ: {
                byte[] pkt = buildPacket(new byte[]{YawellRingConstants.CMD_MENSTRUAL_PREF, YawellRingConstants.PREF_READ});
                LOG.info("Reading 0x2B menstrual reminder settings: {}", StringUtils.bytesToHex(pkt));
                sendWrite("menstrualRead", pkt);
                break;
            }
            case YawellRingConstants.TEST_ACTION_MENSTRUAL_WRITE: {
                byte[] payload = YawellRingPacketHandler.encodeMenstrualSettingsPayload(
                        options.getBoolean("enabled", false),
                        options.getInt("periodDays", 5),
                        options.getInt("cycleDays", 28),
                        options.getInt("daysUntilNext", 14),
                        options.getBoolean("alarmEnabled", false),
                        2,
                        1,
                        options.getInt("alarmHour", 9),
                        options.getInt("alarmMinute", 0)
                );
                byte[] pkt = buildPacket(payload);
                LOG.info("Writing 0x2B menstrual reminder settings: {}", StringUtils.bytesToHex(pkt));
                sendWrite("menstrualWrite", pkt);
                break;
            }
            case YawellRingConstants.TEST_ACTION_TEMP_SYNC: {
                standaloneTempSync = true;
                awaitingTempProbeResponse = true;
                fetchTemperature();
                armSyncTimeoutMs(8000L);
                break;
            }
            case YawellRingConstants.TEST_ACTION_RAW_SENSOR_START: {
                rawSensorViewerActive = true;
                armRawStreamWatchdog();
                syncRawSensorStreamState();
                break;
            }
            case YawellRingConstants.TEST_ACTION_RAW_SENSOR_STOP: {
                rawSensorViewerActive = false;
                disarmRawStreamWatchdogIfUnneeded();
                if (!wantRawSensorStream()) {
                    accelStreamActive = false;
                    sendRawSensorStop("rawSensorStop", true);
                } else {
                    syncRawSensorStreamState();
                }
                break;
            }
            case YawellRingConstants.TEST_ACTION_GESTURE_TEST_START: {
                waveTestModeActive = false;
                hybridTestModeActive = false;
                gestureTestModeActive = true;
                gestureClassifier.reset();
                backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                armRawStreamWatchdog();
                syncRawSensorStreamState();
                break;
            }
            case YawellRingConstants.TEST_ACTION_GESTURE_TEST_STOP: {
                gestureTestModeActive = false;
                gestureClassifier.reset();
                backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                disarmRawStreamWatchdogIfUnneeded();
                syncRawSensorStreamState();
                break;
            }
            case YawellRingConstants.TEST_ACTION_WAVE_TEST_START: {
                gestureTestModeActive = false;
                hybridTestModeActive = false;
                waveTestModeActive = true;
                gestureClassifier.reset();
                backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                armRawStreamWatchdog();
                syncRawSensorStreamState();
                break;
            }
            case YawellRingConstants.TEST_ACTION_WAVE_TEST_STOP: {
                waveTestModeActive = false;
                gestureClassifier.reset();
                backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                disarmRawStreamWatchdogIfUnneeded();
                syncRawSensorStreamState();
                break;
            }
            case YawellRingConstants.TEST_ACTION_HYBRID_TEST_START: {
                gestureTestModeActive = false;
                waveTestModeActive = false;
                labRecordModeActive = false;
                hybridTestModeActive = true;
                gestureClassifier.reset();
                backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                armRawStreamWatchdog();
                syncRawSensorStreamState();
                break;
            }
            case YawellRingConstants.TEST_ACTION_HYBRID_TEST_STOP: {
                hybridTestModeActive = false;
                gestureClassifier.reset();
                backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                disarmRawStreamWatchdogIfUnneeded();
                syncRawSensorStreamState();
                break;
            }
            case YawellRingConstants.TEST_ACTION_LAB_RECORD_START: {
                gestureTestModeActive = false;
                waveTestModeActive = false;
                hybridTestModeActive = false;
                labRecordLabel = options.getString(YawellRingConstants.EXTRA_LAB_LABEL, "unlabeled");
                labRecordSessionId = options.getString(YawellRingConstants.EXTRA_LAB_SESSION_ID, String.valueOf(System.currentTimeMillis()));
                labRecordStartMs = System.currentTimeMillis();
                labSampleCount = 0;
                labWaveCount = 0;
                labRecordModeActive = true;
                gestureClassifier.reset();
                backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                LAB_LOG.info("START session={} label={}", labRecordSessionId, labRecordLabel);
                armRawStreamWatchdog();
                syncRawSensorStreamState();
                break;
            }
            case YawellRingConstants.TEST_ACTION_LAB_RECORD_STOP: {
                if (labRecordModeActive) {
                    long durMs = System.currentTimeMillis() - labRecordStartMs;
                    LAB_LOG.info("STOP session={} label={} samples={} waves={} durMs={}",
                            labRecordSessionId, labRecordLabel, labSampleCount, labWaveCount, durMs);
                }
                labRecordModeActive = false;
                gestureClassifier.reset();
                backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                disarmRawStreamWatchdogIfUnneeded();
                syncRawSensorStreamState();
                break;
            }
            case YawellRingConstants.TEST_ACTION_CALIBRATION_START: {
                gestureTestModeActive = false;
                waveTestModeActive = false;
                hybridTestModeActive = false;
                labRecordModeActive = false;
                String initialTag = options.getString(YawellRingConstants.EXTRA_CALIBRATION_TAG, "General Everyday");
                negativeCalibrator = new ColmiNegativeCalibrator(ColmiGesturePrefs.getSensitivity(getDevice()));
                negativeCalibrator.reset(System.currentTimeMillis(), initialTag);
                calibrationModeActive = true;
                lastCalibrationBroadcastMs = 0L;
                gestureClassifier.reset();
                backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                disarmRawStreamWatchdogIfUnneeded();
                syncRawSensorStreamState();
                broadcastCalibrationStatus(true, null);
                break;
            }
            case YawellRingConstants.TEST_ACTION_CALIBRATION_TAG: {
                if (calibrationModeActive) {
                    String tag = options.getString(YawellRingConstants.EXTRA_CALIBRATION_TAG, "General Everyday");
                    negativeCalibrator.setActivityTag(tag);
                    broadcastCalibrationStatus(true, null);
                }
                break;
            }
            case YawellRingConstants.TEST_ACTION_CALIBRATION_QUERY: {
                broadcastCalibrationStatus(calibrationModeActive, null);
                break;
            }
            case YawellRingConstants.TEST_ACTION_CALIBRATION_STOP: {
                ColmiNegativeCalibrator.CalibrationReport report = null;
                if (calibrationModeActive) {
                    calibrationModeActive = false;
                    report = negativeCalibrator.analyzeAndRecommend(System.currentTimeMillis());
                    if (report.getSnapshot().getSampleCount() >= 20L) {
                        ColmiGesturePrefs.saveCalibratedProfile(getDevice(), report.getRecommendedProfile());
                    }
                }
                gestureClassifier.reset();
                backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
                syncRawSensorStreamState();
                broadcastCalibrationStatus(false, report);
                break;
            }
            case YawellRingConstants.TEST_ACTION_FORCE_STOP_SENSORS: {
                forceStopAllSensors();
                break;
            }
            case YawellRingConstants.TEST_ACTION_REBOOT_RING: {
                rebootRingToResetSensors();
                break;
            }
            default:
                break;
        }
    }

    @Override
    public void onEnableRealtimeHeartRateMeasurement(boolean enable) {
        if (enable == liveActivityContext.isRealtimeHrm()) return;
        liveActivityContext.setRealtimeHrm(enable);
        liveActivityContext.setRealtimeHrmPacketCount(0);

        byte enableByte;
        if(enable) enableByte = 0x01;
        else enableByte = 0x02;

        byte[] measureHeartRatePacket = buildPacket(new byte[]{YawellRingConstants.CMD_REALTIME_HEART_RATE, enableByte});
        LOG.info("Enable realtime HRM request sent: {}", StringUtils.bytesToHex(measureHeartRatePacket));
        sendWrite("enableRealtimeHRMRequest", measureHeartRatePacket);
    }

    @Override
    public void onEnableRealtimeSteps(boolean enable) {
        if (enable == liveActivityContext.isRealtimeSteps()) return;
        liveActivityContext.setRealtimeSteps(enable);

        if(enable) {
            liveActivityContext.setBufferedSteps(0);
            liveActivityContext.setBufferedCalories(0);
            liveActivityContext.setBufferedDistance(0);

            LOG.info("Starting live activity timeout scheduler");
            ScheduledExecutorService service = Executors.newSingleThreadScheduledExecutor();
            service.scheduleWithFixedDelay(YawellRingPacketHandler.liveActivityPulse(getDevice(), getContext(), liveActivityContext), 0, LIVE_ACTIVITY_BUFFER_INTERVAL, TimeUnit.MILLISECONDS);
            liveActivityContext.setRealtimeStepsScheduler(service);
        } else {
            LOG.info("Stopping live activity timeout scheduler");
            liveActivityContext.getRealtimeStepsScheduler().shutdown();
            liveActivityContext.setRealtimeStepsScheduler(null);
        }
    }

    private boolean awaitingHrvResponse = false;
    private boolean awaitingTempProbeResponse = false;

    @Override
    public void onFetchRecordedData(int dataTypes) {
        if (syncInProgress) {
            LOG.info("Sync already in progress, ignoring fetch request");
            return;
        }
        syncInProgress = true;
        hrvSyncStageActive = false;
        awaitingHrvResponse = false;
        awaitingTempProbeResponse = false;
        GB.updateTransferNotification(getContext().getString(R.string.busy_task_fetch_activity_data), "", true, 0, getContext());
        daysAgo = 0;
        fetchHistoryActivity();
    }

    private void maybeFetchTemperatureOrFinish() {
        hrvSyncStageActive = false;
        awaitingHrvResponse = false;
        if (getDevice().getDeviceCoordinator().supportsTemperatureMeasurement(getDevice())) {
            awaitingTempProbeResponse = true;
            fetchTemperature();
            armSyncTimeoutMs(8000L);
        } else {
            fetchRecordedDataFinished(true);
        }
    }

    private void fetchRecordedDataFinished(boolean success) {
        syncInProgress = false;
        hrvSyncStageActive = false;
        standaloneTempSync = false;
        awaitingHrvResponse = false;
        awaitingTempProbeResponse = false;
        backgroundTasksHandler.removeCallbacks(syncTimeoutRunnable);
        GB.updateTransferNotification(null, "", false, 100, getContext());
        if (success) {
            YawellRingSyncPrefs.recordSuccessfulSync(getDevice(), System.currentTimeMillis());
            getDevice().addDeviceInfo(new GenericItem(
                    getContext().getString(R.string.colmi_pref_last_sync_title),
                    YawellRingSyncPrefs.formatLastSyncText(getContext(), getDevice())
            ));
            ColmiHealthAlertEvaluator.evaluateAfterSync(getContext(), getDevice());
        } else {
            YawellRingSyncPrefs.recordSyncAttemptStatus(getDevice(), "Sync timed out");
        }
        LOG.info("Sync finished (success={})!", success);
        getDevice().unsetBusyTask();
        getDevice().sendDeviceUpdateIntent(getContext());
        GB.signalActivityDataFinish(getDevice());
        Intent doneIntent = new Intent(YawellRingSyncPrefs.ACTION_COLMI_SYNC_FINISHED);
        doneIntent.putExtra(YawellRingSyncPrefs.EXTRA_SYNC_SUCCESS, success);
        LocalBroadcastManager.getInstance(getContext()).sendBroadcast(doneIntent);
        if (success) {
            backgroundTasksHandler.postDelayed(this::enqueueDueAutoQueriesIfIdle, 1500L);
        }
    }

    /**
     * Restarts the sync timeout. Called with every history request, so it only fires when the
     * ring stops answering in the middle of a sync.
     */
    private void armSyncTimeout() {
        armSyncTimeoutMs(SYNC_TIMEOUT);
    }

    private void armSyncTimeoutMs(long timeoutMs) {
        backgroundTasksHandler.removeCallbacks(syncTimeoutRunnable);
        backgroundTasksHandler.postDelayed(syncTimeoutRunnable, timeoutMs);
    }

    private void onSyncTimeout() {
        if (!syncInProgress && !standaloneTempSync && !getDevice().isBusy()) {
            return;
        }
        if (awaitingHrvResponse || hrvSyncStageActive) {
            LOG.info("HRV history not answered within timeout (daysAgo={}); continuing to temperature/finish", daysAgo);
            awaitingHrvResponse = false;
            hrvSyncStageActive = false;
            getDevice().unsetBusyTask();
            maybeFetchTemperatureOrFinish();
            return;
        }
        if (awaitingTempProbeResponse) {
            LOG.info("Temperature history not answered within probe timeout");
            awaitingTempProbeResponse = false;
            if (syncInProgress) {
                fetchRecordedDataFinished(true);
            } else if (standaloneTempSync) {
                standaloneTempSync = false;
                getDevice().unsetBusyTask();
                getDevice().sendDeviceUpdateIntent(getContext());
                onTemperatureFinishedForAutoQuery();
            }
            return;
        }
        LOG.warn("No answer from the ring during sync (busy with {}), aborting it", getDevice().getBusyTask());
        fetchRecordedDataFinished(false);
    }

    private void fetchHistoryActivity() {
        getDevice().setBusyTask(R.string.busy_task_fetch_activity_data, getContext());
        getDevice().sendDeviceUpdateIntent(getContext());
        syncingDay = Calendar.getInstance();
        syncingDay.add(Calendar.DAY_OF_MONTH, 0 - daysAgo);
        syncingDay.set(Calendar.HOUR_OF_DAY, 0);
        syncingDay.set(Calendar.MINUTE, 0);
        syncingDay.set(Calendar.SECOND, 0);
        syncingDay.set(Calendar.MILLISECOND, 0);
        byte[] activityHistoryRequest = buildPacket(new byte[]{YawellRingConstants.CMD_SYNC_ACTIVITY, (byte) daysAgo, 0x0f, 0x00, 0x5f, 0x01});
        LOG.info("Fetch historical activity data request sent: {}", StringUtils.bytesToHex(activityHistoryRequest));
        armSyncTimeout();
        sendWrite("activityHistoryRequest", activityHistoryRequest);
    }

    private long lastNotifyRefreshMs = 0L;

    private void triggerBackgroundMetricRefresh(boolean fullSync) {
        if (!isInitialized() || syncInProgress) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastNotifyRefreshMs < 15_000L) {
            return;
        }
        lastNotifyRefreshMs = now;
        backgroundTasksHandler.post(() -> {
            if (!isInitialized() || syncInProgress) {
                return;
            }
            if (fullSync) {
                onFetchRecordedData(RecordedDataTypes.TYPE_SYNC);
            } else {
                daysAgo = 0;
                fetchHistoryHR();
            }
        });
    }

    private void fetchHistoryHR() {
        getDevice().setBusyTask(R.string.busy_task_fetch_hr_data, getContext());
        getDevice().sendDeviceUpdateIntent(getContext());
        if (YawellRingCapabilities.supportsBigDataHr0x75(getDevice())) {
            byte[] hrBigDataRequest = new byte[]{
                    YawellRingConstants.CMD_BIG_DATA_V2,
                    YawellRingConstants.BIG_DATA_TYPE_HEART_RATE,
                    0x01,
                    0x00,
                    (byte) 0xff,
                    0x00,
                    (byte) 0xff
            };
            LOG.info("Fetch 0x75 big-data HR request sent: {}", StringUtils.bytesToHex(hrBigDataRequest));
            armSyncTimeout();
            sendCommand("hrBigDataRequest", hrBigDataRequest);
            return;
        }
        syncingDay = Calendar.getInstance();
        if (daysAgo != 0) {
            syncingDay.add(Calendar.DAY_OF_MONTH, 0 - daysAgo);
        }
        syncingDay.set(Calendar.HOUR_OF_DAY, 0);
        syncingDay.set(Calendar.MINUTE, 0);
        syncingDay.set(Calendar.SECOND, 0);
        syncingDay.set(Calendar.MILLISECOND, 0);
        ByteBuffer hrHistoryRequestBB = ByteBuffer.allocate(5);
        hrHistoryRequestBB.order(ByteOrder.LITTLE_ENDIAN);
        hrHistoryRequestBB.put(0, YawellRingConstants.CMD_SYNC_HEART_RATE);
        long requestTimestamp = syncingDay.getTimeInMillis() + syncingDay.get(Calendar.ZONE_OFFSET) + syncingDay.get(Calendar.DST_OFFSET);
        hrHistoryRequestBB.putInt(1, (int) (requestTimestamp / 1000));
        byte[] hrHistoryRequest = buildPacket(hrHistoryRequestBB.array());
        LOG.info("Fetch historical HR data request sent ({}): {}", DateTimeUtils.formatIso8601(syncingDay.getTime()), StringUtils.bytesToHex(hrHistoryRequest));
        armSyncTimeout();
        sendWrite("hrHistoryRequest", hrHistoryRequest);
    }

    private void fetchHistoryStress() {
        getDevice().setBusyTask(R.string.busy_task_fetch_stress_data, getContext());
        getDevice().sendDeviceUpdateIntent(getContext());
        syncingDay = Calendar.getInstance();
        byte[] stressHistoryRequest = buildPacket(new byte[]{YawellRingConstants.CMD_SYNC_STRESS});
        LOG.info("Fetch historical stress data request sent: {}", StringUtils.bytesToHex(stressHistoryRequest));
        armSyncTimeout();
        sendWrite("stressHistoryRequest", stressHistoryRequest);
    }

    private void fetchHistorySpo2() {
        getDevice().setBusyTask(R.string.busy_task_fetch_spo2_data, getContext());
        getDevice().sendDeviceUpdateIntent(getContext());
        byte[] spo2HistoryRequest = new byte[]{
                YawellRingConstants.CMD_BIG_DATA_V2,
                YawellRingConstants.BIG_DATA_TYPE_SPO2,
                0x01,
                0x00,
                (byte) 0xff,
                0x00,
                (byte) 0xff
        };
        LOG.info("Fetch historical SpO2 data request sent: {}", StringUtils.bytesToHex(spo2HistoryRequest));
        armSyncTimeout();
        sendCommand("spo2HistoryRequest", spo2HistoryRequest);
    }

    private void fetchHistorySleep() {
        getDevice().setBusyTask(R.string.busy_task_fetch_sleep_data, getContext());
        getDevice().sendDeviceUpdateIntent(getContext());
        byte[] sleepHistoryRequest = new byte[]{
                YawellRingConstants.CMD_BIG_DATA_V2,
                YawellRingConstants.BIG_DATA_TYPE_SLEEP,
                0x01,
                0x00,
                (byte) 0xff,
                0x00,
                (byte) 0xff
        };
        LOG.info("Fetch historical sleep data request sent: {}", StringUtils.bytesToHex(sleepHistoryRequest));
        armSyncTimeout();
        sendCommand("sleepHistoryRequest", sleepHistoryRequest);
    }

    private void fetchHistoryHRV() {
        hrvSyncStageActive = true;
        getDevice().sendDeviceUpdateIntent(getContext());
        syncingDay = Calendar.getInstance();
        if (daysAgo != 0) {
            syncingDay.add(Calendar.DAY_OF_MONTH, 0 - daysAgo);
        }
        syncingDay.set(Calendar.HOUR_OF_DAY, 0);
        syncingDay.set(Calendar.MINUTE, 0);
        syncingDay.set(Calendar.SECOND, 0);
        syncingDay.set(Calendar.MILLISECOND, 0);
        ByteBuffer hrvHistoryRequestBB = ByteBuffer.allocate(5);
        hrvHistoryRequestBB.order(ByteOrder.LITTLE_ENDIAN);
        hrvHistoryRequestBB.put(0, YawellRingConstants.CMD_SYNC_HRV);
        hrvHistoryRequestBB.putInt(1, daysAgo);
        byte[] hrvHistoryRequest = buildPacket(hrvHistoryRequestBB.array());
        LOG.info("Fetch historical HRV data request sent ({}): {}", formatIso8601(syncingDay), StringUtils.bytesToHex(hrvHistoryRequest));
        awaitingHrvResponse = (daysAgo == 0);
        if (awaitingHrvResponse) {
            armSyncTimeoutMs(3000L);
        } else {
            armSyncTimeout();
        }
        sendWrite("hrvHistoryRequest", hrvHistoryRequest);
    }

    private void fetchAlarms() {
        final byte[] alarmsRequest = buildBigDataV2Packet(YawellRingConstants.BIG_DATA_TYPE_ALARM, new byte[]{YawellRingConstants.ALARM_OP_READ});
        sendCommand("getAlarmsRequest", alarmsRequest);
    }

    @Override
    public void onSetAlarms(final ArrayList<? extends Alarm> alarms) {
        final byte[] payload = YawellRingPacketHandler.encodeAlarmsPayload(YawellRingConstants.ALARM_OP_WRITE, alarms);
        final byte[] setAlarmsPacket = buildBigDataV2Packet(YawellRingConstants.BIG_DATA_TYPE_ALARM, payload);
        sendCommand("setAlarmsRequest", setAlarmsPacket);
    }

    private void fetchTemperature() {
        getDevice().setBusyTask(R.string.busy_task_fetch_temperature, getContext());
        getDevice().sendDeviceUpdateIntent(getContext());
        byte[] temperatureHistoryRequest = new byte[]{
                YawellRingConstants.CMD_BIG_DATA_V2,
                YawellRingConstants.BIG_DATA_TYPE_TEMPERATURE,
                0x01,
                0x00,
                0x3e,
                (byte) 0x81,
                0x02
        };
        LOG.info("Fetch historical temperature data request sent: {}", StringUtils.bytesToHex(temperatureHistoryRequest));
        armSyncTimeoutMs(8000L);
        sendCommand("temperatureHistoryRequest", temperatureHistoryRequest);
    }

    private void scheduleNextAutoQueryTick() {
        backgroundTasksHandler.removeCallbacks(autoQueryTickerRunnable);
        backgroundTasksHandler.postDelayed(autoQueryTickerRunnable, AUTO_QUERY_CHECK_INTERVAL_MS);
    }

    private void onAutoQueryTick() {
        if (!isInitialized()) {
            return;
        }
        enqueueDueAutoQueriesIfIdle();
        scheduleNextAutoQueryTick();
        if (!wantAccelPoll() && isRawStreamDirty()) {
            sendRawSensorStop("rawSensorStopSafety", true);
        }
        syncRawSensorStreamState();
    }

    private void setRawStreamDirty(boolean dirty) {
        final SharedPreferences sp = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        if (sp != null) {
            sp.edit().putBoolean(PREF_RAW_STREAM_DIRTY, dirty).apply();
        }
    }

    private boolean isRawStreamDirty() {
        final SharedPreferences sp = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        return sp != null && sp.getBoolean(PREF_RAW_STREAM_DIRTY, false);
    }

    private void onRawStopConfirmTick() {
        if (wantAccelPoll()) {
            return;
        }
        long sinceLastRx = System.currentTimeMillis() - lastRawPacketReceivedMs;
        if (lastRawPacketReceivedMs == 0L || sinceLastRx >= 1500L) {
            setRawStreamDirty(false);
            LOG.info("Verified 0xA1 raw sensor stream is silent; cleared dirty flag");
        } else if (isConnected()) {
            LOG.warn("0xA1 packets arrived {} ms ago despite stop; retrying stop burst", sinceLastRx);
            sendRawSensorStop("rawSensorConfirmRetry", true);
        }
    }

    private void forceStopAllSensors() {
        final SharedPreferences sp = GBApplication.getDeviceSpecificSharedPrefs(getDevice().getAddress());
        if (sp != null) {
            sp.edit().putBoolean(ColmiGesturePrefs.PREF_GESTURES_ENABLED, false).apply();
        }
        rawSensorViewerActive = false;
        gestureTestModeActive = false;
        waveTestModeActive = false;
        hybridTestModeActive = false;
        labRecordModeActive = false;
        calibrationModeActive = false;
        accelStreamActive = false;
        waveGestureActive = false;
        accelPollPending = false;
        gestureClassifier.reset();
        backgroundTasksHandler.removeCallbacks(rawAccelPollRunnable);
        backgroundTasksHandler.removeCallbacks(rawAccelPollFallbackRunnable);
        backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
        disarmRawStreamWatchdogIfUnneeded();
        if (isConnected()) {
            sendWrite("forceStopWaveGesture", buildPacket(new byte[]{YawellRingConstants.CMD_BUTTON, YawellRingConstants.BUTTON_SUB_WAVE_DISABLE}));
            liveActivityContext.setRealtimeHrm(false);
            sendWrite("forceStopRealtimeHRM", buildPacket(new byte[]{YawellRingConstants.CMD_REALTIME_HEART_RATE, 0x02}));
            int[] stopTypes = new int[]{
                    YawellRingConstants.MEASURE_TYPE_HEART_RATE,
                    YawellRingConstants.MEASURE_TYPE_SPO2,
                    YawellRingConstants.MEASURE_TYPE_STRESS,
                    YawellRingConstants.MEASURE_TYPE_HRV
            };
            for (int type : stopTypes) {
                byte[] pkt = buildPacket(new byte[]{YawellRingConstants.CMD_MANUAL_MEASURE_STOP, (byte) type, 0x00, 0x00});
                sendWrite("forceStopMeasure_" + type, pkt);
            }
        }
        sendRawSensorStop("forceStopAllSensors", true);
        Intent stopped = new Intent(YawellRingConstants.ACTION_COLMI_RAW_STREAM_STOPPED);
        stopped.putExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS, getDevice().getAddress());
        stopped.putExtra(YawellRingConstants.EXTRA_RAW_STOP_REASON, "Stopped manually");
        LocalBroadcastManager.getInstance(getContext()).sendBroadcast(stopped);
        ColmiGestureWidgetProvider.updateAllWidgets(getContext());
    }

    private void rebootRingToResetSensors() {
        forceStopAllSensors();
        setRawStreamDirty(false);
        if (isConnected()) {
            LOG.info("Sending 0x08 0x01 reboot command to reset ring LEDs and sensor hardware");
            onPowerOff();
        } else {
            LOG.warn("Reboot ring requested while disconnected");
        }
    }

    private boolean isAnyGestureTestModeActive() {
        return gestureTestModeActive || waveTestModeActive || hybridTestModeActive;
    }

    private boolean isWaveOrHybridClassifierSessionActive() {
        if (labRecordModeActive || calibrationModeActive) {
            return false;
        }
        if (waveTestModeActive || hybridTestModeActive) {
            return true;
        }
        return !gestureTestModeActive
                && ColmiGesturePrefs.isEnabled(getDevice())
                && ColmiGesturePrefs.usesWaveArm(getDevice());
    }

    private boolean isHybridSessionActive() {
        if (labRecordModeActive || calibrationModeActive) {
            return false;
        }
        if (hybridTestModeActive) {
            return true;
        }
        return !gestureTestModeActive
                && !waveTestModeActive
                && ColmiGesturePrefs.isEnabled(getDevice())
                && ColmiGesturePrefs.isHybridMode(getDevice());
    }

    private void onHybridWindowTimeout() {
        if (!isWaveOrHybridClassifierSessionActive()) {
            return;
        }
        long now = System.currentTimeMillis();
        ColmiGestureClassifier.Output out = gestureClassifier.pollTimeout(
                now,
                ColmiGesturePrefs.getArmWindowMs(getDevice()),
                ColmiGesturePrefs.getCooldownMs(getDevice()),
                ColmiGesturePrefs.getSensitivity(getDevice()),
                false,
                ColmiGesturePrefs.getCalibratedProfile(getDevice())
        );
        if (out.getEvent() != ColmiGestureClassifier.EventType.NONE) {
            ColmiGestureDispatcher.onClassifierOutput(
                    getContext(),
                    getDevice(),
                    out,
                    isAnyGestureTestModeActive(),
                    now
            );
        }
        syncRawSensorStreamState();
    }

    private void broadcastCalibrationStatus(boolean running, @Nullable ColmiNegativeCalibrator.CalibrationReport report) {
        ColmiNegativeCalibrator.CalibrationSnapshot snap = report != null
                ? report.getSnapshot()
                : negativeCalibrator.snapshot(System.currentTimeMillis());
        Intent status = new Intent(YawellRingConstants.ACTION_COLMI_CALIBRATION_STATUS);
        status.putExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS, getDevice().getAddress());
        status.putExtra(YawellRingConstants.EXTRA_CALIBRATION_RUNNING, running);
        status.putExtra(YawellRingConstants.EXTRA_CALIBRATION_TAG, snap.getActiveTag());
        status.putExtra(YawellRingConstants.EXTRA_CALIBRATION_DURATION_MS, snap.getDurationMs());
        status.putExtra(YawellRingConstants.EXTRA_CALIBRATION_SAMPLES, snap.getSampleCount());
        status.putExtra(YawellRingConstants.EXTRA_CALIBRATION_WAVES, snap.getWavePulseCount());
        status.putExtra(YawellRingConstants.EXTRA_CALIBRATION_PEAK_STEP, snap.getPeakStepG());
        status.putExtra(YawellRingConstants.EXTRA_CALIBRATION_PEAK_MD, snap.getPeakMagDevG());
        status.putExtra(YawellRingConstants.EXTRA_CALIBRATION_FALSE_COUNT, snap.getFalseArmsCaught() + snap.getFalseTriggersCaught());
        if (report != null) {
            status.putExtra(YawellRingConstants.EXTRA_CALIBRATION_REPORT_HEADLINE, report.getHeadline());
            status.putExtra(YawellRingConstants.EXTRA_CALIBRATION_REPORT_DETAILS, report.getDetails());
            status.putExtra(YawellRingConstants.EXTRA_CALIBRATION_APPLIED, snap.getSampleCount() >= 20L);
        }
        LocalBroadcastManager.getInstance(getContext()).sendBroadcast(status);
    }

    private boolean wantAccelPoll() {
        boolean waveVerifyOrArmed = isWaveOrHybridClassifierSessionActive()
                && (gestureClassifier.getState() == ColmiGestureClassifier.State.VERIFYING
                    || gestureClassifier.getState() == ColmiGestureClassifier.State.ARMED);
        return rawSensorViewerActive
                || labRecordModeActive
                || calibrationModeActive
                || waveVerifyOrArmed
                || (gestureTestModeActive && !waveTestModeActive && !hybridTestModeActive)
                || (!labRecordModeActive && !calibrationModeActive && ColmiGesturePrefs.isEnabled(getDevice()) && ColmiGesturePrefs.usesContinuousAccel(getDevice()));
    }

    private boolean wantWaveGesture() {
        return waveTestModeActive
                || hybridTestModeActive
                || labRecordModeActive
                || calibrationModeActive
                || (ColmiGesturePrefs.isEnabled(getDevice()) && ColmiGesturePrefs.usesWaveArm(getDevice()));
    }

    private boolean wantRawSensorStream() {
        return wantAccelPoll() || wantWaveGesture();
    }

    private void armRawStreamWatchdog() {
        backgroundTasksHandler.removeCallbacks(rawStreamWatchdogRunnable);
        backgroundTasksHandler.postDelayed(rawStreamWatchdogRunnable, RAW_SENSOR_MAX_TEST_SESSION_MS);
    }

    private void disarmRawStreamWatchdogIfUnneeded() {
        if (!rawSensorViewerActive && !gestureTestModeActive && !waveTestModeActive && !hybridTestModeActive && !labRecordModeActive) {
            backgroundTasksHandler.removeCallbacks(rawStreamWatchdogRunnable);
        }
    }

    private void onRawStreamWatchdogTimeout() {
        if (!rawSensorViewerActive && !gestureTestModeActive && !waveTestModeActive && !hybridTestModeActive && !labRecordModeActive) {
            return;
        }
        LOG.info("Auto-stopping gesture/raw test session after safety timeout");
        rawSensorViewerActive = false;
        gestureTestModeActive = false;
        waveTestModeActive = false;
        hybridTestModeActive = false;
        if (labRecordModeActive) {
            LAB_LOG.info("STOP session={} label={} samples={} waves={} reason=watchdog",
                    labRecordSessionId, labRecordLabel, labSampleCount, labWaveCount);
        }
        labRecordModeActive = false;
        gestureClassifier.reset();
        backgroundTasksHandler.removeCallbacks(hybridWindowTimeoutRunnable);
        syncRawSensorStreamState();
        Intent stopped = new Intent(YawellRingConstants.ACTION_COLMI_RAW_STREAM_STOPPED);
        stopped.putExtra(YawellRingConstants.EXTRA_DEVICE_ADDRESS, getDevice().getAddress());
        stopped.putExtra(YawellRingConstants.EXTRA_RAW_STOP_REASON, "Auto-stopped after 3m safety limit");
        LocalBroadcastManager.getInstance(getContext()).sendBroadcast(stopped);
    }

    private void onRawStopRetryTick() {
        if (wantAccelPoll() || !isConnected() || rawStopRetriesRemaining <= 0) {
            rawStopRetriesRemaining = 0;
            return;
        }
        rawStopRetriesRemaining--;
        sendRawSensorStop("rawSensorStopRetry", false);
        if (rawStopRetriesRemaining > 0) {
            backgroundTasksHandler.postDelayed(rawStopRetryRunnable, RAW_STOP_RETRY_INTERVAL_MS);
        }
    }

    private void sendRawSensorStop(String taskName, boolean withRetries) {
        if (!withRetries) {
            if (!isConnected()) {
                return;
            }
            lastRawStopSentMs = System.currentTimeMillis();
            byte[] pkt = buildPacket(new byte[]{YawellRingConstants.CMD_RAW_SENSOR, 0x02});
            LOG.info("Stopping 0xA1 raw sensor stream ({}): {}", taskName, StringUtils.bytesToHex(pkt));
            sendWrite(taskName, pkt);
            return;
        }
        backgroundTasksHandler.removeCallbacks(rawStopRetryRunnable);
        backgroundTasksHandler.removeCallbacks(rawStopConfirmRunnable);
        if (!isConnected()) {
            rawStopRetriesRemaining = 0;
            setRawStreamDirty(true);
            return;
        }
        lastRawStopSentMs = System.currentTimeMillis();
        byte[] pkt = buildPacket(new byte[]{YawellRingConstants.CMD_RAW_SENSOR, 0x02});
        LOG.info("Stopping 0xA1 raw sensor stream ({}): {}", taskName, StringUtils.bytesToHex(pkt));
        sendWrite(taskName, pkt);
        rawStopRetriesRemaining = RAW_STOP_RETRY_COUNT;
        backgroundTasksHandler.postDelayed(rawStopRetryRunnable, RAW_STOP_RETRY_INTERVAL_MS);
        backgroundTasksHandler.postDelayed(rawStopConfirmRunnable, RAW_STOP_SILENT_CONFIRM_DELAY_MS);
    }

    private void scheduleNextAccelPoll(long delayMs) {
        backgroundTasksHandler.removeCallbacks(rawAccelPollRunnable);
        if (wantAccelPoll() && isInitialized()) {
            backgroundTasksHandler.postDelayed(rawAccelPollRunnable, delayMs);
        }
    }

    private void onRawAccelPollTick() {
        if (!wantAccelPoll() || !isInitialized()) {
            accelStreamActive = false;
            accelPollPending = false;
            return;
        }
        if (syncInProgress || standaloneTempSync || autoQueryActiveMetric != null) {
            scheduleNextAccelPoll(500L);
            return;
        }
        if (accelPollPending) {
            scheduleNextAccelPoll(ACCEL_POLL_MIN_INTERVAL_MS);
            return;
        }
        accelPollPending = true;
        lastAccelPollSentMs = System.currentTimeMillis();
        byte[] pollPkt = buildPacket(new byte[]{YawellRingConstants.CMD_RAW_SENSOR, 0x03});
        sendWrite("rawAccelPoll", pollPkt);
        backgroundTasksHandler.removeCallbacks(rawAccelPollFallbackRunnable);
        backgroundTasksHandler.postDelayed(rawAccelPollFallbackRunnable, ACCEL_POLL_FALLBACK_MS);
    }

    private void onRawAccelPollFallback() {
        accelPollPending = false;
        if (wantAccelPoll() && isInitialized()) {
            onRawAccelPollTick();
        }
    }

    private void syncRawSensorStreamState() {
        boolean wantPoll = wantAccelPoll() && isInitialized();
        if (wantPoll && !accelStreamActive) {
            backgroundTasksHandler.removeCallbacks(rawStopRetryRunnable);
            backgroundTasksHandler.removeCallbacks(rawStopConfirmRunnable);
            rawStopRetriesRemaining = 0;
            accelStreamActive = true;
            accelPollPending = false;
            setRawStreamDirty(false);
            LOG.info("Starting single-sample 0xA1 0x03 accelerometer polling (no optical LEDs)");
            scheduleNextAccelPoll(0L);
        } else if (!wantPoll && (accelStreamActive || isRawStreamDirty())) {
            accelStreamActive = false;
            accelPollPending = false;
            backgroundTasksHandler.removeCallbacks(rawAccelPollRunnable);
            backgroundTasksHandler.removeCallbacks(rawAccelPollFallbackRunnable);
            if (isRawStreamDirty()) {
                sendRawSensorStop("rawSensorStop", true);
            }
        }

        boolean wantWave = wantWaveGesture() && isInitialized();
        if (wantWave && !waveGestureActive) {
            waveGestureActive = true;
            byte[] enableWave = buildPacket(new byte[]{YawellRingConstants.CMD_BUTTON, YawellRingConstants.BUTTON_SUB_WAVE_ENABLE});
            LOG.info("Enabling built-in 0x02 0x04 wave gesture: {}", StringUtils.bytesToHex(enableWave));
            sendWrite("waveGestureEnable", enableWave);
        } else if (!wantWave && waveGestureActive) {
            waveGestureActive = false;
            if (isConnected()) {
                byte[] disableWave = buildPacket(new byte[]{YawellRingConstants.CMD_BUTTON, YawellRingConstants.BUTTON_SUB_WAVE_DISABLE});
                LOG.info("Disabling built-in 0x02 0x06 wave gesture: {}", StringUtils.bytesToHex(disableWave));
                sendWrite("waveGestureDisable", disableWave);
            }
        }
        ColmiGestureWidgetProvider.updateAllWidgets(getContext());
    }

    private void enqueueDueAutoQueriesIfIdle() {
        if (!isInitialized() || syncInProgress || standaloneTempSync
                || autoQueryActiveMetric != null || getDevice().isBusy()) {
            return;
        }
        List<ColmiSensorSchedulePrefs.Metric> due = ColmiSensorSchedulePrefs.getDueMetrics(getDevice(), System.currentTimeMillis());
        if (due.isEmpty()) {
            return;
        }
        autoQueryQueue.clear();
        autoQueryQueue.addAll(due);
        runNextAutoQuery();
    }

    private void runNextAutoQuery() {
        backgroundTasksHandler.removeCallbacks(autoQueryTimeoutRunnable);
        if (!isInitialized() || syncInProgress) {
            autoQueryQueue.clear();
            autoQueryActiveMetric = null;
            return;
        }
        ColmiSensorSchedulePrefs.Metric next = autoQueryQueue.poll();
        if (next == null) {
            autoQueryActiveMetric = null;
            ColmiHealthAlertEvaluator.evaluateAfterSync(getContext(), getDevice());
            return;
        }
        autoQueryActiveMetric = next;
        long now = System.currentTimeMillis();
        ColmiSensorSchedulePrefs.markQueried(getDevice(), next, now);
        if (next == ColmiSensorSchedulePrefs.Metric.TEMPERATURE) {
            LOG.info("Scheduled sensor query: fetching 0x25 temperature log");
            standaloneTempSync = true;
            awaitingTempProbeResponse = true;
            fetchTemperature();
            backgroundTasksHandler.postDelayed(autoQueryTimeoutRunnable, 8000L);
        } else {
            LOG.info("Scheduled sensor query: measuring {} (0x69 0x{})", next.getLabel(), Integer.toHexString(next.getMeasureType()));
            byte[] pkt = buildPacket(new byte[]{YawellRingConstants.CMD_MANUAL_HEART_RATE, (byte) next.getMeasureType(), 0x01});
            sendWrite("autoQuery_" + next.name(), pkt);
            backgroundTasksHandler.postDelayed(autoQueryTimeoutRunnable, AUTO_QUERY_METRIC_TIMEOUT_MS);
        }
    }

    private void onManualMeasurePacketForAutoQuery(byte[] value) {
        ColmiSensorSchedulePrefs.Metric active = autoQueryActiveMetric;
        if (active == null || active == ColmiSensorSchedulePrefs.Metric.TEMPERATURE) {
            return;
        }
        YawellRingPacketHandler.ManualMeasureResult result = YawellRingPacketHandler.decodeManualMeasurePacket(value);
        if (result == null || result.measureType != active.getMeasureType()) {
            return;
        }
        if (result.errorCode != 0 || result.value > 0) {
            backgroundTasksHandler.removeCallbacks(autoQueryTimeoutRunnable);
            autoQueryActiveMetric = null;
            backgroundTasksHandler.postDelayed(this::runNextAutoQuery, 800L);
        }
    }

    private void onTemperatureFinishedForAutoQuery() {
        if (autoQueryActiveMetric == ColmiSensorSchedulePrefs.Metric.TEMPERATURE) {
            backgroundTasksHandler.removeCallbacks(autoQueryTimeoutRunnable);
            autoQueryActiveMetric = null;
            backgroundTasksHandler.postDelayed(this::runNextAutoQuery, 800L);
        }
    }

    private void onAutoQueryMetricTimeout() {
        ColmiSensorSchedulePrefs.Metric timedOut = autoQueryActiveMetric;
        if (timedOut == null) {
            return;
        }
        LOG.info("Scheduled sensor query timed out for {}", timedOut.getLabel());
        autoQueryActiveMetric = null;
        if (timedOut == ColmiSensorSchedulePrefs.Metric.TEMPERATURE) {
            standaloneTempSync = false;
            awaitingTempProbeResponse = false;
            getDevice().unsetBusyTask();
            getDevice().sendDeviceUpdateIntent(getContext());
        } else if (isInitialized()) {
            byte[] stopPkt = buildPacket(new byte[]{YawellRingConstants.CMD_MANUAL_MEASURE_STOP, (byte) timedOut.getMeasureType(), 0x00, 0x00});
            sendWrite("autoQueryStop_" + timedOut.name(), stopPkt);
        }
        backgroundTasksHandler.postDelayed(this::runNextAutoQuery, 800L);
    }
}
