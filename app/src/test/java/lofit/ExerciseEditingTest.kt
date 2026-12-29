package lofit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExerciseEditingTest {
    @Test
    fun primaryMuscleCanBeEmptyOnlyForCardioAndStillValidatesNames() {
        for (blank in listOf("", "  ", "\t")) {
            assertEquals("", MuscleGroups.canonicalPrimary(blank, cardio = true))
            assertNull(MuscleGroups.canonicalPrimary(blank, cardio = false))
        }
        for (cardio in listOf(true, false)) {
            assertEquals("Chest", MuscleGroups.canonicalPrimary(" chest ", cardio))
            assertEquals("Front deltoids", MuscleGroups.canonicalPrimary("front delts", cardio))
            assertNull(MuscleGroups.canonicalPrimary("Unknown", cardio))
        }
    }

    @Test
    fun overrideBelowCopiesOnlyTargetsAndPreservesOtherFields() {
        val sets =
            listOf(
                PlannedSet(weightKg = 5.0, reps = 12, holdSeconds = 15),
                PlannedSet(weightKg = 20.5, reps = 6, holdSeconds = 45, actualHoldSeconds = 50),
                PlannedSet(type = SetType.WARMUP, side = Side.LEFT, actualHoldSeconds = 27),
                PlannedSet(type = SetType.FAILURE, side = Side.RIGHT),
            )
        val before = sets.map { it.copy() }

        assertEquals(sets.drop(2), overrideSetsBelow(sets, sets[1]))

        assertEquals(before.take(2), sets.take(2))
        assertEquals(
            before.drop(2).map { it.copy(weightKg = 20.5, reps = 6, holdSeconds = 45) },
            sets.drop(2),
        )
        val after = sets.map { it.copy() }
        assertTrue(overrideSetsBelow(sets, sets.last()).isEmpty())
        assertTrue(overrideSetsBelow(sets, PlannedSet()).isEmpty())
        assertEquals(after, sets)
    }

    private val exercise =
        Exercise(
            id = catalogId("single-side"),
            name = "Single side",
            type = ExerciseType.TIMED,
            asymmetric = true,
            primaryMuscle = "Core",
            secondaryMuscles = "",
            minimumHoldSeconds = 45,
            weighted = true,
        )

    @Test
    fun replacementUsesTaggedHistoryLikeAddingAndKeepsPreviousTimesOnlyInWorkouts() {
        val original = exercise.copy(id = catalogId("original"))
        val data = AppData(exercises = mutableListOf(original, exercise))
        val goal = PlannedSet(holdSeconds = 55)
        val previous =
            WorkoutExercise(
                exerciseId = exercise.id,
                tag = "A",
                plannedSets = mutableListOf(goal),
                sets =
                    mutableListOf(
                        LoggedSet(
                            type = SetType.FAILURE,
                            weightKg = 7.5,
                            holdSeconds = 49,
                            side = Side.RIGHT,
                            plannedSetId = goal.id,
                        )
                    ),
            )
        data.history.add(
            WorkoutSession(name = "Past", completedAt = 42, exercises = mutableListOf(previous))
        )
        val row =
            WorkoutExercise(
                exerciseId = original.id,
                tag = "A",
                plannedSets = mutableListOf(PlannedSet(), PlannedSet()),
            )
        val added = data.newWorkoutExercise(WorkoutSession(name = "Active"), exercise, row.tag)
        val replaced = data.replacementRows(row, original, exercise).single()
        val plan = replaced.plannedSets.single()
        assertEquals(added.plannedSets.single().copy(id = plan.id), plan)
        assertEquals(55, plan.holdSeconds)
        assertEquals(49, plan.previousHoldSeconds)
        assertEquals(Side.RIGHT, plan.side)
        assertEquals(SetType.FAILURE, plan.type)
        assertTrue(replaced.sets.isEmpty())
        val routine = RoutineExercise(exerciseId = original.id, tag = row.tag)
        val saved = data.routinePickerSets(exercise, routine).single()
        assertEquals(plan.copy(id = saved.id, previousHoldSeconds = null), saved)
    }

    @Test
    fun replacementWithoutHistoryReusesSupportedValuesOrUsesAddDefaults() {
        val original = exercise.copy(id = catalogId("original"), minimumHoldSeconds = 20)
        val data = AppData(exercises = mutableListOf(original, exercise))
        val set =
            PlannedSet(
                type = SetType.WARMUP,
                side = Side.LEFT,
                weightKg = 5.0,
                holdSeconds = 25,
                actualHoldSeconds = 12,
            )
        val row = WorkoutExercise(exerciseId = original.id, plannedSets = mutableListOf(set))
        val reused = data.replacementRows(row, original, exercise).single().plannedSets.single()
        assertEquals(set.copy(id = reused.id, holdSeconds = 45, actualHoldSeconds = null), reused)
        row.plannedSets.clear()
        val fresh = data.replacementRows(row, original, exercise).single().plannedSets.single()
        assertEquals(PlannedSet(id = fresh.id, holdSeconds = 45), fresh)
        val routine = RoutineExercise(exerciseId = original.id, plannedSets = mutableListOf())
        assertEquals(
            listOf(45, 45, 45),
            data.routinePickerSets(exercise, routine).map { it.holdSeconds },
        )
    }

    @Test
    fun pairedSetsCopyLatestPrescriptionForEachSideAndResetActiveTime() {
        val sets =
            listOf(
                PlannedSet(side = Side.LEFT, weightKg = 5.0, reps = 12, holdSeconds = 30),
                PlannedSet(side = Side.RIGHT, weightKg = 7.5, reps = 10, holdSeconds = 35),
                PlannedSet(
                    side = Side.LEFT,
                    weightKg = 10.0,
                    reps = 8,
                    holdSeconds = 40,
                    actualHoldSeconds = 42,
                    type = SetType.WARMUP,
                ),
                PlannedSet(
                    side = Side.RIGHT,
                    weightKg = 12.5,
                    reps = 6,
                    holdSeconds = 50,
                    actualHoldSeconds = 55,
                    type = SetType.FAILURE,
                ),
            )

        val added = nextPlannedSets(sets, exercise)

        assertEquals(listOf(Side.LEFT, Side.RIGHT), added.map { it.side })
        assertEquals(listOf(10.0, 12.5), added.map { it.weightKg })
        assertEquals(listOf(8, 6), added.map { it.reps })
        assertEquals(listOf(40, 50), added.map { it.holdSeconds })
        assertEquals(listOf(SetType.WARMUP, SetType.FAILURE), added.map { it.type })
        assertTrue(added.all { it.actualHoldSeconds == null })
        assertEquals(6, (sets + added).map { it.id }.toSet().size)
        assertEquals(listOf(42, 55), sets.takeLast(2).map { it.actualHoldSeconds })
    }

    @Test
    fun repeatedAddsPreserveRightThenLeftOrderAndEachSidesValues() {
        val sets =
            mutableListOf(
                PlannedSet(side = Side.RIGHT, weightKg = 12.5, reps = 6, holdSeconds = 50),
                PlannedSet(side = Side.LEFT, weightKg = 10.0, reps = 8, holdSeconds = 40),
            )

        repeat(2) { sets.addAll(nextPlannedSets(sets, exercise)) }

        assertEquals(List(3) { listOf(Side.RIGHT, Side.LEFT) }.flatten(), sets.map { it.side })
        assertEquals(List(3) { listOf(12.5, 10.0) }.flatten(), sets.map { it.weightKg })
        assertEquals(6, sets.map { it.id }.toSet().size)
    }

    @Test
    fun oddOrNonAlternatingSetsStillAddOneSet() {
        val patterns =
            listOf(
                listOf(Side.LEFT),
                listOf(Side.LEFT, Side.RIGHT, Side.LEFT),
                listOf(Side.BOTH, Side.BOTH),
                listOf(Side.LEFT, Side.LEFT),
                listOf(Side.LEFT, Side.LEFT, Side.RIGHT, Side.RIGHT),
                listOf(Side.BOTH, Side.BOTH, Side.LEFT, Side.RIGHT),
                listOf(Side.LEFT, Side.RIGHT, Side.RIGHT, Side.LEFT),
            )
        patterns.forEach { sides ->
            val sets = sides.map {
                PlannedSet(
                    side = it,
                    weightKg = 12.5,
                    reps = 6,
                    holdSeconds = 50,
                    actualHoldSeconds = 55,
                )
            }

            val added = nextPlannedSets(sets, exercise).single()

            assertEquals(sets.last().copy(id = added.id, actualHoldSeconds = null), added)
            assertTrue(sets.none { it.id == added.id })
            assertNull(added.actualHoldSeconds)
        }
    }

    @Test
    fun emptyExerciseStartsWithOneDefaultSetAndItsMinimumHold() {
        val added = nextPlannedSets(emptyList(), exercise).single()

        assertEquals(PlannedSet(id = added.id, holdSeconds = 45), added)
    }

    @Test
    fun primaryListNormalizesAliasesAndRequiresValidGroups() {
        assertEquals(
            "Chest, Front deltoids",
            MuscleGroups.canonicalPrimary(" chest, front delts, CHEST, ", false),
        )
        for (invalid in listOf("Chest, Nope", "—", ", ,")) {
            assertNull(MuscleGroups.canonicalPrimary(invalid, false))
            assertNull(MuscleGroups.canonicalPrimary(invalid, true))
        }
    }
}
