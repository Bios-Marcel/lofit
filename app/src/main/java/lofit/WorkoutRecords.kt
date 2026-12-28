package lofit

internal data class WorkoutRecord(
    val exerciseId: Long,
    val exerciseName: String,
    val setId: Long,
    val metric: TrendMetric,
    val value: Double,
) {
    val key: Pair<Long, TrendMetric>
        get() = exerciseId to metric

    fun message(): String {
        val amount = formatWeight(value)
        val detail =
            when (metric) {
                TrendMetric.WEIGHT -> "$amount kg weight"
                TrendMetric.VOLUME -> "$amount kg set volume"
                TrendMetric.HOLD -> "$amount s hold time"
                TrendMetric.REPS -> "$amount repetitions"
            }
        return "$exerciseName $detail"
    }
}

internal fun formatRecordCount(count: Int) = if (count == 1) "1 record" else "$count records"

internal fun AppData.workoutRecords(workout: WorkoutSession): List<WorkoutRecord> {
    val exercisesById = exercises.associateBy { it.id }
    return workout.exercises
        .flatMap { item -> item.sets.map { item.exerciseId to it } }
        .groupBy({ it.first }, { it.second })
        .flatMap { (exerciseId, loggedSets) ->
            val exercise = exercisesById[exerciseId] ?: return@flatMap emptyList()
            val previous =
                exerciseRecords[exerciseId]?.lastOrNull { record ->
                    workout.completedAt == null || record.recordedAt < workout.startedAt
                } ?: return@flatMap emptyList()
            val sets = loggedSets.filter { it.isRecordEligible(exercise) }
            exercise.recordMetrics().mapNotNull { metric ->
                val baseline = previous.setFor(metric) ?: return@mapNotNull null
                val best =
                    sets
                        .filter { metric.accepts(it, exercise) }
                        .maxWithOrNull(
                            compareBy<LoggedSet> { metric.value(it, exercise.asymmetric) }
                                .thenByDescending { it.completedAt }
                        ) ?: return@mapNotNull null
                val value = metric.value(best, exercise.asymmetric)
                if (value <= metric.value(baseline, exercise.asymmetric)) return@mapNotNull null
                WorkoutRecord(exerciseId, exercise.name, best.id, metric, value)
            }
        }
}

/** Remember announced values so redraws, ties and undo do not repeat celebrations. */
internal class WorkoutRecordNotifications {
    private var workoutId: Long? = null
    private val bestValues = mutableMapOf<Pair<Long, TrendMetric>, Double>()

    fun update(workoutId: Long, records: List<WorkoutRecord>): List<WorkoutRecord> {
        if (this.workoutId != workoutId) {
            this.workoutId = workoutId
            bestValues.clear()
            records.forEach { bestValues[it.key] = it.value }
            return emptyList()
        }
        return records.filter { record ->
            val previous = bestValues[record.key]
            (previous == null || record.value > previous).also { improved ->
                if (improved) bestValues[record.key] = record.value
            }
        }
    }
}
