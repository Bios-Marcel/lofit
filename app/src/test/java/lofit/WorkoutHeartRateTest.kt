package lofit

import java.time.LocalDate
import org.junit.Assert.assertEquals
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
    fun zonesUseAgeOnWorkoutDayAndRequireFiveTotalMinutesInEachZone() {
        val day = LocalDate.of(2026, 8, 15)
        val workout = workout(3_600_000)
        workout.averageHeartRateBpm = 130.0
        assertTrue(workout.heartRateZones(day, day.minusYears(20)).isEmpty())
        workout.heartRateMillisByBpm =
            mapOf(
                99 to 400_000L,
                100 to 300_000L,
                120 to 180_000L,
                139 to 120_000L,
                140 to 299_999L,
                160 to 300_000L,
                180 to 300_000L,
            )
        assertTrue(workout.heartRateZones(day, null).isEmpty())
        assertTrue(workout.heartRateZones(day, day.plusDays(1)).isEmpty())
        val birthday = day.minusYears(20)
        assertEquals(listOf(1, 2, 4, 5), workout.heartRateZones(day, birthday))
        workout.heartRateMillisByBpm = mapOf(120 to 300_000L)
        assertEquals(listOf(1), workout.heartRateZones(day.minusDays(1), birthday))
        assertEquals(listOf(2), workout.heartRateZones(day, birthday))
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
    fun missingHeartRatesAreNewestFirstAndStopAtFirstSavedAverage() {
        val oldest = workout(1)
        val boundary = workout(2).apply { averageHeartRateBpm = 100.0 }
        val newer = workout(3)
        val newest = workout(4)
        val pending = HistoryHealthUpdate(listOf(newer, oldest, newest, boundary)).heartRates
        assertEquals(listOf(newest, newer), pending)
        newest.averageHeartRateBpm = 120.0
        assertEquals(listOf(newest, newer), pending)
        assertTrue(HistoryHealthUpdate(listOf(oldest, boundary, newest)).heartRates.isEmpty())
    }

    @Test
    fun zoneBackfillIncludesOlderWorkoutsAndSkipsDemosAndAlreadyMeasuredWorkouts() {
        val missing = workout(300_000)
        val measured = workout(400_000).apply { heartRateMillisByBpm = mapOf(130 to 400_000L) }
        val boundary = workout(500_000).apply { averageHeartRateBpm = 120.0 }
        val newer = workout(600_000)
        val demo = workout(700_000).copy(id = "demo-zones-2", averageHeartRateBpm = 130.0)
        val batch = HistoryHealthUpdate(listOf(missing, measured, boundary, newer, demo))
        assertEquals(listOf(newer), batch.heartRates)
        assertEquals(listOf(boundary, missing), batch.missingZoneData)
        assertTrue(demo !in batch.weights)
    }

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
        finished.heartRateMillisByBpm = mapOf(110 to 60_000L)
        val data = AppData(history = mutableListOf(finished))
        val resumed = data.resumeWorkout(finished.id, now + 1_000)!!
        assertNull(resumed.averageHeartRateBpm)
        assertTrue(resumed.heartRateMillisByBpm.isEmpty())
        resumed.finish(now + 60_000)
        assertEquals(2, resumed.intervals.size)
        assertEquals(finished.intervals.first(), resumed.intervals.first())
    }

    private fun workout(end: Long) = WorkoutSession(name = "$end", startedAt = 0, completedAt = end)
}
