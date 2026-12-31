package lofit

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutHeartRateTest {
    private val start = 1_000_000L

    private fun average(
        vararg samples: Pair<Long, Double>,
        intervals: List<WorkoutInterval> = listOf(WorkoutInterval(start, start + 60_000)),
    ): Double? =
        WorkoutHeartRateSamples(intervals)
            .apply {
                samples.forEach { (offset, bpm) -> add(start + offset * 1000, bpm) }
            }
            .summary()
            .average

    @Test
    fun oneOrMoreInsideSamplesOverrideAllNearbyReadings() {
        assertEquals(110.0, average(-10L to 60.0, 20L to 110.0, 70L to 180.0)!!, 0.0)
        assertEquals(
            120.0,
            average(-10L to 60.0, 0L to 100.0, 20L to 120.0, 40L to 140.0, 60L to 200.0)!!,
            0.0,
        )
    }

    @Test
    fun nearbyReadingsAreInterpolatedAtWorkoutTimesRatherThanSimplyAveraged() {
        // Samples are 210 seconds apart; the workout midpoint is 60 seconds after the first.
        assertEquals(80.0 + 80.0 * 60.0 / 210.0, average(-30L to 80.0, 180L to 160.0)!!, 0.000001)
    }

    @Test
    fun singleNearbyReadingIsEnoughButAnythingBeyondTwoMinutesIsIgnored() {
        assertEquals(90.0, average(-120L to 90.0, 181L to 200.0)!!, 0.0)
        assertEquals(130.0, average(-121L to 50.0, 180L to 130.0)!!, 0.0)
        assertNull(average(-121L to 50.0, 181L to 200.0))
        assertNull(average())
    }

    @Test
    fun closestReadingOnEachSideWinsRegardlessOfRecordOrder() {
        assertEquals(
            100.0,
            average(90L to 120.0, -120L to 40.0, 180L to 200.0, -30L to 80.0)!!,
            0.0,
        )
        assertEquals(
            100.0,
            average(-30L to 80.0, 180L to 200.0, -120L to 40.0, 90L to 120.0)!!,
            0.0,
        )
    }

    @Test
    fun resumedWorkoutExcludesBreakSamplesAndWeightsInterpolationByActiveTime() {
        val intervals =
            listOf(
                WorkoutInterval(start, start + 10_000),
                WorkoutInterval(start + 30_000, start + 60_000),
            )
        assertEquals(
            60.0 + 120.0 * 95.0 / 180.0,
            average(-60L to 60.0, 20L to 250.0, 120L to 180.0, intervals = intervals)!!,
            0.000001,
        )
        assertEquals(
            110.0,
            average(
                -60L to 60.0,
                5L to 100.0,
                20L to 250.0,
                40L to 120.0,
                120L to 180.0,
                intervals = intervals,
            )!!,
            0.0,
        )
    }

    @Test
    fun sensorRepeatsThroughSignalLossAndStopsAtEachIntervalEnd() {
        val samples =
            WorkoutHeartRateSamples(
                listOf(WorkoutInterval(0, 64_000), WorkoutInterval(70_000, 74_000)),
                repeatMissingSeconds = true,
            )
        samples.add(1000, 100.0)
        samples.add(62_000, 130.0)
        samples.add(65_000, 180.0)
        samples.add(72_000, 120.0)

        val readings = samples.workoutReadings()
        assertEquals(65, readings.size)
        assertEquals(HeartRateReading(61_000, 100), readings[60])
        assertEquals(HeartRateReading(62_000, 130), readings[61])
        assertEquals(HeartRateReading(73_000, 120), readings.last())
        val points = samples.graphPoints()
        assertEquals(readings.map { it.bpm }, points.map { it.bpm })
        assertEquals(
            listOf(1000L, 66_000L),
            points.filter { it.startsSegment }.map { it.elapsedMillis },
        )
        val summary = samples.summary()
        assertEquals(HeartRateProgress(73_000, 120, 65, 6600), summary.progress)
        assertEquals(readings.map { it.bpm }.average(), summary.average!!, 0.0)
        assertEquals(mapOf(100 to 61_000L, 130 to 2000L, 120 to 2000L), summary.millisByBpm)
    }

    @Test
    fun sensorTimingJitterDoesNotInventExtraSamples() {
        val samples =
            WorkoutHeartRateSamples(listOf(WorkoutInterval(0, 4000)), repeatMissingSeconds = true)
        samples.add(0, 71.0)
        samples.add(1010, 72.0)
        samples.add(2990, 71.0)
        assertEquals(listOf(0L, 1010L, 2010L, 2990L), samples.workoutReadings().map { it.time })
        assertEquals(71.5, samples.summary().average!!, 0.0)
    }

    @Test
    fun healthConnectGraphBreaksAtLongGapsAndResumedIntervals() {
        val samples =
            WorkoutHeartRateSamples(
                listOf(
                    WorkoutInterval(1000, 71000),
                    WorkoutInterval(90000, 93000),
                    WorkoutInterval(94000, 95000),
                )
            )
        samples.add(94000, 125.0)
        samples.add(70900, 140.0)
        samples.add(71000, 200.0)
        samples.add(1111, 100.0)
        samples.add(1345, 110.0)
        samples.add(1345, 120.0)
        assertEquals(
            listOf(
                HeartRatePoint(111, 100, true),
                HeartRatePoint(345, 120, false),
                HeartRatePoint(69900, 140, true),
                HeartRatePoint(73000, 125, true),
            ),
            samples.graphPoints(),
        )
    }

    @Test
    fun invalidSamplesAndUnfinishedOrEmptyIntervalsDoNotProduceAnAverage() {
        assertNull(average(10L to 0.0, 20L to Double.NaN, 30L to Double.POSITIVE_INFINITY))
        assertNull(average(-30L to 80.0, 90L to 120.0, intervals = emptyList()))
        assertNull(
            average(
                -30L to 80.0,
                90L to 120.0,
                intervals = listOf(WorkoutInterval(start), WorkoutInterval(start, start)),
            )
        )
    }

    @Test
    fun zoneRangesUseWholeBpmAndAgeOnWorkoutDay() {
        val day = LocalDate.of(2026, 4, 17)
        val data = AppData(birthDate = day.minusYears(53))
        assertEquals(171, data.heartRateMaximum(day))
        data.biologicalGender = BiologicalGender.FEMALE
        val maximum = requireNotNull(data.heartRateMaximum(day))
        assertEquals(171, maximum)
        assertEquals(172, data.heartRateMaximum(day.minusDays(1)))
        data.birthDate = day.minusYears(30)
        assertEquals(187, data.heartRateMaximum(day))
        data.birthDate = null
        assertNull(data.heartRateMaximum(day))
        assertEquals("Below Zone 1 · <86 bpm", heartRateZoneLabel(0, maximum))
        assertEquals("Zone 1 · 86–102 bpm", heartRateZoneLabel(1, maximum))
        assertEquals("Zone 5 · 154+ bpm", heartRateZoneLabel(5, maximum))
        assertEquals(0..85, heartRateZoneRange(0, maximum))
        assertEquals(120..136, heartRateZoneRange(3, maximum))
        assertEquals(154..171, heartRateZoneRange(5, maximum))
        for ((index, lower) in listOf(86, 103, 120, 137, 154).withIndex()) {
            assertEquals(index, heartRateZone(lower - 1, maximum))
            assertEquals(index + 1, heartRateZone(lower, maximum))
        }
        assertEquals(5, heartRateZone(190, maximum))
    }

    @Test
    fun customMaximumOverridesEstimatesAndWorksWithoutBirthDate() {
        val day = LocalDate.of(2026, 8, 15)
        val data = AppData(maximumHeartRateBpm = 200)
        val workout = workout(600_000)
        workout.heartRateMillisByBpm = mapOf(150 to 600_000L)
        assertEquals(200, workout.heartRateMaximum(data))
        data.birthDate = day.minusYears(40)
        data.biologicalGender = BiologicalGender.FEMALE
        assertEquals(listOf(3), workout.heartRateZones(data.heartRateMaximum(day)))
        data.maximumHeartRateBpm = null
        assertEquals(listOf(4), workout.heartRateZones(data.heartRateMaximum(day)))
    }

    @Test
    fun fakeBpmCyclesThroughEveryZoneInBothDirections() {
        val fake = FakeHeartRate(1L, 171, start)
        val cycle = (0..110).map { fake.bpmAt(start + it * 250L) }
        val rising = cycle.take(56)
        assertEquals(rising.sorted(), rising)
        assertEquals((0..5).toList(), rising.map { heartRateZone(it, fake.maximum) }.distinct())
        assertEquals(rising.reversed(), cycle.takeLast(56))
        assertEquals(rising[1], fake.bpmAt(start + 111 * 250L))
    }

    @Test
    fun zonesUseAgeOnWorkoutDayAndRequireTenTotalMinutesInEachZone() {
        val day = LocalDate.of(2026, 8, 15)
        val workout = workout(3_600_000)
        workout.averageHeartRateBpm = 130.0
        val data = AppData(birthDate = day.minusYears(40))
        assertTrue(workout.heartRateZones(data.heartRateMaximum(day)).isEmpty())
        workout.heartRateMillisByBpm =
            mapOf(
                89 to 600_000L,
                90 to 600_000L,
                108 to 360_000L,
                125 to 240_000L,
                126 to 599_999L,
                144 to 600_000L,
                162 to 600_000L,
            )
        assertTrue(workout.heartRateZones(null).isEmpty())
        assertNull(data.heartRateMaximum(day.minusYears(41)))
        assertEquals(listOf(1, 2, 4, 5), workout.heartRateZones(data.heartRateMaximum(day)))
        workout.heartRateMillisByBpm = mapOf(108 to 600_000L)
        assertEquals(listOf(1), workout.heartRateZones(data.heartRateMaximum(day.minusDays(1))))
        assertEquals(listOf(2), workout.heartRateZones(data.heartRateMaximum(day)))
    }

    @Test
    fun durationsCombineSeparateStretchesWithoutCountingPausesDuplicatesOrSensorGaps() {
        val samples =
            WorkoutHeartRateSamples(
                listOf(
                    WorkoutInterval(0, 240_000),
                    WorkoutInterval(600_000, 1_200_000),
                )
            )
        for (minute in listOf(11, 10, 4, 3, 2, 1, 0, 0, 20)) {
            samples.add(minute * 60_000L, if (minute == 2) 170.0 else 130.0)
        }
        assertEquals(mapOf(130 to 300_000L, 170 to 60_000L), samples.summary().millisByBpm)
        val nearby = WorkoutHeartRateSamples(listOf(WorkoutInterval(0, 600_000)))
        nearby.add(-1000, 130.0)
        assertTrue(nearby.summary().millisByBpm.isEmpty())
    }

    @Test
    fun latestReadingAcrossWorkoutsDeterminesCutoffEvenWhenNewerWorkoutsHaveAverages() {
        val older = workout(100)
        val boundary = workout(200).apply { appendHeartRates(summary(100L to 110)) }
        val newer = workout(300).apply { appendHeartRates(summary(80L to 120)) }
        val newest = workout(400).apply { averageHeartRateBpm = 130.0 }
        val demo =
            workout(500).copy(demoLabel = "demo-zones-2").apply {
                appendHeartRates(summary(450L to 150))
            }

        val batch = HistoryHealthUpdate(listOf(newer, older, demo, newest, boundary))
        assertEquals(100L, batch.lastHeartRateTime)
        assertEquals(listOf(newest, newer, boundary), batch.heartRates)
        assertTrue(demo !in batch.weights)
    }

    @Test
    fun legacyAveragesAndZoneTimesDoNotSetASampleCutoff() {
        val older = workout(300_000)
        val measured = workout(400_000).apply { heartRateMillisByBpm = mapOf(130 to 400_000L) }
        val newer = workout(500_000).apply { averageHeartRateBpm = 120.0 }
        val batch = HistoryHealthUpdate(listOf(older, measured, newer))
        assertNull(batch.lastHeartRateTime)
        assertEquals(listOf(newer, measured, older), batch.heartRates)
        assertFalse(measured.appendHeartRates(measured.summary(5_000L to 140)))
        assertEquals(mapOf(130 to 400_000L), measured.heartRateMillisByBpm)
    }

    @Test
    fun incrementalReadingsMatchSinglePassAcrossPausesDuplicatesAndSensorGaps() {
        val workout =
            WorkoutSession(
                name = "Continued",
                intervals =
                    mutableListOf(WorkoutInterval(0, 60_000), WorkoutInterval(70_000, 240_000)),
            )
        val initial = arrayOf(40_000L to 160, 10_000L to 100, 10_000L to 100)
        val next = arrayOf(50_000L to 130, 65_000L to 180, 75_000L to 140)
        val last = arrayOf(180_000L to 155)
        with(workout) {
            assertTrue(appendHeartRates(summary(*initial)))
            assertEquals(130.0, averageHeartRateBpm!!, 0.0)
            assertTrue(appendHeartRates(summary(*next)))
            assertFalse(appendHeartRates(summary(*next)))
            assertTrue(appendHeartRates(summary(*last)))
            val combined = summary(*initial, *next, *last)
            assertEquals(combined.average, averageHeartRateBpm)
            assertEquals(combined.progress, heartRateProgress)
            assertEquals(combined.millisByBpm, heartRateMillisByBpm)
        }
    }

    @Test
    fun estimateDoesNotAdvanceCutoffAndIsReplacedByRealSamples() {
        val workout = workout(60_000)
        with(workout) {
            assertTrue(appendHeartRates(summary(70_000L to 120)))
            assertNull(heartRateProgress)
            assertTrue(appendHeartRates(summary(50_000L to 150)))
            assertFalse(appendHeartRates(summary(80_000L to 100)))
            assertEquals(150.0, averageHeartRateBpm!!, 0.0)
            assertEquals(50_000L, heartRateProgress!!.lastTime)
        }
    }

    private fun WorkoutSession.summary(vararg readings: Pair<Long, Int>) =
        WorkoutHeartRateSamples(intervals)
            .apply {
                readings.forEach { (time, bpm) -> add(time, bpm.toDouble()) }
            }
            .summary()

    @Test
    fun noSavedAverageChecksAllFinishedWorkoutsIncludingOlderPages() {
        val history = (1L..25L).map(::workout)
        assertEquals(
            history.reversed(),
            HistoryHealthUpdate(history + WorkoutSession(name = "Active")).heartRates,
        )
        assertTrue(HistoryHealthUpdate(emptyList()).heartRates.isEmpty())
    }

    @Test
    fun resumingClearsAverageSoFinishingCanReadAllIntervalsAgain() {
        val now = System.currentTimeMillis()
        val finished =
            WorkoutSession(
                name = "Continue",
                startedAt = now - 60_000,
                completedAt = now,
                averageHeartRateBpm = 110.0,
            )
        finished.appendHeartRates(finished.summary(now - 60_000 to 110))
        val data = AppData(history = mutableListOf(finished))
        val resumed = data.resumeWorkout(finished.id, now + 1_000)!!
        assertNull(resumed.averageHeartRateBpm)
        assertNull(resumed.heartRateProgress)
        assertTrue(resumed.heartRateMillisByBpm.isEmpty())
        resumed.finish(now + 60_000)
        assertEquals(2, resumed.intervals.size)
        assertEquals(finished.intervals.first(), resumed.intervals.first())
    }

    private fun workout(end: Long) = WorkoutSession(name = "$end", startedAt = 0, completedAt = end)
}
