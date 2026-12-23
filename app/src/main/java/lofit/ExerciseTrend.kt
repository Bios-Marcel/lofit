package lofit

import java.time.Instant
import java.time.ZoneId
import kotlin.math.max

interface GraphSpan {
    val label: String
    val description: String
}

enum class TrendSpan(
    override val label: String,
    override val description: String,
    val months: Long?,
) : GraphSpan {
    MONTH("1M", "1 month", 1),
    THREE_MONTHS("3M", "3 months", 3),
    SIX_MONTHS("6M", "6 months", 6),
    YEAR("1Y", "1 year", 12),
    ALL("All", "All time", null);

    fun startedAt(now: Long, zone: ZoneId): Long? = months?.let {
        Instant.ofEpochMilli(now).atZone(zone).minusMonths(it).toInstant().toEpochMilli()
    }
}

enum class TrendMetric(val label: String, val unit: String) {
    WEIGHT("Highest weight", "kg"),
    HOLD("Longest hold", "s"),
    REPS("Most repetitions", "reps"),
    VOLUME("Highest set volume", "kg·reps");

    fun value(set: LoggedSet, asymmetric: Boolean = false): Double =
        when (this) {
            WEIGHT -> set.weightKg
            HOLD -> set.holdSeconds.toDouble()
            REPS -> set.reps.toDouble()
            VOLUME -> set.volume(asymmetric)
        }

    internal fun accepts(set: LoggedSet, exercise: Exercise): Boolean =
        when (this) {
            VOLUME -> set.weightKg > 0
            REPS -> !exercise.weighted || set.weightKg == 0.0
            else -> true
        }
}

data class TrendPoint(val completedAt: Long, val value: Double)

data class TrendSeries(val metric: TrendMetric, val points: List<TrendPoint>)

data class ExerciseTrendData(val startedAt: Long, val endedAt: Long, val series: List<TrendSeries>)

fun LoggedSet.isRecordEligible(exercise: Exercise): Boolean =
    !exercise.cardio &&
        (!exercise.weighted ||
            weightKg != 0.0 ||
            exercise.id in ExerciseCatalog.bodyweightLoadIds) &&
        (if (exercise.type.tracksDuration) holdSeconds > 0 else reps > 0)

internal fun Exercise.recordMetrics(): List<TrendMetric> =
    when {
        cardio -> emptyList()
        type.tracksDuration -> listOf(TrendMetric.HOLD)
        !weighted -> listOf(TrendMetric.REPS)
        id in ExerciseCatalog.bodyweightLoadIds ->
            listOf(TrendMetric.WEIGHT, TrendMetric.VOLUME, TrendMetric.REPS)
        else -> listOf(TrendMetric.WEIGHT, TrendMetric.VOLUME)
    }

fun AppData.exerciseTrend(
    exerciseId: Long,
    span: TrendSpan = TrendSpan.THREE_MONTHS,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): ExerciseTrendData {
    val records = exerciseRecords[exerciseId].orEmpty()
    val exercise = exercises.firstOrNull { it.id == exerciseId }
    val metrics = exercise?.recordMetrics().orEmpty()
    val series = metrics.map { metric ->
        val sets =
            records
                .mapNotNull { it.setFor(metric) }
                .asReversed()
                .distinctBy { it.id }
                .filter { it.completedAt <= now }
                .sortedBy { it.completedAt }
        TrendSeries(
            metric,
            sets.map { TrendPoint(it.completedAt, metric.value(it, exercise?.asymmetric == true)) },
        )
    }
    val startedAt =
        span.startedAt(now, zone)
            ?: series.flatMap { it.points }.minOfOrNull { it.completedAt }
            ?: TrendSpan.THREE_MONTHS.startedAt(now, zone)!!
    val visibleSeries = series.map { seriesItem ->
        // A record set before the span remains the baseline until it is beaten.
        val baseline = seriesItem.points.lastOrNull { it.completedAt < startedAt }
        val points =
            listOfNotNull(baseline?.copy(completedAt = startedAt)) +
                seriesItem.points.filter { it.completedAt >= startedAt }
        seriesItem.copy(
            points =
                points
                    .groupBy { Instant.ofEpochMilli(it.completedAt).atZone(zone).toLocalDate() }
                    .values
                    .map { dailyPoints ->
                        dailyPoints.maxWith(
                            compareBy<TrendPoint> { it.value }.thenBy { it.completedAt }
                        )
                    }
        )
    }
    val points = visibleSeries.flatMap { it.points }
    val first =
        points.minOfOrNull { it.completedAt }
            ?: return ExerciseTrendData(startedAt, now, visibleSeries)
    val last = points.maxOf { it.completedAt }
    val padding = max((last - first) / 20, 12 * 60 * 60 * 1000L)
    return ExerciseTrendData(
        first - padding,
        last + padding,
        visibleSeries,
    )
}
