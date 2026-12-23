package lofit

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal enum class InsightsRange(override val label: String, val days: Int? = null) : GraphSpan {
    WEEK("7 days", 7),
    FOUR_WEEKS("4 weeks", 28),
    TWELVE_WEEKS("12 weeks", 84),
    CUSTOM("Custom");

    override val description: String
        get() = label
}

internal data class InsightsPeriod(val start: LocalDate, val end: LocalDate, val zone: ZoneId) {
    constructor(
        range: InsightsRange,
        end: LocalDate,
        zone: ZoneId,
    ) : this(end.minusDays(requireNotNull(range.days) - 1L), end, zone)

    init {
        require(start <= end)
    }

    val days = (end.toEpochDay() - start.toEpochDay() + 1).toInt()
    val startTime: Long = start.atStartOfDay(zone).toInstant().toEpochMilli()
    val endExclusive: Long = end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    // Keep at most twelve columns even for multi-year selections.
    val daysPerBucket = if (days <= 7) 1 else 7 * (1 + (days - 1) / 84)
    val weeks = days / 7.0

    fun day(time: Long): LocalDate = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
}

internal data class TrainingBucket(val start: LocalDate, val count: Int)

internal data class TrainingInsights(
    val workouts: Int,
    val activeDays: Int,
    val buckets: List<TrainingBucket>,
)

private fun InsightsPeriod.completedWorkouts(history: List<WorkoutSession>) =
    history.asSequence().filter {
        it.completedAt != null && it.startedAt in startTime until endExclusive
    }

internal fun InsightsPeriod.training(history: List<WorkoutSession>): TrainingInsights {
    val dates = completedWorkouts(history).map { day(it.startedAt) }.toList()
    return TrainingInsights(dates.size, dates.toSet().size, buckets(dates))
}

internal fun InsightsPeriod.strengthDays(data: AppData): List<TrainingBucket> {
    val catalog = data.exercises.associateBy { it.id }
    val dates =
        completedWorkouts(data.history)
            .filter { it.hasLoggedTraining(catalog, cardio = false) }
            .map { day(it.startedAt) }
            .toSet()
    return buckets(dates)
}

private fun InsightsPeriod.buckets(dates: Collection<LocalDate>): List<TrainingBucket> {
    val counts = IntArray(1 + (days - 1) / daysPerBucket)
    for (date in dates) {
        counts[(date.toEpochDay() - start.toEpochDay()).toInt() / daysPerBucket]++
    }
    return counts.mapIndexed { index, count ->
        TrainingBucket(start.plusDays(index * daysPerBucket.toLong()), count)
    }
}

internal fun InsightsPeriod.weeklyCardioMinutes(data: AppData): Map<Int, Double> {
    val catalog = data.exercises.associateBy { it.id }
    val totals = LongArray(6)
    for (workout in completedWorkouts(data.history)) {
        if (!workout.hasCardio(catalog)) continue
        val measured =
            workout.measuredZoneMillis(
                day(workout.startedAt),
                data.birthDate,
                data.biologicalGender,
            )
        if (measured != null) {
            for (zone in 1..5) totals[zone] += measured[zone]
            continue
        }

        for (item in workout.exercises) {
            val exercise = catalog[item.exerciseId] ?: continue
            if (!exercise.cardio) continue
            val targets = item.plannedSets.associate { it.id to it.targetZone }
            for (set in item.sets) {
                val zone = targets[set.plannedSetId] ?: continue
                val seconds =
                    if (exercise.type.tracksDuration) set.holdSeconds.toLong()
                    else ESTIMATED_SECONDS_PER_REP * set.reps
                totals[zone] += seconds * 1_000L
            }
        }
    }
    return (1..5).associateWith { totals[it] / 60_000.0 / weeks }
}

internal data class NutritionInsights(
    val loggedDays: Int,
    val averages: FoodAmounts,
) {
    companion object {
        val metrics =
            listOf(
                FoodMetric.CALORIES,
                FoodMetric.PROTEIN,
                FoodMetric.CARBS,
                FoodMetric.FAT,
                FoodMetric.SUGAR,
                FoodMetric.FIBER,
            )
    }
}

internal fun InsightsPeriod.nutrition(dailyTotals: Map<LocalDate, FoodAmounts>): NutritionInsights {
    val logged = dailyTotals.filterKeys { it in start..end }.values
    val averages =
        if (logged.isEmpty()) emptyMap()
        else
            NutritionInsights.metrics.associateWith { metric ->
                logged.sumOf(metric::valueIn) / logged.size
            }
    return NutritionInsights(logged.size, averages)
}
