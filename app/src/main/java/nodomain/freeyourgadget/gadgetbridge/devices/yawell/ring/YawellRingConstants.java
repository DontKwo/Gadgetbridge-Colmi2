/*  Copyright (C) 2024 Arjan Schrijver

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

import java.util.UUID;

public class YawellRingConstants {
    public static final UUID CHARACTERISTIC_SERVICE_V1 = UUID.fromString("6e40fff0-b5a3-f393-e0a9-e50e24dcca9e");
    public static final UUID CHARACTERISTIC_SERVICE_V2 = UUID.fromString("de5bf728-d711-4e47-af26-65e3012a5dc7");
    public static final UUID CHARACTERISTIC_WRITE = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    public static final UUID CHARACTERISTIC_COMMAND = UUID.fromString("de5bf72a-d711-4e47-af26-65e3012a5dc7");
    public static final UUID CHARACTERISTIC_NOTIFY_V1 = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    public static final UUID CHARACTERISTIC_NOTIFY_V2 = UUID.fromString("de5bf729-d711-4e47-af26-65e3012a5dc7");

    public static final byte CMD_SET_DATE_TIME = 0x01;
    public static final byte CMD_BUTTON = 0x02;
    public static final byte CMD_BATTERY = 0x03;
    public static final byte CMD_PHONE_NAME = 0x04;
    public static final byte CMD_DISPLAY_PREF = 0x05;
    public static final byte CMD_POWER_OFF = 0x08;
    public static final byte CMD_PREFERENCES = 0x0a;
    public static final byte CMD_SYNC_HEART_RATE = 0x15;
    public static final byte CMD_AUTO_HR_PREF = 0x16;
    public static final byte CMD_REALTIME_HEART_RATE = 0x1e;
    public static final byte CMD_GOALS = 0x21;
    public static final byte CMD_AUTO_SPO2_PREF = 0x2c;
    public static final byte CMD_PACKET_SIZE = 0x2f;
    public static final byte CMD_AUTO_STRESS_PREF = 0x36;
    public static final byte CMD_SYNC_STRESS = 0x37;
    public static final byte CMD_AUTO_HRV_PREF = 0x38;
    public static final byte CMD_SYNC_HRV = 0x39;
    public static final byte CMD_AUTO_TEMP_PREF = 0x3a;
    public static final byte CMD_SYNC_ACTIVITY = 0x43;
    public static final byte CMD_FIND_DEVICE = 0x50;
    public static final byte CMD_MANUAL_HEART_RATE = 0x69;
    public static final byte CMD_PUSH_MESSAGE = 0x72;
    public static final byte CMD_NOTIFICATION = 0x73;
    public static final byte CMD_BIG_DATA_V2 = (byte) 0xbc;
    public static final byte CMD_FACTORY_RESET = (byte) 0xff;

    public static final byte PREF_READ = 0x01;
    public static final byte PREF_WRITE = 0x02;
    public static final byte PREF_DELETE = 0x03;

    public static final byte NOTIFICATION_NEW_HR_DATA = 0x01;
    public static final byte NOTIFICATION_NEW_SPO2_DATA = 0x03;
    public static final byte NOTIFICATION_NEW_STEPS_DATA = 0x04;
    public static final byte NOTIFICATION_BATTERY_LEVEL = 0x0c;
    public static final byte NOTIFICATION_LIVE_ACTIVITY = 0x12;

    // Push message types. The H59 firmware vibrates for types 0x01-0x0e
    // (all with the same short buzz) and ignores 0x0f and above.
    public static final byte PUSH_TYPE_CALL_INCOMING = 0x00;
    public static final byte PUSH_TYPE_SMS = 0x01;
    public static final byte PUSH_TYPE_CALL_STOP = 0x04;
    public static final int PUSH_CHUNK_SIZE = 11;
    public static final int PUSH_MAX_CHUNKS = 4;
    public static final String PREF_NOTIFICATION_VIBRATION_COUNT = "yawell_notification_vibration_count";
    public static final String PREF_BUTTON_ACTION_ENABLE = "button_action_enable";
    public static final String PREF_BUTTON_ACTION_VIBRATE = "button_action_vibrate";
    public static final String PREF_BUTTON_ACTION_PRESS_COUNT = "button_action_press_count";
    public static final String PREF_BUTTON_ACTION_PRESS_MAX_INTERVAL = "button_action_press_max_interval";
    public static final String PREF_BUTTON_ACTION_BROADCAST_DELAY = "button_action_broadcast_delay";
    public static final String PREF_BUTTON_ACTION_BROADCAST = "button_action_broadcast";
    public static final String PREF_BUTTON_ACTION_SELECTION_OFF = "UNKNOWN";
    public static final String PREF_BUTTON_ACTION_SELECTION_BROADCAST = "BROADCAST";
    public static final String PREF_BUTTON_ACTION_SELECTION_FITNESS_APP_START = "FITNESS_CONTROL_START";
    public static final String PREF_BUTTON_ACTION_SELECTION_FITNESS_APP_STOP = "FITNESS_CONTROL_STOP";
    public static final String PREF_BUTTON_ACTION_SELECTION_FITNESS_APP_TOGGLE = "FITNESS_CONTROL_TOGGLE";

    public static final byte BIG_DATA_TYPE_TEMPERATURE = 0x25;
    public static final byte BIG_DATA_TYPE_SLEEP = 0x27;
    public static final byte BIG_DATA_TYPE_SPO2 = 0x2a;
    public static final byte BIG_DATA_TYPE_ALARM = 0x2c;

    public static final byte SLEEP_TYPE_LIGHT = 0x02;
    public static final byte SLEEP_TYPE_DEEP = 0x03;
    public static final byte SLEEP_TYPE_REM = 0x04;
    public static final byte SLEEP_TYPE_AWAKE = 0x05;

    public static final byte ALARM_OP_READ = 0x01;
    public static final byte ALARM_OP_WRITE = 0x02;
    public static final byte ALARM_FLAG_ENABLED = (byte) 0x80;

    public static final byte CMD_MENSTRUAL_PREF = 0x2b;
    public static final byte CMD_MANUAL_MEASURE_STOP = 0x6a;
    public static final byte CMD_RAW_SENSOR = (byte) 0xa1;
    public static final byte BIG_DATA_TYPE_HEART_RATE = 0x75;

    public static final int MEASURE_TYPE_HEART_RATE = 0x01;
    public static final int MEASURE_TYPE_SPO2 = 0x03;
    public static final int MEASURE_TYPE_STRESS = 0x08;
    public static final int MEASURE_TYPE_HRV = 0x0a;

    public static final String ACTION_COLMI_MEASURE_RESULT = "nodomain.freeyourgadget.gadgetbridge.COLMI_MEASURE_RESULT";
    public static final String ACTION_COLMI_TEMP_SYNC_RESULT = "nodomain.freeyourgadget.gadgetbridge.COLMI_TEMP_SYNC_RESULT";
    public static final String ACTION_COLMI_MENSTRUAL_SETTINGS = "nodomain.freeyourgadget.gadgetbridge.COLMI_MENSTRUAL_SETTINGS";
    public static final String EXTRA_DEVICE_ADDRESS = "colmi_device_address";
    public static final String EXTRA_MEASURE_TYPE = "colmi_measure_type";
    public static final String EXTRA_MEASURE_ERROR = "colmi_measure_error";
    public static final String EXTRA_MEASURE_VALUE = "colmi_measure_value";
    public static final String EXTRA_MEASURE_TIMESTAMP = "colmi_measure_timestamp";
    public static final String EXTRA_TEMP_SAMPLE_COUNT = "colmi_temp_sample_count";
    public static final String EXTRA_TEMP_PACKET_LEN = "colmi_temp_packet_len";
    public static final String EXTRA_MENSTRUAL_SUMMARY = "colmi_menstrual_summary";

    public static final String EXTRA_TEST_ACTION = "colmi_test_action";
    public static final String TEST_ACTION_MEASURE_START = "measure_start";
    public static final String TEST_ACTION_MEASURE_STOP = "measure_stop";
    public static final String TEST_ACTION_TEMP_SYNC = "temp_sync";
    public static final String TEST_ACTION_MENSTRUAL_READ = "menstrual_read";
    public static final String TEST_ACTION_MENSTRUAL_WRITE = "menstrual_write";
    public static final String TEST_ACTION_RAW_SENSOR_START = "raw_sensor_start";
    public static final String TEST_ACTION_RAW_SENSOR_STOP = "raw_sensor_stop";
    public static final String TEST_ACTION_GESTURE_TEST_START = "gesture_test_start";
    public static final String TEST_ACTION_GESTURE_TEST_STOP = "gesture_test_stop";
    public static final String TEST_ACTION_WAVE_TEST_START = "wave_test_start";
    public static final String TEST_ACTION_WAVE_TEST_STOP = "wave_test_stop";
    public static final String TEST_ACTION_HYBRID_TEST_START = "hybrid_test_start";
    public static final String TEST_ACTION_HYBRID_TEST_STOP = "hybrid_test_stop";
    public static final String TEST_ACTION_LAB_RECORD_START = "lab_record_start";
    public static final String TEST_ACTION_LAB_RECORD_STOP = "lab_record_stop";
    public static final String TEST_ACTION_CALIBRATION_START = "calibration_start";
    public static final String TEST_ACTION_CALIBRATION_STOP = "calibration_stop";
    public static final String TEST_ACTION_CALIBRATION_TAG = "calibration_tag";
    public static final String TEST_ACTION_CALIBRATION_QUERY = "calibration_query";
    public static final String EXTRA_CALIBRATION_TAG = "colmi_calibration_tag";
    public static final String EXTRA_CALIBRATION_RUNNING = "colmi_calibration_running";
    public static final String EXTRA_CALIBRATION_DURATION_MS = "colmi_calibration_duration_ms";
    public static final String EXTRA_CALIBRATION_SAMPLES = "colmi_calibration_samples";
    public static final String EXTRA_CALIBRATION_WAVES = "colmi_calibration_waves";
    public static final String EXTRA_CALIBRATION_PEAK_STEP = "colmi_calibration_peak_step";
    public static final String EXTRA_CALIBRATION_PEAK_MD = "colmi_calibration_peak_md";
    public static final String EXTRA_CALIBRATION_FALSE_COUNT = "colmi_calibration_false_count";
    public static final String EXTRA_CALIBRATION_REPORT_HEADLINE = "colmi_calibration_report_headline";
    public static final String EXTRA_CALIBRATION_REPORT_DETAILS = "colmi_calibration_report_details";
    public static final String EXTRA_CALIBRATION_APPLIED = "colmi_calibration_applied";
    public static final String ACTION_COLMI_CALIBRATION_STATUS = "nodomain.freeyourgadget.gadgetbridge.COLMI_CALIBRATION_STATUS";
    public static final String EXTRA_LAB_LABEL = "colmi_lab_label";
    public static final String EXTRA_LAB_SESSION_ID = "colmi_lab_session_id";
    public static final String TEST_ACTION_FORCE_STOP_SENSORS = "force_stop_sensors";
    public static final String TEST_ACTION_REBOOT_RING = "reboot_ring";

    public static final byte BUTTON_SUB_ACK = 0x00;
    public static final byte BUTTON_SUB_WAVE_DETECTED = 0x02;
    public static final byte BUTTON_SUB_WAVE_ENABLE = 0x04;
    public static final byte BUTTON_SUB_WAVE_WAIT = 0x05;
    public static final byte BUTTON_SUB_WAVE_DISABLE = 0x06;

    public static final String ACTION_COLMI_PACKET_LOGGED = "nodomain.freeyourgadget.gadgetbridge.COLMI_PACKET_LOGGED";
    public static final String ACTION_COLMI_RAW_SENSOR = "nodomain.freeyourgadget.gadgetbridge.COLMI_RAW_SENSOR";
    public static final String ACTION_COLMI_RAW_STREAM_STOPPED = "nodomain.freeyourgadget.gadgetbridge.COLMI_RAW_STREAM_STOPPED";
    public static final String ACTION_COLMI_GESTURE_EVENT = "nodomain.freeyourgadget.gadgetbridge.COLMI_GESTURE_EVENT";
    public static final String EXTRA_RAW_STOP_REASON = "colmi_raw_stop_reason";
    public static final String EXTRA_RAW_SUBTYPE = "colmi_raw_subtype";
    public static final String EXTRA_RAW_X = "colmi_raw_x";
    public static final String EXTRA_RAW_Y = "colmi_raw_y";
    public static final String EXTRA_RAW_Z = "colmi_raw_z";
    public static final String EXTRA_RAW_HEX = "colmi_raw_hex";
    public static final String EXTRA_RAW_TIMESTAMP = "colmi_raw_timestamp";
    public static final String EXTRA_GESTURE_EVENT = "colmi_gesture_event";
    public static final String EXTRA_GESTURE_STATE = "colmi_gesture_state";
    public static final String EXTRA_GESTURE_TYPE = "colmi_gesture_type";
    public static final String EXTRA_GESTURE_DYN_G = "colmi_gesture_dyn_g";
    public static final String EXTRA_GESTURE_ACTION_SUMMARY = "colmi_gesture_action_summary";
}
