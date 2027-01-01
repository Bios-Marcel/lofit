package lofit

import java.time.LocalDate
import java.time.ZoneId

internal enum class WeightStatistic(
    val label: String,
    val unit: String,
    val icon: Int,
    val color: Int,
    private val precision: Int = 1,
) {
    WEIGHT("Weight", "kg", R.drawable.ic_body_scale, R.color.coral, 2),
    FAT("Body fat", "%", R.drawable.ic_body_fat, R.color.record_yellow),
    WATER("Body water", "%", R.drawable.ic_water, R.color.insights_blue),
    MUSCLE("Skeletal muscle", "kg", R.drawable.ic_muscle, R.color.target_green),
    LEAN("Lean mass", "kg", R.drawable.ic_lean, R.color.history_lavender),
    BONE("Bone mass", "kg", R.drawable.ic_bone, R.color.cream),
    PROTEIN("Protein", "%", R.drawable.ic_protein, R.color.target_green),
    VISCERAL("Visceral fat", "", R.drawable.ic_visceral, R.color.record_yellow),
    BMR("BMR", "kcal/day", R.drawable.ic_bmr, R.color.coral, 0),
    IMPEDANCE("Impedance", "Ω", R.drawable.ic_impedance, R.color.history_lavender, 0);

    fun format(value: Double, change: Boolean = false): String {
        val number = "%.${precision}f".format(value)
        return when (unit) {
            "%" -> if (change) "$number pp" else "$number%"
            "" -> number
            else -> "$number $unit"
        }
    }

    fun value(kg: Double, ohms: Int?, estimates: WeightEstimates?): Double? =
        when (this) {
            WEIGHT -> kg
            IMPEDANCE -> ohms?.toDouble()
            FAT -> estimates?.composition?.fatPercent?.toDouble()
            WATER -> estimates?.composition?.waterPercent?.toDouble()
            MUSCLE -> estimates?.skeletalMuscleKg
            LEAN -> estimates?.composition?.leanKg?.toDouble()
            BONE -> estimates?.composition?.boneKg?.toDouble()
            PROTEIN -> estimates?.composition?.proteinPercent?.toDouble()
            VISCERAL -> estimates?.visceralFatRating?.toDouble()
            BMR -> estimates?.basalCalories?.toDouble()
        }
}

internal enum class WeightRange(
    override val label: String,
    override val description: String,
    val days: Long? = null,
) : GraphSpan {
    MONTH("30D", "30 days", 30),
    QUARTER("90D", "90 days", 90),
    ALL("All", "All time"),
    CUSTOM("Custom", "Custom range"),
}

internal class WeightTrendSelection {
    var statistic = WeightStatistic.WEIGHT
    var muscleModel = MuscleModel.STANDARD
    var range = WeightRange.MONTH
    var custom: ClosedRange<LocalDate>? = null

    fun period(today: LocalDate, zone: ZoneId): InsightsPeriod? {
        val days = range.days
        return when {
            days != null -> InsightsPeriod(today.minusDays(days - 1), today, zone)
            range == WeightRange.CUSTOM -> {
                val dates = custom ?: (today.minusDays(29)..today)
                InsightsPeriod(dates.start, dates.endInclusive, zone)
            }
            else -> null
        }
    }
}

internal fun WeightStatistic.points(
    history: List<HealthMeasurement>,
    data: AppData,
    period: InsightsPeriod?,
    zone: ZoneId,
    circumferences: CircumferenceHistory,
    muscleModel: MuscleModel = MuscleModel.STANDARD,
): List<MeasurementPoint> =
    history
        .mapNotNull { reading ->
            if (
                reading.metric != HealthMetric.WEIGHT ||
                    (period != null &&
                        reading.measuredAt !in period.startTime until period.endExclusive)
            )
                return@mapNotNull null
            val day = java.time.Instant.ofEpochMilli(reading.measuredAt).atZone(zone).toLocalDate()
            val estimates =
                if (this == WeightStatistic.WEIGHT || this == WeightStatistic.IMPEDANCE) null
                else
                    data.weightEstimates(
                        reading.amount,
                        reading.impedanceOhms,
                        day,
                        circumferences.takeIf { this == WeightStatistic.MUSCLE },
                        muscleModel,
                    )
            value(reading.amount, reading.impedanceOhms, estimates)?.let {
                MeasurementPoint(reading.measuredAt, it, 0)
            }
        }
        .sortedBy { it.measuredAt }
