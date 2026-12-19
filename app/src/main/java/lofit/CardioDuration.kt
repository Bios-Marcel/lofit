package lofit

import java.util.UUID

/** Fit the active sets to the requested time. Rest between sets is separate. */
internal fun WorkoutSession.setCardioDuration(
    minutes: Int,
    catalog: Map<String, Exercise>,
): String? {
    if (minutes <= 0) return "Enter a positive number of minutes."
    if (exercises.isEmpty() || exercises.any { catalog[it.exerciseId]?.cardio != true })
        return "Choose a workout with only cardio exercises."

    val target = minutes * 60L
    val cycle = exercises.sumOf { item ->
        item.plannedSets.sumOf { it.activeSeconds(catalog.getValue(item.exerciseId)) }
    }
    if (cycle == 0L) return "Add a cardio set with a positive duration or rep count first."
    if (target == cycle) return null
    if (target < cycle) return trimCardioDuration(target, catalog)

    val additions = mutableListOf<WorkoutExercise>()
    var remaining = target - cycle
    var addedSets = 0
    val blocks = exercises.exerciseBlocks()
    while (remaining > 0) {
        for (block in blocks) {
            val copies = linkedMapOf<String, WorkoutExercise>()
            for ((item, set) in block.setsInOrder()) {
                // The workout screen creates a view for every set.
                if (++addedSets > 500) return "Choose a shorter duration or use longer sets."
                val exercise = catalog.getValue(item.exerciseId)
                val next = set.freshCopy()
                next.limitTo(remaining, exercise)
                val copy =
                    copies.getOrPut(item.id) {
                        item.copy(
                            id = UUID.randomUUID().toString(),
                            plannedSets = mutableListOf(),
                            sets = mutableListOf(),
                            sourceRoutineExerciseId = null,
                            superset = null,
                        )
                    }
                copy.plannedSets.add(next)
                remaining -= next.activeSeconds(exercise)
                if (remaining <= 0) break
            }
            if (copies.size == 2) {
                val group =
                    Superset(restSeconds = requireNotNull(block.first().superset).restSeconds)
                copies.values.forEach { it.superset = group }
            }
            additions.addAll(copies.values)
            if (remaining <= 0) break
        }
    }
    exercises.addAll(additions)
    return null
}

private fun WorkoutSession.trimCardioDuration(
    target: Long,
    catalog: Map<String, Exercise>,
): String? {
    var remaining = target
    val ordered = exercises.exerciseBlocks().flatMap { it.setsInOrder() }
    for ((index, entry) in ordered.withIndex()) {
        val (item, set) = entry
        val exercise = catalog.getValue(item.exerciseId)
        val seconds = set.activeSeconds(exercise)
        if (seconds < remaining) {
            remaining -= seconds
            continue
        }
        val last = set.copy().apply { limitTo(remaining, exercise) }
        val affected = ordered.drop(if (last == set) index + 1 else index)
        val keptIds = ordered.take(index + 1).mapTo(mutableSetOf()) { it.second.id }
        if (
            affected.any { (member, s) -> s.actualHoldSeconds != null || member.logged(s) } ||
                exercises.any { member ->
                    member.sets.isNotEmpty() && member.plannedSets.none { it.id in keptIds }
                }
        ) {
            return "Choose a longer duration to keep sets you’ve already started."
        }
        set.reps = last.reps
        set.holdSeconds = last.holdSeconds
        exercises.forEach { member -> member.plannedSets.removeAll { it.id !in keptIds } }
        exercises.removeAll { it.plannedSets.isEmpty() }
        exercises.exerciseBlocks().filter { it.size == 1 }.forEach { it.first().superset = null }
        return null
    }
    error("Target exceeds the programmed cardio duration")
}

private fun PlannedSet.limitTo(seconds: Long, exercise: Exercise) {
    if (activeSeconds(exercise) <= seconds) return
    if (exercise.type.tracksDuration) holdSeconds = seconds.toInt()
    else reps = ((seconds + ESTIMATED_SECONDS_PER_REP - 1) / ESTIMATED_SECONDS_PER_REP).toInt()
}
