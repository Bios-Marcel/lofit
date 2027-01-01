package lofit

import org.junit.Assert.*
import org.junit.Test

class LiveHeartRateTest {
    private val a = newId()
    private val b = newId()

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
    fun expiryAndBatchDeadlinesUseElapsedTimeAndKeepWorkoutsSeparate() {
        val batches = mutableListOf<Pair<Long, List<HeartRateReading>>>()
        val live = LiveHeartRate { id, batch -> batches.add(id to batch) }
        live.record(a, 97, 50, 0)
        live.record(a, 100, 100, 100)
        assertEquals(100, live.bpm)
        assertEquals(100, live.currentBpm(6099))
        assertNull(live.currentBpm(6100))
        live.tick(6100)
        assertNull(live.bpm)
        assertTrue(batches.isEmpty())
        live.tick(14_999)
        assertTrue(batches.isEmpty())
        live.tick(15_000)
        assertEquals(
            a to listOf(HeartRateReading(50, 97), HeartRateReading(100, 100)),
            batches.single(),
        )
        repeat(14) { live.record(a, 110 + it, 150L + it, 16_000L + it) }
        assertEquals(1, batches.size)
        live.record(a, 124, 164, 16_014)
        assertEquals(15, batches.last().second.size)
        live.record(a, 120, 200, 17_000)
        live.record(b, 130, 300, 18_000)
        live.record(b, null, 400, 19_000)
        assertNull(live.bpm)
        live.disconnect()
        live.flush()
        assertEquals(listOf(a, a, a, b), batches.map { it.first })
        assertEquals(130, batches.last().second.single().bpm)
    }

    @Test
    fun fifteenRepeatedReadingsFlushOnceAndStartANewBatch() {
        val batches = mutableListOf<List<HeartRateReading>>()
        val live = LiveHeartRate { _, batch -> batches.add(batch) }
        repeat(15) { live.record(a, 100, 100L + it, it.toLong()) }
        val reading = batches.single().single()
        assertEquals(HeartRateReading(100, 100), reading)
        live.record(a, 100, 115, 15)
        live.flush()
        assertEquals(2, batches.size)
        assertEquals(HeartRateReading(115, 100), batches.last().single())
    }

    @Test
    fun onlyConsecutiveEqualReadingsShareARow() {
        val batches = mutableListOf<List<HeartRateReading>>()
        val live = LiveHeartRate { _, batch -> batches.add(batch) }
        listOf(71, 62, 62, 62, 71).forEachIndexed { index, bpm ->
            val time = index * 1000L
            live.record(a, bpm, time, time)
        }
        live.flush()
        assertEquals(
            listOf(
                HeartRateReading(0, 71),
                HeartRateReading(1000, 62),
                HeartRateReading(4000, 71),
            ),
            batches.single(),
        )
    }

    @Test
    fun repeatedBpmRefreshesLiveDisplayButDoesNotPostponeFlush() {
        val batches = mutableListOf<List<HeartRateReading>>()
        val live = LiveHeartRate { _, batch -> batches.add(batch) }
        live.record(a, 100, 1000, 0)
        live.record(a, 110, 2000, 1000)
        live.record(a, 110, 13_000, 12_000)
        live.tick(14_999)
        assertEquals(110, live.bpm)
        assertTrue(batches.isEmpty())

        // A reading can arrive before the next timer tick.
        live.record(a, 100, 16_000, 15_000)
        assertEquals(listOf(100, 110), batches.single().map { it.bpm })
        assertEquals(listOf(1000L, 2000L), batches.single().map { it.time })
        live.disconnect()
        assertEquals(listOf(HeartRateReading(16_000, 100)), batches.last())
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
        monitor.update(null, a, now)
        assertTrue(requests.isEmpty())
        assertNull(live.detectedWorkoutId)
        monitor.update(sensor, a, now)
        assertEquals(a, live.detectedWorkoutId)
        connection.emit(123)
        assertEquals(123, live.bpm)
        connection.fail()
        assertNull(live.bpm)
        assertEquals(a, live.detectedWorkoutId)
        assertEquals(123, readings.single().bpm)
        monitor.update(sensor, a, now)
        assertEquals(listOf(sensor), requests)
        now += 5000
        monitor.update(sensor, a, now)
        assertEquals(2, requests.size)
        now += 20_000
        monitor.update(sensor, a, now)
        now += 5000
        monitor.update(sensor, a, now)
        assertEquals(3, requests.size)
        connection.emit(99)
        monitor.update(null, a, now)
        assertNull(live.bpm)
        assertEquals(99, readings.last().bpm)
        monitor.update(null, a, now + 30_000)
        assertEquals(3, requests.size)
    }
}
