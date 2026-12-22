package lofit

data class HeartRateSensor(val address: String, val name: String, val bonded: Boolean)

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

/** Called on the workout thread. Use elapsed time for deadlines and wall time for history. */
internal class LiveHeartRate(private val save: (String, List<HeartRateReading>) -> Unit) {
    private val pending = mutableListOf<HeartRateReading>()
    private var workoutId: String? = null
    private var flushAt = 0L
    private var staleAt = 0L
    var bpm: Int? = null
        private set

    fun record(id: String, value: Int?, time: Long, elapsed: Long) {
        if (id != workoutId) {
            disconnect()
            workoutId = id
        }
        bpm = value
        if (value == null) return
        staleAt = elapsed + HEART_RATE_STALE_MS
        if (pending.isEmpty()) flushAt = elapsed + 10_000
        pending.add(HeartRateReading(time, value))
        if (pending.size >= 10) flush()
    }

    fun tick(elapsed: Long) {
        if (elapsed >= staleAt) bpm = null
        if (pending.isNotEmpty() && elapsed >= flushAt) flush()
    }

    fun flush() {
        if (pending.isEmpty()) return
        save(requireNotNull(workoutId), pending.toList())
        pending.clear()
    }

    fun disconnect() {
        bpm = null
        flush()
        workoutId = null
    }
}
