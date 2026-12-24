package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring;

import org.junit.jupiter.api.Test;

import java.util.Calendar;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class YawellRingPacketDecoderTest {

    @Test
    public void decodesManualMeasureResultsAndErrors() {
        byte[] spo2Packet = new byte[16];
        spo2Packet[0] = YawellRingConstants.CMD_MANUAL_HEART_RATE;
        spo2Packet[1] = YawellRingConstants.MEASURE_TYPE_SPO2;
        spo2Packet[2] = 0x00;
        spo2Packet[3] = 98;
        YawellRingPacketHandler.ManualMeasureResult spo2 = YawellRingPacketHandler.decodeManualMeasurePacket(spo2Packet);
        assertNotNull(spo2);
        assertEquals(YawellRingConstants.MEASURE_TYPE_SPO2, spo2.measureType);
        assertEquals(0, spo2.errorCode);
        assertEquals(98, spo2.value);

        byte[] errPacket = new byte[16];
        errPacket[0] = YawellRingConstants.CMD_MANUAL_HEART_RATE;
        errPacket[1] = YawellRingConstants.MEASURE_TYPE_HRV;
        errPacket[2] = 0x01; // not worn / worn incorrectly
        YawellRingPacketHandler.ManualMeasureResult hrvErr = YawellRingPacketHandler.decodeManualMeasurePacket(errPacket);
        assertNotNull(hrvErr);
        assertEquals(YawellRingConstants.MEASURE_TYPE_HRV, hrvErr.measureType);
        assertEquals(1, hrvErr.errorCode);
    }

    @Test
    public void respectsHrIntervalEnabledFlag() {
        byte[] disabledPacket = new byte[]{0x16, 0x01, 0x02, 0x1e, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x37};
        assertEquals(0, YawellRingPacketHandler.decodeHrIntervalMinutes(disabledPacket));

        byte[] enabledPacket = new byte[]{0x16, 0x01, 0x01, 0x05, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x1d};
        assertEquals(5, YawellRingPacketHandler.decodeHrIntervalMinutes(enabledPacket));
    }

    @Test
    public void preservesQuarterHourActivityMinutes() {
        // slot 5 -> 5 / 4 = 1h, 5 % 4 * 15 = 15m -> 01:15
        assertEquals(1, YawellRingPacketHandler.activitySlotHour((byte) 5));
        assertEquals(15, YawellRingPacketHandler.activitySlotMinute((byte) 5));
        // slot 95 -> 23:45
        assertEquals(23, YawellRingPacketHandler.activitySlotHour((byte) 95));
        assertEquals(45, YawellRingPacketHandler.activitySlotMinute((byte) 95));
    }

    @Test
    public void decodesMenstrualSettingsRoundTrip() {
        byte[] payload = YawellRingPacketHandler.encodeMenstrualSettingsPayload(
                true, 5, 28, 12, true, 2, 1, 9, 30
        );
        byte[] packet = new byte[16];
        System.arraycopy(payload, 0, packet, 0, payload.length);
        YawellRingPacketHandler.MenstrualSettings decoded = YawellRingPacketHandler.decodeMenstrualSettingsPacket(packet);
        assertNotNull(decoded);
        assertTrue(decoded.enabled);
        assertEquals(5, decoded.periodDays);
        assertEquals(28, decoded.cycleDays);
        assertEquals(12, decoded.daysUntilNext);
        assertTrue(decoded.alarmEnabled);
        assertEquals(9, decoded.alarmHour);
        assertEquals(30, decoded.alarmMinute);

        byte[] disabledPayload = YawellRingPacketHandler.encodeMenstrualSettingsPayload(
                false, 5, 28, 0, false, 0, 0, 8, 0
        );
        byte[] disabledPacket = new byte[16];
        System.arraycopy(disabledPayload, 0, disabledPacket, 0, disabledPayload.length);
        YawellRingPacketHandler.MenstrualSettings off = YawellRingPacketHandler.decodeMenstrualSettingsPacket(disabledPacket);
        assertNotNull(off);
        assertFalse(off.enabled);
        assertFalse(off.alarmEnabled);
    }

    @Test
    public void decodesBigDataHeartRate0x75Samples() {
        // Header: bc 75 <lenLo=6> <lenHi=0> <crcLo> <crcHi>
        // Day header: daysAgo=0, count/range=5, samples=[65, 0, 72, 255]
        byte[] packet = new byte[]{
                (byte) 0xbc, 0x75, 0x06, 0x00, 0x00, 0x00,
                0x00, 0x05, 65, 0, 72, (byte) 255
        };
        Calendar cal = Calendar.getInstance();
        cal.set(2026, Calendar.DECEMBER, 20, 0, 0, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long dayStart = cal.getTimeInMillis();
        long nowMs = dayStart + 60 * 60 * 1000L; // 01:00

        List<YawellRingPacketHandler.DecodedBigDataHr> parsed =
                YawellRingPacketHandler.decodeBigDataHeartRate(packet, dayStart, nowMs);
        assertEquals(2, parsed.size());
        assertEquals(65, parsed.get(0).heartRate);
        assertEquals(dayStart, parsed.get(0).timestampMs);
        assertEquals(72, parsed.get(1).heartRate);
        assertEquals(dayStart + 10 * 60 * 1000L, parsed.get(1).timestampMs);
    }

    @Test
    public void decodesHistoricalTemperature0x25Samples() {
        byte[] packet = new byte[56];
        packet[0] = YawellRingConstants.CMD_BIG_DATA_V2;
        packet[1] = YawellRingConstants.BIG_DATA_TYPE_TEMPERATURE;
        packet[2] = 50; // len lo
        packet[3] = 0;  // len hi
        packet[6] = 0;  // daysAgo = 0
        packet[7] = 0x1e;
        // 00:00 -> raw=142 -> 20 + 14.2 = 34.2 C
        packet[8] = (byte) 142;
        // 00:30 -> raw=0 (missing)
        packet[9] = 0;
        // 01:00 -> raw=155 -> 20 + 15.5 = 35.5 C
        packet[10] = (byte) 155;

        Calendar cal = Calendar.getInstance();
        cal.set(2026, Calendar.DECEMBER, 20, 0, 0, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long midnight = cal.getTimeInMillis();

        List<YawellRingPacketHandler.DecodedTemperatureSample> samples =
                YawellRingPacketHandler.decodeHistoricalTemperature(packet, midnight);
        assertEquals(2, samples.size());
        assertEquals(34.2f, samples.get(0).celsius, 0.01f);
        assertEquals(midnight, samples.get(0).timestampMs);
        assertEquals(35.5f, samples.get(1).celsius, 0.01f);
        assertEquals(midnight + 60 * 60 * 1000L, samples.get(1).timestampMs);
    }

    @Test
    public void deviceInfosOmitsBluetoothAddresses() {
        nodomain.freeyourgadget.gadgetbridge.impl.GBDevice device =
                new nodomain.freeyourgadget.gadgetbridge.impl.GBDevice(
                        "AA:BB:CC:DD:EE:FF",
                        "11:22:33:44:55:66",
                        "COLMI Ring 2",
                        null,
                        null,
                        nodomain.freeyourgadget.gadgetbridge.model.DeviceType.COLMI_R02
                );
        for (nodomain.freeyourgadget.gadgetbridge.model.ItemWithDetails item : device.getDeviceInfos()) {
            assertFalse("ADDR: ".equals(item.getName()));
            assertFalse("ADDR2: ".equals(item.getName()));
            String details = item.getDetails() == null ? "" : item.getDetails();
            assertFalse(details.contains("AA:BB:CC:DD:EE:FF"));
            assertFalse(details.contains("11:22:33:44:55:66"));
        }
    }

    @Test
    public void encodesHeartRateIntervalPayloads() {
        byte[] offPayload = YawellRingPacketHandler.encodeHeartRateIntervalPayload(0L);
        assertArrayEquals(new byte[]{0x16, 0x02, 0x02, 0x00}, offPayload);

        byte[] fiveMinPayload = YawellRingPacketHandler.encodeHeartRateIntervalPayload(300L);
        assertArrayEquals(new byte[]{0x16, 0x02, 0x01, 0x05}, fiveMinPayload);

        byte[] hourClampedPayload = YawellRingPacketHandler.encodeHeartRateIntervalPayload(5400L);
        assertArrayEquals(new byte[]{0x16, 0x02, 0x01, 0x3c}, hourClampedPayload);
    }
}
