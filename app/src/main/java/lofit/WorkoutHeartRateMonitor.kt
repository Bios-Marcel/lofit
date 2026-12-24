package lofit

internal interface HeartRateConnection {
    fun connect(
        sensor: HeartRateSensor,
        onReady: (HeartRateSensor) -> Unit,
        onReading: (Int?) -> Unit,
        onFailure: () -> Unit,
    )

    fun close()
}

/** The workout service drives retries and timeouts, including while the screen is locked. */
internal class WorkoutHeartRateMonitor(
    private val gatt: HeartRateConnection,
    private val live: LiveHeartRate,
    private val elapsedTime: () -> Long,
) {
    private var selected: HeartRateSensor? = null
    private var activeId: Long? = null
    private var retryAt = 0L
    private var silentAt = 0L
    private var connecting = false

    fun update(sensor: HeartRateSensor?, workoutId: Long, now: Long) {
        live.tick(now)
        if (sensor != selected || workoutId != activeId) {
            close()
            selected = sensor
            activeId = workoutId
        }
        if (sensor == null || connecting || now < retryAt) return
        if (silentAt != 0L) {
            if (now < silentAt) return
            gatt.close()
            lost()
            return
        }
        connecting = true
        gatt.connect(
            sensor,
            onReady = {
                live.monitorDetected(workoutId)
                connecting = false
                silentAt = elapsedTime() + 20_000
            },
            onReading = { bpm ->
                val elapsed = elapsedTime()
                silentAt = elapsed + 20_000
                live.record(workoutId, bpm, System.currentTimeMillis(), elapsed)
            },
            onFailure = ::lost,
        )
    }

    private fun lost() {
        connecting = false
        silentAt = 0
        retryAt = elapsedTime() + 5_000
        live.disconnect()
    }

    fun close() {
        gatt.close()
        lost()
        retryAt = 0
        selected = null
        activeId = null
    }
}
