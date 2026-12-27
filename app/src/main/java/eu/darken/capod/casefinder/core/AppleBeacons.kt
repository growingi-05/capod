package eu.darken.capod.casefinder.core

import android.annotation.SuppressLint
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** The proximity key of one profile, used to recognise that profile's charging case. */
class CaseKey(
    val profileId: String,
    val label: String,
    val key: ByteArray,
)

data class BatteryReading(
    val percent: Int,
    val isCharging: Boolean,
)

/**
 * Status broadcast of a charging case that has its own radio (AirPods Pro 2 USB-C and later).
 * Continuity type 0x07 whose payload starts with 0x06 instead of the pods' 0x01, followed by one
 * AES block under the proximity key. Layout as decoded by librepods.
 */
data class CaseBeacon(
    val profileId: String,
    val label: String,
    val case: BatteryReading?,
    val left: BatteryReading?,
    val right: BatteryReading?,
)

/** Find My broadcast, continuity type 0x12. Only sent by accessories registered to an Apple account. */
data class FindMyBeacon(
    val status: Int,
    /** The long form is only sent while the accessory is away from its owner. */
    val isSeparated: Boolean,
) {
    val deviceType: DeviceType
        get() = when ((status and 0x30) shr 4) {
            1 -> DeviceType.AIRTAG
            2 -> DeviceType.ACCESSORY
            3 -> DeviceType.AIRPODS
            else -> DeviceType.APPLE_DEVICE
        }

    enum class DeviceType { APPLE_DEVICE, AIRTAG, ACCESSORY, AIRPODS }
}

/**
 * Tally of the Apple frames a scan came across, by frame type and, for proximity frames, by their
 * first payload byte. Goes into the diagnostic report: a case that broadcasts in a format this
 * app doesn't know yet still shows up here, as a strong signal in an unfamiliar bucket.
 */
class BroadcastCensus {

    private class Bucket(var count: Int, var bestRssi: Int, var connectable: Boolean)

    private val buckets = mutableMapOf<String, Bucket>()
    private val caseSamples = LinkedHashSet<String>()

    @Synchronized
    fun record(data: ByteArray, rssi: Int, isConnectable: Boolean) {
        if (AppleBeaconParser.hasCaseFrame(data)) {
            caseSamples.add(data.joinToString(" ") { hex(it.toInt() and 0xFF) })
            if (caseSamples.size > CASE_SAMPLE_LIMIT) caseSamples.remove(caseSamples.first())
        }
        AppleBeaconParser.frames(data).forEach { frame ->
            val prefix = frame.payload.firstOrNull()
                ?.takeIf { frame.type == AppleBeaconParser.TYPE_PROXIMITY_PAIRING }
                ?.let { "/${hex(it.toInt() and 0xFF)}" }
                ?: ""
            val key = "${hex(frame.type)}$prefix len=${frame.payload.size}"
            val bucket = buckets.getOrPut(key) { Bucket(count = 0, bestRssi = rssi, connectable = false) }
            bucket.count++
            bucket.bestRssi = maxOf(bucket.bestRssi, rssi)
            bucket.connectable = bucket.connectable || isConnectable
        }
    }

    @Synchronized
    fun clear() {
        buckets.clear()
        caseSamples.clear()
    }

    /**
     * The latest distinct case broadcasts as received, oldest first. They are encrypted, so a
     * report carrying them lets a format this app fails to decode be worked out afterwards.
     */
    @Synchronized
    fun caseSamples(): List<String> = caseSamples.toList()

    /** Strongest buckets first. */
    @Synchronized
    fun summary(limit: Int = 15): List<String> = buckets.entries
        .sortedByDescending { it.value.bestRssi }
        .take(limit)
        .map { (key, bucket) ->
            val reach = if (bucket.connectable) "connectable" else "not connectable"
            "$key: ${bucket.count}x, best ${bucket.bestRssi} dBm, $reach"
        }

    private fun hex(value: Int): String = value.toString(16).uppercase().padStart(2, '0')

    private companion object {
        const val CASE_SAMPLE_LIMIT = 5
    }
}

object AppleBeaconParser {

    class Frame(val type: Int, val payload: ByteArray)

    /** Splits Apple manufacturer data into its frames, dropping a truncated trailing frame. */
    fun frames(data: ByteArray): List<Frame> {
        val frames = mutableListOf<Frame>()
        var offset = 0
        while (offset + 2 <= data.size) {
            val type = data[offset].toInt() and 0xFF
            // The upper three bits of the length byte carry flags on some frames.
            val length = data[offset + 1].toInt() and LENGTH_MASK
            val start = offset + 2
            val end = start + length
            if (end > data.size) break
            frames.add(Frame(type, data.copyOfRange(start, end)))
            offset = end
        }
        return frames
    }

    fun findMy(data: ByteArray): FindMyBeacon? {
        val payload = frames(data).firstOrNull { it.type == TYPE_FIND_MY }?.payload ?: return null
        if (payload.isEmpty()) return null
        return FindMyBeacon(
            status = payload[0].toInt() and 0xFF,
            isSeparated = payload.size == FIND_MY_SEPARATED_LENGTH,
        )
    }

    /** Whether [data] holds a case broadcast at all, no matter whose case it is. */
    fun hasCaseFrame(data: ByteArray): Boolean = caseBlocks(data).isNotEmpty()

    /** The case broadcast in [data] if one of [keys] decrypts it, null for anybody else's case. */
    fun case(data: ByteArray, keys: Collection<CaseKey>): CaseBeacon? {
        if (keys.isEmpty()) return null
        for (block in caseBlocks(data)) {
            for (key in keys) {
                val plain = decrypt(block, key.key) ?: continue
                if (!isCasePlaintext(plain)) continue
                return CaseBeacon(
                    profileId = key.profileId,
                    label = key.label,
                    case = battery(plain[CASE_BATTERY_INDEX]),
                    left = battery(plain[LEFT_BATTERY_INDEX]),
                    right = battery(plain[RIGHT_BATTERY_INDEX]),
                )
            }
        }
        return null
    }

    private fun caseBlocks(data: ByteArray): List<ByteArray> = frames(data)
        .filter { it.type == TYPE_PROXIMITY_PAIRING }
        .map { it.payload }
        .filter { it.size >= 1 + AES_BLOCK_SIZE && it[0] == CASE_PREFIX }
        .map { it.copyOfRange(1, 1 + AES_BLOCK_SIZE) }

    @SuppressLint("GetInstance")
    private fun decrypt(block: ByteArray, key: ByteArray): ByteArray? = try {
        Cipher.getInstance("AES/ECB/NoPadding")
            .apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES")) }
            .doFinal(block)
    } catch (e: Exception) {
        null
    }

    private fun isCasePlaintext(plain: ByteArray): Boolean {
        if (plain.size != AES_BLOCK_SIZE) return false
        if (plain[1] != CASE_MARKER || plain[AES_BLOCK_SIZE - 1] != 0.toByte()) return false
        return listOf(CASE_BATTERY_INDEX, LEFT_BATTERY_INDEX, RIGHT_BATTERY_INDEX).all { index ->
            val raw = plain[index].toInt() and 0xFF
            raw == BATTERY_UNKNOWN || (raw and BATTERY_PERCENT_MASK) <= 100
        }
    }

    private fun battery(raw: Byte): BatteryReading? {
        val value = raw.toInt() and 0xFF
        if (value == BATTERY_UNKNOWN) return null
        return BatteryReading(
            percent = value and BATTERY_PERCENT_MASK,
            isCharging = (value and BATTERY_CHARGING_FLAG) != 0,
        )
    }

    const val TYPE_PROXIMITY_PAIRING = 0x07
    const val TYPE_FIND_MY = 0x12

    private const val LENGTH_MASK = 0x1F
    private const val FIND_MY_SEPARATED_LENGTH = 25
    private const val AES_BLOCK_SIZE = 16
    private const val CASE_PREFIX: Byte = 0x06
    private const val CASE_MARKER: Byte = 0x20
    private const val CASE_BATTERY_INDEX = 3
    private const val LEFT_BATTERY_INDEX = 4
    private const val RIGHT_BATTERY_INDEX = 5
    private const val BATTERY_UNKNOWN = 0xFF
    private const val BATTERY_PERCENT_MASK = 0x7F
    private const val BATTERY_CHARGING_FLAG = 0x80
}
