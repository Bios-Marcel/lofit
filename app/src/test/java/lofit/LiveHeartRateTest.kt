package lofit

import org.junit.Assert.*
import org.junit.Test

class LiveHeartRateTest {
    @Test
    fun decodesUnsignedBpmWithContactEnergyAndMultipleRrIntervals() {
        assertEquals(192, heartRateBpm(byteArrayOf(0, -64)))
        assertEquals(300, heartRateBpm(byteArrayOf(1, 44, 1)))
        assertEquals(140, heartRateBpm(byteArrayOf(30, -116, 10, 0, 3, 2, 4, 2)))
        assertEquals(100, heartRateBpm(byteArrayOf(2, 100)))
    }

    @Test
    fun rejectsMissingContactZeroAndTruncatedPackets() {
        for (packet in
            listOf(
                byteArrayOf(),
                byteArrayOf(0),
                byteArrayOf(4, 100),
                byteArrayOf(0, 0),
                byteArrayOf(1, 99),
                byteArrayOf(8, 99, 10),
                byteArrayOf(16, 99, 1),
            )) assertNull(heartRateBpm(packet))
    }

    @Test
    fun lostSignalDoesNotCountAsTimeInZoneAfterReadingExpires() {
        val samples =
            WorkoutHeartRateSamples(listOf(WorkoutInterval(0, 61_000)), HEART_RATE_STALE_MS)
        samples.add(0, 125.0)
        samples.add(60_000, 135.0)
        assertEquals(mapOf(125 to 6000L, 135 to 1000L), samples.summary().millisByBpm)
    }

    @Test
    fun expiryAndBatchDeadlinesUseElapsedTimeAndKeepWorkoutsSeparate() {
        val batches = mutableListOf<Pair<String, List<HeartRateReading>>>()
        val live = LiveHeartRate { id, batch -> batches.add(id to batch) }
        live.record("a", 97, 50, 0)
        live.record("a", 100, 100, 100)
        assertEquals(100, live.bpm)
        live.tick(6100)
        assertNull(live.bpm)
        assertTrue(batches.isEmpty())
        live.tick(10_000)
        assertEquals(
            "a" to listOf(HeartRateReading(50, 97), HeartRateReading(100, 100)),
            batches.single(),
        )
        repeat(10) { live.record("a", 110, 150L + it, 11_000L + it) }
        assertEquals(10, batches.last().second.size)
        live.record("a", 120, 200, 12_000)
        live.record("b", 130, 300, 13_000)
        live.record("b", null, 400, 14_000)
        assertNull(live.bpm)
        live.disconnect()
        live.flush()
        assertEquals(listOf("a", "a", "a", "b"), batches.map { it.first })
        assertEquals(130, batches.last().second.single().bpm)
    }

    @Test
    fun onlyConnectsToSelectedMonitorAndRetriesAfterDisconnectOrSilence() {
        val sensor = HeartRateSensor("00:11:22:33:44:55", "Monitor", false)
        val requests = mutableListOf<HeartRateSensor>()
        val readings = mutableListOf<HeartRateReading>()
        var now = 100L
        val live = LiveHeartRate { _, batch -> readings.addAll(batch) }
        val connection =
            object : HeartRateConnection {
                lateinit var emit: (Int?) -> Unit
                lateinit var fail: () -> Unit

                override fun connect(
                    sensor: HeartRateSensor,
                    onReady: (HeartRateSensor) -> Unit,
                    onReading: (Int?) -> Unit,
                    onFailure: () -> Unit,
                ) {
                    requests += sensor
                    emit = onReading
                    fail = onFailure
                    onReady(sensor)
                }

                override fun close() {}
            }
        val monitor = WorkoutHeartRateMonitor(connection, live) { now }
        monitor.update(null, "a", now)
        assertTrue(requests.isEmpty())
        monitor.update(sensor, "a", now)
        connection.emit(123)
        assertEquals(123, live.bpm)
        connection.fail()
        assertNull(live.bpm)
        assertEquals(123, readings.single().bpm)
        monitor.update(sensor, "a", now)
        assertEquals(listOf(sensor), requests)
        now += 5000
        monitor.update(sensor, "a", now)
        assertEquals(2, requests.size)
        now += 20_000
        monitor.update(sensor, "a", now)
        now += 5000
        monitor.update(sensor, "a", now)
        assertEquals(3, requests.size)
        connection.emit(99)
        monitor.update(null, "a", now)
        assertNull(live.bpm)
        assertEquals(99, readings.last().bpm)
        monitor.update(null, "a", now + 30_000)
        assertEquals(3, requests.size)
    }
}
