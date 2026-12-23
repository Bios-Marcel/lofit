package lofit

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarStatsTest {
    private val today = LocalDate.of(2026, 10, 29)

    @Test
    fun cardioRequiresLoggedSetsAndKnownCardioExercises() {
        val cardio =
            Exercise(
                catalogId("cardio"),
                "Run",
                ExerciseType.TIMED,
                false,
                "Legs",
                "",
                cardio = true,
            )
        val catalog = mapOf(cardio.id to cardio)
        val session = workout(today)
        assertFalse(session.hasCardio(catalog))
        session.exercises.add(
            WorkoutExercise(exerciseId = cardio.id, plannedSets = mutableListOf(PlannedSet()))
        )
        assertFalse(session.hasCardio(catalog))
        session.exercises.single().sets.add(loggedSet())
        assertTrue(session.hasCardio(catalog))
        assertFalse(session.hasCardio(emptyMap()))
        cardio.cardio = false
        assertFalse(session.hasCardio(catalog))
    }

    @Test
    fun cardioIncludesMixedLoggedWorkoutsWithEitherTrackingType() {
        val timed =
            Exercise(catalogId("run"), "Run", ExerciseType.TIMED, false, "Legs", "", cardio = true)
        val repetitions = timed.copy(id = catalogId("jumps"), type = ExerciseType.REPETITIONS)
        val strength = timed.copy(id = catalogId("squat"), cardio = false)
        val catalog = listOf(timed, repetitions, strength).associateBy { it.id }
        val session =
            workout(today)
                .copy(
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = timed.id,
                                sets = mutableListOf(loggedSet()),
                            ),
                            WorkoutExercise(
                                exerciseId = repetitions.id,
                                sets = mutableListOf(loggedSet()),
                            ),
                            WorkoutExercise(
                                exerciseId = strength.id,
                                plannedSets = mutableListOf(PlannedSet()),
                            ),
                        )
                )
        assertTrue(session.hasCardio(catalog))
        session.exercises.last().sets.add(loggedSet())
        assertTrue(session.hasCardio(catalog))
        session.exercises.first().sets.clear()
        assertTrue(session.hasCardio(catalog))
        session.exercises[1].sets.clear()
        assertFalse(session.hasCardio(catalog))
    }

    @Test
    fun rhythmsCountDistinctDaysByTrainingTypeAndAverageFourCompletedWeeks() {
        val cardio =
            Exercise(catalogId("run"), "Run", ExerciseType.TIMED, false, "Legs", "", cardio = true)
        val strength = Exercise(catalogId("plank"), "Plank", ExerciseType.TIMED, false, "Core", "")
        fun session(daysAgo: Long, vararg logged: Exercise, completed: Boolean = true) =
            workout(today.minusDays(daysAgo), completed).apply {
                logged.forEach { exercise ->
                    exercises.add(
                        WorkoutExercise(exerciseId = exercise.id, sets = mutableListOf(loggedSet()))
                    )
                }
            }
        val history =
            mutableListOf(
                session(1, cardio, strength),
                session(1, cardio),
                session(2, cardio),
                session(7, cardio),
                session(8, strength),
                session(14, cardio, strength),
                session(28, strength),
                session(0, cardio, strength, completed = false),
                session(0, strength.copy(id = catalogId("missing"))).apply {
                    exercises.addAll(
                        listOf(cardio, strength).map { exercise ->
                            WorkoutExercise(
                                exerciseId = exercise.id,
                                plannedSets = mutableListOf(PlannedSet()),
                            )
                        }
                    )
                },
            )
        val data = AppData(exercises = mutableListOf(cardio, strength), history = history)

        val cardioRhythm = data.weeklyRhythm(cardio = true, today = today, zone = ZoneOffset.UTC)
        val strengthRhythm = data.weeklyRhythm(cardio = false, today = today, zone = ZoneOffset.UTC)

        assertEquals(listOf(0, 0, 0, 1, 1, 2), cardioRhythm.weeks.map { it.days })
        assertEquals(2, cardioRhythm.thisWeekDays)
        assertEquals(0.5, cardioRhythm.previousFourWeekAverage, 0.0)
        assertEquals(listOf(0, 1, 0, 1, 1, 1), strengthRhythm.weeks.map { it.days })
        assertEquals(1, strengthRhythm.thisWeekDays)
        assertEquals(0.75, strengthRhythm.previousFourWeekAverage, 0.0)
    }

    @Test
    fun muscleCreditsWeightRecentWarmupsAndCountSecondaryAsQuarter() {
        val bench =
            Exercise(
                catalogId("bench"),
                "Bench",
                ExerciseType.REPETITIONS,
                false,
                "Chest",
                "Triceps",
            )
        val plank =
            Exercise(catalogId("plank"), "Plank", ExerciseType.TIMED, false, "Core", "Shoulders")
        val recent =
            workout(today.minusDays(6))
                .copy(
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = bench.id,
                                sets =
                                    MutableList(3) { loggedSet() }
                                        .apply {
                                            add(loggedSet(SetType.FAILURE))
                                        },
                            ),
                            WorkoutExercise(
                                exerciseId = plank.id,
                                sets =
                                    mutableListOf(
                                        loggedSet(),
                                        loggedSet(SetType.WARMUP),
                                        loggedSet(SetType.WARMUP),
                                    ),
                            ),
                        )
                )
        val old =
            workout(today.minusDays(28))
                .copy(
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = bench.id,
                                sets = MutableList(10) { loggedSet() },
                            )
                        )
                )
        val data =
            AppData(exercises = mutableListOf(bench, plank), history = mutableListOf(recent, old))

        val workload = data.recentMuscleWorkload(7, today, ZoneOffset.UTC)
        val credits = workload.regionSetCredits()

        assertEquals(4.0, credits.getValue("Chest"), 0.0)
        assertEquals(1.0, credits.getValue("Arms"), 0.0)
        assertEquals(1.4, credits.getValue("Core"), 1e-9)
        assertEquals(0.35, credits.getValue("Shoulders"), 1e-9)
        assertEquals(0.0, credits.getValue("Legs"), 0.0)
        assertEquals(0.175f, workload.saturationFor(setOf("Core")), 0f)
        assertEquals(0.04375f, workload.saturationFor(setOf("Shoulders")), 0f)

        val percentages = workload.regionPercentages()
        assertEquals(100, percentages.values.sum())
        assertEquals(59, percentages.getValue("Chest"))
        assertEquals(15, percentages.getValue("Arms"))
        assertEquals(21, percentages.getValue("Core"))
        assertEquals(5, percentages.getValue("Shoulders"))
    }

    @Test
    fun emptyMuscleWorkloadHasNoPercentageShare() {
        val percentages = MuscleWorkload(emptyList()).regionPercentages()
        assertEquals(0, percentages.values.sum())
    }

    private fun workout(date: LocalDate, completed: Boolean = true): WorkoutSession {
        val start = date.atTime(18, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        return WorkoutSession(
            name = "Test",
            startedAt = start,
            completedAt = if (completed) start + 1 else null,
        )
    }

    private fun loggedSet(type: SetType = SetType.NORMAL) =
        LoggedSet(type = type, weightKg = 10.0, reps = 8)
}
