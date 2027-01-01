package lofit

import kotlin.math.abs
import kotlin.math.roundToInt

data class HeartRateSensor(val address: String, val name: String, val bonded: Boolean)

/** Display only. Keep simulated readings out of sensor history. */
internal class FakeHeartRate(val workoutId: Long, val maximum: Int, private val startedAt: Long) {
    fun bpmAt(now: Long): Int {
        // Sweep from 45% to 100% and back, one percentage point per workout tick.
        val step = ((now - startedAt) / 250L % 110).toInt()
        val percent = 100 - abs(step - 55)
        return (maximum * percent / 100.0).roundToInt()
    }
}

// Bluetooth Heart Rate Measurement (0x2A37). Energy and RR intervals follow the BPM field.
internal fun heartRateBpm(value: ByteArray): Int? {
    if (value.size < 2) return null
    val flags = value[0].toInt()
    if (flags and 6 == 4) return null // Contact supported but not detected.
    val wide = flags and 1 != 0
    val end = (if (wide) 3 else 2) + (if (flags and 8 != 0) 2 else 0)
    if (value.size < end) return null
    if (flags and 16 != 0 && (value.size - end < 2 || (value.size - end) % 2 != 0)) return null
    val low = value[1].toInt() and 255
    val bpm = if (wide) low + ((value[2].toInt() and 255) shl 8) else low
    return bpm.takeIf { it > 0 }
}

internal const val HEART_RATE_STALE_MS = 6_000L
private const val BATCH_SIZE = 15
private const val BATCH_DURATION_MS = 15_000L

/** Called on the workout thread. Use elapsed time for deadlines and wall time for history. */
internal class LiveHeartRate(private val save: (Long, List<HeartRateReading>) -> Unit) {
    private val pending = ArrayList<HeartRateReading>(BATCH_SIZE)
    private var readingCount = 0
    private var flushAt = 0L
    private var staleAt = 0L
    var detectedWorkoutId: Long? = null
        private set

    var bpm: Int? = null
        private set

    fun monitorDetected(id: Long) {
        if (id == detectedWorkoutId) return
        disconnect()
        detectedWorkoutId = id
    }

    fun record(id: Long, value: Int?, time: Long, elapsed: Long) {
        monitorDetected(id)
        if (pending.isNotEmpty() && elapsed >= flushAt) flush()
        bpm = value
        if (value == null) return
        staleAt = elapsed + HEART_RATE_STALE_MS
        if (pending.isEmpty()) flushAt = elapsed + BATCH_DURATION_MS
        if (pending.lastOrNull()?.bpm != value) pending.add(HeartRateReading(time, value))
        if (++readingCount >= BATCH_SIZE) flush()
    }

    fun currentBpm(elapsed: Long): Int? = bpm?.takeIf { elapsed < staleAt }

    fun tick(elapsed: Long) {
        bpm = currentBpm(elapsed)
        if (pending.isNotEmpty() && elapsed >= flushAt) flush()
    }

    fun flush() {
        if (pending.isEmpty()) return
        save(requireNotNull(detectedWorkoutId), pending.toList())
        pending.clear()
        readingCount = 0
    }

    fun disconnect() {
        bpm = null
        flush()
    }
}
