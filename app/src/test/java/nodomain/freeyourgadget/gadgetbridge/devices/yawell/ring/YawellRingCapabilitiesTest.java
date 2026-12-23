package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class YawellRingCapabilitiesTest {

    @Test
    public void parsesSetDateTimeCapabilities() {
        byte[] packet = new byte[]{
                0x01,       // CMD_SET_DATE_TIME
                0x01,       // supportsTemperature
                0x00,       // supportsPlate
                0x01,       // supportMenstruation
                0x12,       // flags1: SpO2 (0x02) + OneKeyCheck (0x10)
                0x00, 0x00, // width
                0x00, 0x00, // height
                0x01,       // newSleep
                0x00,       // maxWatchFace
                0x00,       // flags2
                0x01,       // flags3: manual HR (0x01)
                0x00,       // maxContacts
                0x30,       // flags4: pressure (0x10) + HRV (0x20)
                0x56        // crc
        };

        YawellRingCapabilities.Snapshot snapshot = YawellRingCapabilities.parseSetDateTimeResponse(packet);
        assertNotNull(snapshot);
        assertTrue(snapshot.supportsTemperature);
        assertFalse(snapshot.supportsPlate);
        assertTrue(snapshot.supportsMenstruation);
        assertTrue(snapshot.supportsBloodOxygen);
        assertTrue(snapshot.supportsOneKeyCheck);
        assertTrue(snapshot.supportsManualHeartRate);
        assertTrue(snapshot.supportsPressure);
        assertTrue(snapshot.supportsHrv);
        assertTrue(snapshot.useNewSleepProtocol);
    }

    @Test
    public void rejectsErrorResponseAndShortPackets() {
        byte[] errorPacket = new byte[16];
        errorPacket[0] = (byte) 0x81; // error bit set on 0x01
        assertNull(YawellRingCapabilities.parseSetDateTimeResponse(errorPacket));
        assertNull(YawellRingCapabilities.parseSetDateTimeResponse(new byte[]{0x01, 0x01}));
    }

    @Test
    public void detectsBigDataHr0x75FeatureFlag() {
        byte[] enabled = new byte[16];
        enabled[0] = 0x3c;
        enabled[8] = 0x08;
        assertTrue(YawellRingCapabilities.parseBigDataHrFlag0x3c(enabled));

        byte[] disabled = new byte[16];
        disabled[0] = 0x3c;
        disabled[8] = 0x00;
        assertFalse(YawellRingCapabilities.parseBigDataHrFlag0x3c(disabled));
    }
}
