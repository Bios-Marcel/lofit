package lofit

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SuggestedWorkoutTest {
    private fun SuggestedWorkout.defaultExercises() = exercisesFor(suggestedMuscles)

    @Test
    fun ignoresCardioEvenWhenItTargetsTheSameMusclesAsStrengthWork() {
        val day = 86400000L
        val now = 40 * day
        val bike =
            Exercise(
                catalogId("bike"),
                "Bike",
                ExerciseType.TIMED,
                false,
                "Quadriceps",
                "",
                cardio = true,
            )
        val squat =
            Exercise(catalogId("squat"), "Squat", ExerciseType.REPETITIONS, false, "Quadriceps", "")
        val data = AppData(exercises = mutableListOf(bike, squat))
        fun log(exercise: Exercise, daysAgo: Int) {
            val time = now - daysAgo * day
            val set = LoggedSet(type = SetType.NORMAL, weightKg = 0.0, completedAt = time)
            data.history.add(
                WorkoutSession(
                    name = exercise.name,
                    intervals = mutableListOf(WorkoutInterval(time, time)),
                    startWifiName = "Gym",
                    exercises =
                        mutableListOf(
                            WorkoutExercise(exerciseId = exercise.id, sets = mutableListOf(set))
                        ),
                )
            )
        }
        log(bike, 7)
        assertNull(data.suggestWorkout("Gym", now = now))

        log(squat, 7)
        log(bike, 1)
        assertEquals(
            listOf(squat.id),
            data.suggestWorkout("Gym", now = now)?.defaultExercises()?.map { it.exerciseId },
        )
    }

    @Test
    fun wifiMatchesExactNetworkWithoutCoordinatesAndGpsStillMatchesOlderHistory() {
        val now = 40L * 86400000
        val here = WorkoutLocation(0.0, 0.0)
        val data = AppData(exercises = mutableListOf())
        fun log(group: String, wifi: String?, point: WorkoutLocation?) {
            data.exercises.add(
                Exercise(catalogId(group), group, ExerciseType.REPETITIONS, false, group, "")
            )
            val time = now - 7L * 86400000
            val set = LoggedSet(type = SetType.NORMAL, weightKg = 5.0, completedAt = time)
            data.history.add(
                WorkoutSession(
                        name = group,
                        startedAt = time,
                        exercises =
                            mutableListOf(
                                WorkoutExercise(
                                    exerciseId = catalogId(group),
                                    sets = mutableListOf(set),
                                )
                            ),
                    )
                    .apply {
                        startWifiName = wifi
                        startLocation = point
                    }
            )
        }
        log("Chest", "Gym", null)
        log("Back", "gym", null)
        log("Glutes", null, here)

        val wifiWorkout = data.suggestWorkout("Gym", now = now)!!
        assertEquals("Gym", wifiWorkout.wifiName)
        assertNull(wifiWorkout.location)
        assertEquals(
            listOf(catalogId("Chest")),
            wifiWorkout.defaultExercises().map { it.exerciseId },
        )
        assertNull(data.suggestWorkout("Unknown gym", now = now))
        assertEquals(
            listOf(catalogId("Glutes")),
            data.suggestWorkout(null, here, now)!!.defaultExercises().map { it.exerciseId },
        )
    }

    @Test
    fun lookbackUsesCompletedSetsAndIncludesTheCutoffForWifiAndGps() {
        val zone = ZoneId.systemDefault()
        val end = LocalDateTime.of(2024, 3, 31, 12, 0).atZone(zone)
        val now = end.toInstant().toEpochMilli()
        val cutoff = end.minusMonths(1).toInstant().toEpochMilli()
        val here = WorkoutLocation(0.0, 0.0)
        val data = AppData(exercises = mutableListOf())
        fun log(group: String, time: Long) {
            data.exercises.add(
                Exercise(catalogId(group), group, ExerciseType.REPETITIONS, false, group, "")
            )
            val set = LoggedSet(type = SetType.NORMAL, weightKg = 5.0, completedAt = time)
            data.history.add(
                WorkoutSession(
                        name = group,
                        startedAt = time - 1000,
                        exercises =
                            mutableListOf(
                                WorkoutExercise(
                                    exerciseId = catalogId(group),
                                    sets = mutableListOf(set),
                                )
                            ),
                    )
                    .apply {
                        startLocation = here
                        startWifiName = "Gym"
                    }
            )
        }
        log("Back", cutoff - 1)
        log("Chest", cutoff)
        log("Glutes", end.minusDays(7).toInstant().toEpochMilli())
        log("Shoulders", now + 1)

        fun checkBoth(vararg groups: String) {
            assertEquals(
                groups.map(::catalogId),
                data.suggestWorkout("Gym", now = now)?.defaultExercises().orEmpty().map {
                    it.exerciseId
                },
            )
            assertEquals(
                groups.map(::catalogId),
                data.suggestWorkout(null, here, now)?.defaultExercises().orEmpty().map {
                    it.exerciseId
                },
            )
        }
        checkBoth("Glutes")
        data.suggestedWorkoutLookback = "6d"
        checkBoth()
        data.suggestedWorkoutLookback = "1w"
        checkBoth("Glutes")
        data.suggestedWorkoutLookback = "1m"
        checkBoth("Chest", "Glutes")
        data.suggestedWorkoutLookback = "0m"
        checkBoth()
    }

    @Test
    fun excludesRecentlyTargetedMusclesEvenWithUnfilledSlots() {
        val day = 86400000L
        val now = 40 * day
        val here = WorkoutLocation(0.0, 0.0)
        val data = AppData(exercises = mutableListOf())
        fun log(
            primary: String,
            secondary: String,
            count: Int,
            daysAgo: Int,
            location: WorkoutLocation,
        ) {
            data.exercises.add(
                Exercise(
                    catalogId(primary),
                    primary,
                    ExerciseType.REPETITIONS,
                    false,
                    primary,
                    secondary,
                )
            )
            val time = now - daysAgo * day
            val sets =
                MutableList(count) {
                    LoggedSet(type = SetType.NORMAL, weightKg = 5.0, completedAt = time)
                }
            data.history.add(
                WorkoutSession(
                        name = primary,
                        startedAt = time,
                        completedAt = time,
                        exercises =
                            mutableListOf(
                                WorkoutExercise(exerciseId = catalogId(primary), sets = sets)
                            ),
                    )
                    .apply { startLocation = location }
            )
        }
        log("Biceps", "Quadriceps", 1, 1, WorkoutLocation(1.0, 1.0))
        log("Back", "Biceps", 5, 20, here)
        log("Quadriceps", "", 30, 3, here)
        fun plan() =
            data.suggestWorkout(null, here, now)!!.defaultExercises().map {
                it.exerciseId to it.plannedSets.size
            }
        assertEquals(listOf(catalogId("Quadriceps") to 30), plan())
        data.history.last().exercises.single().sets.removeAt(0)
        assertEquals(listOf(catalogId("Quadriceps") to 29), plan())
    }

    @Test
    fun prefersThreeSetsThreeWeeksAgoOverTwoThreeDaysAgo() {
        val day = 86400000L
        val now = 40 * day
        val here = WorkoutLocation(0.0, 0.0)
        val data = AppData(exercises = mutableListOf())
        fun log(group: String, count: Int, daysAgo: Int) {
            val time = now - daysAgo * day
            data.exercises.add(
                Exercise(catalogId(group), group, ExerciseType.REPETITIONS, false, group, "")
            )
            val sets =
                MutableList(count) {
                    LoggedSet(type = SetType.NORMAL, weightKg = 5.0, completedAt = time)
                }
            data.history.add(
                WorkoutSession(
                        name = group,
                        startedAt = time,
                        completedAt = time,
                        exercises =
                            mutableListOf(
                                WorkoutExercise(exerciseId = catalogId(group), sets = sets)
                            ),
                    )
                    .apply { startLocation = here }
            )
        }
        log("Biceps", 2, 3)
        log("Quadriceps", 3, 21)
        assertEquals(
            listOf(catalogId("Quadriceps"), catalogId("Biceps")),
            data.suggestWorkout(null, here, now)!!.defaultExercises().map { it.exerciseId },
        )
    }

    @Test
    fun ranksAcrossLocationsAndSeparatesSharedSecondaryMusclesWithinSetLimit() {
        val now = 3000000000L
        val here = WorkoutLocation(0.0, 0.0)
        val catalog =
            listOf("Chest", "Shoulders", "Glutes", "Grip")
                .map {
                    Exercise(
                        catalogId(it),
                        it,
                        ExerciseType.REPETITIONS,
                        false,
                        it,
                        if (it in listOf("Chest", "Shoulders")) "Triceps" else "",
                    )
                }
                .toMutableList()
        val data = AppData(exercises = catalog)
        fun log(group: String, longitude: Double, time: Long, count: Int) {
            val entry =
                WorkoutExercise(
                    exerciseId = catalogId(group),
                    sets =
                        MutableList(count) {
                            LoggedSet(type = SetType.NORMAL, weightKg = 5.0, completedAt = time)
                        },
                )
            data.history.add(
                WorkoutSession(
                        name = group,
                        startedAt = time,
                        completedAt = time,
                        exercises = mutableListOf(entry),
                    )
                    .apply { startLocation = WorkoutLocation(0.0, longitude) }
            )
        }
        val threeWeeksAgo = now - 21L * 86400000
        log("Chest", 0.0008, threeWeeksAgo, 12)
        log("Shoulders", 0.0, threeWeeksAgo, 12)
        log("Glutes", 0.0, threeWeeksAgo, 12)
        val threeDaysAgo = now - 3L * 86400000
        log("Shoulders", 0.001, threeDaysAgo, 1)
        log("Glutes", 0.001, threeDaysAgo, 2)
        log("Grip", 0.001, threeDaysAgo, 3)
        val plan = data.suggestWorkout(null, here, now)!!.defaultExercises()
        assertEquals(
            listOf(catalogId("Chest"), catalogId("Glutes"), catalogId("Shoulders")),
            plan.map { it.exerciseId },
        )
        assertEquals(listOf(12, 12, 6), plan.map { it.plannedSets.size })
        data.suggestedWorkoutSets = 15
        assertEquals(
            listOf(12, 3),
            data.suggestWorkout(null, here, now)!!.defaultExercises().map { it.plannedSets.size },
        )
        data.suggestedWorkoutSets = 36
        assertEquals(
            listOf(12, 12, 12),
            data.suggestWorkout(null, here, now)!!.defaultExercises().map { it.plannedSets.size },
        )
    }

    @Test
    fun selectedMusclesEachGetOnePrimaryExerciseWithinTheSetLimit() {
        val day = 86400000L
        val now = 40 * day
        val data = AppData(exercises = mutableListOf(), suggestedWorkoutSets = 3)
        fun log(id: String, primary: String, count: Int, daysAgo: Int) {
            data.exercises.add(
                Exercise(catalogId(id), id, ExerciseType.REPETITIONS, false, primary, "Triceps")
            )
            val time = now - daysAgo * day
            data.history.add(
                WorkoutSession(
                        name = id,
                        startedAt = time,
                        exercises =
                            mutableListOf(
                                WorkoutExercise(
                                    exerciseId = catalogId(id),
                                    sets =
                                        MutableList(count) {
                                            LoggedSet(
                                                type = SetType.NORMAL,
                                                weightKg = 10.0,
                                                completedAt = time,
                                            )
                                        },
                                )
                            ),
                    )
                    .apply { startWifiName = "Gym" }
            )
        }
        log("Incline press", "Chest", 3, 21)
        log("Bench press", "chest", 3, 20)
        log("Overhead press", "Shoulders", 10, 7)

        val suggestion = data.suggestWorkout("Gym", now = now)!!
        assertEquals(listOf("Chest", "Shoulders"), suggestion.availableMuscles)
        assertEquals(setOf("Chest"), suggestion.suggestedMuscles)
        assertEquals(
            listOf(catalogId("Bench press") to 2, catalogId("Overhead press") to 1),
            suggestion.exercisesFor(setOf("Chest", "Shoulders")).map {
                it.exerciseId to it.plannedSets.size
            },
        )
        assertEquals(
            listOf(catalogId("Overhead press")),
            suggestion.exercisesFor(setOf("Shoulders")).map { it.exerciseId },
        )
    }

    @Test
    fun bothCossackPrimariesAreSelectableTogetherOrAloneAndRecoverTogether() {
        val day = 86400000L
        val now = 40 * day
        val data = AppData()
        val set = LoggedSet(type = SetType.NORMAL, weightKg = 0.0, completedAt = now - 7 * day)
        val entry =
            WorkoutExercise(exerciseId = catalogId("cossack-squat"), sets = mutableListOf(set))
        data.history.add(
            WorkoutSession(
                name = "Legs",
                intervals = mutableListOf(WorkoutInterval(set.completedAt, set.completedAt)),
                startWifiName = "Gym",
                exercises = mutableListOf(entry),
            )
        )
        val plan = data.suggestWorkout("Gym", now = now)!!
        assertEquals(listOf("Adductors", "Quadriceps"), plan.availableMuscles)
        assertEquals(setOf("Quadriceps", "Adductors"), plan.suggestedMuscles)
        for (selection in listOf(setOf("Adductors"), setOf("Quadriceps"), plan.suggestedMuscles)) {
            assertEquals(
                catalogId("cossack-squat"),
                plan.exercisesFor(selection).single().exerciseId,
            )
        }
        data.suggestedWorkoutSets = 1
        assertEquals(1, data.suggestWorkout("Gym", now = now)!!.defaultExercises().size)
        data.suggestedWorkoutSets = 2
        // Despite being more recent, each Cossack primary has less credit than the bench press.
        val bench =
            WorkoutExercise(
                exerciseId = catalogId("bench-press"),
                sets = mutableListOf(set.copy(completedAt = now - 10 * day)),
            )
        data.history.single().exercises.add(bench)
        assertEquals(
            plan.suggestedMuscles,
            data.suggestWorkout("Gym", now = now)!!.suggestedMuscles,
        )
        entry.sets.add(set.copy(completedAt = now - day))
        assertEquals(setOf("Chest"), data.suggestWorkout("Gym", now = now)!!.suggestedMuscles)
    }
}
