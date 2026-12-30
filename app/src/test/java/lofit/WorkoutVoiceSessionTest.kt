package lofit

import org.junit.Assert.*
import org.junit.Test

class WorkoutVoiceSessionTest {
    private val reps =
        Exercise(catalogId("reps"), "Squat", ExerciseType.REPETITIONS, false, "Legs", "")
    private val timed = Exercise(catalogId("timed"), "Plank", ExerciseType.TIMED, false, "Core", "")
    private val first =
        WorkoutExercise(
            exerciseId = reps.id,
            plannedSets = mutableListOf(PlannedSet(), PlannedSet()),
        )
    private val hold =
        WorkoutExercise(
            exerciseId = timed.id,
            plannedSets = mutableListOf(PlannedSet(holdSeconds = 10)),
        )
    private val data =
        AppData().apply {
            exercises.addAll(listOf(reps, timed))
            activeWorkout =
                WorkoutSession(
                    name = "Test",
                    voiceCommandsEnabled = true,
                    defaultRestSeconds = 30,
                    exercises = mutableListOf(first, hold),
                )
        }
    private var now = 1000L
    private var saves = 0
    private val session = WorkoutVoiceSession({ data }, { saves++ }, { now })

    @Test
    fun headsetStartsTimedSetThenLogsElapsedTimeAndWaitsForRest() {
        data.activeWorkout!!.voiceCommandsEnabled = false
        session.preferredExerciseId = hold.id
        fun press(): WorkoutVoiceSession.Cue? {
            val target = session.backgroundTarget(includeManual = true) ?: return null
            val command = session.startOrDone(target) ?: return null
            return session.apply(command, target, includeManual = true)
        }
        assertEquals(WorkoutVoiceSession.Cue.CHANGE, press())
        assertEquals(hold.plannedSets.single().id, session.activeHoldPlannedSetId)
        assertTrue(hold.sets.isEmpty())
        now += 4000
        assertEquals(WorkoutVoiceSession.Cue.DONE, press())
        assertEquals(4, hold.sets.single().holdSeconds)
        assertNull(session.activeHoldPlannedSetId)
        assertNull(press())
        assertTrue(first.sets.isEmpty())
        session.finishRest()
        assertEquals(WorkoutVoiceSession.Cue.DONE, press())
        assertEquals(first.plannedSets.first().id, first.sets.single().plannedSetId)
    }

    @Test
    fun headsetMappingMovesAndClearsButtonsWithoutChangingOtherAssignments() {
        assertFalse(data.mediaControlsEnabled)
        assertTrue(data.mediaButtons.isEmpty())
        data.mapMediaButton(WorkoutControl.ADD, MediaButton.NEXT)
        data.mapMediaButton(WorkoutControl.SUBTRACT, MediaButton.PREVIOUS)
        data.mapMediaButton(WorkoutControl.SKIP, MediaButton.PLAY_PAUSE)
        data.mapMediaButton(WorkoutControl.SKIP, MediaButton.NEXT)
        assertEquals(
            mapOf(
                WorkoutControl.SKIP to MediaButton.NEXT,
                WorkoutControl.SUBTRACT to MediaButton.PREVIOUS,
            ),
            data.mediaButtons,
        )
        data.mapMediaButton(WorkoutControl.SKIP, null)
        assertEquals(mapOf(WorkoutControl.SUBTRACT to MediaButton.PREVIOUS), data.mediaButtons)
    }

    @Test
    fun onlySkipAndCompleteCanShareInEitherOrder() {
        val shared = setOf(WorkoutControl.SKIP, WorkoutControl.COMPLETE)
        val key = MediaButton.PLAY_PAUSE
        for (first in WorkoutControl.entries) {
            for (second in WorkoutControl.entries) {
                data.mediaButtons = mapOf(first to key)
                val removed = data.mapMediaButton(second, key)
                if (setOf(first, second) == shared) {
                    assertTrue(removed.isEmpty())
                    assertEquals(shared, data.mediaButtons.keys)
                    assertEquals(WorkoutControl.SKIP, data.mediaControl(key, resting = true))
                    assertEquals(WorkoutControl.COMPLETE, data.mediaControl(key, resting = false))
                    data.mapMediaButton(first, null)
                    assertEquals(mapOf(second to key), data.mediaButtons)
                } else {
                    assertEquals(setOf(first) - second, removed)
                    assertEquals(mapOf(second to key), data.mediaButtons)
                }
            }
        }
        data.mediaButtons = shared.associateWith { key }
        assertEquals(shared, data.mapMediaButton(WorkoutControl.ADD, key))
        assertEquals(mapOf(WorkoutControl.ADD to key), data.mediaButtons)
    }

    @Test
    fun manualRestStartsAndExtendsWithoutAPendingSet() {
        data.activeWorkout!!.exercises.clear()
        assertNull(session.backgroundTarget())
        session.addRest()
        assertEquals(16_000L, session.backgroundTarget()!!.restEndsAt)
        now += 5_000
        session.addRest()
        assertEquals(31_000L, session.restEndsAt)
        now = 32_000L
        session.addRest()
        assertEquals(47_000L, session.restEndsAt)
        now = 47_000L
        assertTrue(session.tick())
        assertNull(session.backgroundTarget())
    }

    @Test
    fun onlyCurrentUnloggedSetCanBeEditedEvenWithoutVoice() {
        val workout = data.activeWorkout!!
        workout.voiceCommandsEnabled = false
        val draft = first.plannedSets.first().copy(weightKg = 57.5, reps = 9)
        val later = first.plannedSets.last().copy(reps = 12)
        assertFalse(session.editCurrentSet(newId(), draft))
        assertFalse(session.editCurrentSet(workout.id, later))
        assertTrue(session.editCurrentSet(workout.id, draft))
        assertTrue(first.sets.isEmpty())
        session.apply(
            VoiceCommand.DONE,
            session.backgroundTarget(includeManual = true)!!,
            includeManual = true,
        )
        assertEquals(9, first.sets.single().reps)
        assertEquals(57.5, first.sets.single().weightKg, 0.0)
        assertFalse(session.editCurrentSet(workout.id, draft.copy(reps = 11)))
        assertFalse(session.editCurrentSet(workout.id, later))
        assertEquals(8, first.plannedSets.last().reps)
    }

    @Test
    fun staleDraftCannotOverwriteRunningHold() {
        session.preferredExerciseId = hold.id
        val draft = hold.plannedSets.single().copy(holdSeconds = 3, actualHoldSeconds = 2)
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        now += 5000
        session.tick()
        session.editCurrentSet(data.activeWorkout!!.id, draft)
        assertEquals(10, hold.plannedSets.single().holdSeconds)
        assertEquals(5, hold.plannedSets.single().actualHoldSeconds)
    }

    @Test
    fun completesAndAdvancesSetsWithoutViewsAndRejectsStaleTargets() {
        first.plannedSets[0].apply {
            weightKg = 52.5
            this.reps = 12
        }
        val target = session.backgroundTarget()!!
        assertNull(target.timer)
        assertTrue(first.sets.isEmpty())
        assertEquals(WorkoutVoiceSession.Cue.DONE, session.apply(VoiceCommand.DONE, target))
        assertEquals(12, first.sets.single().reps)
        assertEquals(52.5, first.sets.single().weightKg, 0.0)
        assertNull(session.apply(VoiceCommand.DONE, target))
        val next = session.backgroundTarget()!!
        assertEquals(first.plannedSets[1].id, next.done!!.setId)
        assertEquals(31_000L, next.restEndsAt)
        session.apply(VoiceCommand.SKIP, next)
        assertEquals(0L, session.restEndsAt)
        session.apply(VoiceCommand.DONE, session.backgroundTarget()!!)
        assertNull(session.apply(VoiceCommand.SKIP, next.copy(restEndsAt = 999)))
        assertEquals(hold.id, session.backgroundTarget()!!.done!!.exerciseId)
        assertEquals(2, saves)
    }

    @Test
    fun keepsChosenExerciseWhenScreenLocksAndAdvancesAfterItsLastSet() {
        session.preferredExerciseId = hold.id
        val target = session.backgroundTarget()!!
        assertEquals(hold.id, target.timer!!.exerciseId)
        session.apply(VoiceCommand.DONE, target)
        assertEquals(first.id, session.backgroundTarget()!!.done!!.exerciseId)
    }

    @Test
    fun warmupHoldStopsAtGoalAndStartsRest() {
        val set = hold.plannedSets.single()
        set.type = SetType.WARMUP
        session.preferredExerciseId = hold.id
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        now += 9_999
        assertFalse(session.tick())
        assertTrue(session.isRunning(set.id))
        assertTrue(hold.sets.isEmpty())
        now++
        assertTrue(session.tick())
        assertNull(session.activeHoldPlannedSetId)
        val logged = hold.sets.single()
        assertEquals(set.id, logged.plannedSetId)
        assertEquals(SetType.WARMUP, logged.type)
        assertEquals(10, logged.holdSeconds)
        assertEquals(now + 30_000, session.restEndsAt)
    }

    @Test
    fun timedSetRunsToGoalAndRestExpiresWithoutAnActivity() {
        session.preferredExerciseId = hold.id
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        now += 10_000
        assertTrue(session.tick())
        assertEquals(10, hold.sets.single().holdSeconds)
        assertNull(session.activeHoldPlannedSetId)
        assertEquals(now + 30_000, session.restEndsAt)
        assertFalse(session.tick())
        now += 30_000
        assertTrue(session.tick())
        assertEquals(0L, session.restEndsAt)
        assertFalse(session.tick())
    }

    private fun addFollowingCardio(): WorkoutExercise {
        timed.cardio = true
        hold.restSecondsOverride = 0
        val nextExercise = timed.copy(id = catalogId("next-cardio"), name = "Next cardio")
        data.exercises.add(nextExercise)
        val next =
            WorkoutExercise(
                exerciseId = nextExercise.id,
                plannedSets = mutableListOf(PlannedSet(holdSeconds = 20)),
            )
        data.activeWorkout!!.exercises.add(next)
        session.preferredExerciseId = hold.id
        return next
    }

    private fun runHoldToGoal() {
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        now += 10_000
        assertTrue(session.tick())
    }

    private fun finishCardioWithRest(): WorkoutExercise {
        val next = addFollowingCardio()
        hold.restSecondsOverride = 5
        runHoldToGoal()
        return next
    }

    @Test
    fun consecutiveCardioStartsNextTimerWithoutRestAndStopsAtWorkoutEnd() {
        val next = addFollowingCardio()
        assertFalse(session.tick())
        assertNull(session.activeHoldPlannedSetId)
        assertNull(hold.plannedSets.single().actualHoldSeconds)
        runHoldToGoal()
        assertEquals(10, hold.sets.single().holdSeconds)
        assertEquals(next.id, session.activeHoldWorkoutExerciseId)
        assertEquals(next.plannedSets.single().id, session.activeHoldPlannedSetId)
        assertEquals(now, session.holdStartedAt)
        assertEquals(0, next.plannedSets.single().actualHoldSeconds)
        assertTrue(next.sets.isEmpty())
        assertEquals(0L, session.restEndsAt)
        assertEquals(next.id, session.backgroundTarget()!!.timer!!.exerciseId)
        now += 5000
        assertFalse(session.tick())
        assertEquals(5, next.plannedSets.single().actualHoldSeconds)
        now += 15_000
        assertTrue(session.tick())
        assertEquals(20, next.sets.single().holdSeconds)
        assertNull(session.activeHoldPlannedSetId)
        assertEquals(now + 30_000, session.restEndsAt)
    }

    @Test
    fun followingCardioSetUsesZeroDefaultRestAndWorksWithoutVoiceCommands() {
        val next = addFollowingCardio()
        hold.plannedSets.add(PlannedSet(holdSeconds = 20))
        hold.restSecondsOverride = null
        data.activeWorkout!!.defaultRestSeconds = 0
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        data.activeWorkout!!.voiceCommandsEnabled = false
        now += 10_000
        assertTrue(session.tick())
        assertEquals(hold.id, session.activeHoldWorkoutExerciseId)
        assertEquals(hold.plannedSets[1].id, session.activeHoldPlannedSetId)
        now += 20_000
        assertTrue(session.tick())
        assertEquals(next.id, session.activeHoldWorkoutExerciseId)
        assertEquals(next.plannedSets.single().id, session.activeHoldPlannedSetId)
        assertEquals(0, next.plannedSets.single().actualHoldSeconds)
    }

    @Test
    fun cardioRestDelaysRemainingSetThenNextExerciseUntilEachRestExpires() {
        val next = addFollowingCardio()
        val nextSet = PlannedSet(holdSeconds = 20)
        hold.plannedSets.add(nextSet)
        hold.restSecondsOverride = 5
        runHoldToGoal()
        assertNull(session.activeHoldPlannedSetId)
        assertEquals(now + 5000, session.restEndsAt)
        now += 4999
        assertFalse(session.tick())
        assertNull(session.activeHoldPlannedSetId)
        now++
        assertTrue(session.tick())
        assertEquals(hold.id, session.activeHoldWorkoutExerciseId)
        assertEquals(nextSet.id, session.activeHoldPlannedSetId)
        assertEquals(0, nextSet.actualHoldSeconds)
        assertEquals(0L, session.restEndsAt)
        now += 20_000
        assertTrue(session.tick())
        assertNull(session.activeHoldPlannedSetId)
        assertEquals(now + 5000, session.restEndsAt)
        now += 4999
        assertFalse(session.tick())
        assertNull(session.activeHoldPlannedSetId)
        assertNull(next.plannedSets.single().actualHoldSeconds)
        now++
        assertTrue(session.tick())
        assertEquals(next.id, session.activeHoldWorkoutExerciseId)
        assertEquals(next.plannedSets.single().id, session.activeHoldPlannedSetId)
        assertEquals(0, next.plannedSets.single().actualHoldSeconds)
        assertEquals(0L, session.restEndsAt)
    }

    @Test
    fun nextCardioStartsOnlyAfterExtendedRestExpires() {
        val next = finishCardioWithRest()
        session.restEndsAt += 15_000
        now += 5000
        assertFalse(session.tick())
        assertNull(session.activeHoldPlannedSetId)
        assertNull(next.plannedSets.single().actualHoldSeconds)
        now += 15_000
        assertTrue(session.tick())
        assertEquals(next.id, session.activeHoldWorkoutExerciseId)
        assertEquals(now, session.holdStartedAt)
        assertEquals(0, next.plannedSets.single().actualHoldSeconds)
    }

    @Test
    fun skippingCardioRestStartsNextTimerAndRejectsStaleSkip() {
        val next = finishCardioWithRest()
        val target = session.backgroundTarget()!!
        assertNull(
            session.apply(VoiceCommand.SKIP, target.copy(restEndsAt = session.restEndsAt + 1))
        )
        assertNull(session.activeHoldPlannedSetId)
        assertEquals(WorkoutVoiceSession.Cue.CHANGE, session.apply(VoiceCommand.SKIP, target))
        assertEquals(next.id, session.activeHoldWorkoutExerciseId)
        assertEquals(0L, session.restEndsAt)
        assertNull(session.apply(VoiceCommand.SKIP, target))
        assertEquals(next.id, session.activeHoldWorkoutExerciseId)
    }

    @Test
    fun disablingAutoStartDuringRestCancelsQueuedStart() {
        val next = finishCardioWithRest()
        data.activeWorkout!!.autoStartCardio = false
        now += 5000
        assertTrue(session.tick())
        assertNull(session.activeHoldPlannedSetId)
        assertNull(next.plannedSets.single().actualHoldSeconds)
    }

    @Test
    fun replacingWorkoutDuringRestCancelsQueuedStart() {
        val next = finishCardioWithRest()
        data.activeWorkout = data.activeWorkout!!.copy(id = newId())
        now += 5000
        assertTrue(session.tick())
        assertNull(session.activeHoldPlannedSetId)
        assertNull(next.plannedSets.single().actualHoldSeconds)
    }

    @Test
    fun manuallyStartingAndStoppingNextCardioCancelsQueuedStart() {
        val next = finishCardioWithRest()
        session.preferredExerciseId = next.id
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        now += 1000
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        now += 5000
        assertFalse(session.tick())
        assertNull(session.activeHoldPlannedSetId)
        assertEquals(1, next.plannedSets.single().actualHoldSeconds)
        assertTrue(next.sets.isEmpty())
    }

    @Test
    fun manualCardioCompletionWithRestWaitsForManualStart() {
        val next = addFollowingCardio()
        hold.restSecondsOverride = 5
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        now += 3000
        session.apply(VoiceCommand.DONE, session.backgroundTarget()!!)
        assertEquals(3, hold.sets.single().holdSeconds)
        now += 5000
        assertTrue(session.tick())
        assertNull(session.activeHoldPlannedSetId)
        assertNull(next.plannedSets.single().actualHoldSeconds)
    }

    @Test
    fun nonCardioTimerDoesNotStartFollowingCardio() {
        addFollowingCardio()
        hold.plannedSets.add(PlannedSet(holdSeconds = 20))
        timed.cardio = false
        runHoldToGoal()
        assertNull(session.activeHoldPlannedSetId)
    }

    @Test
    fun cardioDoesNotStartFollowingNonCardioTimer() {
        val next = addFollowingCardio()
        data.exercises.single { it.id == next.exerciseId }.cardio = false
        runHoldToGoal()
        assertNull(session.activeHoldPlannedSetId)
    }

    @Test
    fun cardioDoesNotSkipInterveningRepetitionExercise() {
        addFollowingCardio()
        data.activeWorkout!!
            .exercises
            .add(
                2,
                WorkoutExercise(exerciseId = reps.id, plannedSets = mutableListOf(PlannedSet())),
            )
        runHoldToGoal()
        assertNull(session.activeHoldPlannedSetId)
    }

    @Test
    fun cardioStartsRemainingSetBeforeMovingToNextExercise() {
        val next = addFollowingCardio()
        hold.plannedSets.add(PlannedSet(holdSeconds = 10))
        runHoldToGoal()
        assertEquals(hold.plannedSets.first().id, hold.sets.single().plannedSetId)
        assertEquals(0L, session.restEndsAt)
        assertNull(next.plannedSets.single().actualHoldSeconds)
        assertEquals(hold.id, session.activeHoldWorkoutExerciseId)
        assertEquals(hold.plannedSets[1].id, session.activeHoldPlannedSetId)
        assertEquals(now, session.holdStartedAt)
        assertEquals(0, hold.plannedSets[1].actualHoldSeconds)
        now += 10_000
        assertTrue(session.tick())
        assertEquals(2, hold.sets.size)
        assertEquals(next.id, session.activeHoldWorkoutExerciseId)
        assertEquals(next.plannedSets.single().id, session.activeHoldPlannedSetId)
        assertEquals(0, next.plannedSets.single().actualHoldSeconds)
    }

    @Test
    fun disablingAutoStartDuringHoldStopsTheChainAtCompletion() {
        val next = addFollowingCardio()
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        data.activeWorkout!!.autoStartCardio = false
        now += 10_000
        assertTrue(session.tick())
        assertEquals(10, hold.sets.single().holdSeconds)
        assertNull(session.activeHoldPlannedSetId)
        assertNull(next.plannedSets.single().actualHoldSeconds)
        assertEquals(0L, session.restEndsAt)
    }

    @Test
    fun disabledAutoStartAlsoWaitsBetweenSetsOfSameCardioExercise() {
        addFollowingCardio()
        hold.plannedSets.add(PlannedSet(holdSeconds = 10))
        data.activeWorkout!!.autoStartCardio = false
        runHoldToGoal()
        assertEquals(1, hold.sets.size)
        assertNull(session.activeHoldPlannedSetId)
        assertNull(hold.plannedSets[1].actualHoldSeconds)
    }

    @Test
    fun cardioDoesNotRestartCompletedNextExercise() {
        val next = addFollowingCardio()
        next.sets.add(loggedSetFrom(next.plannedSets.single(), timed))
        runHoldToGoal()
        assertNull(session.activeHoldPlannedSetId)
        assertEquals(1, next.sets.size)
    }

    @Test
    fun cardioDoesNotStartScaleMeasurementButCanStartManualMode() {
        data.craneScale = CraneScaleDevice("AA:BB:CC:DD:EE:01", "Scale")
        addFollowingCardio()
        hold.plannedSets.add(PlannedSet(holdSeconds = 20))
        timed.weighted = true
        timed.liveMeasurement = true
        val completedSet = hold.plannedSets.first()
        hold.sets.add(loggedSetFrom(completedSet, timed))
        assertFalse(session.startFollowingCardio(hold, completedSet))
        assertNull(session.activeHoldPlannedSetId)
        hold.manualMeasurement = true
        assertTrue(session.startFollowingCardio(hold, completedSet))
        assertEquals(hold.id, session.activeHoldWorkoutExerciseId)
        assertEquals(hold.plannedSets[1].id, session.activeHoldPlannedSetId)
    }

    @Test
    fun nextCardioDoesNotStartScaleMeasurementButCanStartManualMode() {
        data.craneScale = CraneScaleDevice("AA:BB:CC:DD:EE:01", "Scale")
        val next = addFollowingCardio()
        data.exercises
            .single { it.id == next.exerciseId }
            .apply {
                weighted = true
                liveMeasurement = true
            }
        runHoldToGoal()
        assertNull(session.activeHoldPlannedSetId)
        assertNull(next.plannedSets.single().actualHoldSeconds)
        assertTrue(next.sets.isEmpty())
        next.manualMeasurement = true
        assertTrue(session.startFollowingCardio(hold, hold.plannedSets.single()))
        assertEquals(next.id, session.activeHoldWorkoutExerciseId)
        assertEquals(next.plannedSets.single().id, session.activeHoldPlannedSetId)
    }

    @Test
    fun scaleExerciseUsesManualTimerUntilAScaleIsConfigured() {
        timed.weighted = true
        timed.liveMeasurement = true
        session.preferredExerciseId = hold.id
        val target = session.backgroundTarget()!!
        assertEquals(VoiceTimerTarget(hold.id, hold.plannedSets[0].id), target.timer)
        data.craneScale = CraneScaleDevice("AA:BB:CC:DD:EE:01", "Scale")
        assertNull(session.backgroundTarget()!!.timer)
        data.craneScale = null
        assertNotNull(session.apply(VoiceCommand.TIME, target))
        assertEquals(hold.plannedSets[0].id, session.activeHoldPlannedSetId)
        assertFalse(hold.manualMeasurement)
    }

    @Test
    fun cardioFailureSetAndManualCompletionNeverStartNextTimer() {
        addFollowingCardio()
        hold.plannedSets.add(PlannedSet(holdSeconds = 20))
        hold.plannedSets.first().type = SetType.FAILURE
        runHoldToGoal()
        assertEquals(hold.id, session.activeHoldWorkoutExerciseId)
        session.apply(VoiceCommand.DONE, session.backgroundTarget()!!)
        assertNull(session.activeHoldPlannedSetId)
        hold.plannedSets.first().type = SetType.NORMAL
        hold.sets.clear()
        hold.plannedSets.first().actualHoldSeconds = 0
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        now += 3000
        session.apply(VoiceCommand.DONE, session.backgroundTarget()!!)
        assertNull(session.activeHoldPlannedSetId)
        assertEquals(3, hold.sets.single().holdSeconds)
    }

    @Test
    fun stoppingEarlyThenResumingRecordsOnlyActiveTime() {
        session.preferredExerciseId = hold.id
        hold.plannedSets.single().previousHoldSeconds = 8
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        now += 3000
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        assertTrue(hold.sets.isEmpty())
        assertEquals(3, hold.plannedSets[0].actualHoldSeconds)
        now += 60_000
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        assertEquals(3, hold.plannedSets[0].actualHoldSeconds)
        now += 4000
        session.apply(VoiceCommand.DONE, session.backgroundTarget()!!)
        assertEquals(7, hold.sets.single().holdSeconds)
        assertNull(session.activeHoldPlannedSetId)
    }

    @Test
    fun timerUsesEditedActiveTimeAndOnlyRunsToRemainingGoal() {
        session.preferredExerciseId = hold.id
        val set = hold.plannedSets.single()
        val workoutId = data.activeWorkout!!.id
        assertTrue(session.editCurrentSet(workoutId, set.copy(actualHoldSeconds = 7)))
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        now += 2_999
        assertFalse(session.tick())
        assertEquals(9, set.actualHoldSeconds)
        now++
        assertTrue(session.tick())
        assertEquals(10, hold.sets.single().holdSeconds)
        assertFalse(session.isRunning(set.id))
    }

    @Test
    fun failureSetKeepsRunningAfterGoalAndStartsRestOnlyWhenStopped() {
        session.preferredExerciseId = hold.id
        hold.plannedSets[0].type = SetType.FAILURE
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        now += 10_000
        assertTrue(session.tick())
        assertEquals(hold.plannedSets[0].id, session.backgroundTarget()!!.timer!!.setId)
        assertEquals(0L, session.restEndsAt)
        now += 5000
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        assertEquals(15, hold.sets.single().holdSeconds)
        assertEquals(now + 30_000, session.restEndsAt)
    }

    @Test
    fun workoutVoiceToggleRejectsQueuedCommandsAndResetsForNextWorkout() {
        session.preferredExerciseId = hold.id
        session.restEndsAt = now + 30_000
        val target = session.backgroundTarget()!!
        val workout = data.activeWorkout!!
        workout.voiceCommandsEnabled = false
        assertFalse(session.enabled)
        assertNull(session.backgroundTarget())
        listOf(
                VoiceCommand.TIME,
                VoiceCommand.DONE,
                VoiceCommand.SKIP,
            )
            .forEach { assertNull(session.apply(it, target)) }
        assertNull(session.activeHoldPlannedSetId)
        assertEquals(now + 30_000, session.restEndsAt)
        assertEquals(10, hold.plannedSets[0].holdSeconds)
        assertTrue(hold.sets.isEmpty())
        assertEquals(0, saves)

        workout.voiceCommandsEnabled = true
        assertTrue(session.enabled)
        assertNotNull(session.backgroundTarget())
        data.activeWorkout = data.workoutFromRoutine(workout.toRoutine())
        assertFalse(data.activeWorkout!!.voiceCommandsEnabled)
        assertFalse(session.enabled)
        assertNull(session.backgroundTarget())
    }

    @Test
    fun disablingVoiceForWorkoutKeepsRunningTimer() {
        session.preferredExerciseId = hold.id
        session.apply(VoiceCommand.TIME, session.backgroundTarget()!!)
        data.activeWorkout!!.voiceCommandsEnabled = false
        now += 10_000
        assertTrue(session.tick())
        assertEquals(10, hold.sets.single().holdSeconds)
        assertNull(session.activeHoldPlannedSetId)
        assertEquals(now + 30_000, session.restEndsAt)
    }

    @Test
    fun manualNotificationActionsAndRestRemainAvailableWithVoiceDisabled() {
        data.activeWorkout!!.voiceCommandsEnabled = false
        assertNull(session.backgroundTarget())
        val target = session.backgroundTarget(includeManual = true)!!
        assertNull(session.apply(VoiceCommand.DONE, target))
        assertEquals(
            WorkoutVoiceSession.Cue.DONE,
            session.apply(VoiceCommand.DONE, target, includeManual = true),
        )
        assertEquals(now + 30_000, session.restEndsAt)
        assertNull(session.apply(VoiceCommand.DONE, target, includeManual = true))
        now += 30_000
        assertTrue(session.tick())
        assertEquals(0L, session.restEndsAt)
        assertFalse(session.tick())
        data.activeWorkout!!.finish()
        assertNull(session.backgroundTarget(includeManual = true))
    }

    @Test
    fun newWorkoutsRejectVoiceCommandsUntilEnabled() {
        val target = session.backgroundTarget()!!
        val original = data.activeWorkout!!
        val defaults =
            listOf(
                WorkoutSession(name = "Empty"),
                WorkoutSession(name = "Intervals", intervals = mutableListOf(WorkoutInterval())),
                data.workoutFromRoutine(original.toRoutine()),
            )
        defaults.forEach { workout ->
            data.activeWorkout = workout
            assertFalse(workout.voiceCommandsEnabled)
            assertFalse(session.enabled)
            assertNull(session.backgroundTarget())
            assertNull(session.apply(VoiceCommand.DONE, target))
        }
        assertEquals(0, saves)
    }

    @Test
    fun disablingVoiceOrEndingWorkoutRejectsCommands() {
        val target = session.backgroundTarget()!!
        val workout = data.activeWorkout!!
        workout.voiceCommandsEnabled = false
        assertNull(session.apply(VoiceCommand.DONE, target))
        assertNull(session.backgroundTarget())
        workout.voiceCommandsEnabled = true
        workout.finish()
        assertFalse(session.enabled)
        assertNull(session.apply(VoiceCommand.DONE, target))
        data.activeWorkout = null
        assertNull(session.apply(VoiceCommand.DONE, target))
        assertEquals(0, saves)
    }
}
