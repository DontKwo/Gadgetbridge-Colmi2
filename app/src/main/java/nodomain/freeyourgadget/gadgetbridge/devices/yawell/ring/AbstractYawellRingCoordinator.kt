/*  Copyright (C) 2024-2026 Arjan Schrijver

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
package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import android.content.Intent
import androidx.appcompat.app.AlertDialog
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi.ColmiGestureActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi.ColmiMeasureNowActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi.ColmiPacketInspectorActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devices.colmi.ColmiRawSensorActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCardAction
import nodomain.freeyourgadget.gadgetbridge.devices.cards.ActionCardItem
import nodomain.freeyourgadget.gadgetbridge.devices.cards.DeviceCardItem
import nodomain.freeyourgadget.gadgetbridge.devices.cards.HeartRateCardItem
import nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes
import nodomain.freeyourgadget.gadgetbridge.service.devices.yawell.ring.ColmiIntervalSyncScheduler
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingsSpec
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.components.heartrateMeasurementInterval
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.deviceSettings
import nodomain.freeyourgadget.gadgetbridge.capabilities.HeartRateCapability.MeasurementInterval
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractBLEDeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHrvValueSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiSpo2SampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiStressSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiTemperatureSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ComputedHrvSummarySampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.SleepSessionProvider
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.samples.ColmiSleepSessionProvider
import nodomain.freeyourgadget.gadgetbridge.devices.SampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring.samples.ColmiActivitySampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.ColmiActivitySample
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.HrvSummarySample
import nodomain.freeyourgadget.gadgetbridge.model.HrvValueSample
import nodomain.freeyourgadget.gadgetbridge.model.Spo2Sample
import nodomain.freeyourgadget.gadgetbridge.model.StressSample
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport
import nodomain.freeyourgadget.gadgetbridge.service.devices.yawell.ring.YawellRingDeviceSupport

abstract class AbstractYawellRingCoordinator : AbstractBLEDeviceCoordinator() {
    override fun getManufacturer(): String? {
        return "Colmi"
    }

    override fun createDeviceSupport(device: GBDevice): DeviceSupport {
        return YawellRingDeviceSupport()
    }

    override fun getDefaultIconResource(): Int {
        return R.drawable.ic_device_smartring
    }

    override fun getBondingStyle(): Int {
        return BONDING_STYLE_NONE
    }

    override fun supportsPowerOff(device: GBDevice): Boolean {
        return true
    }

    override fun supportsFindDevice(device: GBDevice): Boolean {
        return true
    }

    override fun supportsActivityTracking(device: GBDevice): Boolean {
        return true
    }

    override fun supportsDataFetching(device: GBDevice): Boolean {
        return true
    }

    override fun supportsRealtimeData(device: GBDevice): Boolean {
        return true
    }

    override fun supportsStressMeasurement(device: GBDevice): Boolean {
        return true
    }

    override fun supportsSpo2(device: GBDevice): Boolean {
        return true
    }

    override fun supportsHeartRateStats(device: GBDevice): Boolean {
        return true
    }

    override fun supportsHeartRateMeasurement(device: GBDevice): Boolean {
        return true
    }

    override fun supportsManualHeartRateMeasurement(device: GBDevice): Boolean {
        return true
    }

    override fun supportsRemSleep(device: GBDevice): Boolean {
        return true
    }

    override fun supportsAwakeSleep(device: GBDevice): Boolean {
        return true
    }

    override fun supportsHrvMeasurement(device: GBDevice): Boolean {
        return true
    }

    open fun hasDisplay(): Boolean {
        return false
    }

    open fun hasButton(device: GBDevice): Boolean {
        return false
    }

    override fun supportsAppNotifications(device: GBDevice): Boolean {
        return false
    }

    override fun supportsPhoneCalls(device: GBDevice): Boolean {
        return false
    }

    override fun getSleepSessionProvider(device: GBDevice, session: DaoSession): SleepSessionProvider {
        return ColmiSleepSessionProvider(device, session)
    }

    override fun getSampleProvider(
        device: GBDevice,
        session: DaoSession
    ): SampleProvider<out ColmiActivitySample?> {
        return ColmiActivitySampleProvider(device, session)
    }

    override fun getSpo2SampleProvider(
        device: GBDevice,
        session: DaoSession
    ): TimeSampleProvider<out Spo2Sample?>? {
        return ColmiSpo2SampleProvider(device, session)
    }

    override fun getStressSampleProvider(
        device: GBDevice,
        session: DaoSession
    ): TimeSampleProvider<out StressSample?>? {
        return ColmiStressSampleProvider(device, session)
    }

    override fun getHrvSummarySampleProvider(
        device: GBDevice,
        session: DaoSession
    ): TimeSampleProvider<out HrvSummarySample?>? {
        return ComputedHrvSummarySampleProvider(
            getHrvValueSampleProvider(device, session),
            device,
            session
        )
    }

    override fun getHrvValueSampleProvider(
        device: GBDevice,
        session: DaoSession
    ): TimeSampleProvider<out HrvValueSample?>? {
        return ColmiHrvValueSampleProvider(device, session)
    }

    override fun getTemperatureSampleProvider(
        device: GBDevice,
        session: DaoSession
    ): TimeSampleProvider<out TemperatureSample?>? {
        return ColmiTemperatureSampleProvider(device, session)
    }

    override fun getHeartRateMeasurementIntervals(): MutableList<MeasurementInterval?> {
        return mutableListOf(
            MeasurementInterval.OFF,
            MeasurementInterval.MINUTES_5,
            MeasurementInterval.MINUTES_10,
            MeasurementInterval.MINUTES_15,
            MeasurementInterval.MINUTES_30,
            MeasurementInterval.MINUTES_45,
            MeasurementInterval.HOUR_1
        )
    }

    override fun getStressRanges(): IntArray? {
        // 1-29 = relaxed
        // 30-59 = normal
        // 60-79 = medium
        // 80-99 = high
        return intArrayOf(1, 30, 60, 80)
    }

    override fun getStressChartParameters(): IntArray {
        // The stress history has one value per 30 minute slot: draw it as bars, and count each value as its slot
        return intArrayOf(1800, 1800, 400)
    }

    override fun showStressLevelInPercents(): Boolean {
        // Each value is a single reading for its slot, so show the share of readings per zone rather than a time
        return true
    }

    override fun getDeviceSettings(device: GBDevice): DeviceSettingsSpec = deviceSettings {
        if (hasButton(device)) {
            xmlScreen(
                screen = DeviceSpecificSettingsScreen.GENERIC,
                R.xml.devicesettings_buttonactions,
            )
        }
        screen(
            key = DeviceSpecificSettingsScreen.HEALTH.key,
            title = R.string.pref_header_health,
            icon = R.drawable.ic_health,
        ) {
            category(
                key = "colmi_health_cat_ring",
                title = R.string.colmi_health_cat_ring,
            ) {
                heartrateMeasurementInterval(
                    heartRateMeasurementIntervals,
                    connectedOnly = false,
                )
                switchSetting(
                    key = "heartrate_stress_monitoring",
                    title = R.string.prefs_stress_monitoring_title,
                    summary = R.string.prefs_stress_monitoring_description,
                    icon = R.drawable.ic_mood_bad,
                    defaultValue = false,
                    connectedOnly = false,
                )
                switchSetting(
                    key = "spo2_all_day_monitoring_enabled",
                    title = R.string.prefs_spo2_monitoring_title,
                    summary = R.string.prefs_spo2_monitoring_description,
                    icon = R.drawable.ic_spo2,
                    defaultValue = false,
                    connectedOnly = false,
                )
                switchSetting(
                    key = "hrv_all_day_monitoring_enabled",
                    title = R.string.prefs_hrv_monitoring_title,
                    summary = R.string.prefs_hrv_monitoring_description,
                    icon = R.drawable.ic_show_chart,
                    defaultValue = false,
                    connectedOnly = false,
                )
                switchSetting(
                    key = "continuous_skin_temperature_measurement",
                    title = R.string.pref_continuous_skin_temperature_measurement_title,
                    icon = R.drawable.ic_temperature,
                    defaultValue = false,
                    visibleWhen = { supportsContinuousTemperature(device) },
                    connectedOnly = false,
                )
            }
            category(
                key = "colmi_health_cat_phone",
                title = R.string.colmi_health_cat_phone,
            ) {
                info(
                    key = "colmi_query_schedule_info",
                    title = R.string.colmi_query_schedule_info_title,
                    summary = R.string.colmi_query_schedule_info_summary,
                    icon = R.drawable.ic_timer,
                    connectedOnly = false,
                )
                list(
                    key = ColmiSensorSchedulePrefs.PREF_QUERY_HR_MINUTES,
                    title = R.string.colmi_query_hr_title,
                    icon = R.drawable.ic_heartrate,
                    defaultValue = "0",
                    entriesRes = R.array.colmi_sensor_query_entries,
                    entryValuesRes = R.array.colmi_sensor_query_values,
                    connectedOnly = false,
                )
                list(
                    key = ColmiSensorSchedulePrefs.PREF_QUERY_SPO2_MINUTES,
                    title = R.string.colmi_query_spo2_title,
                    icon = R.drawable.ic_spo2,
                    defaultValue = "0",
                    entriesRes = R.array.colmi_sensor_query_entries,
                    entryValuesRes = R.array.colmi_sensor_query_values,
                    connectedOnly = false,
                )
                list(
                    key = ColmiSensorSchedulePrefs.PREF_QUERY_STRESS_MINUTES,
                    title = R.string.colmi_query_stress_title,
                    icon = R.drawable.ic_mood_bad,
                    defaultValue = "0",
                    entriesRes = R.array.colmi_sensor_query_entries,
                    entryValuesRes = R.array.colmi_sensor_query_values,
                    connectedOnly = false,
                )
                list(
                    key = ColmiSensorSchedulePrefs.PREF_QUERY_HRV_MINUTES,
                    title = R.string.colmi_query_hrv_title,
                    icon = R.drawable.ic_show_chart,
                    defaultValue = "0",
                    entriesRes = R.array.colmi_sensor_query_entries,
                    entryValuesRes = R.array.colmi_sensor_query_values,
                    connectedOnly = false,
                )
                list(
                    key = ColmiSensorSchedulePrefs.PREF_QUERY_TEMP_MINUTES,
                    title = R.string.colmi_query_temp_title,
                    icon = R.drawable.ic_temperature,
                    defaultValue = "0",
                    entriesRes = R.array.colmi_sensor_query_entries,
                    entryValuesRes = R.array.colmi_sensor_query_values,
                    connectedOnly = false,
                )
            }
            category(
                key = "colmi_health_cat_ondemand",
                title = R.string.colmi_health_cat_ondemand,
            ) {
                action(
                    key = "colmi_measure_now_action",
                    title = R.string.colmi_measure_now_title,
                    summary = R.string.colmi_measure_now_summary,
                    icon = R.drawable.ic_heartrate,
                    connectedOnly = false,
                ) { context, _ ->
                    context.startActivity(Intent(context, ColmiMeasureNowActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                    true
                }
                action(
                    key = "colmi_health_analysis_action",
                    title = R.string.colmi_analysis_title,
                    summary = R.string.colmi_analysis_summary,
                    icon = R.drawable.ic_show_chart,
                    connectedOnly = false,
                ) { context, _ ->
                    context.startActivity(
                        Intent(context, nodomain.freeyourgadget.gadgetbridge.activities.charts.ColmiHealthAnalysisActivity::class.java)
                            .putExtra(GBDevice.EXTRA_DEVICE, device)
                    )
                    true
                }
            }
        }
        screen(
            key = "colmi_alerts_screen",
            title = R.string.colmi_alerts_screen_title,
            summary = R.string.colmi_alerts_screen_summary,
            icon = R.drawable.ic_notifications_active,
        ) {
            info(
                key = ColmiHealthAlertPrefs.PREF_ALERT_DISCLAIMER,
                title = R.string.colmi_alert_disclaimer_title,
                summary = R.string.colmi_alert_disclaimer_summary,
                icon = R.drawable.ic_warning,
                connectedOnly = false,
            )
            switchSetting(
                key = ColmiHealthAlertPrefs.PREF_ALERTS_ENABLED,
                title = R.string.colmi_alert_enabled_title,
                icon = R.drawable.ic_notifications_active,
                defaultValue = false,
                connectedOnly = false,
            )
            seekbar(
                key = ColmiHealthAlertPrefs.PREF_ALERT_HR_HIGH,
                title = R.string.colmi_alert_hr_high_title,
                icon = R.drawable.ic_heartrate,
                min = 80,
                max = 200,
                defaultValue = 130,
                valueFormat = R.string.colmi_bpm_format,
                dependency = ColmiHealthAlertPrefs.PREF_ALERTS_ENABLED,
                connectedOnly = false,
            )
            seekbar(
                key = ColmiHealthAlertPrefs.PREF_ALERT_HR_LOW,
                title = R.string.colmi_alert_hr_low_title,
                icon = R.drawable.ic_heartrate,
                min = 30,
                max = 80,
                defaultValue = 45,
                valueFormat = R.string.colmi_bpm_format,
                dependency = ColmiHealthAlertPrefs.PREF_ALERTS_ENABLED,
                connectedOnly = false,
            )
            seekbar(
                key = ColmiHealthAlertPrefs.PREF_ALERT_SPO2_LOW,
                title = R.string.colmi_alert_spo2_low_title,
                icon = R.drawable.ic_spo2,
                min = 75,
                max = 98,
                defaultValue = 90,
                valueFormat = R.string.colmi_pct_format,
                dependency = ColmiHealthAlertPrefs.PREF_ALERTS_ENABLED,
                connectedOnly = false,
            )
            seekbar(
                key = ColmiHealthAlertPrefs.PREF_ALERT_TEMP_HIGH_TENTHS,
                title = R.string.colmi_alert_temp_high_title,
                icon = R.drawable.ic_temperature,
                min = 350,
                max = 410,
                defaultValue = 375,
                scale = 0.1,
                showValue = false,
                valueFormat = R.string.colmi_temp_c_format,
                dependency = ColmiHealthAlertPrefs.PREF_ALERTS_ENABLED,
                connectedOnly = false,
            )
            seekbar(
                key = ColmiHealthAlertPrefs.PREF_ALERT_TEMP_LOW_TENTHS,
                title = R.string.colmi_alert_temp_low_title,
                icon = R.drawable.ic_temperature,
                min = 250,
                max = 350,
                defaultValue = 300,
                scale = 0.1,
                showValue = false,
                valueFormat = R.string.colmi_temp_c_format,
                dependency = ColmiHealthAlertPrefs.PREF_ALERTS_ENABLED,
                connectedOnly = false,
            )
            switchSetting(
                key = ColmiHealthAlertPrefs.PREF_ALERT_BASELINE_ENABLED,
                title = R.string.colmi_alert_baseline_enabled_title,
                summary = R.string.colmi_alert_baseline_enabled_summary,
                icon = R.drawable.ic_tune,
                defaultValue = false,
                dependency = ColmiHealthAlertPrefs.PREF_ALERTS_ENABLED,
                connectedOnly = false,
            )
            list(
                key = ColmiHealthAlertPrefs.PREF_ALERT_BASELINE_DAYS,
                title = R.string.colmi_alert_baseline_days_title,
                icon = R.drawable.ic_calendar_today,
                defaultValue = "7",
                entriesRes = R.array.colmi_alert_baseline_day_entries,
                entryValuesRes = R.array.colmi_alert_baseline_day_values,
                dependency = ColmiHealthAlertPrefs.PREF_ALERT_BASELINE_ENABLED,
                connectedOnly = false,
            )
            seekbar(
                key = ColmiHealthAlertPrefs.PREF_ALERT_HR_BASELINE_DELTA,
                title = R.string.colmi_alert_hr_delta_title,
                icon = R.drawable.ic_heartrate,
                min = 10,
                max = 60,
                defaultValue = 25,
                valueFormat = R.string.colmi_bpm_delta_format,
                dependency = ColmiHealthAlertPrefs.PREF_ALERT_BASELINE_ENABLED,
                connectedOnly = false,
            )
            seekbar(
                key = ColmiHealthAlertPrefs.PREF_ALERT_SPO2_BASELINE_DELTA,
                title = R.string.colmi_alert_spo2_delta_title,
                icon = R.drawable.ic_spo2,
                min = 2,
                max = 15,
                defaultValue = 4,
                valueFormat = R.string.colmi_pct_delta_format,
                dependency = ColmiHealthAlertPrefs.PREF_ALERT_BASELINE_ENABLED,
                connectedOnly = false,
            )
            seekbar(
                key = ColmiHealthAlertPrefs.PREF_ALERT_TEMP_BASELINE_DELTA_TENTHS,
                title = R.string.colmi_alert_temp_delta_title,
                icon = R.drawable.ic_temperature,
                min = 5,
                max = 30,
                defaultValue = 15,
                scale = 0.1,
                showValue = false,
                valueFormat = R.string.colmi_temp_delta_format,
                dependency = ColmiHealthAlertPrefs.PREF_ALERT_BASELINE_ENABLED,
                connectedOnly = false,
            )
            list(
                key = ColmiHealthAlertPrefs.PREF_ALERT_COOLDOWN_MINUTES,
                title = R.string.colmi_alert_cooldown_title,
                icon = R.drawable.ic_timer,
                defaultValue = "60",
                entriesRes = R.array.colmi_alert_cooldown_entries,
                entryValuesRes = R.array.colmi_alert_cooldown_values,
                dependency = ColmiHealthAlertPrefs.PREF_ALERTS_ENABLED,
                connectedOnly = false,
            )
            switchSetting(
                key = ColmiHealthAlertPrefs.PREF_ALERT_QUIET_HOURS_ENABLED,
                title = R.string.colmi_alert_quiet_hours_title,
                summary = R.string.colmi_alert_quiet_hours_summary,
                icon = R.drawable.ic_power_settings_new,
                defaultValue = true,
                dependency = ColmiHealthAlertPrefs.PREF_ALERTS_ENABLED,
                connectedOnly = false,
            )
            time(
                key = ColmiHealthAlertPrefs.PREF_ALERT_QUIET_START,
                title = R.string.colmi_alert_quiet_start_title,
                icon = R.drawable.ic_start,
                dependency = ColmiHealthAlertPrefs.PREF_ALERT_QUIET_HOURS_ENABLED,
                defaultValue = "22:00",
                connectedOnly = false,
            )
            time(
                key = ColmiHealthAlertPrefs.PREF_ALERT_QUIET_END,
                title = R.string.colmi_alert_quiet_end_title,
                icon = R.drawable.ic_keyboard_tab,
                dependency = ColmiHealthAlertPrefs.PREF_ALERT_QUIET_HOURS_ENABLED,
                defaultValue = "07:00",
                connectedOnly = false,
            )
        }
        screen(
            key = "colmi_gestures_screen",
            title = R.string.colmi_gestures_screen_title,
            summary = R.string.colmi_gestures_screen_summary,
            icon = R.drawable.ic_touch_double,
        ) {
            info(
                key = "colmi_gestures_info",
                title = R.string.colmi_gestures_info_title,
                summary = R.string.colmi_gestures_info_summary,
                icon = R.drawable.ic_warning,
                connectedOnly = false,
            )
            switchSetting(
                key = ColmiGesturePrefs.PREF_GESTURES_ENABLED,
                title = R.string.colmi_gestures_enabled_title,
                summary = R.string.colmi_gestures_enabled_summary,
                icon = R.drawable.ic_touch_double,
                defaultValue = false,
                connectedOnly = false,
            )
            list(
                key = ColmiGesturePrefs.PREF_GESTURE_MODE,
                title = R.string.colmi_gesture_mode_title,
                icon = R.drawable.ic_tune,
                defaultValue = ColmiGesturePrefs.MODE_WAVE_02,
                entriesRes = R.array.colmi_gesture_mode_entries,
                entryValuesRes = R.array.colmi_gesture_mode_values,
                connectedOnly = false,
            )
            action(
                key = "colmi_force_stop_sensors_action",
                title = R.string.colmi_force_stop_sensors_title,
                summary = R.string.colmi_force_stop_sensors_summary,
                icon = R.drawable.ic_block,
                connectedOnly = false,
            ) { context, _ ->
                GBApplication.getDeviceSpecificSharedPrefs(device.address)
                    ?.edit()
                    ?.putBoolean(ColmiGesturePrefs.PREF_GESTURES_ENABLED, false)
                    ?.apply()
                GBApplication.deviceService(device).onTestNewFunction(
                    android.os.Bundle().apply {
                        putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_FORCE_STOP_SENSORS)
                    }
                )
                GB.toast(context, context.getString(R.string.colmi_force_stop_sensors_toast), android.widget.Toast.LENGTH_SHORT, GB.INFO)
                true
            }
            action(
                key = "colmi_reboot_ring_action",
                title = R.string.colmi_reboot_ring_title,
                summary = R.string.colmi_reboot_ring_summary,
                icon = R.drawable.ic_power_settings_new,
                connectedOnly = true,
            ) { context, _ ->
                AlertDialog.Builder(context)
                    .setTitle(R.string.colmi_reboot_ring_title)
                    .setMessage(R.string.colmi_reboot_ring_confirm_msg)
                    .setPositiveButton(R.string.colmi_reboot_ring_confirm_btn) { _, _ ->
                        GBApplication.getDeviceSpecificSharedPrefs(device.address)
                            ?.edit()
                            ?.putBoolean(ColmiGesturePrefs.PREF_GESTURES_ENABLED, false)
                            ?.apply()
                        GBApplication.deviceService(device).onTestNewFunction(
                            android.os.Bundle().apply {
                                putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_REBOOT_RING)
                            }
                        )
                        GB.toast(context, context.getString(R.string.colmi_reboot_ring_toast), android.widget.Toast.LENGTH_LONG, GB.INFO)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                true
            }
            list(
                key = ColmiGesturePrefs.PREF_GESTURE_SENSITIVITY,
                title = R.string.colmi_gesture_sensitivity_title,
                icon = R.drawable.ic_tune,
                defaultValue = ColmiGestureClassifier.Sensitivity.MEDIUM.prefValue,
                entriesRes = R.array.colmi_gesture_sensitivity_entries,
                entryValuesRes = R.array.colmi_gesture_sensitivity_values,
                connectedOnly = false,
            )
            seekbar(
                key = ColmiGesturePrefs.PREF_GESTURE_ARM_WINDOW_SEC,
                title = R.string.colmi_gesture_arm_window_title,
                icon = R.drawable.ic_timer,
                min = 2,
                max = 10,
                defaultValue = 4,
                valueFormat = R.string.colmi_seconds_format,
                connectedOnly = false,
            )
            seekbar(
                key = ColmiGesturePrefs.PREF_GESTURE_COOLDOWN_SEC,
                title = R.string.colmi_gesture_cooldown_title,
                icon = R.drawable.ic_timer,
                min = 1,
                max = 15,
                defaultValue = 3,
                valueFormat = R.string.colmi_seconds_format,
                connectedOnly = false,
            )
            switchSetting(
                key = ColmiGesturePrefs.PREF_GESTURE_VIBRATE,
                title = R.string.colmi_gesture_vibrate_title,
                icon = R.drawable.ic_vibration,
                defaultValue = true,
                connectedOnly = false,
            )
            list(
                key = ColmiGesturePrefs.PREF_GESTURE_ACTION,
                title = R.string.colmi_gesture_action_title,
                icon = R.drawable.ic_play,
                defaultValue = ColmiGesturePrefs.ACTION_MEDIA_PLAY_PAUSE,
                entriesRes = R.array.colmi_gesture_action_entries,
                entryValuesRes = R.array.colmi_gesture_action_values,
                connectedOnly = false,
            )
            text(
                key = ColmiGesturePrefs.PREF_GESTURE_INTENT_ACTION,
                title = R.string.colmi_gesture_intent_action_title,
                summary = R.string.colmi_gesture_intent_action_summary,
                icon = R.drawable.ic_send,
                defaultValue = "",
                connectedOnly = false,
            )
            text(
                key = ColmiGesturePrefs.PREF_GESTURE_INTENT_EXTRA_KEY,
                title = R.string.colmi_gesture_intent_extra_key_title,
                icon = R.drawable.ic_tune,
                defaultValue = "",
                connectedOnly = false,
            )
            text(
                key = ColmiGesturePrefs.PREF_GESTURE_INTENT_EXTRA_VALUE,
                title = R.string.colmi_gesture_intent_extra_value_title,
                icon = R.drawable.ic_tune,
                defaultValue = "",
                connectedOnly = false,
            )
            action(
                key = "colmi_gesture_test_mode_action",
                title = R.string.colmi_gesture_test_mode_title,
                summary = R.string.colmi_gesture_test_mode_summary,
                icon = R.drawable.ic_sensor_calibration,
                connectedOnly = false,
            ) { context, _ ->
                context.startActivity(Intent(context, ColmiGestureActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            }
        }
        screen(
            key = DeviceSpecificSettingsScreen.CONNECTION.key,
            title = R.string.pref_header_connection,
            icon = R.drawable.ic_mtu,
        ) {
            switchSetting(
                key = YawellRingSyncPrefs.PREF_AUTO_SYNC_ON_CONNECT,
                title = R.string.colmi_pref_auto_sync_title,
                summary = R.string.colmi_pref_auto_sync_summary,
                icon = R.drawable.ic_sync,
                defaultValue = true,
                connectedOnly = false,
            )
            switchSetting(
                key = YawellRingSyncPrefs.PREF_INTERVAL_SYNC_ENABLED,
                title = R.string.colmi_pref_interval_sync_enabled_title,
                summary = R.string.colmi_pref_interval_sync_enabled_summary,
                icon = R.drawable.ic_sync_alt,
                defaultValue = false,
                connectedOnly = false,
            )
            list(
                key = YawellRingSyncPrefs.PREF_INTERVAL_SYNC_MINUTES,
                title = R.string.colmi_pref_interval_sync_minutes_title,
                icon = R.drawable.ic_timer,
                dependency = YawellRingSyncPrefs.PREF_INTERVAL_SYNC_ENABLED,
                defaultValue = "60",
                entriesRes = R.array.colmi_interval_sync_entries,
                entryValuesRes = R.array.colmi_interval_sync_values,
                connectedOnly = false,
            )
            seekbar(
                key = YawellRingSyncPrefs.PREF_INTERVAL_SYNC_RETRY_COUNT,
                title = R.string.colmi_pref_interval_sync_retry_title,
                icon = R.drawable.ic_sync_alt,
                dependency = YawellRingSyncPrefs.PREF_INTERVAL_SYNC_ENABLED,
                min = 0,
                max = 5,
                defaultValue = 2,
                connectedOnly = false,
            )
            info(
                key = YawellRingSyncPrefs.PREF_LAST_SYNC_INFO,
                title = R.string.colmi_pref_last_sync_title,
                icon = R.drawable.ic_calendar_today,
                summaryProvider = { context, _ -> YawellRingSyncPrefs.formatLastSyncText(context, device) },
                connectedOnly = false,
            )
            action(
                key = YawellRingSyncPrefs.PREF_MANUAL_SYNC_NOW,
                title = R.string.colmi_pref_manual_sync_now_title,
                summary = R.string.colmi_pref_manual_sync_now_summary,
                icon = R.drawable.ic_sync,
                connectedOnly = false,
            ) { _, _ ->
                if (device.isInitialized) {
                    GBApplication.deviceService(device).onFetchRecordedData(RecordedDataTypes.TYPE_SYNC)
                } else {
                    GBApplication.deviceService(device).connect()
                }
                true
            }
            info(
                key = YawellRingSyncPrefs.PREF_CAPABILITIES_SUMMARY,
                title = R.string.colmi_pref_capabilities_title,
                icon = R.drawable.ic_device_smartring,
                summaryProvider = { context, _ -> YawellRingCapabilities.formatCapabilitySummary(context, device) },
                connectedOnly = false,
            )
            action(
                key = "colmi_apply_lowest_power_preset",
                title = R.string.colmi_pref_lowest_power_title,
                summary = R.string.colmi_pref_lowest_power_summary,
                icon = R.drawable.ic_battery_full,
                connectedOnly = false,
            ) { context, _ ->
                val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address)
                prefs?.edit()
                    ?.putString(DeviceSettingsPreferenceConst.PREF_HEARTRATE_MEASUREMENT_INTERVAL, "0")
                    ?.putBoolean(DeviceSettingsPreferenceConst.PREF_HEARTRATE_STRESS_MONITORING, false)
                    ?.putBoolean(DeviceSettingsPreferenceConst.PREF_SPO2_ALL_DAY_MONITORING, false)
                    ?.putBoolean(DeviceSettingsPreferenceConst.PREF_HRV_ALL_DAY_MONITORING, false)
                    ?.putBoolean(DeviceSettingsPreferenceConst.PREF_TEMPERATURE_ALL_DAY_MONITORING, false)
                    ?.putBoolean(ColmiGesturePrefs.PREF_GESTURES_ENABLED, false)
                    ?.putString(ColmiSensorSchedulePrefs.PREF_QUERY_HR_MINUTES, "0")
                    ?.putString(ColmiSensorSchedulePrefs.PREF_QUERY_SPO2_MINUTES, "0")
                    ?.putString(ColmiSensorSchedulePrefs.PREF_QUERY_STRESS_MINUTES, "0")
                    ?.putString(ColmiSensorSchedulePrefs.PREF_QUERY_HRV_MINUTES, "0")
                    ?.putString(ColmiSensorSchedulePrefs.PREF_QUERY_TEMP_MINUTES, "0")
                    ?.putBoolean(ColmiHealthAlertPrefs.PREF_ALERTS_ENABLED, false)
                    ?.apply()
                GBApplication.getPrefs().getPreferences().edit()
                    .putBoolean("show_connection_notification", false)
                    .apply()
                if (device.isInitialized) {
                    val svc = GBApplication.deviceService(device)
                    listOf(
                        DeviceSettingsPreferenceConst.PREF_HEARTRATE_MEASUREMENT_INTERVAL,
                        DeviceSettingsPreferenceConst.PREF_HEARTRATE_STRESS_MONITORING,
                        DeviceSettingsPreferenceConst.PREF_SPO2_ALL_DAY_MONITORING,
                        DeviceSettingsPreferenceConst.PREF_HRV_ALL_DAY_MONITORING,
                        DeviceSettingsPreferenceConst.PREF_TEMPERATURE_ALL_DAY_MONITORING,
                        ColmiGesturePrefs.PREF_GESTURES_ENABLED,
                    ).forEach { key -> svc.onSendConfiguration(key) }
                    svc.onTestNewFunction(
                        android.os.Bundle().apply {
                            putString(YawellRingConstants.EXTRA_TEST_ACTION, YawellRingConstants.TEST_ACTION_FORCE_STOP_SENSORS)
                        }
                    )
                }
                GB.toast(context, context.getString(R.string.colmi_pref_lowest_power_applied), android.widget.Toast.LENGTH_SHORT, GB.INFO)
                true
            }
        }
        screen(
            key = DeviceSpecificSettingsScreen.CALLS_AND_NOTIFICATIONS.key,
            title = R.string.pref_header_calls_and_notifications,
            icon = R.drawable.ic_notifications,
            visibleWhen = { supportsAppNotifications(device) },
        ) {
            seekbar(
                key = YawellRingConstants.PREF_NOTIFICATION_VIBRATION_COUNT,
                title = R.string.pref_header_vibration_count,
                icon = R.drawable.ic_vibration,
                min = 1,
                max = 5,
                defaultValue = 3,
            )
        }
        screen(
            key = DeviceSpecificSettingsScreen.DISPLAY.key,
            title = R.string.pref_header_display,
            icon = R.drawable.ic_device_display,
            visibleWhen = { hasDisplay() },
        ) {
            switchSetting(
                key = "display_enabled",
                title = R.string.pref_display_enabled_title,
                summary = R.string.pref_display_enabled_summary,
                icon = R.drawable.ic_power_settings_new,
                defaultValue = false,
            )
            list(
                key = "wearlocation",
                title = R.string.prefs_wearside,
                dependency = "display_enabled",
                defaultValue = "left",
                icon = R.drawable.ic_switch_left,
                entriesRes = R.array.wearside,
                entryValuesRes = R.array.wearmode_values,
            )
            seekbar(
                key = "screen_brightness",
                title = R.string.pref_screen_brightness,
                icon = R.drawable.ic_wb_sunny,
                dependency = "display_enabled",
                defaultValue = 2,
                max = 4,
            )
            switchSetting(
                key = "display_all_day",
                title = R.string.pref_display_enabled_all_day_title,
                summary = R.string.pref_display_enabled_all_day_summary,
                icon = R.drawable.ic_timer,
                dependency = "display_enabled",
                disableDependentsState = true,
                defaultValue = true,
            )
            time(
                key = "display_on_start",
                title = R.string.mi2_prefs_do_not_disturb_start,
                icon = R.drawable.ic_start,
                dependency = "display_all_day",
                defaultValue = "07:00",
            )
            time(
                key = "display_on_end",
                title = R.string.mi2_prefs_do_not_disturb_end,
                icon = R.drawable.ic_keyboard_tab,
                dependency = "display_all_day",
                defaultValue = "22:00",
            )
        }
        screen(
            key = DeviceSpecificSettingsScreen.DEVELOPER.key,
            title = R.string.pref_title_developer_settings,
            icon = R.drawable.ic_developer_mode,
        ) {
            action(
                key = "colmi_packet_inspector_action",
                title = R.string.colmi_packet_inspector_title,
                summary = R.string.colmi_packet_inspector_summary,
                icon = R.drawable.ic_deployed_code,
                connectedOnly = false,
            ) { context, _ ->
                context.startActivity(Intent(context, ColmiPacketInspectorActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            }
            action(
                key = "colmi_raw_sensor_action",
                title = R.string.colmi_raw_sensor_title,
                summary = R.string.colmi_raw_sensor_summary,
                icon = R.drawable.ic_sensor_calibration,
                connectedOnly = false,
            ) { context, _ ->
                context.startActivity(Intent(context, ColmiRawSensorActivity::class.java).putExtra(GBDevice.EXTRA_DEVICE, device))
                true
            }
        }
    }

    override fun getMaxHeartRateMeasurementsGapMinutes(device: GBDevice): Int {
        val prefs = GBApplication.getDevicePrefs(device)
        val intervalSeconds = prefs.getLong(DeviceSettingsPreferenceConst.PREF_HEARTRATE_MEASUREMENT_INTERVAL, 0L)
        val intervalMinutes = (intervalSeconds / 60L).toInt()
        val phoneQueryMinutes = ColmiSensorSchedulePrefs.getIntervalMinutes(device, ColmiSensorSchedulePrefs.Metric.HEART_RATE)
        return maxOf(15, maxOf(intervalMinutes, phoneQueryMinutes) + 10)
    }

    override fun getCardItems(device: GBDevice): MutableList<DeviceCardItem> {
        // Omit the standalone HR-only card item since "Measure now" already covers HR, SpO2, Stress, and HRV.
        val items = super.getCardItems(device).filterNot { it is HeartRateCardItem }.toMutableList()
        items.add(
            ActionCardItem(
                DeviceCardAction.forActivity(
                    R.drawable.ic_health,
                    R.string.colmi_measure_now_title,
                    ColmiMeasureNowActivity::class.java
                ),
                visible = { it.isInitialized },
            )
        )
        return items
    }

    override fun getGattConnectTimeoutMs(device: GBDevice): Long {
        return 15_000L
    }

    override fun getLiveActivityFragmentPulseInterval(): Int {
        return 2000
    }

    override fun getDeviceKind(device: GBDevice): DeviceCoordinator.DeviceKind? {
        return DeviceCoordinator.DeviceKind.RING
    }
}
