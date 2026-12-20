package lofit

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class InsightsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2026, 3, 31)

    @Test
    fun trainingCountsCompletedWorkoutsAndDistinctLocalDaysAcrossClockChange() {
        val period = InsightsPeriod(InsightsRange.WEEK, today, zone)
        val beforeClockChange =
            period.start.plusDays(3).atTime(23, 45).atZone(zone).toInstant().toEpochMilli()
        val afterClockChange =
            period.start.plusDays(4).atTime(3, 15).atZone(zone).toInstant().toEpochMilli()
        val training =
            period.training(
                listOf(
                    workout(period.startTime - 1),
                    workout(period.startTime),
                    workout(period.startTime + 10_000),
                    workout(beforeClockChange),
                    workout(afterClockChange),
                    workout(period.endExclusive - 1),
                    workout(period.endExclusive),
                    WorkoutSession(name = "Active", startedAt = period.startTime),
                )
            )

        assertEquals(5, training.workouts)
        assertEquals(4, training.activeDays)
        assertEquals(listOf(2, 0, 0, 1, 1, 0, 1), training.buckets.map(TrainingBucket::workouts))
        assertEquals(today.minusDays(6), training.buckets.first().start)
    }

    @Test
    fun longerRangesUseConsecutiveSevenDayBucketsEndingToday() {
        val fourWeeks = InsightsPeriod(InsightsRange.FOUR_WEEKS, today, zone)
        val twelveWeeks = InsightsPeriod(InsightsRange.TWELVE_WEEKS, today, zone)
        val history =
            listOf(
                workout(twelveWeeks.startTime - 1),
                workout(twelveWeeks.startTime),
                workout(fourWeeks.startTime),
                workout(fourWeeks.endExclusive - 1),
            )

        assertEquals(
            listOf(1, 0, 0, 1),
            fourWeeks.training(history).buckets.map(TrainingBucket::workouts),
        )
        assertEquals(
            listOf(1, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 1),
            twelveWeeks.training(history).buckets.map(TrainingBucket::workouts),
        )
        assertEquals(today.minusDays(6), twelveWeeks.training(history).buckets.last().start)
    }

    @Test
    fun nutritionUsesOnlyLoggedDaysInTheSelectedRange() {
        val period = InsightsPeriod(InsightsRange.FOUR_WEEKS, today, zone)
        val totals =
            mapOf(
                period.start.minusDays(1) to nutrition(8_000.0, 80.0),
                period.start to nutrition(2_000.0, 120.0, sugar = 40.0, fiber = 28.0),
                period.end to nutrition(1_000.0, 80.0, sugar = 20.0, fiber = 16.0),
                period.end.plusDays(1) to nutrition(7_000.0, 70.0),
            )

        val summary = period.nutrition(totals)
        assertEquals(2, summary.loggedDays)
        assertEquals(1_500.0, summary.averages.getValue(FoodMetric.CALORIES), 0.0)
        assertEquals(100.0, summary.averages.getValue(FoodMetric.PROTEIN), 0.0)
        assertEquals(30.0, summary.averages.getValue(FoodMetric.SUGAR), 0.0)
        assertEquals(22.0, summary.averages.getValue(FoodMetric.FIBER), 0.0)
        assertEquals(NutritionInsights(0, emptyMap()), period.nutrition(emptyMap()))
    }

    private fun workout(time: Long) =
        WorkoutSession(name = "Strength", startedAt = time, completedAt = time + 1)

    private fun nutrition(
        calories: Double,
        protein: Double,
        sugar: Double = 0.0,
        fiber: Double = 0.0,
    ) =
        mapOf(
            FoodMetric.CALORIES to calories,
            FoodMetric.PROTEIN to protein,
            FoodMetric.CARBS to 150.0,
            FoodMetric.FAT to 60.0,
            FoodMetric.SUGAR to sugar,
            FoodMetric.FIBER to fiber,
        )
}
