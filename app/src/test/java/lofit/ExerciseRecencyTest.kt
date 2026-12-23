package lofit

import org.junit.Assert.assertEquals
import org.junit.Test

class ExerciseRecencyTest {
    private fun exercise(id: String) =
        Exercise(catalogId(id), id, ExerciseType.REPETITIONS, false, "Chest", "")

    @Test
    fun retiredExercisesStayAvailableToHistoryButNotSelection() {
        val retired = exercise("retired").copy(retired = true)
        val current = exercise("current")
        val data =
            AppData(
                exercises = mutableListOf(retired, current),
                exerciseLastSelectedAt = mutableMapOf(retired.id to 200, current.id to 100),
            )

        assertEquals(listOf(current), data.exercisesByRecency())
        assertEquals(listOf(current), data.exercisesByRecency(includeUnused = false))
        assertEquals(listOf(retired, current), data.exercises)
    }

    private fun logged(id: String, vararg times: Long) =
        WorkoutExercise(
            exerciseId = catalogId(id),
            sets =
                times
                    .map {
                        LoggedSet(
                            type = SetType.NORMAL,
                            weightKg = 20.0,
                            reps = 8,
                            completedAt = it,
                        )
                    }
                    .toMutableList(),
        )

    @Test
    fun latestSetWinsAcrossUnsortedHistoryAndRepeatedExercises() {
        val data =
            AppData(
                exercises = mutableListOf(exercise("a"), exercise("b"), exercise("c")),
                history =
                    mutableListOf(
                        WorkoutSession(
                            name = "New",
                            completedAt = 500,
                            exercises = mutableListOf(logged("a", 200, 100), logged("b", 300)),
                        ),
                        WorkoutSession(
                            name = "Old",
                            completedAt = 100,
                            exercises = mutableListOf(logged("b", 50), logged("a", 20)),
                        ),
                    ),
            )

        assertEquals(
            listOf(catalogId("b"), catalogId("a"), catalogId("c")),
            data.exercisesByRecency().map { it.id },
        )
        assertEquals(
            listOf(catalogId("b"), catalogId("a")),
            data.exercisesByRecency(includeUnused = false).map { it.id },
        )
        assertEquals(
            listOf(catalogId("a"), catalogId("b"), catalogId("c")),
            data.exercises.map { it.id },
        )
    }

    @Test
    fun activeSetsWaitForWorkoutFinishAndDoNotDuplicateResults() {
        val data =
            AppData(
                exercises = mutableListOf(exercise("a"), exercise("b"), exercise("c")),
                exerciseLastSelectedAt =
                    mutableMapOf(
                        catalogId("c") to 300,
                        catalogId("b") to 50,
                        catalogId("deleted") to 900,
                    ),
                activeWorkout =
                    WorkoutSession(name = "Active", exercises = mutableListOf(logged("b", 400))),
                history =
                    mutableListOf(
                        WorkoutSession(
                            name = "Old",
                            completedAt = 200,
                            exercises = mutableListOf(logged("a", 100), logged("b", 200)),
                        )
                    ),
            )

        assertEquals(
            listOf(catalogId("c"), catalogId("b"), catalogId("a")),
            data.exercisesByRecency().map { it.id },
        )
        assertEquals(
            listOf(catalogId("c"), catalogId("b"), catalogId("a")),
            data.exercisesByRecency(includeUnused = false).map { it.id },
        )
        assertEquals(
            mapOf(catalogId("c") to 300L, catalogId("b") to 50L, catalogId("deleted") to 900L),
            data.exerciseLastSelectedAt,
        )
        val workout = data.activeWorkout!!
        workout.finish(400)
        data.recordExerciseRecency(workout)
        data.history.add(workout)
        data.activeWorkout = null
        assertEquals(400L, data.exerciseLastSelectedAt[catalogId("b")])
        assertEquals(
            listOf(catalogId("b"), catalogId("c"), catalogId("a")),
            data.exercisesByRecency().map { it.id },
        )
        data.exerciseLastSelectedAt[catalogId("a")] = 500
        assertEquals(
            listOf(catalogId("a"), catalogId("b"), catalogId("c")),
            data.exercisesByRecency().map { it.id },
        )
    }

    @Test
    fun finishRecordsIncludedExercisesAtFinishTimeAndIgnoresOlderSessions() {
        val data =
            AppData(
                exercises = mutableListOf(exercise("a"), exercise("b")),
                exerciseLastSelectedAt = mutableMapOf(catalogId("a") to 500),
            )
        val workout =
            WorkoutSession(
                name = "Active",
                startedAt = 100,
                exercises =
                    mutableListOf(logged("a", 150), WorkoutExercise(exerciseId = catalogId("b"))),
            )
        data.activeWorkout = workout

        data.recordExerciseRecency(workout)
        assertEquals(mapOf(catalogId("a") to 500L), data.exerciseLastSelectedAt)
        workout.finish(400)
        data.recordExerciseRecency(workout)
        assertEquals(
            mapOf(catalogId("a") to 500L, catalogId("b") to 400L),
            data.exerciseLastSelectedAt,
        )
    }

    @Test
    fun unusedExercisesAndTiesKeepCatalogOrderAndUnloggedPlansDoNotCount() {
        val data =
            AppData(
                exercises =
                    mutableListOf(exercise("a"), exercise("b"), exercise("c"), exercise("d")),
                activeWorkout =
                    WorkoutSession(
                        name = "Unlogged",
                        exercises = mutableListOf(WorkoutExercise(exerciseId = catalogId("b"))),
                    ),
            )

        assertEquals(
            listOf(catalogId("a"), catalogId("b"), catalogId("c"), catalogId("d")),
            data.exercisesByRecency().map { it.id },
        )
        assertEquals(
            emptyList<String>(),
            data.exercisesByRecency(includeUnused = false).map { it.id },
        )
        data.exerciseLastSelectedAt.putAll(mapOf(catalogId("d") to 200, catalogId("c") to 200))
        assertEquals(
            listOf(catalogId("c"), catalogId("d"), catalogId("a"), catalogId("b")),
            data.exercisesByRecency().map { it.id },
        )
    }
}
