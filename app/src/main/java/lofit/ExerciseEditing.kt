package lofit

internal enum class ExercisePlacement {
    REPLACE,
    ABOVE,
    BELOW,
}

internal fun Exercise.canKeepLoggedSetsFrom(original: Exercise): Boolean =
    type == original.type && asymmetric == original.asymmetric && weighted == original.weighted

internal fun overrideSetsBelow(sets: List<PlannedSet>, source: PlannedSet): List<PlannedSet> {
    val index = sets.indexOfFirst { it.id == source.id }
    if (index < 0) return emptyList()
    return sets.drop(index + 1).onEach {
        it.reps = source.reps
        it.holdSeconds = source.holdSeconds
        it.weightKg = source.weightKg
        it.targetZone = source.targetZone
    }
}

internal fun nextPlannedSets(sets: List<PlannedSet>, exercise: Exercise): List<PlannedSet> {
    val paired =
        sets.size >= 2 &&
            sets.size % 2 == 0 &&
            sets.all { it.side != Side.BOTH } &&
            sets.zipWithNext().all { (first, second) -> first.side != second.side }
    val previous =
        if (paired) sets.takeLast(2)
        else {
            // LEGACY: Unpaired sets keep adding a single copy of the last set.
            sets.takeLast(1)
        }
    return previous
        .map { it.freshCopy() }
        .ifEmpty { listOf(PlannedSet(holdSeconds = exercise.minimumHoldSeconds)) }
}

internal fun AppData.newWorkoutExercise(
    workout: WorkoutSession,
    movement: Exercise,
    tag: String? = null,
): WorkoutExercise =
    // LEGACY: Open workouts use their own default rest for additions.
    lastKnownExercise(movement.id, tag, copyRest = workout.sourceRoutine != null)
        ?: WorkoutExercise(
            exerciseId = movement.id,
            tag = tag,
            plannedSets = nextPlannedSets(emptyList(), movement).toMutableList(),
        )

internal fun AppData.changeWorkoutTag(
    item: WorkoutExercise,
    tag: String?,
    editingHistory: Boolean = false,
    runningHold: Long? = null,
    liveSet: Long? = null,
    refreshSets: Boolean = true,
) {
    val previous = lastKnownExercise(item.exerciseId, tag)
    item.tag = tag
    item.note = ""
    item.noteCarriedForward = false
    item.previousNote = if (editingHistory) "" else previous?.previousNote.orEmpty()
    if (!refreshSets || previous == null) return
    fun running(set: PlannedSet) = set.id == runningHold || set.id == liveSet
    if (item.sets.isEmpty() && item.plannedSets.none(::running)) {
        item.plannedSets.clear()
        item.plannedSets.addAll(previous.plannedSets)
    } else {
        item.plannedSets.refreshSetTargets(previous.plannedSets) {
            !running(it) && !item.logged(it)
        }
    }
}

internal fun AppData.replacementRows(
    row: WorkoutExercise,
    original: Exercise,
    replacement: Exercise,
): List<WorkoutExercise> {
    val loggedIds = row.sets.mapNotNullTo(mutableSetOf()) { it.plannedSetId }
    val (logged, pending) = row.plannedSets.partition { it.id in loggedIds }
    val previous = lastKnownExercise(replacement.id, tag = row.tag)
    if (row.sets.isNotEmpty() && replacement.canKeepLoggedSetsFrom(original)) {
        // LEGACY: Keep completed sets linked to their plans, even beyond a shorter history.
        val plans =
            if (pending.isEmpty() || previous == null) row.plannedSets
            else
                previous.plannedSets.apply {
                    row.plannedSets.forEachIndexed { index, set ->
                        if (set.id in loggedIds) {
                            if (index < size) this[index] = set else add(set)
                        }
                    }
                }
        return listOf(row.copy(exerciseId = replacement.id, plannedSets = plans))
    }
    // LEGACY: Incompatible replacements leave logs on the original exercise.
    if (row.sets.isNotEmpty() && pending.isEmpty()) return emptyList()
    val added =
        WorkoutExercise(
            exerciseId = replacement.id,
            tag = row.tag,
            restSecondsOverride = row.restSecondsOverride,
            pauseEverySecondSet = replacement.asymmetric && row.pauseEverySecondSet,
            previousNote = previous?.effectiveNote.orEmpty(),
            plannedSets =
                previous?.plannedSets
                    ?: reuseSets(pending, original, replacement).ifEmpty {
                        nextPlannedSets(emptyList(), replacement).toMutableList()
                    },
        )
    return if (row.sets.isEmpty()) listOf(added)
    else listOf(row.copy(plannedSets = logged.toMutableList()), added)
}

internal fun AppData.routinePickerSets(
    movement: Exercise,
    replacing: RoutineExercise?,
): MutableList<PlannedSet> {
    lastKnownSets(movement.id, replacing?.tag, includePreviousHold = false)?.let {
        return it
    }
    if (replacing != null && replacing.plannedSets.isNotEmpty()) {
        val original = exercises.firstOrNull { it.id == replacing.exerciseId }
        if (original != null) return reuseSets(replacing.plannedSets, original, movement)
    }
    return MutableList(3) { PlannedSet(holdSeconds = movement.minimumHoldSeconds) }
}

private fun reuseSets(
    sets: List<PlannedSet>,
    original: Exercise,
    replacement: Exercise,
): MutableList<PlannedSet> =
    sets
        .map { set ->
            PlannedSet(
                type = set.type,
                targetZone = set.targetZone.takeIf { original.cardio && replacement.cardio },
                weightKg = if (original.weighted && replacement.weighted) set.weightKg else 0.0,
                reps = if (original.type == replacement.type) set.reps else 8,
                holdSeconds =
                    if (original.type.tracksDuration && replacement.type.tracksDuration)
                        set.holdSeconds.coerceAtLeast(replacement.minimumHoldSeconds)
                    else replacement.minimumHoldSeconds,
                side = if (original.asymmetric && replacement.asymmetric) set.side else Side.BOTH,
            )
        }
        .toMutableList()
