package nodomain.freeyourgadget.gadgetbridge.devices.yawell.ring

import android.content.Context
import android.content.Intent
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe in-memory ring buffer logging every TX/RX/READ BLE packet for developer inspection.
 * Never persists MAC addresses or health DB exports automatically.
 */
object ColmiPacketLogger {

    private const val MAX_ENTRIES = 1000
    private const val BROADCAST_MIN_INTERVAL_MS = 120L

    data class Entry(
        val id: Long,
        val timestampMs: Long,
        val direction: String,
        val characteristicLabel: String,
        val characteristicUuid: String,
        val hex: String,
        val decodedSummary: String,
        val known: Boolean
    )

    private val lock = Any()
    private val entries = ArrayDeque<Entry>(MAX_ENTRIES)
    private val nextId = AtomicLong(1L)
    @Volatile
    private var lastBroadcastMs = 0L

    @JvmStatic
    fun logTX(context: Context?, characteristicUuid: UUID?, bytes: ByteArray?, taskName: String?) {
        val labelSuffix = if (taskName.isNullOrBlank()) "" else " [$taskName]"
        record(context, "TX", characteristicUuid, bytes, labelSuffix)
    }

    @JvmStatic
    fun logRX(context: Context?, characteristicUuid: UUID?, bytes: ByteArray?) {
        record(context, "RX", characteristicUuid, bytes, "")
    }

    @JvmStatic
    fun logRead(context: Context?, characteristicUuid: UUID?, status: Int, bytes: ByteArray?) {
        val suffix = " (status=$status)"
        record(context, "READ", characteristicUuid, bytes, suffix)
    }

    @JvmStatic
    fun snapshot(): List<Entry> {
        synchronized(lock) {
            return entries.toList().asReversed()
        }
    }

    @JvmStatic
    fun clear() {
        synchronized(lock) {
            entries.clear()
        }
    }

    @JvmStatic
    fun exportAsText(list: List<Entry>): String {
        val df = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).apply {
            timeZone = TimeZone.getDefault()
        }
        val sb = StringBuilder()
        sb.appendLine("id\ttimestamp\tdirection\tcharacteristic\tknown\tdecoded\thex")
        for (entry in list) {
            val safeDecoded = entry.decodedSummary.replace('\t', ' ').replace('\n', ' ')
            sb.append(entry.id)
                .append('\t').append(df.format(Date(entry.timestampMs)))
                .append('\t').append(entry.direction)
                .append('\t').append(entry.characteristicLabel)
                .append('\t').append(entry.known)
                .append('\t').append(safeDecoded)
                .append('\t').append(entry.hex)
                .append('\n')
        }
        return sb.toString()
    }

    private fun record(
        context: Context?,
        direction: String,
        characteristicUuid: UUID?,
        bytes: ByteArray?,
        extraSummary: String
    ) {
        val decoded = ColmiPacketDecoder.decode(direction, characteristicUuid, bytes)
        val entry = Entry(
            id = nextId.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            direction = direction,
            characteristicLabel = ColmiPacketDecoder.characteristicLabel(characteristicUuid),
            characteristicUuid = characteristicUuid?.toString() ?: "unknown",
            hex = ColmiPacketDecoder.formatHex(bytes),
            decodedSummary = decoded.summary + extraSummary,
            known = decoded.known
        )
        synchronized(lock) {
            if (entries.size >= MAX_ENTRIES) {
                entries.removeFirst()
            }
            entries.addLast(entry)
        }
        notifyUiThrottled(context)
    }

    private fun notifyUiThrottled(context: Context?) {
        if (context == null) return
        val now = System.currentTimeMillis()
        if (now - lastBroadcastMs < BROADCAST_MIN_INTERVAL_MS) return
        lastBroadcastMs = now
        try {
            LocalBroadcastManager.getInstance(context)
                .sendBroadcast(Intent(YawellRingConstants.ACTION_COLMI_PACKET_LOGGED))
        } catch (_: Exception) {
            // Unit tests or non-Android contexts may not have LocalBroadcastManager initialized
        }
    }
}
