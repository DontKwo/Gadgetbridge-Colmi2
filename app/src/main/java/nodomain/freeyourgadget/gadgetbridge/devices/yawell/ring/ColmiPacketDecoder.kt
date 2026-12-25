package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import java.util.Locale
import java.util.UUID
import kotlin.math.sqrt

/**
 * Pure decoder for Colmi / Yawell BLE packets (UART V1, BigData V2, 0x1812 HID, and 0xA1 raw sensors).
 * Any unrecognized opcode or characteristic stays explicitly marked with [DecodedPacket.known] = false.
 */
object ColmiPacketDecoder {

    /**
     * STK8321 +/-4g accelerometer configured as 12-bit signed output -> 512 counts per g.
     */
    const val ACCEL_COUNTS_PER_G: Double = 512.0

    private val UUID_HID_INFO = UUID.fromString("00002a4a-0000-1000-8000-00805f9b34fb")
    private val UUID_HID_REPORT_MAP = UUID.fromString("00002a4b-0000-1000-8000-00805f9b34fb")
    private val UUID_HID_CONTROL_POINT = UUID.fromString("00002a4c-0000-1000-8000-00805f9b34fb")
    private val UUID_HID_REPORT = UUID.fromString("00002a4d-0000-1000-8000-00805f9b34fb")
    private val UUID_HID_PROTOCOL_MODE = UUID.fromString("00002a4e-0000-1000-8000-00805f9b34fb")
    private val UUID_HID_BOOT_MOUSE = UUID.fromString("00002a33-0000-1000-8000-00805f9b34fb")
    private val UUID_BATTERY_LEVEL = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
    private val UUID_FW_REV = UUID.fromString("00002a26-0000-1000-8000-00805f9b34fb")
    private val UUID_HW_REV = UUID.fromString("00002a27-0000-1000-8000-00805f9b34fb")
    private val UUID_SW_REV = UUID.fromString("00002a28-0000-1000-8000-00805f9b34fb")
    private val UUID_MODEL_NUM = UUID.fromString("00002a24-0000-1000-8000-00805f9b34fb")
    private val UUID_MANUFACTURER = UUID.fromString("00002a29-0000-1000-8000-00805f9b34fb")

    data class DecodedPacket(
        val summary: String,
        val known: Boolean,
        val category: String
    )

    data class RawAccelSample(
        val subtype: Int,
        val rawX: Int,
        val rawY: Int,
        val rawZ: Int,
        val gx: Double,
        val gy: Double,
        val gz: Double,
        val magnitudeG: Double,
        val hex: String
    )

    @JvmStatic
    fun signExtend12Bit(unsigned12: Int): Int {
        val masked = unsigned12 and 0x0FFF
        return if (masked >= 2048) masked - 4096 else masked
    }

    @JvmStatic
    fun decodeRawSensor0xA1(value: ByteArray?): RawAccelSample? {
        if (value == null || value.size < 8) return null
        if ((value[0].toInt() and 0xFF) != 0xA1) return null
        val subtype = value[1].toInt() and 0xFF
        if (subtype != 0x03) return null

        val rawY = signExtend12Bit((((value[2].toInt() and 0xFF) shl 4) or (value[3].toInt() and 0x0F)) and 0x0FFF)
        val rawZ = signExtend12Bit((((value[4].toInt() and 0xFF) shl 4) or (value[5].toInt() and 0x0F)) and 0x0FFF)
        val rawX = signExtend12Bit((((value[6].toInt() and 0xFF) shl 4) or (value[7].toInt() and 0x0F)) and 0x0FFF)

        val gx = rawX / ACCEL_COUNTS_PER_G
        val gy = rawY / ACCEL_COUNTS_PER_G
        val gz = rawZ / ACCEL_COUNTS_PER_G
        val mag = sqrt(gx * gx + gy * gy + gz * gz)
        return RawAccelSample(subtype, rawX, rawY, rawZ, gx, gy, gz, mag, formatHex(value))
    }

    @JvmStatic
    fun characteristicLabel(uuid: UUID?): String {
        if (uuid == null) return "unknown"
        return when (uuid) {
            YawellRingConstants.CHARACTERISTIC_WRITE -> "UART V1 TX (6e400002)"
            YawellRingConstants.CHARACTERISTIC_NOTIFY_V1 -> "UART V1 RX (6e400003)"
            YawellRingConstants.CHARACTERISTIC_COMMAND -> "Yawell V2 TX (de5bf72a)"
            YawellRingConstants.CHARACTERISTIC_NOTIFY_V2 -> "Yawell V2 RX (de5bf729)"
            UUID_HID_REPORT -> "HID Report (0x2A4D)"
            UUID_HID_BOOT_MOUSE -> "HID Boot Mouse (0x2A33)"
            UUID_HID_REPORT_MAP -> "HID Report Map (0x2A4B)"
            UUID_HID_INFO -> "HID Info (0x2A4A)"
            UUID_HID_CONTROL_POINT -> "HID Control Point (0x2A4C)"
            UUID_HID_PROTOCOL_MODE -> "HID Protocol Mode (0x2A4E)"
            UUID_BATTERY_LEVEL -> "Battery Level (0x2A19)"
            UUID_FW_REV -> "Firmware Revision (0x2A26)"
            UUID_HW_REV -> "Hardware Revision (0x2A27)"
            UUID_SW_REV -> "Software Revision (0x2A28)"
            UUID_MODEL_NUM -> "Model Number (0x2A24)"
            UUID_MANUFACTURER -> "Manufacturer Name (0x2A29)"
            else -> uuid.toString().take(8)
        }
    }

    @JvmStatic
    fun formatHex(bytes: ByteArray?): String {
        if (bytes == null || bytes.isEmpty()) return ""
        return bytes.joinToString(" ") { String.format(Locale.US, "%02X", it.toInt() and 0xFF) }
    }

    @JvmStatic
    fun decode(direction: String, characteristicUuid: UUID?, value: ByteArray?): DecodedPacket {
        if (value == null || value.isEmpty()) {
            return DecodedPacket("[UNKNOWN] Empty payload", known = false, category = "UNKNOWN")
        }

        when (characteristicUuid) {
            UUID_BATTERY_LEVEL -> {
                val pct = value[0].toInt() and 0xFF
                return DecodedPacket("Standard BLE Battery = $pct%", known = true, category = "STD")
            }
            UUID_FW_REV, UUID_HW_REV, UUID_SW_REV, UUID_MODEL_NUM, UUID_MANUFACTURER -> {
                val ascii = String(value, Charsets.UTF_8).replace("\u0000", "").trim()
                return DecodedPacket("${characteristicLabel(characteristicUuid)}: \"$ascii\"", known = true, category = "DIS")
            }
            UUID_HID_INFO -> {
                return if (value.size >= 4) {
                    val bcdHid = ((value[1].toInt() and 0xFF) shl 8) or (value[0].toInt() and 0xFF)
                    val country = value[2].toInt() and 0xFF
                    val flags = value[3].toInt() and 0xFF
                    DecodedPacket(String.format(Locale.US, "HID Info v%04X country=%d flags=0x%02X", bcdHid, country, flags), known = true, category = "HID")
                } else {
                    DecodedPacket("HID Info (${value.size} B)", known = true, category = "HID")
                }
            }
            UUID_HID_PROTOCOL_MODE -> {
                val mode = if ((value[0].toInt() and 0xFF) == 0) "Boot" else "Report"
                return DecodedPacket("HID Protocol Mode = $mode (${value[0].toInt() and 0xFF})", known = true, category = "HID")
            }
            UUID_HID_REPORT_MAP -> {
                return DecodedPacket("HID Report Map descriptor (${value.size} B)", known = true, category = "HID")
            }
            UUID_HID_REPORT, UUID_HID_BOOT_MOUSE -> {
                val desc = if (characteristicUuid == UUID_HID_BOOT_MOUSE && value.size >= 3) {
                    val buttons = value[0].toInt() and 0xFF
                    val dx = value[1].toInt()
                    val dy = value[2].toInt()
                    "HID Mouse btn=0x${buttons.toString(16)} dx=$dx dy=$dy"
                } else {
                    "HID Report (${value.size} B): ${formatHex(value)}"
                }
                return DecodedPacket(desc, known = true, category = "HID")
            }
        }

        if (characteristicUuid == YawellRingConstants.CHARACTERISTIC_COMMAND ||
            characteristicUuid == YawellRingConstants.CHARACTERISTIC_NOTIFY_V2
        ) {
            return decodeV2(direction, value)
        }

        if (characteristicUuid == YawellRingConstants.CHARACTERISTIC_WRITE ||
            characteristicUuid == YawellRingConstants.CHARACTERISTIC_NOTIFY_V1
        ) {
            return decodeV1(direction, value)
        }

        return DecodedPacket("[UNKNOWN] Unmapped char (${value.size} B)", known = false, category = "UNKNOWN")
    }

    private fun decodeV2(direction: String, value: ByteArray): DecodedPacket {
        val op = value[0].toInt() and 0xFF
        if (op == (YawellRingConstants.CMD_BIG_DATA_V2.toInt() and 0xFF) && value.size >= 6) {
            val type = value[1].toInt() and 0xFF
            val len = ((value[3].toInt() and 0xFF) shl 8) or (value[2].toInt() and 0xFF)
            val crc = ((value[5].toInt() and 0xFF) shl 8) or (value[4].toInt() and 0xFF)
            val typeName = when (type) {
                0x25 -> "Temperature"
                0x27 -> "Sleep"
                0x2A -> "SpO2"
                0x2C -> "Alarms"
                0x75 -> "HeartRateBigData"
                else -> String.format(Locale.US, "Type 0x%02X", type)
            }
            val knownType = type in listOf(0x25, 0x27, 0x2A, 0x2C, 0x75)
            val summary = String.format(Locale.US, "%s BigData V2 [%s] len=%d crc=0x%04X (%d B)", direction, typeName, len, crc, value.size)
            return if (knownType) {
                DecodedPacket(summary, known = true, category = "V2")
            } else {
                DecodedPacket("[UNKNOWN] $summary", known = false, category = "UNKNOWN")
            }
        }
        return DecodedPacket("BigData V2 continuation chunk (${value.size} B)", known = true, category = "V2")
    }

    private fun decodeV1(direction: String, value: ByteArray): DecodedPacket {
        val cmd = value[0].toInt() and 0xFF
        val sub = if (value.size >= 2) value[1].toInt() and 0xFF else 0

        return when (cmd) {
            0x01 -> {
                if (direction == "RX" && value.size >= 15) {
                    val snap = YawellRingCapabilities.parseSetDateTimeResponse(value)
                    if (snap != null) {
                        DecodedPacket(
                            "SetDateTime RX caps: temp=${snap.supportsTemperature}, spo2=${snap.supportsBloodOxygen}, hrv=${snap.supportsHrv}, stress=${snap.supportsPressure}, oneKey=${snap.supportsOneKeyCheck}, mens=${snap.supportsMenstruation}",
                            known = true,
                            category = "V1"
                        )
                    } else {
                        DecodedPacket("SetDateTime RX (raw caps)", known = true, category = "V1")
                    }
                } else {
                    DecodedPacket("SetDateTime / Capability Query (0x01)", known = true, category = "V1")
                }
            }
            0x02 -> {
                val label = when {
                    direction == "TX" && sub == 0x04 -> "Enable Wave Gesture (0x02:04)"
                    direction == "TX" && sub == 0x05 -> "Wave Gesture Wait (0x02:05)"
                    direction == "TX" && sub == 0x06 -> "Disable Wave Gesture (0x02:06)"
                    direction == "RX" && sub == 0x00 -> "Wave Gesture Confirm ACK (0x02:00)"
                    direction == "RX" && sub == 0x02 -> "Wave Gesture Detected (0x02:02)"
                    else -> "Button / Wave Event (0x02 sub=0x${sub.toString(16)})"
                }
                DecodedPacket(label, known = true, category = "V1")
            }
            0x03 -> if (direction == "RX" && value.size >= 3) {
                DecodedPacket("Battery RX: ${value[1].toInt() and 0xFF}% charging=${value[2].toInt() == 1}", known = true, category = "V1")
            } else {
                DecodedPacket("Battery Request (0x03)", known = true, category = "V1")
            }
            0x04 -> DecodedPacket("Client Version / Phone Info (0x04)", known = true, category = "V1")
            0x05 -> DecodedPacket("Display / Wear Pref (0x05)", known = true, category = "V1")
            0x08 -> DecodedPacket("Power Off (0x08)", known = true, category = "V1")
            0x0A -> DecodedPacket("User Profile / Goals Pref (0x0A)", known = true, category = "V1")
            0x15 -> DecodedPacket("Sync Heart Rate History (0x15 sub=0x${sub.toString(16)})", known = true, category = "V1")
            0x16 -> DecodedPacket("Auto HR Interval Pref (0x16 op=0x${sub.toString(16)})", known = true, category = "V1")
            0x1E -> DecodedPacket("Realtime HR Stream Control/Data (0x1E)", known = true, category = "V1")
            0x21 -> DecodedPacket("Daily Goals Pref (0x21)", known = true, category = "V1")
            0x2B -> DecodedPacket("Menstrual Reminder Pref (0x2B op=0x${sub.toString(16)})", known = true, category = "V1")
            0x2C -> DecodedPacket("Auto SpO2 Pref (0x2C)", known = true, category = "V1")
            0x2F -> DecodedPacket("Packet Size / MTU Info (0x2F value=$sub)", known = true, category = "V1")
            0x36 -> DecodedPacket("Auto Stress Pref (0x36)", known = true, category = "V1")
            0x37 -> DecodedPacket("Sync Stress History (0x37 sub=0x${sub.toString(16)})", known = true, category = "V1")
            0x38 -> DecodedPacket("Auto HRV Pref (0x38)", known = true, category = "V1")
            0x39 -> DecodedPacket("Sync HRV History (0x39 sub=0x${sub.toString(16)})", known = true, category = "V1")
            0x3A -> DecodedPacket("Auto Temp Pref (0x3A)", known = true, category = "V1")
            0x3C -> {
                val bigHr = YawellRingCapabilities.parseBigDataHrFlag0x3c(value)
                DecodedPacket("Feature Flags (0x3C) bigDataHR0x75=$bigHr", known = true, category = "V1")
            }
            0x43 -> DecodedPacket("Sync Activity History (0x43 sub=0x${sub.toString(16)})", known = true, category = "V1")
            0x50 -> DecodedPacket("Find Ring / Vibrate (0x50)", known = true, category = "V1")
            0x69, 0x6A -> {
                val err = if (value.size >= 3) value[2].toInt() and 0xFF else 0
                val v = if (value.size >= 4) value[3].toInt() and 0xFF else 0
                DecodedPacket(String.format(Locale.US, "Manual Measure 0x%02X type=0x%02X err=%d val=%d", cmd, sub, err, v), known = true, category = "V1")
            }
            0x72 -> DecodedPacket("Push Message Alert (0x72)", known = true, category = "V1")
            0x73 -> {
                val nType = when (sub) {
                    0x01 -> "New HR Ready"
                    0x03 -> "New SpO2 Ready"
                    0x04 -> "New Steps Ready"
                    0x0C -> "Battery Status"
                    0x12 -> "Live Activity"
                    else -> String.format(Locale.US, "Subtype 0x%02X", sub)
                }
                val isKnown = sub in listOf(0x01, 0x03, 0x04, 0x0C, 0x12)
                if (isKnown) {
                    DecodedPacket("Ring Push (0x73): $nType", known = true, category = "V1")
                } else {
                    DecodedPacket("[UNKNOWN] Ring Push 0x73 $nType", known = false, category = "UNKNOWN")
                }
            }
            0xA1 -> {
                if (direction == "TX") {
                    when (sub) {
                        0x03 -> DecodedPacket("Raw Accel Poll Request (0xA1:03)", known = true, category = "RAW")
                        0x04 -> DecodedPacket("Raw Sensor Start Stream (0xA1:04)", known = true, category = "RAW")
                        0x02 -> DecodedPacket("Raw Sensor Stop Stream (0xA1:02)", known = true, category = "RAW")
                        else -> DecodedPacket(String.format(Locale.US, "Raw Sensor TX 0xA1 subtype=0x%02X (%d B)", sub, value.size), known = true, category = "RAW")
                    }
                } else {
                    val accel = decodeRawSensor0xA1(value)
                    if (accel != null) {
                        DecodedPacket(
                            String.format(
                                Locale.US,
                                "Raw Accel 0xA1:03 X=%d (%.3fg) Y=%d (%.3fg) Z=%d (%.3fg) |a|=%.3fg",
                                accel.rawX, accel.gx, accel.rawY, accel.gy, accel.rawZ, accel.gz, accel.magnitudeG
                            ),
                            known = true,
                            category = "RAW"
                        )
                    } else {
                        when (sub) {
                            0x04 -> DecodedPacket("Raw Sensor Start Stream (0xA1:04)", known = true, category = "RAW")
                            0x02 -> DecodedPacket("Raw Sensor Stop Stream (0xA1:02)", known = true, category = "RAW")
                            else -> DecodedPacket(String.format(Locale.US, "Raw Sensor 0xA1 subtype=0x%02X (%d B)", sub, value.size), known = true, category = "RAW")
                        }
                    }
                }
            }
            0xFF -> DecodedPacket("Factory Reset (0xFF)", known = true, category = "V1")
            else -> DecodedPacket(String.format(Locale.US, "[UNKNOWN] cmd=0x%02X sub=0x%02X (%d B)", cmd, sub, value.size), known = false, category = "UNKNOWN")
        }
    }
}
