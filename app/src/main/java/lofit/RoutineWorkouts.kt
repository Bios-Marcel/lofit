package lofit

internal const val ESTIMATED_SECONDS_PER_REP = 5L

internal fun AppData.routineLastUsedAt(): Map<Long, Long> = buildMap {
    for (workout in history) {
        val id = workout.sourceRoutine?.id ?: continue
        val completedAt = workout.completedAt ?: continue
        put(id, maxOf(get(id) ?: Long.MIN_VALUE, completedAt))
    }
}

internal fun PlannedSet.activeSeconds(exercise: Exercise): Long =
    if (exercise.type.tracksDuration) holdSeconds.toLong() else ESTIMATED_SECONDS_PER_REP * reps

internal fun Routine.estimatedWorkoutSeconds(exercisesById: Map<Long, Exercise>): Long {
    var totalSeconds = 0L
    var hasFollowingSet = false
    for (block in exercises.exerciseBlocks().asReversed()) {
        val item = block.first()
        if (block.size == 2) {
            for (member in block) {
                val movement = exercisesById[member.exerciseId] ?: continue
                totalSeconds += member.plannedSets.sumOf { 5L + it.activeSeconds(movement) }
            }
            totalSeconds +=
                requireNotNull(item.superset).restSeconds.toLong() *
                    (block.roundCount - 1).coerceAtLeast(0)
            if (block.roundCount > 0) hasFollowingSet = true
            continue
        }
        val exercise = exercisesById[item.exerciseId] ?: continue
        if (item.plannedSets.isEmpty()) continue
        val setsBeforeFinish =
            if (hasFollowingSet) item.plannedSets.size else item.plannedSets.lastIndex
        val restCount = setsBeforeFinish / exercise.restSetInterval(item.pauseEverySecondSet)
        totalSeconds += (item.restSecondsOverride ?: defaultRestSeconds).toLong() * restCount
        totalSeconds += item.plannedSets.sumOf { set -> 5L + set.activeSeconds(exercise) }
        hasFollowingSet = true
    }
    return totalSeconds
}

/** Keep the routine's set structure and refresh targets from matching exercise history. */
fun AppData.workoutFromRoutine(routine: Routine): WorkoutSession {
    val items =
        routine.exercises
            .map { item ->
                val previous = lastKnownExercise(item.exerciseId, item.tag)
                val plannedSets = item.plannedSets.map { it.freshCopy() }.toMutableList()
                previous?.let { plannedSets.refreshSetTargets(it.plannedSets) }
                WorkoutExercise(
                    exerciseId = item.exerciseId,
                    manualMeasurement = item.manualMeasurement,
                    superset = item.superset,
                    pauseEverySecondSet = item.pauseEverySecondSet,
                    restSecondsOverride = item.restSecondsOverride,
                    sourceRoutineExerciseId = item.id,
                    note = if (previous == null) item.note else "",
                    previousNote = previous?.previousNote.orEmpty(),
                    plannedSets = plannedSets,
                    tag = item.tag,
                )
            }
            .toMutableList()
    val workout =
        WorkoutSession(
            name = routine.name,
            defaultRestSeconds = routine.defaultRestSeconds,
            autoStartCardio = routine.autoStartCardio,
            exercises = items,
            sourceRoutine = routine,
        )
    return workout.copy(sourceRoutine = workout.captureRoutineBaseline())
}

internal fun List<PlannedSet>.refreshSetTargets(
    latest: List<PlannedSet>,
    shouldUpdate: (PlannedSet) -> Boolean = { true },
) {
    if (latest.isEmpty()) return
    val byKind = latest.groupBy { it.type }
    val byKindAndSide = latest.groupBy { it.type to it.side }
    val occurrences = mutableMapOf<Pair<SetType, Side>, Int>()
    forEachIndexed { index, set ->
        val key = set.type to set.side
        val occurrence = occurrences.getOrDefault(key, 0)
        occurrences[key] = occurrence + 1
        if (!shouldUpdate(set)) return@forEachIndexed
        // LEGACY: Preserve the prescription and match kinds and sides before using row position.
        val matching = byKindAndSide[key] ?: byKind[set.type]
        val previous =
            if (matching != null) matching.getOrNull(occurrence) ?: matching.last()
            else latest.getOrNull(index) ?: latest.last()
        set.weightKg = previous.weightKg
        set.reps = previous.reps
        set.holdSeconds = previous.holdSeconds
        set.previousHoldSeconds = previous.previousHoldSeconds
    }
}

/** Baseline uses workout row IDs, so repeated movements and later additions stay distinct. */
fun WorkoutSession.captureRoutineBaseline(): Routine? =
    sourceRoutine?.copy(
        exercises =
            exercises
                .map { item ->
                    RoutineExercise(
                        id = item.id,
                        exerciseId = item.exerciseId,
                        manualMeasurement = item.manualMeasurement,
                        superset = item.superset,
                        pauseEverySecondSet = item.pauseEverySecondSet,
                        note = item.effectiveNote,
                        restSecondsOverride = item.restSecondsOverride,
                        plannedSets = item.plannedSets.map { it.freshCopy() }.toMutableList(),
                        tag = item.tag,
                    )
                }
                .toMutableList()
    )

internal fun Routine.editableCopy(): Routine =
    copy(
        exercises =
            exercises
                .map { item ->
                    item.copy(
                        plannedSets =
                            item.plannedSets
                                .map { it.copy(actualHoldSeconds = null) }
                                .toMutableList()
                    )
                }
                .toMutableList()
    )

internal fun PlannedSet.freshCopy() =
    copy(id = newId(), actualHoldSeconds = null, previousHoldSeconds = null)

internal fun List<PlannedSet>.prescription() = map {
    listOf(it.type, it.weightKg, it.reps, it.holdSeconds, it.side, it.targetZone)
}

class RoutineWorkoutChanges(
    val routine: Routine,
    val changed: List<Pair<RoutineExercise, WorkoutExercise>>,
    val added: List<WorkoutExercise>,
    private val pairs: List<List<WorkoutExercise>>,
) {
    fun apply(updateSets: Boolean, includeAdded: Boolean) {
        if (updateSets)
            changed.forEach { (saved, trained) ->
                saved.note = trained.effectiveNote
                saved.manualMeasurement = trained.manualMeasurement
                saved.pauseEverySecondSet = trained.pauseEverySecondSet
                if (trained.superset != saved.superset) saved.superset = null
                saved.tag = trained.tag
                saved.plannedSets.clear()
                saved.plannedSets.addAll(trained.plannedSets.map { it.freshCopy() })
            }
        if (includeAdded)
            added.forEach { item ->
                val saved =
                    RoutineExercise(
                        exerciseId = item.exerciseId,
                        manualMeasurement = item.manualMeasurement,
                        pauseEverySecondSet = item.pauseEverySecondSet,
                        note = item.effectiveNote,
                        restSecondsOverride = item.restSecondsOverride,
                        plannedSets = item.plannedSets.map { it.freshCopy() }.toMutableList(),
                        tag = item.tag,
                    )
                routine.exercises.add(saved)
                item.sourceRoutineExerciseId = saved.id
            }
        // Copy groups only when both members were accepted, in their trained order.
        val accepted = buildSet {
            if (updateSets) changed.forEach { add(it.second.id) }
            if (includeAdded) added.forEach { add(it.id) }
        }
        val rows = routine.exercises
        for (pair in pairs) {
            if (!pair.all { it.id in accepted }) continue
            val members = pair.mapNotNull { item ->
                rows.find { it.id == item.sourceRoutineExerciseId }
            }
            if (members.size != 2) continue
            val index = members.minOf { rows.indexOf(it) }
            rows.removeAll(members)
            members.forEach { it.superset = pair.first().superset }
            rows.addAll(index, members)
        }
        if (updateSets)
            rows.exerciseBlocks().filter { it.size == 1 }.forEach { it.first().superset = null }
    }
}

fun WorkoutSession.routineChanges(routines: List<Routine>): RoutineWorkoutChanges? {
    val baseline = sourceRoutine ?: return null
    val routine = routines.firstOrNull { it.id == baseline.id } ?: return null
    val initialById = baseline.exercises.associateBy { it.id }
    val pairs = exercises.exerciseBlocks().filter { it.size == 2 }
    val originalPairs =
        baseline.exercises
            .exerciseBlocks()
            .filter { it.size == 2 }
            .associate { pair -> pair.first().superset to pair.map { it.id } }
    val changedPairs =
        pairs
            .filter { pair ->
                originalPairs[pair.first().superset] != pair.map { it.id }
            }
            .flatten()
            .map { it.id }
            .toSet()
    val changed = exercises.mapNotNull { item ->
        val initial = initialById[item.id] ?: return@mapNotNull null
        val saved =
            routine.exercises.firstOrNull {
                it.id == item.sourceRoutineExerciseId && it.exerciseId == item.exerciseId
            } ?: return@mapNotNull null
        if (
            initial.plannedSets.prescription() == item.plannedSets.prescription() &&
                initial.note == item.effectiveNote &&
                initial.tag == item.tag &&
                initial.manualMeasurement == item.manualMeasurement &&
                initial.pauseEverySecondSet == item.pauseEverySecondSet &&
                initial.superset == item.superset &&
                item.id !in changedPairs
        )
            null
        else saved to item
    }
    val added = exercises.filter { it.id !in initialById && it.sourceRoutineExerciseId == null }
    return if (changed.isEmpty() && added.isEmpty()) null
    else RoutineWorkoutChanges(routine, changed, added, pairs)
}
