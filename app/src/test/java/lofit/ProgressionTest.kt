package lofit

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ProgressionTest {
    private val exercise =
        Exercise(catalogId("bench"), "Bench", ExerciseType.REPETITIONS, false, "Chest", "")
    private val data =
        AppData(
            exercises = mutableListOf(exercise),
            progression = ProgressionSettings(enabled = true),
        )

    private fun day(ago: Int) =
        LocalDate.of(2026, 11, 6)
            .minusDays(ago.toLong())
            .atStartOfDay(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    private fun log(
        ago: Int,
        vararg amounts: Int,
        weight: Double = 60.0,
        tag: String? = null,
        sides: List<Side> = emptyList(),
        goal: Int? = null,
        weights: List<Double> = emptyList(),
    ): WorkoutExercise {
        val item = WorkoutExercise(exerciseId = exercise.id, tag = tag)
        amounts.forEachIndexed { index, amount ->
            val plan =
                PlannedSet(
                    weightKg = weights.getOrNull(index) ?: weight,
                    reps = amount,
                    holdSeconds = goal ?: amount,
                    actualHoldSeconds = amount,
                    side = sides.getOrNull(index) ?: Side.BOTH,
                )
            item.plannedSets.add(plan)
            item.sets.add(loggedSetFrom(plan, exercise, day(ago)))
        }
        data.history.add(
            WorkoutSession(
                name = "Logged",
                startedAt = day(ago) - 60000,
                completedAt = day(ago),
                exercises = mutableListOf(item),
            )
        )
        return item
    }

    private fun progression(tag: String? = null) =
        ExerciseProgression(
            data,
            exercise,
            checkNotNull(data.lastKnownExercise(exercise.id, tag)),
            day(0),
        )

    private fun targets(tag: String? = null) =
        (progression(tag).advice as ProgressionAdvice.Increase).targets

    @Test
    fun routineOverrideOnlyAffectsTheMatchingRowAndFallsBackToTheExercise() {
        val kind = ProgressionKind.WEIGHTED_REPS
        val shared = ProgressionOverride(kind, kind.defaults.copy(step = 2), 1)
        val local = ProgressionOverride(kind, kind.defaults.copy(step = 3), 2)
        data.progression =
            data.progression.copy(overrides = mapOf(ProgressionKey(exercise.id, "A") to shared))
        fun row() =
            RoutineExercise(
                exerciseId = exercise.id,
                tag = "A",
                plannedSets = mutableListOf(PlannedSet()),
            )
        val first = row().apply { progressionOverride = local }
        val routine = Routine(name = "Heavy", exercises = mutableListOf(first, row()))
        val other = Routine(name = "Light", exercises = mutableListOf(row()))
        data.routines.addAll(listOf(routine, other))
        log(2, 8, tag = "A")
        val workout = data.workoutFromRoutine(routine)
        data.activeWorkout = workout
        fun advice(item: WorkoutExercise) = ExerciseProgression(data, exercise, item, day(0)).advice
        fun reps(item: WorkoutExercise) =
            (advice(item) as ProgressionAdvice.Increase).targets.single().amount
        val item = workout.exercises.first()
        assertNull(advice(item))
        log(1, 8, tag = "A")
        assertEquals(11, reps(item))
        assertEquals(10, reps(workout.exercises.last()))
        assertEquals(10, targets("A").single().amount)
        assertNull(advice(item.copy(tag = "B")))
        first.progressionOverride = null
        assertEquals(10, reps(item))
        first.progressionOverride = local
        data.activeWorkout = data.workoutFromRoutine(other)
        assertEquals(10, reps(data.activeWorkout!!.exercises.single()))
    }

    @Test
    fun countsOnlySameTagOncePerSessionAndAllowsFourteenDaysBetweenEach() {
        data.progression = data.progression.copy(sessions = 3)
        val duplicate = log(28, 12, tag = "A")
        data.history.last().exercises.add(duplicate.copy())
        log(14, 12, tag = "A")
        log(7, 12)
        log(5, 10, tag = "B")
        assertNull(progression("A").advice)
        log(42, 12, tag = "A")
        assertEquals(listOf(SetTarget(8, 62.5)), targets("A"))
        assertNull(progression("B").advice)
        assertNull(progression().advice)
    }

    @Test
    fun gapResetsTheCountIncludingTheGapToToday() {
        log(30, 8)
        log(16, 8)
        assertNull(progression().advice)
        log(1, 8)
        assertNull(progression().advice)
        log(0, 8)
        assertEquals(9, targets().single().amount)
    }

    @Test
    fun advancesShortestSetInPlannedOrderAndIgnoresWarmups() {
        repeat(2) {
            val item = log(it + 1, 10, 10, 9)
            item.sets.reverse()
            item.sets += LoggedSet(type = SetType.WARMUP, reps = 5, weightKg = 10.0)
        }
        assertEquals(listOf(10, 10, 10), targets().map { it.amount })
        assertEquals(9, data.history.first().exercises.single().sets.first().reps)
    }

    @Test
    fun unweightedRepsHaveNoCeilingAndAdvanceEachSide() {
        exercise.weighted = false
        exercise.asymmetric = true
        data.progression =
            ProgressionSettings(true, 1, mapOf(ProgressionKind.REPS to ProgressionRule(2)))
        log(1, 15, 15, 15, 15, sides = listOf(Side.LEFT, Side.RIGHT, Side.LEFT, Side.RIGHT))
        assertEquals(listOf(17, 17, 15, 15), targets().map { it.amount })
    }

    @Test
    fun timedUsesActualDurationAndRequiresCompletedGoals() {
        exercise.type = ExerciseType.TIMED
        exercise.weighted = false
        log(4, 27, goal = 30)
        log(3, 27, goal = 30)
        assertNull(progression().advice)
        log(2, 32, goal = 30)
        log(1, 32, goal = 30)
        assertEquals(SetTarget(37, 0.0), targets().single())
    }

    @Test
    fun weightedHoldsCapAtUpperBoundThenAddWeightAndReset() {
        exercise.type = ExerciseType.TIMED
        data.progression =
            ProgressionSettings(
                true,
                1,
                mapOf(ProgressionKind.WEIGHTED_TIMED to ProgressionRule(4, 15, 30, 1.25)),
            )
        log(2, 30, 28, weight = -2.5)
        assertEquals(List(2) { SetTarget(30, -2.5) }, targets())
        log(1, 30, 30, weight = -2.5)
        assertEquals(List(2) { SetTarget(15, -1.25) }, targets())
    }

    @Test
    fun incompleteWorkoutDoesNotQualifyOrUnlockEarly() {
        log(2, 10, 10)
        val current = log(1, 10, 10)
        data.history.removeAt(1)
        val last = current.sets.removeAt(1)
        assertNull(progression().nextAfter(current))
        current.sets.add(last)
        assertEquals(
            listOf(11, 10),
            (progression().nextAfter(current) as ProgressionAdvice.Increase).targets.map {
                it.amount
            },
        )
        current.plannedSets.add(PlannedSet())
        data.history +=
            WorkoutSession(
                name = "Incomplete",
                completedAt = day(1),
                exercises = mutableListOf(current),
            )
        assertNull(progression().advice)
    }

    @Test
    fun flatResultsAllowTheConfiguredRepeatsBeforeDeloading() {
        data.progression = data.progression.copy(sessions = 4)
        repeat(4) { log(6 - it, 9) }
        assertEquals(10, targets().single().amount)
        log(2, 9)
        log(1, 9)
        assertTrue(progression().advice is ProgressionAdvice.Deload)
    }

    @Test
    fun twoDeclinesSuggestDeloadButOneOrAHeavierWeightDoNot() {
        log(4, 12)
        log(3, 11)
        assertNull(progression().advice)
        log(2, 10)
        assertTrue(progression().advice is ProgressionAdvice.Deload)
        log(1, 8, weight = 62.5)
        assertNull(progression().advice)
    }

    @Test
    fun losingWeightAtTheSameRepsAlsoCountsAsRegression() {
        log(3, 10, weight = 70.0)
        log(2, 10, weight = 65.0)
        log(1, 10, weight = 60.0)
        assertTrue(progression().advice is ProgressionAdvice.Deload)
    }

    @Test
    fun gradualIncreaseMovesOneSetAtATimeThenBuildsRepsAgain() {
        val key = ProgressionKey(exercise.id, "strict")
        data.progression =
            data.progression.copy(
                overrides =
                    mapOf(
                        key to
                            ProgressionOverride(
                                ProgressionKind.WEIGHTED_REPS,
                                ProgressionRule(1, 12, 20, 2.0, gradual = true),
                                1,
                            )
                    )
            )
        val old = SetTarget(20, 10.0)
        val new = SetTarget(12, 12.0)
        log(6, 19, 20, 20, weight = 10.0, tag = "strict")
        assertEquals(listOf(old, old, old), targets("strict"))
        log(5, 20, 20, 20, weight = 10.0, tag = "strict")
        assertEquals(listOf(new, old, old), targets("strict"))
        log(4, 12, 20, 20, weights = listOf(12.0, 10.0, 10.0), tag = "strict")
        assertEquals(listOf(new, new, old), targets("strict"))
        log(3, 12, 12, 20, weights = listOf(12.0, 12.0, 10.0), tag = "strict")
        assertEquals(listOf(new, new, new), targets("strict"))
        log(2, 12, 12, 12, weight = 12.0, tag = "strict")
        assertEquals(listOf(new.copy(amount = 13), new, new), targets("strict"))
        log(2, 12, 12, 12, weight = 10.0)
        assertNull(progression().advice)
        log(1, 12, 12, 12, weight = 10.0)
        assertEquals(List(3) { SetTarget(8, 12.5) }, targets())
        log(1, 12, 12, 12, weight = 10.0, tag = "other")
        assertNull(progression("other").advice)
    }

    @Test
    fun gradualTimedSetsRespectSuccessfulRepeatsAtEachNewLoad() {
        exercise.type = ExerciseType.TIMED
        data.progression =
            data.progression.copy(
                rules =
                    mapOf(
                        ProgressionKind.WEIGHTED_TIMED to
                            ProgressionRule(5, 15, 30, 0.1, gradual = true)
                    )
            )
        repeat(2) { log(6 - it, 30, 30, weight = 0.2) }
        assertEquals(listOf(SetTarget(15, 0.3), SetTarget(30, 0.2)), targets())
        log(4, 15, 30, weights = listOf(0.3, 0.2))
        assertNull(progression().advice)
        log(3, 15, 30, weights = listOf(0.3, 0.2))
        assertEquals(List(2) { SetTarget(15, 0.3) }, targets())
    }

    @Test
    fun gradualDoesNotAdvanceTheNextSetAfterMissingTheNewMinimum() {
        data.progression =
            ProgressionSettings(
                true,
                1,
                mapOf(
                    ProgressionKind.WEIGHTED_REPS to ProgressionRule(1, 8, 12, 2.0, gradual = true)
                ),
            )
        log(3, 12, 12, weight = 10.0)
        log(2, 8, 11, weights = listOf(12.0, 10.0))
        assertEquals(listOf(SetTarget(8, 12.0), SetTarget(12, 10.0)), targets())
        log(1, 7, 12, weights = listOf(12.0, 10.0))
        assertEquals(listOf(SetTarget(8, 12.0), SetTarget(12, 10.0)), targets())
    }

    @Test
    fun gradualPairsLeftAndRightEvenWhenWeightsDiffer() {
        exercise.asymmetric = true
        data.progression =
            ProgressionSettings(
                true,
                1,
                mapOf(
                    ProgressionKind.WEIGHTED_REPS to ProgressionRule(1, 8, 12, 1.0, gradual = true)
                ),
            )
        val sides = listOf(Side.LEFT, Side.RIGHT, Side.LEFT, Side.RIGHT)
        log(2, 12, 12, 12, 12, weights = listOf(5.0, 6.0, 5.0, 6.0), sides = sides)
        assertEquals(
            listOf(SetTarget(8, 6.0), SetTarget(8, 7.0), SetTarget(12, 5.0), SetTarget(12, 6.0)),
            targets(),
        )
        log(1, 8, 8, 12, 12, weights = listOf(6.0, 7.0, 5.0, 6.0), sides = sides)
        assertEquals(listOf(6.0, 7.0, 6.0, 7.0), targets().map { it.weightKg })
    }

    @Test
    fun unweightedOverrideIsScopedToCurrentExerciseAndTrackingKind() {
        exercise.weighted = false
        data.progression =
            data.progression.copy(
                overrides =
                    mapOf(
                        ProgressionKey(exercise.id, null) to
                            ProgressionOverride(ProgressionKind.REPS, ProgressionRule(3), 1),
                        ProgressionKey(catalogId("other"), "A") to
                            ProgressionOverride(ProgressionKind.REPS, ProgressionRule(5), 1),
                    )
            )
        log(3, 10)
        assertEquals(SetTarget(13, 0.0), targets().single())
        log(2, 10, tag = "A")
        assertNull(progression("A").advice)
        exercise.type = ExerciseType.TIMED
        log(1, 20)
        assertNull(progression().advice)
    }
}
