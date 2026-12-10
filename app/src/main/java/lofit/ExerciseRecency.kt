package lofit

internal fun AppData.lastLoggedSetAt(exerciseIds: Set<String>): Long? =
    history
        .asSequence()
        .flatMap { it.exercises.asSequence() }
        .filter { it.exerciseId in exerciseIds }
        .flatMap { it.sets.asSequence() }
        .maxOfOrNull { it.completedAt }

internal fun AppData.exerciseLastUsedAt(): Map<String, Long> {
    val lastUsedAt = exerciseLastSelectedAt.toMutableMap()
    history.forEach { workout ->
        workout.exercises.forEach { item ->
            item.sets
                .maxOfOrNull { it.completedAt }
                ?.let { completedAt ->
                    lastUsedAt[item.exerciseId] =
                        maxOf(lastUsedAt[item.exerciseId] ?: Long.MIN_VALUE, completedAt)
                }
        }
    }
    return lastUsedAt
}

fun AppData.exercisesByRecency(
    includeUnused: Boolean = true,
    lastUsedAt: Map<String, Long> = exerciseLastUsedAt(),
): List<Exercise> {
    // Stable sort keeps the catalog order for unused exercises and equal timestamps.
    return exercises
        .filter { !it.retired && (includeUnused || it.id in lastUsedAt) }
        .sortedByDescending { lastUsedAt[it.id] ?: Long.MIN_VALUE }
}

fun AppData.recordExerciseRecency(workout: WorkoutSession) {
    val completedAt = workout.completedAt ?: return
    workout.exercises.forEach { item ->
        exerciseLastSelectedAt[item.exerciseId] =
            maxOf(
                exerciseLastSelectedAt[item.exerciseId] ?: Long.MIN_VALUE,
                completedAt,
            )
    }
}
