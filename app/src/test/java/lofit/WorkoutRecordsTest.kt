package lofit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutRecordsTest {
    private val bench =
        Exercise(catalogId("bench"), "Bench Press", ExerciseType.REPETITIONS, false, "Chest", "")
    private val data =
        AppData(exercises = mutableListOf(bench)).apply {
            recordWorkout(
                WorkoutSession(
                    name = "Previous",
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = bench.id,
                                sets =
                                    mutableListOf(
                                        LoggedSet(type = SetType.NORMAL, weightKg = 80.0, reps = 5)
                                    ),
                            )
                        ),
                )
            )
        }
    private val set = LoggedSet(type = SetType.NORMAL, weightKg = 70.0, reps = 8)
    private val workout =
        WorkoutSession(
            name = "Current",
            exercises =
                mutableListOf(WorkoutExercise(exerciseId = bench.id, sets = mutableListOf(set))),
        )

    @Test
    fun records_orderByNewestBestAcrossMetrics() {
        val curl = bench.copy(id = catalogId("curl"), name = "Curl")
        val data = AppData(exercises = mutableListOf(bench, curl))
        fun log(exercise: Exercise, time: Long, weight: Double, reps: Int) {
            val logged = set.copy(id = time, completedAt = time, weightKg = weight, reps = reps)
            val item = WorkoutExercise(exerciseId = exercise.id, sets = mutableListOf(logged))
            data.recordWorkout(WorkoutSession(name = "Records", exercises = mutableListOf(item)))
        }

        log(curl, 1, 25.0, 2)
        log(bench, 2, 80.0, 5)
        assertEquals(listOf(bench, curl), data.oneRepMaxes().map { it.exercise })

        log(curl, 3, 20.0, 8)
        log(bench, 4, 60.0, 3)
        assertEquals(listOf(curl, bench), data.oneRepMaxes().map { it.exercise })
    }

    @Test
    fun cardioNeverEarnsRecordsOrShowsOldBests() {
        bench.cardio = true
        assertTrue(data.oneRepMaxes().isEmpty())
        assertTrue(data.exerciseTrend(bench.id).series.isEmpty())
        assertTrue(data.workoutRecords(workout).isEmpty())
        assertTrue(data.recordSetIds(workout).isEmpty())
        data.exerciseRecords.clear()
        data.recordWorkout(workout)
        assertTrue(data.exerciseRecords.isEmpty())

        bench.type = ExerciseType.TIMED
        set.holdSeconds = 120
        data.recordWorkout(workout)
        assertTrue(data.exerciseRecords.isEmpty())
    }

    @Test
    fun records_describeEachImprovedTypeAndCountBothOnOneSet() {
        val volume = data.workoutRecords(workout).single()
        assertEquals(TrendMetric.VOLUME, volume.metric)
        assertEquals("Bench Press 560 kg set volume", volume.message())
        set.weightKg = 90.0
        val records = data.workoutRecords(workout)
        assertEquals(listOf(TrendMetric.WEIGHT, TrendMetric.VOLUME), records.map { it.metric })
        assertEquals(listOf(90.0, 720.0), records.map { it.value })
        assertEquals(setOf(set.id), data.recordSetIds(workout))
        // The earlier snapshot must keep its value when a completed set is edited.
        assertEquals(560.0, volume.value, 0.0)
        workout.exercises.clear()
        assertTrue(data.workoutRecords(workout).isEmpty())
    }

    @Test
    fun historyKeepsTheWinningSetsAfterLaterWorkouts() {
        fun session(start: Long, vararg sets: LoggedSet) =
            WorkoutSession(
                name = "Bench",
                startedAt = start,
                completedAt = start + 9,
                exercises =
                    mutableListOf(
                        WorkoutExercise(exerciseId = bench.id, sets = sets.toMutableList())
                    ),
            )

        val data = AppData(exercises = mutableListOf(bench))
        val baseline = session(10, set.copy(weightKg = 80.0, reps = 5, completedAt = 12))
        val volume = set.copy(id = catalogId("volume"), completedAt = 21)
        val weight = set.copy(id = catalogId("weight"), weightKg = 90.0, reps = 3, completedAt = 22)
        val past = session(20, volume, weight, weight.copy(id = catalogId("tie"), completedAt = 23))
        val later =
            session(30, set.copy(id = catalogId("later"), weightKg = 100.0, completedAt = 31))
        listOf(baseline, past, later).forEach(data::recordWorkout)

        assertEquals(emptySet<Long>(), data.recordSetIds(baseline))
        assertEquals(setOf(volume.id, weight.id), data.recordSetIds(past))
    }

    @Test
    fun records_ignorePlannedSetsTiesAndExercisesWithoutPreviousRecords() {
        set.weightKg = 80.0
        set.reps = 5
        workout.exercises.single().plannedSets.add(PlannedSet(weightKg = 100.0, reps = 10))
        assertTrue(data.workoutRecords(workout).isEmpty())
        set.weightKg = 90.0
        data.exerciseRecords.clear()
        assertTrue(data.workoutRecords(workout).isEmpty())
    }

    @Test
    fun records_useHoldAndBodyweightRepetitionTypes() {
        val hold = Exercise(catalogId("hold"), "Plank", ExerciseType.TIMED, false, "Core", "")
        val reps =
            Exercise(
                catalogId("reps"),
                "Push-up",
                ExerciseType.REPETITIONS,
                false,
                "Chest",
                "",
                weighted = false,
            )
        data.exercises.addAll(listOf(hold, reps))
        val previous =
            WorkoutSession(
                name = "Previous",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = hold.id,
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 0.0,
                                        holdSeconds = 30,
                                    )
                                ),
                        ),
                        WorkoutExercise(
                            exerciseId = reps.id,
                            sets =
                                mutableListOf(
                                    LoggedSet(type = SetType.NORMAL, weightKg = 0.0, reps = 10)
                                ),
                        ),
                    ),
            )
        data.recordWorkout(previous)
        previous.exercises[0].sets.single().holdSeconds = 45
        previous.exercises[1].sets.single().reps = 12
        assertEquals(
            listOf("Plank 45 s hold time", "Push-up 12 repetitions"),
            data.workoutRecords(previous).map { it.message() },
        )
    }

    @Test
    fun notifications_announceImprovementsWithoutRepeatingOnRedrawTieOrUndo() {
        val notifications = WorkoutRecordNotifications()
        assertTrue(notifications.update(workout.id, emptyList()).isEmpty())
        val records = data.workoutRecords(workout)
        assertEquals(records, notifications.update(workout.id, records))
        assertTrue(notifications.update(workout.id, records).isEmpty())
        assertTrue(notifications.update(workout.id, emptyList()).isEmpty())
        assertTrue(notifications.update(workout.id, records).isEmpty())
        set.weightKg = 90.0
        val improved = data.workoutRecords(workout)
        assertEquals(improved, notifications.update(workout.id, improved))
        assertTrue(notifications.update(workout.id, records).isEmpty())
    }

    @Test
    fun notifications_seedExistingRecordsAfterRestartAndResetForNextWorkout() {
        val notifications = WorkoutRecordNotifications()
        val records = data.workoutRecords(workout)
        assertTrue(notifications.update(workout.id, records).isEmpty())
        assertTrue(notifications.update(workout.id, records).isEmpty())
        val next = newId()
        assertTrue(notifications.update(next, emptyList()).isEmpty())
        assertEquals(records, notifications.update(next, records))
    }
}
