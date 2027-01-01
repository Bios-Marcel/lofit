package lofit

internal enum class HealthMetric(val label: String, val unit: String) {
    SYSTOLIC("Systolic", "mmHg"),
    DIASTOLIC("Diastolic", "mmHg"),
    RESTING_HEART_RATE("Resting heart rate", "bpm"),
}

internal enum class HealthTracker(val label: String, val metrics: List<HealthMetric>) {
    BLOOD_PRESSURE("Blood pressure", listOf(HealthMetric.SYSTOLIC, HealthMetric.DIASTOLIC)),
    RESTING_HEART_RATE("Resting heart rate", listOf(HealthMetric.RESTING_HEART_RATE));

    val unit
        get() = metrics.first().unit
}

internal data class HealthMeasurement(
    val metric: HealthMetric,
    val value: Int,
    val measuredAt: Long,
    val id: Long = newId(),
) {
    init {
        require(value > 0)
    }

    val summary
        get() = "$value ${metric.unit}"
}
