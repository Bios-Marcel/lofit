package lofit

import org.junit.Assert.*
import org.junit.Test

class SupersetTest {
    private val a = Exercise(catalogId("a"), "Press", ExerciseType.REPETITIONS, false, "Chest", "")
    private val b =
        Exercise(
            catalogId("b"),
            "Hold",
            ExerciseType.TIMED,
            false,
            "Core",
            "",
            minimumHoldSeconds = 20,
        )
    private val catalog = listOf(a, b).associateBy { it.id }
    private val first =
        WorkoutExercise(
            exerciseId = a.id,
            plannedSets = MutableList(2) { PlannedSet(reps = 5) },
            restSecondsOverride = 20,
        )
    private val second = WorkoutExercise(exerciseId = b.id, restSecondsOverride = 15)
    private val workout =
        WorkoutSession(
            name = "Test",
            exercises = mutableListOf(first, second),
            voiceCommandsEnabled = true,
        )
    private val data = AppData(exercises = mutableListOf(a, b), activeWorkout = workout)

    private fun pair() =
        workout.exercises.pairExercises(first, second, false, 90, catalog::getValue)

    @Test
    fun pairsByRowPreservingLogsAndMovingBothTogether() {
        val existing = first.plannedSets.first()
        val log = loggedSetFrom(existing, a)
        workout.addLoggedSet(first, log)
        val duplicate = WorkoutExercise(exerciseId = a.id)
        workout.exercises.add(1, duplicate)
        pair()
        assertSame(existing, first.plannedSets.first())
        assertSame(log, first.sets.single())
        assertEquals(2, second.plannedSets.map { it.id }.distinct().size)
        assertEquals(listOf(20, 20), second.plannedSets.map { it.holdSeconds })
        assertEquals(second, workout.blockFor(first).nextPending()!!.first)
        workout.exercises.moveBlock(0, 1)
        assertEquals(listOf(duplicate, first, second), workout.exercises)
        workout.exercises.remove(second)
        assertEquals(20, workout.restAfter(first, existing, a))
    }

    @Test
    fun lockAndVoiceAlternateWithinPairEvenWithPreferredExercise() {
        pair()
        val session = WorkoutVoiceSession({ data }, {}, { 1000L })
        session.preferredExerciseId = second.id
        val ids = setOf(first.id, second.id)
        repeat(2) { index ->
            for (item in listOf(first, second)) {
                val expected = VoiceTimerTarget(item.id, item.plannedSets[index].id)
                val target = session.backgroundTarget()!!
                assertEquals(expected, target.done)
                assertEquals(
                    expected,
                    voiceTimerTarget(workout, data.exercises, ids, false, timersOnly = false),
                )
                assertEquals(if (item === second) expected else null, target.timer)
                assertEquals(WorkoutVoiceSession.Cue.DONE, session.apply(VoiceCommand.DONE, target))
                assertNull(session.apply(VoiceCommand.DONE, target))
                if (index == 0 && item === second) {
                    assertEquals(91000L, session.restEndsAt)
                    session.finishRest()
                } else assertEquals(0L, session.restEndsAt)
            }
        }
        assertNull(session.backgroundTarget())
    }

    @Test
    fun completingInReverseAndOutOfOrderRestsOnlyForACompleteRound() {
        pair()
        fun log(item: WorkoutExercise, index: Int): Int {
            val set = item.plannedSets[index]
            val movement = catalog.getValue(item.exerciseId)
            workout.addLoggedSet(item, loggedSetFrom(set, movement))
            return workout.restAfter(item, set, movement)
        }
        assertEquals(0, log(second, 1))
        assertEquals(0, log(first, 0))
        assertEquals(90, log(first, 1))
        assertEquals(0, log(second, 0))
    }

    @Test
    fun copiesAndSharedPlansKeepPairsAndIndividualRest() {
        pair()
        val source = workout.toRoutine()
        assertEquals(200L, source.estimatedWorkoutSeconds(catalog))
        val shared = SharedWorkoutPlan.decode(SharedWorkoutPlan.encode(workout, data.exercises))
        val local = AppData(exercises = mutableListOf(a, b))
        val imported = shared.startIn(local)
        for (copy in
            listOf(
                workout.freshWorkout(),
                data.workoutFromRoutine(source),
                imported,
            )) {
            val block = copy.exercises.exerciseBlocks().single()
            assertEquals(2, block.size)
            val group = checkNotNull(block.first().superset)
            assertEquals(group, block.last().superset)
            assertEquals(first.superset!!.restSeconds, group.restSeconds)
            if (copy === imported) assertNotEquals(first.superset!!.id, group.id)
            else assertEquals(first.superset, group)
            assertEquals(listOf(20, 15), block.map { it.restSecondsOverride })
            assertNotEquals(first.plannedSets.first().id, block.first().plannedSets.first().id)
        }
    }

    @Test
    fun routineUpdatesRespectChoiceAndOrder() {
        val source = workout.toRoutine()
        data.routines.add(source)
        val session = data.workoutFromRoutine(source)
        val items = session.exercises
        items.pairExercises(items.first(), items.last(), true, 30, catalog::getValue)
        val changes = session.routineChanges(data.routines)!!
        changes.apply(updateSets = false, includeAdded = false)
        assertTrue(source.exercises.all { it.superset == null })
        changes.apply(updateSets = true, includeAdded = false)
        assertEquals(listOf(b.id, a.id), source.exercises.map { it.exerciseId })
        assertEquals(2, source.exercises.exerciseBlocks().single().size)
    }

    @Test
    fun selectedRoundIsUsedForVoiceAndLockScreen() {
        pair()
        val session = WorkoutVoiceSession({ data }, {}, { 1000L })
        session.selectedRounds[first.id] = 1
        val expected = VoiceTimerTarget(first.id, first.plannedSets[1].id)
        assertEquals(expected, session.backgroundTarget()!!.done)
        assertEquals(
            expected,
            voiceTimerTarget(
                workout,
                data.exercises,
                setOf(first.id, second.id),
                false,
                timersOnly = false,
                selectedRounds = session.selectedRounds,
            ),
        )
        session.apply(VoiceCommand.DONE, session.backgroundTarget()!!)
        assertEquals(second.plannedSets[1].id, session.backgroundTarget()!!.done!!.setId)
    }

    @Test
    fun cardioDurationRepeatsAndTrimsInRoundOrder() {
        val run = a.copy(type = ExerciseType.TIMED, cardio = true)
        val cycle = b.copy(cardio = true)
        pair()
        workout.exercises.forEach { item -> item.plannedSets.forEach { it.holdSeconds = 30 } }
        val movements = mapOf(run.id to run, cycle.id to cycle)
        assertNull(workout.setCardioDuration(3, movements))
        assertEquals(listOf(2, 2), workout.exercises.exerciseBlocks().map { it.size })
        assertNotEquals(first.superset, workout.exercises.last().superset)
        assertNull(workout.setCardioDuration(1, movements))
        assertEquals(listOf(1, 1), workout.exercises.map { it.plannedSets.size })
        assertEquals(first.superset, second.superset)
    }
}
