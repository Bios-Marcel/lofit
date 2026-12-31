package lofit

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class InsightsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2026, 3, 31)
    private val run = Exercise(1, "Run", ExerciseType.TIMED, false, "", "", cardio = true)

    @Test
    fun trainingCountsCompletedWorkoutsAndDistinctLocalDaysAcrossClockChange() {
        val period = InsightsPeriod(InsightsRange.WEEK, today, zone)
        val beforeClockChange =
            period.start.plusDays(3).atTime(23, 45).atZone(zone).toInstant().toEpochMilli()
        val afterClockChange =
            period.start.plusDays(4).atTime(3, 15).atZone(zone).toInstant().toEpochMilli()
        val training =
            period.training(
                listOf(
                    workout(period.startTime - 1),
                    workout(period.startTime),
                    workout(period.startTime + 10_000),
                    workout(beforeClockChange),
                    workout(afterClockChange),
                    workout(period.endExclusive - 1),
                    workout(period.endExclusive),
                    WorkoutSession(name = "Active", startedAt = period.startTime),
                )
            )

        assertEquals(5, training.workouts)
        assertEquals(4, training.activeDays)
        assertEquals(listOf(2, 0, 0, 1, 1, 0, 1), training.buckets.map(TrainingBucket::count))
        assertEquals(today.minusDays(6), training.buckets.first().start)
    }

    @Test
    fun strengthUsesTopWorkingSetsFromFirstAndLatestWorkoutPerTag() {
        val period = InsightsPeriod(InsightsRange.WEEK, today, zone)
        val press = Exercise(2, "Press", ExerciseType.REPETITIONS, false, "Chest", "")
        val data = AppData(exercises = mutableListOf(press, run))
        fun pressSet(
            weight: Double,
            reps: Int,
            tag: String? = null,
            type: SetType = SetType.NORMAL,
        ) =
            WorkoutExercise(
                exerciseId = press.id,
                tag = tag,
                sets = mutableListOf(LoggedSet(type = type, weightKg = weight, reps = reps)),
            )
        val first =
            workout(period.startTime).apply {
                exercises.add(pressSet(60.0, 5))
                exercises.add(pressSet(60.0, 8))
                exercises.add(pressSet(100.0, 2, type = SetType.WARMUP))
                exercises.add(pressSet(50.0, 10, "Incline"))
                exercises.add(pressSet(45.0, 8, "Pause"))
                exercises.add(pressSet(30.0, 8, "Single workout"))
                exercises.add(pressSet(35.0, 8, "Single workout"))
            }
        val latest =
            workout(period.endExclusive - 1).apply {
                exercises.add(pressSet(50.0, 12))
                exercises.add(pressSet(62.5, 6, type = SetType.FAILURE))
                exercises.add(pressSet(50.0, 9, "Incline"))
                exercises.add(pressSet(45.0, 8, "Pause"))
            }
        fun heavier(time: Long) = workout(time).apply { exercises.add(pressSet(80.0, 8)) }
        data.history.addAll(
            listOf(
                latest,
                heavier(period.endExclusive),
                heavier(period.startTime + 1),
                first,
                heavier(period.startTime - 1),
                WorkoutSession(name = "Active", startedAt = period.startTime + 2).apply {
                    exercises.add(pressSet(50.0, 8, "Single workout"))
                },
            )
        )

        val progress = period.strengthProgress(data)
        assertEquals(listOf(null, "Incline", "Pause"), progress.map { it.tag })
        assertEquals(8, progress.first().first.reps)
        assertEquals(62.5, progress.first().latest.weightKg, 0.0)
        assertEquals(
            listOf(StrengthChange.IMPROVING, StrengthChange.DECLINING, StrengthChange.UNCHANGED),
            progress.map { it.change },
        )
    }

    @Test
    fun matchingTopSetsStallFromFourthEligibleWorkoutInRange() {
        val period = InsightsPeriod(InsightsRange.WEEK, today, zone)
        val hold = run.copy(id = 2, name = "Plank", cardio = false)
        val data = AppData(exercises = mutableListOf(hold))
        fun log(time: Long, tag: String? = null, type: SetType = SetType.NORMAL) {
            data.history.add(
                workout(time).apply {
                    repeat(2) {
                        exercises.add(
                            WorkoutExercise(
                                exerciseId = hold.id,
                                tag = tag,
                                sets =
                                    mutableListOf(
                                        LoggedSet(type = type, weightKg = 0.0, holdSeconds = 30)
                                    ),
                            )
                        )
                    }
                }
            )
        }
        log(period.startTime - 1)
        log(period.startTime, tag = "Weighted")
        log(period.startTime + 1, type = SetType.WARMUP)
        for (sessions in 1..5) {
            log(
                period.start
                    .plusDays(sessions.toLong())
                    .atStartOfDay(zone)
                    .toInstant()
                    .toEpochMilli()
            )
            val expected =
                when (sessions) {
                    1 -> null
                    2,
                    3 -> StrengthChange.UNCHANGED
                    else -> StrengthChange.STALLED
                }
            val progress = period.strengthProgress(data).singleOrNull()
            assertEquals(expected, progress?.change)
            if (sessions >= 2) {
                assertEquals(sessions, progress!!.sessions)
                assertEquals(sessions - 1L, progress.elapsedDays)
            }
        }
    }

    @Test
    fun strengthUsesRepsAndHoldTimesAndSkipsCardioAndInvalidSets() {
        val period = InsightsPeriod(today, today, zone)
        val hold = run.copy(id = 2, name = "Plank", cardio = false)
        val reps = hold.copy(id = 3, name = "Push-up", type = ExerciseType.REPETITIONS)
        val assisted = reps.copy(id = catalogId("muscle-up"), name = "Muscle-up", weighted = true)
        val data = AppData(exercises = mutableListOf(run, hold, reps, assisted))
        fun session(offset: Long, seconds: Int, count: Int, weight: Double) =
            workout(period.startTime + offset).apply {
                for (exercise in data.exercises) {
                    exercises.add(
                        WorkoutExercise(
                            exerciseId = exercise.id,
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = if (exercise.weighted) weight else 0.0,
                                        holdSeconds =
                                            if (exercise.type.tracksDuration) seconds else 0,
                                        reps = if (exercise.type.tracksDuration) 0 else count,
                                    )
                                ),
                        )
                    )
                }
            }
        data.history.addAll(
            listOf(session(0, 60, 7, -5.0), session(1000, 45, 9, 0.0), session(2000, 0, 0, 5.0))
        )

        assertEquals(
            mapOf(
                hold.id to StrengthChange.DECLINING,
                reps.id to StrengthChange.IMPROVING,
                assisted.id to StrengthChange.IMPROVING,
            ),
            period.strengthProgress(data).associate { it.exercise.id to it.change },
        )
    }

    @Test
    fun longerRangesUseConsecutiveSevenDayBucketsEndingToday() {
        val fourWeeks = InsightsPeriod(InsightsRange.FOUR_WEEKS, today, zone)
        val twelveWeeks = InsightsPeriod(InsightsRange.TWELVE_WEEKS, today, zone)
        val history =
            listOf(
                workout(twelveWeeks.startTime - 1),
                workout(twelveWeeks.startTime),
                workout(fourWeeks.startTime),
                workout(fourWeeks.endExclusive - 1),
            )

        assertEquals(
            listOf(1, 0, 0, 1),
            fourWeeks.training(history).buckets.map(TrainingBucket::count),
        )
        assertEquals(
            listOf(1, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 1),
            twelveWeeks.training(history).buckets.map(TrainingBucket::count),
        )
        assertEquals(today.minusDays(6), twelveWeeks.training(history).buckets.last().start)
    }

    @Test
    fun customPeriodKeepsPartialWeeksAndScalesCardioByLocalDays() {
        val period = InsightsPeriod(today.minusDays(9), today, zone)
        val press = run.copy(id = 2, cardio = false)
        val data = AppData(exercises = mutableListOf(run, press), birthDate = today.minusYears(30))
        fun mixed(time: Long) =
            workout(time).apply {
                for (exercise in data.exercises) {
                    exercises.add(
                        WorkoutExercise(
                            exerciseId = exercise.id,
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 0.0,
                                        holdSeconds = 600,
                                    )
                                ),
                        )
                    )
                }
                heartRateMillisByBpm = mapOf(120 to 600_000L)
            }
        data.history.addAll(
            listOf(
                mixed(period.startTime - 1),
                mixed(period.startTime),
                mixed(period.startTime + 2_000_000),
                mixed(period.endExclusive - 1),
                mixed(period.endExclusive),
            )
        )
        assertEquals(10, period.days)
        assertEquals(listOf(2, 1), period.training(data.history).buckets.map { it.count })
        assertEquals(listOf(1, 1), period.strengthDays(data).map { it.count })
        assertEquals(21.0, period.weeklyCardioMinutes(data).getValue(2), 0.00001)

        val single = InsightsPeriod(today, today, zone)
        assertEquals(1, single.training(data.history).buckets.single().count)
        assertEquals(70.0, single.weeklyCardioMinutes(data).getValue(2), 0.00001)
        assertThrows(IllegalArgumentException::class.java) {
            InsightsPeriod(today, period.start, zone)
        }
    }

    @Test
    fun multiYearPeriodKeepsChartReadableAndIncludesTheLastDay() {
        val period = InsightsPeriod(today.minusYears(5), today, zone)
        val summary =
            period.training(listOf(workout(period.startTime), workout(period.endExclusive - 1)))
        assertTrue(summary.buckets.size in 2..12)
        assertEquals(1, summary.buckets.first().count)
        assertEquals(1, summary.buckets.last().count)
        assertEquals(2, summary.buckets.sumOf { it.count })
    }

    @Test
    fun cardioUsesMeasuredTimeEvenForShortEffortsAndFallsBackPerWorkout() {
        val period = InsightsPeriod(InsightsRange.FOUR_WEEKS, today, zone)
        val data = AppData(exercises = mutableListOf(run), birthDate = today.minusYears(20))
        fun session(time: Long) =
            WorkoutSession(name = "Intervals", startedAt = time, completedAt = time + 900_000)
                .apply {
                    val set = PlannedSet(targetZone = 4, actualHoldSeconds = 480)
                    exercises.add(
                        WorkoutExercise(
                            exerciseId = run.id,
                            plannedSets = mutableListOf(set),
                            sets = mutableListOf(loggedSetFrom(set, run)),
                        )
                    )
                }
        data.history.addAll(
            listOf(
                session(period.startTime - 1),
                session(period.startTime).apply { averageHeartRateBpm = 145.0 },
                session(period.endExclusive - 3_600_000).apply {
                    heartRateMillisByBpm =
                        mapOf(90 to 60_000L, 120 to 30_000L, 135 to 90_000L, 180 to 60_000L)
                },
                session(period.endExclusive - 1_800_000).apply {
                    heartRateMillisByBpm = mapOf(85 to 480_000L)
                },
                session(period.endExclusive),
                session(period.startTime).apply { intervals[0] = WorkoutInterval(startedAt) },
            )
        )

        assertEquals(
            mapOf(1 to 0.0, 2 to 0.5, 3 to 0.0, 4 to 2.0, 5 to 0.25),
            period.weeklyCardioMinutes(data),
        )
    }

    @Test
    fun cardioFallbackUsesOnlyLinkedLoggedCardioSetsWithTargets() {
        val period = InsightsPeriod(InsightsRange.WEEK, today, zone)
        val jumps = run.copy(id = 2, name = "Jumps", type = ExerciseType.REPETITIONS)
        val press = jumps.copy(id = 3, name = "Press", cardio = false)
        val data = AppData(exercises = mutableListOf(run, jumps, press))
        val timed = PlannedSet(targetZone = 3, holdSeconds = 300, actualHoldSeconds = 90)
        val noTarget = PlannedSet(actualHoldSeconds = 60)
        val reps = PlannedSet(targetZone = 1, reps = 24)
        val workout = workout(period.startTime)
        workout.exercises.add(
            WorkoutExercise(
                exerciseId = run.id,
                plannedSets = mutableListOf(PlannedSet(targetZone = 5), timed, noTarget),
                sets =
                    mutableListOf(
                        loggedSetFrom(noTarget, run),
                        loggedSetFrom(timed, run),
                        loggedSetFrom(timed, run).copy(plannedSetId = null),
                    ),
            )
        )
        for (exercise in listOf(jumps, press)) {
            workout.exercises.add(
                WorkoutExercise(
                    exerciseId = exercise.id,
                    plannedSets = mutableListOf(reps),
                    sets = mutableListOf(loggedSetFrom(reps, exercise)),
                )
            )
        }
        data.history.add(workout)
        val expected = mapOf(1 to 2.0, 2 to 0.0, 3 to 1.5, 4 to 0.0, 5 to 0.0)
        assertEquals(expected, period.weeklyCardioMinutes(data))
        workout.heartRateMillisByBpm = mapOf(140 to 60_000L)
        // Without a maximum, the readings cannot be assigned to zones.
        assertEquals(expected, period.weeklyCardioMinutes(data))
        data.maximumHeartRateBpm = 200
        assertEquals(
            mapOf(1 to 0.0, 2 to 0.0, 3 to 1.0, 4 to 0.0, 5 to 0.0),
            period.weeklyCardioMinutes(data),
        )
    }

    @Test
    fun nutritionUsesOnlyLoggedDaysInTheSelectedRange() {
        val period = InsightsPeriod(InsightsRange.FOUR_WEEKS, today, zone)
        val totals =
            mapOf(
                period.start.minusDays(1) to nutrition(8_000.0, 80.0),
                period.start to nutrition(2_000.0, 120.0, sugar = 40.0, fiber = 28.0),
                period.end to nutrition(1_000.0, 80.0, sugar = 20.0, fiber = 16.0),
                period.end.plusDays(1) to nutrition(7_000.0, 70.0),
            )

        val summary = period.nutrition(totals)
        assertEquals(2, summary.loggedDays)
        assertEquals(1_500.0, summary.averages.getValue(FoodMetric.CALORIES), 0.0)
        assertEquals(100.0, summary.averages.getValue(FoodMetric.PROTEIN), 0.0)
        assertEquals(30.0, summary.averages.getValue(FoodMetric.SUGAR), 0.0)
        assertEquals(22.0, summary.averages.getValue(FoodMetric.FIBER), 0.0)
        assertEquals(NutritionInsights(0, emptyMap()), period.nutrition(emptyMap()))
    }

    private fun workout(time: Long) =
        WorkoutSession(name = "Strength", startedAt = time, completedAt = time + 1)

    private fun nutrition(
        calories: Double,
        protein: Double,
        sugar: Double = 0.0,
        fiber: Double = 0.0,
    ) =
        mapOf(
            FoodMetric.CALORIES to calories,
            FoodMetric.PROTEIN to protein,
            FoodMetric.CARBS to 150.0,
            FoodMetric.FAT to 60.0,
            FoodMetric.SUGAR to sugar,
            FoodMetric.FIBER to fiber,
        )
}
