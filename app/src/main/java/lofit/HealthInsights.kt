package lofit

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.TreeMap
import kotlin.math.roundToInt

internal enum class HealthLevel(val label: String, val color: Int) {
    WORST("At death's door", R.color.heart_rate_red),
    POOR("Poor", R.color.coral),
    FAIR("Fair", R.color.record_yellow),
    GOOD("Good", R.color.target_green),
    EXCELLENT("Excellent", R.color.insights_blue),
}

internal data class HealthSnapshot(
    val date: LocalDate,
    val pulse: Double?,
    val systolic: Double?,
    val diastolic: Double?,
    val fat: Double?,
    val fatFallbackDate: LocalDate?,
    val pulseScore: Int?,
    val pressureScore: Int?,
    val fatScore: Int?,
    val severePressure: Boolean,
) {
    // LoFit heuristic. Never average away high pressure or rate the result more than
    // one band above the weakest component. Keep fractions for the trend line.
    val score: Double? =
        if (pulseScore == null || pressureScore == null || fatScore == null) null
        else
            minOf(
                (pulseScore + pressureScore + fatScore) / 3.0,
                if (pressureScore <= 2) pressureScore.toDouble() else 5.0,
                minOf(pulseScore, pressureScore, fatScore) + 1.0,
            )
    val level = score?.let { HealthLevel.entries[it.roundToInt() - 1] }
}

private data class HealthDay(
    val pulse: Double?,
    val systolic: Double?,
    val diastolic: Double?,
    val fat: Double?,
    val severePressure: Boolean,
)

private fun List<Double>.mean() = if (isEmpty()) null else average()

internal fun InsightsPeriod.health(
    data: AppData,
    readings: List<HealthMeasurement>,
): List<HealthSnapshot> {
    // Include six preceding days and four baseline weeks so zooming preserves each score.
    val from = start.minusDays(34).atStartOfDay(zone).toInstant().toEpochMilli()
    // Only the last impedance reading before the baseline can still be needed.
    val byTime = compareBy<HealthMeasurement>({ it.measuredAt }, { it.id })
    val priorWeight =
        readings
            .asSequence()
            .filter { it.measuredAt < from && it.impedanceOhms != null }
            .maxWithOrNull(byTime)
    val latestFatByDay = TreeMap<LocalDate, Double>()
    val days =
        readings
            .filter {
                it === priorWeight ||
                    (it.measuredAt in from until endExclusive &&
                        (it.metric != HealthMetric.WEIGHT || it.impedanceOhms != null))
            }
            .groupBy { day(it.measuredAt) }
            .mapValues { (date, entries) ->
                val pressures = entries.filter { it.metric == HealthMetric.SYSTOLIC && it.complete }
                val fatReadings =
                    entries
                        .filter { it.metric == HealthMetric.WEIGHT }
                        .sortedWith(byTime)
                        .mapNotNull {
                            data
                                .weightEstimates(it.amount, it.impedanceOhms, date)
                                ?.composition
                                ?.fatPercent
                                ?.toDouble()
                        }
                fatReadings.lastOrNull()?.let { latestFatByDay[date] = it }
                HealthDay(
                    entries
                        .filter { it.metric == HealthMetric.RESTING_HEART_RATE }
                        .map { it.amount }
                        .mean(),
                    pressures.map { it.amount }.mean(),
                    pressures.mapNotNull { it.diastolic?.toDouble() }.mean(),
                    fatReadings.mean(),
                    // LEGACY: Keep warnings for old single values even though only pairs count
                    // toward averages.
                    entries.any {
                        when (it.metric) {
                            HealthMetric.SYSTOLIC -> it.value >= 180 || (it.diastolic ?: 0) >= 120
                            HealthMetric.DIASTOLIC -> it.value >= 120
                            else -> false
                        }
                    },
                )
            }
    return days.keys
        .filter { it >= start }
        .sorted()
        .map { date ->
            // Each day counts once, regardless of how often someone measures.
            val week = (0L..6L).mapNotNull { days[date.minusDays(it)] }
            val baseline =
                (7L..34L)
                    .mapNotNull { days[date.minusDays(it)]?.pulse }
                    .takeIf { it.size >= 7 }
                    ?.average()
            val pulse = week.mapNotNull { it.pulse }.mean()
            val upper = week.mapNotNull { it.systolic }.mean()
            val lower = week.mapNotNull { it.diastolic }.mean()
            val weeklyFat = week.mapNotNull { it.fat }.mean()
            val fallback = if (weeklyFat == null) latestFatByDay.floorEntry(date) else null
            val fat = weeklyFat ?: fallback?.value
            val severe = week.any { it.severePressure }
            val age = data.birthDate?.let { ChronoUnit.YEARS.between(it, date).toInt() } ?: -1
            HealthSnapshot(
                date,
                pulse,
                upper,
                lower,
                fat,
                fallback?.key,
                if (age >= 18 && pulse != null) pulseScore(pulse, baseline) else null,
                if (age >= 18 && upper != null && lower != null) pressureScore(upper, lower, severe)
                else null,
                fat?.let { fatScore(it, age, data.biologicalGender) },
                severe,
            )
        }
}

// Zhang et al., CMAJ 2016, doi:10.1503/cmaj.150535. Population associations only.
// The points, low-pulse bands and personal adjustment are LoFit estimates.
internal fun pulseScore(bpm: Double, baseline: Double?): Int {
    val points =
        when {
            bpm < 40 || bpm > 100 -> 1
            bpm < 50 -> if (baseline != null && baseline < 50) 5 else 4
            bpm <= 65 -> 5
            bpm <= 80 -> 4
            bpm < 90 -> 3
            else -> 2
        }
    return if (baseline != null && bpm >= baseline + 10) maxOf(1, points - 1) else points
}

// ESC 2024 home BP thresholds (120/70 and 135/85), doi:10.1093/eurheartj/ehae178.
// AHA low and severe BP guidance informs the extremes. The intermediate split is ours.
internal fun pressureScore(upper: Double, lower: Double, severe: Boolean): Int =
    when {
        severe -> 1
        upper >= 135 || lower >= 85 || upper < 80 || lower < 50 -> 2
        upper >= 130 || lower >= 80 || upper < 90 || lower < 60 -> 3
        upper >= 120 || lower >= 70 -> 4
        else -> 5
    }

// Gallagher et al., AJCN 2000, doi:10.1093/ajcn/72.3.694. Age/sex cutoffs as
// tabulated in Omron HBF-514C, p. 8. Allow two percentage points near either edge.
internal fun fatScore(percent: Double, age: Int, gender: BiologicalGender): Int? {
    val male = gender == BiologicalGender.MALE
    val (low, high, veryHigh) =
        when (age) {
            in 20..39 -> if (male) Triple(8, 20, 25) else Triple(21, 33, 39)
            in 40..59 -> if (male) Triple(11, 22, 28) else Triple(23, 34, 40)
            in 60..79 -> if (male) Triple(13, 25, 30) else Triple(24, 36, 42)
            else -> return null
        }
    return when {
        percent >= low && percent < high -> 5
        percent >= low - 2 && percent < high + 2 -> 4
        percent < low - 5 || percent >= veryHigh -> 2
        else -> 3
    }
}
