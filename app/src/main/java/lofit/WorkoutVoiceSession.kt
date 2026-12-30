package lofit

/** Workout state shared by the screen and service, accessed only on the main thread. */
internal class WorkoutVoiceSession(
    private val data: () -> AppData,
    private val save: () -> Unit,
    private val now: () -> Long,
) {
    enum class Cue {
        CHANGE,
        DONE,
    }

    private data class CardioContinuation(val workoutId: Long, val completed: VoiceTimerTarget)

    private var pendingCardio: CardioContinuation? = null
    var activeHoldWorkoutExerciseId: Long? = null
        private set

    var activeHoldPlannedSetId: Long? = null
        private set

    var holdStartedAt = 0L
        private set

    var holdCuePlayed = false
    var restEndsAt = 0L
        set(value) {
            field = value
            if (value == 0L) pendingCardio = null
        }

    var preferredExerciseId: Long? = null
    val selectedRounds = mutableMapOf<Long, Int>()
    val liveMeasurement = LiveWorkoutMeasurement(data)

    val enabled: Boolean
        get() =
            data().activeWorkout?.let { it.voiceCommandsEnabled && it.completedAt == null } == true

    private fun resolve(target: VoiceTimerTarget?): Pair<WorkoutExercise, PlannedSet>? {
        target ?: return null
        val item =
            data().activeWorkout?.exercises?.firstOrNull { it.id == target.exerciseId }
                ?: return null
        val set = item.plannedSets.firstOrNull { it.id == target.setId } ?: return null
        return item to set
    }

    private fun activeTarget(): VoiceTimerTarget? = activeHoldWorkoutExerciseId?.let { item ->
        activeHoldPlannedSetId?.let { VoiceTimerTarget(item, it) }
    }

    fun backgroundTarget(includeManual: Boolean = false): WorkoutVoiceTarget? {
        val workout = data().activeWorkout ?: return null
        if (workout.completedAt != null || (!includeManual && !enabled)) return null
        val active =
            liveMeasurement.active?.let { VoiceTimerTarget(it.item.id, it.set.id) }
                ?: activeTarget()
        val ordered =
            workout.exercises.exerciseBlocks().sortedBy { block ->
                if (block.any { it.id == preferredExerciseId }) 0 else 1
            }
        val next =
            active?.takeIf { resolve(it) != null }
                ?: ordered.firstNotNullOfOrNull { block ->
                    block.nextPending(selectedRounds)?.let { (item, set) ->
                        VoiceTimerTarget(item.id, set.id)
                    }
                }
        val timer = next?.takeIf {
            val item = resolve(it)?.first ?: return@takeIf false
            val exercise = data().exercises.firstOrNull { e -> e.id == item.exerciseId }
            exercise?.type?.tracksDuration == true &&
                !liveMeasurement.isLive(item) &&
                liveMeasurement.active == null
        }
        val rest = restEndsAt.takeIf { it > now() }
        return WorkoutVoiceTarget(timer, next, rest).takeIf { next != null || rest != null }
    }

    /** Recheck the target on every edit. A timer or voice command can advance it mid-entry. */
    fun currentSetForEdit(workoutId: Long, setId: Long): Pair<WorkoutExercise, PlannedSet>? {
        if (data().activeWorkout?.id != workoutId) return null
        val target = backgroundTarget(includeManual = true) ?: return null
        if (target.restEndsAt != null || target.done?.setId != setId) return null
        val (item, set) = resolve(target.done) ?: return null
        if (item.sets.any { it.plannedSetId == set.id }) return null
        return item to set
    }

    fun isRunning(setId: Long): Boolean =
        activeHoldPlannedSetId == setId || liveMeasurement.active?.set?.id == setId

    fun startOrDone(target: WorkoutVoiceTarget): VoiceCommand? {
        val set = target.done ?: return null
        if (target.restEndsAt != null) return null
        return if (target.timer == set && !isRunning(set.setId)) VoiceCommand.TIME
        else VoiceCommand.DONE
    }

    fun editCurrentSet(workoutId: Long, draft: PlannedSet): Boolean {
        val (item, set) = currentSetForEdit(workoutId, draft.id) ?: return false
        val exercise = data().exercises.firstOrNull { it.id == item.exerciseId } ?: return false
        set.type = draft.type
        if (exercise.cardio) set.targetZone = draft.targetZone
        if (exercise.asymmetric) set.side = draft.side
        if (exercise.weighted) set.weightKg = draft.weightKg
        if (!exercise.type.tracksDuration) set.reps = draft.reps
        else if (!isRunning(set.id)) {
            set.holdSeconds = draft.holdSeconds
            set.actualHoldSeconds = draft.actualHoldSeconds
        }
        return true
    }

    fun apply(
        command: VoiceCommand,
        expected: WorkoutVoiceTarget,
        includeManual: Boolean = false,
    ): Cue? {
        val current = backgroundTarget(includeManual) ?: return null
        if (command == VoiceCommand.SKIP) {
            if (expected.restEndsAt == null || expected.restEndsAt != current.restEndsAt)
                return null
            finishRest()
            return Cue.CHANGE
        }
        val target = if (command == VoiceCommand.TIME) expected.timer else expected.done
        if (
            target == null ||
                target != if (command == VoiceCommand.TIME) current.timer else current.done
        )
            return null
        val (item, set) = resolve(target) ?: return null
        val exercise = data().exercises.firstOrNull { it.id == item.exerciseId } ?: return null
        when (command) {
            VoiceCommand.TIME -> {
                if (activeTarget() == target) stopHold(item, set, exercise)
                else startHold(item, set)
            }
            VoiceCommand.DONE -> {
                if (activeTarget() == target) stopHold(item, set, exercise)
                liveMeasurement.stopForManualCompletion(set, now())
                record(item, set, exercise)
                startRest(item, set, exercise)
            }
            VoiceCommand.SKIP -> return null
        }
        save()
        return if (command == VoiceCommand.DONE) Cue.DONE else Cue.CHANGE
    }

    private fun record(item: WorkoutExercise, set: PlannedSet, exercise: Exercise) {
        val workout = data().activeWorkout ?: return
        item.sets
            .firstOrNull { it.plannedSetId == set.id }
            ?.let { syncLoggedSet(it, set, exercise) }
            ?: workout.addLoggedSet(item, loggedSetFrom(set, exercise))
    }

    fun startRest(item: WorkoutExercise, set: PlannedSet, exercise: Exercise) {
        pendingCardio = null
        val workout = data().activeWorkout ?: return
        val seconds = workout.restAfter(item, set, exercise)
        restEndsAt = if (seconds > 0) now() + seconds * 1000L else 0L
    }

    fun addRest() {
        restEndsAt = maxOf(now(), restEndsAt) + 15_000L
    }

    /** Ends a rest and resumes an eligible cardio chain, including when rest is skipped. */
    fun finishRest(): Boolean {
        val pending = pendingCardio
        restEndsAt = 0
        if (pending == null || data().activeWorkout?.id != pending.workoutId) return false
        val (item, set) = resolve(pending.completed) ?: return false
        if (item.sets.none { it.plannedSetId == set.id }) return false
        return startFollowingCardio(item, set)
    }

    fun startHold(item: WorkoutExercise, set: PlannedSet) {
        // Only this set's active time counts. History can prefill the field on a fresh set.
        val seconds = set.actualHoldSeconds ?: 0
        activeHoldWorkoutExerciseId = item.id
        activeHoldPlannedSetId = set.id
        holdStartedAt = now() - seconds * 1_000L
        holdCuePlayed = false
        restEndsAt = 0
        set.actualHoldSeconds = seconds
    }

    fun elapsedHoldSeconds(at: Long = now()): Int =
        ((at - holdStartedAt) / 1_000L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

    /** Starts the next timed cardio set in this exercise or the immediately following one. */
    fun startFollowingCardio(item: WorkoutExercise, completedSet: PlannedSet): Boolean {
        val workout = data().activeWorkout ?: return false
        if (!workout.autoStartCardio) return false
        if (workout.completedAt != null || activeTarget() != null) return false
        if (completedSet.type == SetType.FAILURE || liveMeasurement.active != null) return false
        val exercise = data().exercises.firstOrNull { it.id == item.exerciseId } ?: return false
        if (!exercise.cardio || !exercise.type.tracksDuration) return false
        if (liveMeasurement.isLive(item)) return false
        val blocks = workout.exercises.exerciseBlocks()
        val index = blocks.indexOfFirst { block -> block.any { it.id == item.id } }
        if (index < 0) return false
        val block = blocks[index]
        val remaining = block.nextPending()
        val (nextItem, nextSet) =
            remaining ?: blocks.getOrNull(index + 1)?.nextPending() ?: return false
        if (remaining != null) {
            fun order(member: WorkoutExercise, set: PlannedSet) =
                member.plannedSets.indexOf(set) * block.size + block.indexOf(member)
            if (order(nextItem, nextSet) <= order(item, completedSet)) return false
        }
        val nextExercise =
            data().exercises.firstOrNull { it.id == nextItem.exerciseId } ?: return false
        // LEGACY: Non-cardio timers and automatic scale measurements still require a manual start.
        if (!nextExercise.cardio || !nextExercise.type.tracksDuration) return false
        if (liveMeasurement.isLive(nextItem)) return false
        if (restEndsAt > now()) {
            pendingCardio =
                CardioContinuation(workout.id, VoiceTimerTarget(item.id, completedSet.id))
            return false
        }
        startHold(nextItem, nextSet)
        preferredExerciseId = nextItem.id
        save()
        return true
    }

    private fun stopHold(item: WorkoutExercise, set: PlannedSet, exercise: Exercise) {
        set.actualHoldSeconds = elapsedHoldSeconds().coerceAtLeast(1)
        item.sets
            .firstOrNull { it.plannedSetId == set.id }
            ?.let {
                syncLoggedSet(it, set, exercise)
                startRest(item, set, exercise)
            }
        clearHold()
    }

    fun clearHold() {
        activeHoldWorkoutExerciseId = null
        activeHoldPlannedSetId = null
        holdStartedAt = 0
        holdCuePlayed = false
    }

    /** Continues manual timers and rest cues while no activity is resumed. */
    fun tick(): Boolean {
        var cue = false
        if (restEndsAt > 0 && restEndsAt <= now()) {
            finishRest()
            cue = true
        }
        val target = activeTarget() ?: return cue
        val pair = resolve(target)
        if (pair == null) {
            clearHold()
            return cue
        }
        val (item, set) = pair
        val exercise = data().exercises.firstOrNull { it.id == item.exerciseId } ?: return cue
        val elapsed = elapsedHoldSeconds()
        set.actualHoldSeconds = elapsed
        if (elapsed >= set.holdSeconds && !holdCuePlayed) {
            holdCuePlayed = true
            record(item, set, exercise)
            save()
            cue = true
        }
        // LEGACY: Failure sets stay running after the goal until explicitly stopped.
        if (elapsed >= set.holdSeconds && set.type != SetType.FAILURE) {
            stopHold(item, set, exercise)
            // LEGACY: Other timed exercises still wait for a manual start after completion.
            startFollowingCardio(item, set)
            save()
        }
        return cue
    }
}
