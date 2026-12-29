package lofit

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class McpWorkoutExerciseTest {
    private val data = AppData()

    @Test
    fun batchAddsUseTheSameSetsAsSingleAddsAndKeepOrder() {
        val workout = WorkoutSession(name = "Active")
        val bench = catalogId("bench-press")
        val past =
            WorkoutExercise(
                exerciseId = bench,
                note = "Narrow grip",
                sets =
                    mutableListOf(
                        LoggedSet(type = SetType.WARMUP, weightKg = 20.0, reps = 12),
                        LoggedSet(type = SetType.NORMAL, weightKg = 57.5, reps = 6),
                    ),
            )
        data.history.add(
            WorkoutSession(name = "Past", completedAt = 42, exercises = mutableListOf(past))
        )
        val plank = catalogId("plank")
        val ids = JSONArray().put(bench).put(plank).put(bench)
        val args = JSONObject().put("workoutId", workout.id).put("exerciseIds", ids)
        val batch = data.addWorkoutExercises(args, workout)
        val single =
            data
                .addWorkoutExercises(
                    JSONObject().put("workoutId", workout.id).put("exerciseId", bench),
                    workout,
                )
                .exercises
                .single()
        assertEquals(listOf(bench, plank, bench), batch.exercises.map { it.exerciseId })
        assertEquals(1, batch.exercises[1].plannedSets.size)
        assertEquals(2, single.plannedSets.size)
        for (row in listOf(batch.exercises.first(), batch.exercises.last())) {
            assertEquals(
                single.plannedSets.map { it.copy(id = 0) },
                row.plannedSets.map { it.copy(id = 0) },
            )
            assertEquals(past.note, row.previousNote)
            assertTrue(row.sets.isEmpty())
        }
        assertEquals(3, batch.exercises.map { it.id }.distinct().size)
        assertEquals(5, batch.exercises.flatMap { it.plannedSets }.map { it.id }.distinct().size)
        assertTrue(workout.exercises.isEmpty())
    }

    @Test
    fun batchLimitIncludesExistingRows() {
        val bench = catalogId("bench-press")
        val workout =
            WorkoutSession(
                name = "Full",
                exercises = MutableList(199) { WorkoutExercise(exerciseId = bench) },
            )
        val ids = JSONArray().put(bench)
        val args = JSONObject().put("workoutId", workout.id).put("exerciseIds", ids)
        assertEquals(200, data.addWorkoutExercises(args, workout).exercises.size)
        ids.put(bench)
        assertThrows(IllegalArgumentException::class.java) {
            data.addWorkoutExercises(args, workout)
        }
        assertEquals(199, workout.exercises.size)
    }

    @Test
    fun editChangesOnlyOneRowAndUsesTheSelectedTagsHistory() {
        val bench = catalogId("bench-press")
        val past =
            WorkoutExercise(
                exerciseId = bench,
                tag = "Wide",
                note = "Setup",
                sets = mutableListOf(LoggedSet(type = SetType.NORMAL, weightKg = 55.0, reps = 9)),
            )
        data.history.add(
            WorkoutSession(name = "Past", completedAt = 42, exercises = mutableListOf(past))
        )
        val other = WorkoutExercise(exerciseId = bench)
        val target =
            WorkoutExercise(
                exerciseId = bench,
                note = "Old",
                plannedSets = mutableListOf(PlannedSet()),
            )
        val workout = WorkoutSession(name = "Active", exercises = mutableListOf(other, target))
        val args =
            JSONObject()
                .put("workoutId", workout.id)
                .put("workoutExerciseId", target.id)
                .put("tag", "Wide")
                .put("restSecondsOverride", 45)
        val result = data.editWorkoutExercise(args, workout)
        assertEquals(other, result.exercises.first())
        val edited = result.exercises.last()
        assertEquals(target.id, edited.id)
        assertEquals("Wide", edited.tag)
        assertEquals("Setup", edited.effectiveNote)
        assertEquals(45, edited.restSecondsOverride)
        assertEquals(55.0, edited.plannedSets.single().weightKg, 0.0)
        assertEquals(0.0, target.plannedSets.single().weightKg, 0.0)
        assertEquals("Old", target.note)
    }

    @Test
    fun appendUsesDefaultSetAndRejectsInvalidTargetsWithoutChangingTheWorkout() {
        val workout = WorkoutSession(name = "Active")
        val squat = catalogId("barbell-squat")
        val args = JSONObject().put("workoutId", workout.id).put("exerciseId", squat)
        val added = data.addWorkoutExercises(args, workout)
        val row = added.exercises.single()
        assertTrue(workout.exercises.isEmpty())
        assertEquals(squat, row.exerciseId)
        assertTrue(row.sets.isEmpty())
        assertEquals(1, row.plannedSets.size)
        args.put("workoutExerciseId", row.id)
        assertThrows(IllegalArgumentException::class.java) {
            data.replaceWorkoutExercise(args, added)
        }
        args.put("exerciseId", Long.MAX_VALUE)
        assertThrows(IllegalArgumentException::class.java) {
            data.replaceWorkoutExercise(args, added)
        }
        assertEquals(listOf(row), added.exercises)
    }

    @Test
    fun replacementUsesHistoryForPendingSlotsAndKeepsCompletedSetsLinked() {
        val curl = catalogId("dumbbell-bicep-curl")
        val previous =
            WorkoutExercise(
                exerciseId = curl,
                sets =
                    mutableListOf(
                        LoggedSet(type = SetType.WARMUP, weightKg = 5.0, reps = 10),
                        LoggedSet(type = SetType.NORMAL, weightKg = 12.5, reps = 6),
                        LoggedSet(type = SetType.FAILURE, weightKg = 10.0, reps = 9),
                    ),
            )
        data.history.add(
            WorkoutSession(name = "Past", completedAt = 42, exercises = mutableListOf(previous))
        )
        val done = PlannedSet(reps = 4, weightKg = 20.0)
        val log =
            LoggedSet(type = SetType.NORMAL, weightKg = 20.0, reps = 4, plannedSetId = done.id)
        val row =
            WorkoutExercise(
                exerciseId = catalogId("bench-press"),
                plannedSets = mutableListOf(PlannedSet(), done),
                sets = mutableListOf(log),
            )
        val workout = WorkoutSession(name = "Active", exercises = mutableListOf(row))
        val args =
            JSONObject()
                .put("workoutId", workout.id)
                .put("workoutExerciseId", row.id)
                .put("exerciseId", curl)
        val result = data.replaceWorkoutExercise(args, workout).exercises.single()
        assertEquals(listOf(log), result.sets)
        assertEquals(done, result.plannedSets[1])
        assertEquals(listOf(10, 4, 9), result.plannedSets.map { it.reps })
        assertEquals(listOf(5.0, 20.0, 10.0), result.plannedSets.map { it.weightKg })
        assertEquals(2, row.plannedSets.size)

        previous.sets.subList(1, 3).clear()
        val shorter = data.replaceWorkoutExercise(args, workout).exercises.single()
        assertEquals(done, shorter.plannedSets.last())
        assertEquals(listOf(log), shorter.sets)
    }

    @Test
    fun replaceTransfersCompatibleLogsAndSplitsIncompatibleRows() {
        val done = PlannedSet(reps = 5)
        val pending = PlannedSet(reps = 8)
        val log =
            LoggedSet(type = SetType.NORMAL, weightKg = 30.0, reps = 5, plannedSetId = done.id)
        val row =
            WorkoutExercise(
                exerciseId = catalogId("bench-press"),
                sets = mutableListOf(log),
                plannedSets = mutableListOf(done, pending),
            )
        val workout = WorkoutSession(name = "Test", exercises = mutableListOf(row))
        val curl = catalogId("dumbbell-bicep-curl")
        val args =
            JSONObject()
                .put("workoutId", workout.id)
                .put("workoutExerciseId", row.id)
                .put("exerciseId", curl)
        val compatible = data.replaceWorkoutExercise(args, workout)
        val expected = row.copy(exerciseId = curl)
        assertEquals(expected, compatible.exercises.single())
        args.put("exerciseId", catalogId("plank"))
        val split = data.replaceWorkoutExercise(args, compatible)
        assertEquals(listOf(done, pending), row.plannedSets)
        assertEquals(2, split.exercises.size)
        assertEquals(expected.copy(plannedSets = mutableListOf(done)), split.exercises.first())
        assertEquals(catalogId("plank"), split.exercises.last().exerciseId)
        assertTrue(split.exercises.last().sets.isEmpty())
        assertEquals(1, split.exercises.last().plannedSets.size)
        assertThrows(IllegalArgumentException::class.java) {
            data.replaceWorkoutExercise(args, split)
        }
    }
}
