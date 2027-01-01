package lofit

import java.math.RoundingMode

internal enum class HealthMetric(val label: String, val unit: String) {
    SYSTOLIC("Systolic", "mmHg"),
    DIASTOLIC("Diastolic", "mmHg"),
    RESTING_HEART_RATE("Resting heart rate", "bpm"),
    WEIGHT("Weight", "kg"),
}

internal enum class HealthTracker(val label: String, val metrics: List<HealthMetric>) {
    BLOOD_PRESSURE("Blood pressure", listOf(HealthMetric.SYSTOLIC, HealthMetric.DIASTOLIC)),
    RESTING_HEART_RATE("Resting heart rate", listOf(HealthMetric.RESTING_HEART_RATE)),
    WEIGHT("Weight", listOf(HealthMetric.WEIGHT));

    val unit
        get() = metrics.first().unit
}

internal data class HealthMeasurement(
    val metric: HealthMetric,
    val value: Int,
    val measuredAt: Long,
    val id: Long = newId(),
    val impedanceOhms: Int? = null,
    // Blood pressure uses value for systolic and shares one ID and date.
    val diastolic: Int? = null,
) {
    init {
        require(value > 0)
        require(diastolic == null || (metric == HealthMetric.SYSTOLIC && diastolic > 0))
        require(
            impedanceOhms == null ||
                (metric == HealthMetric.WEIGHT && impedanceOhms in IMPEDANCE_OHMS_RANGE)
        )
    }

    // Health readings use integers. Store weight in hundredths of a kilogram.
    val amount
        get() = if (metric == HealthMetric.WEIGHT) value / 100.0 else value.toDouble()

    private val displayValue
        get() = if (metric == HealthMetric.WEIGHT) formatBodyWeight(amount) else value.toString()

    // LEGACY: Earlier versions allowed either number alone. Keep it editable in its own slot.
    val complete
        get() =
            when (metric) {
                HealthMetric.SYSTOLIC -> diastolic != null && value > diastolic
                HealthMetric.DIASTOLIC -> false
                else -> true
            }

    fun fieldValue(field: HealthMetric) =
        when (field) {
            metric -> displayValue
            HealthMetric.DIASTOLIC -> diastolic?.toString().orEmpty()
            else -> ""
        }

    val summary
        get() =
            when (metric) {
                HealthMetric.SYSTOLIC -> "$value/${diastolic ?: "—"} mmHg"
                HealthMetric.DIASTOLIC -> "—/$value mmHg"
                else -> "$displayValue ${metric.unit}"
            }
}

internal fun parseHealthWeight(text: String): Int? {
    val kilograms = parseBodyMeasurement(text) ?: return null
    val hundredths = kilograms.toBigDecimal().movePointRight(2).setScale(0, RoundingMode.HALF_UP)
    if (hundredths.signum() <= 0 || hundredths > Int.MAX_VALUE.toBigDecimal()) return null
    return hundredths.toInt()
}
