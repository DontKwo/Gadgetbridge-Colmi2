package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.abs

class ColmiPacketDecoderTest {

    @Before
    fun clearLogger() {
        ColmiPacketLogger.clear()
    }

    @Test
    fun signExtend12Bit_handlesPositiveZeroAndNegativeValues() {
        assertEquals(0, ColmiPacketDecoder.signExtend12Bit(0))
        assertEquals(512, ColmiPacketDecoder.signExtend12Bit(512))
        assertEquals(2047, ColmiPacketDecoder.signExtend12Bit(2047))
        assertEquals(-2048, ColmiPacketDecoder.signExtend12Bit(2048))
        assertEquals(-512, ColmiPacketDecoder.signExtend12Bit(3584))
        assertEquals(-1, ColmiPacketDecoder.signExtend12Bit(4095))
    }

    @Test
    fun decodeRawSensor0xA1_restGravityMagnitudeIsOneG() {
        // STK8321 +/-4g, 12-bit -> 512 counts/g = 0x200
        // Packed layout: b2..3 = Y (0), b4..5 = Z (512 -> 0x200 => b4=0x20, b5=0x00), b6..7 = X (0)
        val pkt = ByteArray(16)
        pkt[0] = 0xA1.toByte()
        pkt[1] = 0x03
        pkt[4] = 0x20
        pkt[5] = 0x00

        val sample = ColmiPacketDecoder.decodeRawSensor0xA1(pkt)
        assertNotNull(sample)
        assertEquals(0, sample!!.rawX)
        assertEquals(0, sample.rawY)
        assertEquals(512, sample.rawZ)
        assertTrue(abs(sample.gz - 1.0) < 0.001)
        assertTrue("Expected ~1.0g magnitude at rest, got ${sample.magnitudeG}", abs(sample.magnitudeG - 1.0) < 0.001)
    }

    @Test
    fun decodeRawSensor0xA1_handlesNegativeAxesCorrectly() {
        // X = -512 (0xE00 -> b6=0xE0, b7=0x00), Y = +512 (0x200 -> b2=0x20, b3=0x00), Z = 0
        val pkt = ByteArray(16)
        pkt[0] = 0xA1.toByte()
        pkt[1] = 0x03
        pkt[2] = 0x20
        pkt[3] = 0x00
        pkt[6] = 0xE0.toByte()
        pkt[7] = 0x00

        val sample = ColmiPacketDecoder.decodeRawSensor0xA1(pkt)
        assertNotNull(sample)
        assertEquals(-512, sample!!.rawX)
        assertEquals(512, sample.rawY)
        assertEquals(0, sample.rawZ)
        assertTrue(abs(sample.gx + 1.0) < 0.001)
        assertTrue(abs(sample.gy - 1.0) < 0.001)
        assertTrue(abs(sample.magnitudeG - kotlin.math.sqrt(2.0)) < 0.01)
    }

    @Test
    fun decode_marksUnknownOpcodesVisibleAndUnpacked() {
        val unknown = ByteArray(16)
        unknown[0] = 0x9E.toByte()
        unknown[1] = 0x42
        val decoded = ColmiPacketDecoder.decode("RX", YawellRingConstants.CHARACTERISTIC_NOTIFY_V1, unknown)
        assertFalse(decoded.known)
        assertTrue(decoded.summary.contains("[UNKNOWN]"))
        assertTrue(decoded.summary.contains("9E", ignoreCase = true))
    }

    @Test
    fun decode_identifiesV2BigDataAndHidReport() {
        val v2Temp = byteArrayOf(0xBC.toByte(), 0x25, 0x10, 0x00, 0x34, 0x12, 0x00, 0x00)
        val decodedV2 = ColmiPacketDecoder.decode("RX", YawellRingConstants.CHARACTERISTIC_NOTIFY_V2, v2Temp)
        assertTrue(decodedV2.known)
        assertTrue(decodedV2.summary.contains("Temperature"))

        val hidUuid = java.util.UUID.fromString("00002a33-0000-1000-8000-00805f9b34fb")
        val hidPkt = byteArrayOf(0x01, 0x05, (-3).toByte())
        val decodedHid = ColmiPacketDecoder.decode("RX", hidUuid, hidPkt)
        assertTrue(decodedHid.known)
        assertEquals("HID", decodedHid.category)
        assertTrue(decodedHid.summary.contains("dx=5 dy=-3"))
    }

    @Test
    fun packetLogger_keepsUnknownPacketsAndExportsTsv() {
        val unknown = ByteArray(16)
        unknown[0] = 0x7E
        ColmiPacketLogger.logRX(null, YawellRingConstants.CHARACTERISTIC_NOTIFY_V1, unknown)
        ColmiPacketLogger.logTX(null, YawellRingConstants.CHARACTERISTIC_WRITE, byteArrayOf(0x03, 0x00), "batteryRequest")

        val snap = ColmiPacketLogger.snapshot()
        assertEquals(2, snap.size)
        assertEquals("TX", snap[0].direction)
        assertTrue(snap[0].known)
        assertEquals("RX", snap[1].direction)
        assertFalse(snap[1].known)
        assertTrue(snap[1].decodedSummary.contains("[UNKNOWN]"))

        val tsv = ColmiPacketLogger.exportAsText(snap)
        assertTrue(tsv.contains("direction"))
        assertTrue(tsv.contains("[UNKNOWN]"))
        assertTrue(tsv.contains("7E"))
    }

    @Test
    fun decode_identifiesWaveGestureAndAccelPollPackets() {
        val waveEn = ByteArray(16).apply { this[0] = 0x02; this[1] = 0x04 }
        assertTrue(ColmiPacketDecoder.decode("TX", YawellRingConstants.CHARACTERISTIC_WRITE, waveEn).summary.contains("Enable Wave Gesture"))

        val waveDet = ByteArray(16).apply { this[0] = 0x02; this[1] = 0x02 }
        assertTrue(ColmiPacketDecoder.decode("RX", YawellRingConstants.CHARACTERISTIC_NOTIFY_V1, waveDet).summary.contains("Wave Gesture Detected"))

        val accelPoll = ByteArray(16).apply { this[0] = 0xA1.toByte(); this[1] = 0x03 }
        assertTrue(ColmiPacketDecoder.decode("TX", YawellRingConstants.CHARACTERISTIC_WRITE, accelPoll).summary.contains("Raw Accel Poll Request"))
    }
}
