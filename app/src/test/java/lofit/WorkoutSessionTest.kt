package lofit

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutSessionTest {
    @Test
    fun finishingWorkoutSavesUntouchedNoteHintsAndNewNotes() {
        val workout =
            WorkoutSession(
                name = "Notes",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench"),
                            previousNote = "Keep elbows tucked",
                        ),
                        WorkoutExercise(
                            exerciseId = catalogId("squat"),
                            previousNote = "Old cue",
                            note = "New cue",
                        ),
                        WorkoutExercise(
                            exerciseId = catalogId("row"),
                            previousNote = "Slow descent",
                            note = " \n",
                        ),
                        WorkoutExercise(exerciseId = catalogId("plank")),
                    ),
            )
        workout.finish()
        assertEquals(
            listOf("Keep elbows tucked", "New cue", "Slow descent", ""),
            workout.exercises.map { it.note },
        )
        assertTrue(workout.exercises.all { it.previousNote.isEmpty() })
    }

    @Test
    fun historyRestTimePadsMinutesAndSeconds() {
        assertEquals("00:00", formatMinutesSeconds(0))
        assertEquals("00:05", formatMinutesSeconds(5))
        assertEquals("01:30", formatMinutesSeconds(90))
        assertEquals("60:01", formatMinutesSeconds(3601))
    }

    @Test
    fun workoutTime_usesHoursAndMinutesFromOneHour() {
        assertEquals("59:59", formatWorkoutTime(3_599))
        assertEquals("1h 0m", formatWorkoutTime(3_600))
        assertEquals("1h 5m", formatWorkoutTime(3_901))
        assertEquals("2h 17m", formatWorkoutTime(8_279))
    }

    @Test
    fun muscleGroups_coverCatalogAndNormalizeSelections() {
        val catalogGroups =
            DefaultData.exercises()
                .flatMap {
                    it.primaryMuscle.split(',') + it.secondaryMuscles.split(',')
                }
                .map(String::trim)
                .filter { it.isNotBlank() && it != "—" }

        assert(catalogGroups.all { MuscleGroups.canonical(it) != null })
        assertEquals(MuscleGroups.all.size, MuscleGroups.all.distinctBy(String::lowercase).size)
        assertEquals("Glutes, Hamstrings", MuscleGroups.canonicalList("glutes, hamstrings"))
        assertEquals("Glutes, Hamstrings", MuscleGroups.canonicalList("Glutes, Hamstrings, "))
        assertNull(MuscleGroups.canonicalList("Not a muscle"))
    }

    @Test
    fun moveExercise_reordersItemsAndIgnoresInvalidMoves() {
        val workout =
            WorkoutSession(
                name = "Test",
                exercises =
                    mutableListOf(
                        WorkoutExercise(exerciseId = catalogId("squat")),
                        WorkoutExercise(exerciseId = catalogId("press")),
                        WorkoutExercise(exerciseId = catalogId("row")),
                    ),
            )

        workout.moveExercise(2, 0)
        workout.moveExercise(0, -1)

        assertEquals(
            listOf(catalogId("row"), catalogId("squat"), catalogId("press")),
            workout.exercises.map { it.exerciseId },
        )
    }

    @Test
    fun historyWorkout_convertsCompletedWorkToRoutine() {
        val firstPlannedSet = PlannedSet(weightKg = 60.0, reps = 8)
        val secondPlannedSet =
            PlannedSet(type = SetType.FAILURE, weightKg = 70.0, reps = 4, side = Side.RIGHT)
        val unloggedPlankSet = PlannedSet(weightKg = 10.0, holdSeconds = 45)
        val workout =
            WorkoutSession(
                name = "Push day",
                defaultRestSeconds = 120,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            restSecondsOverride = 75,
                            plannedSets = mutableListOf(firstPlannedSet, secondPlannedSet),
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = secondPlannedSet.type,
                                        weightKg = 72.5,
                                        reps = 3,
                                        side = secondPlannedSet.side,
                                        plannedSetId = secondPlannedSet.id,
                                    ),
                                    LoggedSet(
                                        type = firstPlannedSet.type,
                                        weightKg = 62.5,
                                        reps = 7,
                                        plannedSetId = firstPlannedSet.id,
                                    ),
                                ),
                        ),
                        WorkoutExercise(
                            exerciseId = catalogId("plank"),
                            restSecondsOverride = 30,
                            plannedSets = mutableListOf(unloggedPlankSet),
                        ),
                    ),
            )

        val routine = workout.toRoutine()

        assertEquals("Push day", routine.name)
        assertEquals(120, routine.defaultRestSeconds)
        assertEquals(
            listOf(catalogId("bench-press"), catalogId("plank")),
            routine.exercises.map { it.exerciseId },
        )
        val bench = routine.exercises[0]
        assertEquals(75, bench.restSecondsOverride)
        assertEquals(listOf(62.5, 72.5), bench.plannedSets.map { it.weightKg })
        assertEquals(listOf(7, 3), bench.plannedSets.map { it.reps })
        assertEquals(listOf(SetType.NORMAL, SetType.FAILURE), bench.plannedSets.map { it.type })
        assertEquals(listOf(Side.BOTH, Side.RIGHT), bench.plannedSets.map { it.side })
        val plank = routine.exercises[1]
        assertEquals(30, plank.restSecondsOverride)
        assertEquals(listOf(45), plank.plannedSets.map { it.holdSeconds })
        assertEquals(listOf(10.0), plank.plannedSets.map { it.weightKg })
        assertTrue(plank.plannedSets.single().id != unloggedPlankSet.id)
    }

    @Test
    fun finishedWorkout_resumesAtItsPreviousElapsedTime() {
        val dayStart =
            LocalDate.of(2026, 10, 24)
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        val finished =
            WorkoutSession(
                name = "Paused",
                startedAt = dayStart + 1_000,
                completedAt = dayStart + 6_000,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            sets =
                                mutableListOf(
                                    LoggedSet(type = SetType.NORMAL, weightKg = 60.0, reps = 8)
                                ),
                        )
                    ),
            )
        val data = AppData(history = mutableListOf(finished))

        val resumed = data.resumeWorkout(finished.id, resumedAt = dayStart + 20_000)

        assertEquals(finished.id, resumed?.id)
        assertEquals(dayStart + 1_000L, resumed?.startedAt)
        assertEquals(
            listOf(
                WorkoutInterval(dayStart + 1_000, dayStart + 6_000),
                WorkoutInterval(dayStart + 20_000),
            ),
            resumed?.intervals,
        )
        assertEquals(5_000L, resumed?.durationMillis(dayStart + 20_000))
        assertEquals(8_000L, resumed?.durationMillis(dayStart + 23_000))
        assertEquals(null, resumed?.completedAt)
        assertEquals(1, resumed?.setCount())
        assertEquals(resumed, data.activeWorkout)
        assertEquals(0, data.history.size)
    }

    @Test
    fun resumedWorkout_excludesEveryBreakAndKeepsFirstStart() {
        val dayStart =
            LocalDate.of(2026, 10, 24)
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        val workout = WorkoutSession(name = "Intervals", startedAt = dayStart + 1_000)
        val data = AppData()
        workout.finish(dayStart + 6_000)
        data.history.add(workout)

        val firstResume = data.resumeWorkout(workout.id, dayStart + 20_000)!!
        firstResume.finish(dayStart + 23_000)
        data.activeWorkout = null
        data.history.add(firstResume)
        val secondResume = data.resumeWorkout(workout.id, dayStart + 50_000)!!
        secondResume.finish(dayStart + 54_000)
        secondResume.finish(dayStart + 60_000)

        assertEquals(dayStart + 1_000, secondResume.startedAt)
        assertEquals(dayStart + 54_000, secondResume.completedAt)
        assertEquals(
            listOf(
                WorkoutInterval(dayStart + 1_000, dayStart + 6_000),
                WorkoutInterval(dayStart + 20_000, dayStart + 23_000),
                WorkoutInterval(dayStart + 50_000, dayStart + 54_000),
            ),
            secondResume.intervals,
        )
        assertEquals(12_000L, secondResume.durationMillis(dayStart + 90_000))
        assertEquals(listOf(WorkoutInterval(dayStart + 1_000, dayStart + 6_000)), workout.intervals)
    }

    @Test
    fun workoutDuration_neverCountsNegativeIntervals() {
        val workout = WorkoutSession(name = "Clock changed", startedAt = 5_000)

        assertEquals(0L, workout.durationMillis(3_000))
        workout.finish(4_000)
        assertEquals(0L, workout.durationMillis(9_000))
    }

    @Test
    fun finishingWorkout_usesFirstLogAndLatestLogEvenIfTheirSetsWereRemoved() {
        val item = WorkoutExercise(exerciseId = catalogId("bench"))
        val workout =
            WorkoutSession(name = "Bench", startedAt = 100_000, exercises = mutableListOf(item))
        val set = LoggedSet(type = SetType.NORMAL, weightKg = 60.0, reps = 8, completedAt = 400_000)

        workout.addLoggedSet(item, set)
        item.sets.clear()
        workout.addLoggedSet(item, set.copy(id = catalogId("second"), completedAt = 500_000))
        workout.addLoggedSet(item, set.copy(id = catalogId("third"), completedAt = 600_000))
        item.sets.removeAt(item.sets.lastIndex)
        workout.finish(900_000)

        assertEquals(400_000L, workout.firstSetLoggedTime)
        assertEquals(600_000L, workout.lastSetLoggedTime)
        assertEquals(listOf(WorkoutInterval(280_000, 600_000)), workout.intervals)
        assertEquals(320_000L, workout.durationMillis())
    }

    @Test
    fun finishingWorkout_usesFirstTimedSetDurationWithinOriginalStart() {
        fun finishedInterval(seconds: Int): WorkoutInterval {
            val item = WorkoutExercise(exerciseId = catalogId("plank"))
            val workout =
                WorkoutSession(name = "Plank", startedAt = 100_000, exercises = mutableListOf(item))
            val first =
                LoggedSet(
                    type = SetType.NORMAL,
                    weightKg = 0.0,
                    holdSeconds = seconds,
                    completedAt = 700_000,
                )
            workout.addLoggedSet(item, first)
            workout.addLoggedSet(
                item,
                first.copy(id = catalogId("second"), holdSeconds = 15, completedAt = 800_000),
            )
            workout.finish(900_000)
            return workout.intervals.single()
        }

        assertEquals(WorkoutInterval(670_000, 800_000), finishedInterval(30))
        assertEquals(WorkoutInterval(400_000, 800_000), finishedInterval(300))
        assertEquals(WorkoutInterval(100_000, 800_000), finishedInterval(900))
    }

    @Test
    fun finishingContinuedWorkout_trimsEachEndAndDropsAContinuationWithNoNewSets() {
        val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val item = WorkoutExercise(exerciseId = catalogId("bench"))
        val workout =
            WorkoutSession(name = "Bench", startedAt = start, exercises = mutableListOf(item))
        val set =
            LoggedSet(
                type = SetType.NORMAL,
                weightKg = 60.0,
                reps = 8,
                completedAt = start + 60_000,
            )
        workout.addLoggedSet(item, set)
        workout.finish(start + 100_000)
        assertEquals(listOf(WorkoutInterval(start, start + 60_000)), workout.intervals)

        val data = AppData(history = mutableListOf(workout))
        val resumed = data.resumeWorkout(workout.id, start + 200_000)!!
        resumed.addLoggedSet(
            item,
            set.copy(id = catalogId("second"), completedAt = start + 250_000),
        )
        resumed.finish(start + 300_000)
        assertEquals(
            listOf(
                WorkoutInterval(start, start + 60_000),
                WorkoutInterval(start + 200_000, start + 250_000),
            ),
            resumed.intervals,
        )

        data.activeWorkout = null
        data.history.add(resumed)
        val resumedAgain = data.resumeWorkout(workout.id, start + 400_000)!!
        resumedAgain.finish(start + 500_000)
        assertEquals(resumed.intervals, resumedAgain.intervals)
        assertEquals(start + 60_000, resumedAgain.firstSetLoggedTime)
        assertEquals(start + 250_000, resumedAgain.lastSetLoggedTime)
    }

    @Test
    fun finishedWorkout_cannotResumeAcrossLocalMidnight() {
        val midnight =
            LocalDate.of(2026, 10, 24)
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        val finished =
            WorkoutSession(
                name = "Yesterday",
                startedAt = midnight - 60_000,
                completedAt = midnight - 1,
            )
        val data = AppData(history = mutableListOf(finished))

        assertNull(data.resumeWorkout(finished.id, resumedAt = midnight))

        assertNull(data.activeWorkout)
        assertEquals(listOf(finished), data.history)
    }

    @Test
    fun finishedWorkout_usesCompletionDayForOvernightWorkout() {
        val midnight =
            LocalDate.of(2026, 10, 24)
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        val finished =
            WorkoutSession(
                name = "Overnight",
                startedAt = midnight - 60_000,
                completedAt = midnight + 60_000,
            )
        val data = AppData(history = mutableListOf(finished))

        assertEquals(
            finished.id,
            data.resumeWorkout(finished.id, resumedAt = midnight + 120_000)?.id,
        )
    }

    @Test
    fun unfinishedHistoryWorkout_cannotResume() {
        val unfinished = WorkoutSession(name = "Unfinished")
        val data = AppData(history = mutableListOf(unfinished))

        assertNull(data.resumeWorkout(unfinished.id))

        assertNull(data.activeWorkout)
        assertEquals(listOf(unfinished), data.history)
    }

    @Test
    fun totals_countEverySetAndWeightWarmupVolume() {
        val workout =
            WorkoutSession(
                name = "Volume",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench"),
                            sets =
                                mutableListOf(
                                    LoggedSet(type = SetType.WARMUP, weightKg = 20.0, reps = 10),
                                    LoggedSet(type = SetType.NORMAL, weightKg = 60.0, reps = 5),
                                ),
                        ),
                        WorkoutExercise(
                            exerciseId = catalogId("plank"),
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 0.0,
                                        holdSeconds = 45,
                                    )
                                ),
                        ),
                    ),
            )

        assertEquals(3, workout.setCount())
        assertEquals(340.0, workout.totalVolume(emptyList()), 0.0)
        assertEquals(200.0, workout.exercises.first().sets.first().volume(), 0.0)
    }

    @Test
    fun bothSidesCountTwiceInWorkoutAndVolumeRecords() {
        val row = Exercise(catalogId("row"), "Row", ExerciseType.REPETITIONS, true, "Back", "")
        val press =
            Exercise(catalogId("press"), "Press", ExerciseType.REPETITIONS, false, "Chest", "")
        val both =
            LoggedSet(
                type = SetType.NORMAL,
                weightKg = 10.0,
                reps = 10,
                side = Side.BOTH,
                completedAt = 1_000_000,
            )
        val left =
            both.copy(
                id = catalogId("left"),
                weightKg = 15.0,
                side = Side.LEFT,
                completedAt = 2_000_000,
            )
        val right =
            both.copy(
                id = catalogId("right"),
                weightKg = 5.0,
                side = Side.RIGHT,
                completedAt = 3_000_000,
            )
        val first =
            WorkoutSession(
                name = "Both sides",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = row.id,
                            sets = mutableListOf(both, left, right),
                        ),
                        WorkoutExercise(
                            exerciseId = press.id,
                            sets =
                                mutableListOf(both.copy(id = catalogId("press"), side = Side.BOTH)),
                        ),
                    ),
            )
        val data = AppData(exercises = mutableListOf(row, press))

        assertEquals(500.0, first.totalVolume(data.exercises), 0.0)
        data.recordWorkout(first)
        assertEquals(both.id, data.exerciseRecords.getValue(row.id).last().volumeSet?.id)
        assertEquals(
            200.0,
            data
                .oneRepMaxes()
                .first { it.exercise.id == row.id }
                .volumeSet!!
                .volume(row.asymmetric),
            0.0,
        )

        val next =
            left.copy(id = catalogId("next"), weightKg = 5.0, reps = 50, completedAt = 100_000_000)
        val second =
            WorkoutSession(
                name = "Left side",
                exercises =
                    mutableListOf(WorkoutExercise(exerciseId = row.id, sets = mutableListOf(next))),
            )
        assertEquals(setOf(next.id), data.recordSetIds(second))
        data.recordWorkout(second)
        assertEquals(next.id, data.exerciseRecords.getValue(row.id).last().volumeSet?.id)
        assertEquals(
            listOf(200.0, 250.0),
            data.exerciseTrend(row.id, TrendSpan.ALL, now = 200_000_000).series.last().points.map {
                it.value
            },
        )
    }

    @Test
    fun loggedSet_acceptsAssistanceAndRejectsInvalidValues() {
        val assisted = LoggedSet(type = SetType.NORMAL, weightKg = -10.0, reps = 5)
        assertEquals(-10.0, assisted.weightKg, 0.0)
        assertEquals(0.0, assisted.volume(), 0.0)
        assertThrows(IllegalArgumentException::class.java) {
            assisted.copy(reps = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            assisted.copy(weightKg = Double.POSITIVE_INFINITY)
        }
    }

    @Test
    fun defaultLibrary_hasValidMetadataAndUniqueIds() {
        val exercises = DefaultData.exercises()

        assertTrue(exercises.all { it.name.isNotBlank() })
        assert(
            exercises
                .map { it.id }
                .containsAll(
                    listOf(
                            "push-up",
                            "close-grip-push-up",
                            "incline-dumbbell-bench-press",
                            "cable-tricep-extension",
                            "wide-grip-push-up",
                            "diamond-push-up",
                            "knee-push-up",
                            "decline-push-up",
                            "wall-push-up",
                            "pike-push-up",
                            "archer-push-up",
                            "one-arm-push-up",
                            "clap-push-up",
                            "spiderman-push-up",
                            "leg-raise",
                            "seated-leg-raise",
                            "alternating-seated-leg-raise",
                            "single-leg-calf-raise",
                        )
                        .map(::catalogId)
                )
        )
        assert(exercises.any { it.type == ExerciseType.REPETITIONS })
        assertEquals(exercises.size, exercises.map { it.id }.toSet().size)
        assertTrue(exercises.single { it.id == catalogId("push-up") }.weighted)
        assertTrue(exercises.single { it.id == catalogId("bench-press") }.weighted)
        assertTrue(exercises.single { it.id == catalogId("incline-dumbbell-bench-press") }.weighted)
        assertTrue(exercises.single { it.id == catalogId("cable-tricep-extension") }.weighted)
        listOf("dumbbell-y-raise", "incline-dumbbell-y-raise").forEach { id ->
            val yRaise = exercises.single { it.id == catalogId(id) }
            assertEquals(ExerciseType.REPETITIONS, yRaise.type)
            assertTrue(yRaise.weighted)
            assertFalse(yRaise.asymmetric)
        }
        assertTrue(exercises.single { it.id == catalogId("plank") }.weighted)
        assertTrue(exercises.single { it.id == catalogId("farmer-carry") }.weighted)
        assertFalse(exercises.single { it.id == catalogId("bodyweight-flyes") }.weighted)
        assertFalse(exercises.single { it.id == catalogId("bodyweight-squat") }.weighted)
        assertTrue(exercises.none { it.id == catalogId("weighted-bodyweight-squat") })
        assertTrue(
            exercises.single { it.id == catalogId("dumbbell-bulgarian-split-squat") }.asymmetric
        )
        assertTrue(exercises.all { it.id < 0L })
        ExerciseCatalog.bodyweightLoadIds.forEach { id ->
            assertTrue(exercises.single { it.id == id }.weighted)
        }
        assertTrue(exercises.single { it.id == catalogId("single-leg-calf-raise") }.asymmetric)
        val bridge = exercises.single { it.id == catalogId("single-leg-glute-bridge") }
        assertTrue(bridge.asymmetric)
        assertEquals(
            listOf(TrendMetric.WEIGHT, TrendMetric.VOLUME, TrendMetric.REPS),
            bridge.recordMetrics(),
        )
        assertTrue(
            exercises.single { it.id == catalogId("alternating-seated-leg-raise") }.asymmetric
        )
        assertEquals(
            "exercise_weighted_pistol_squat",
            exercises.single { it.id == catalogId("pistol-squat") }.imageName,
        )
        assertEquals(
            "exercise_weighted_cossack_squat",
            exercises.single { it.id == catalogId("cossack-squat") }.imageName,
        )
        assertTrue(exercises.single { it.id == catalogId("pistol-squat") }.asymmetric)
        assertTrue(exercises.single { it.id == catalogId("cossack-squat") }.asymmetric)
        assertTrue(exercises.single { it.id == catalogId("back-extension") }.weighted)
        assertTrue(exercises.single { it.id == catalogId("back-extension-hold") }.weighted)
        assertEquals(
            ExerciseType.TIMED,
            exercises.single { it.id == catalogId("back-extension-hold") }.type,
        )
        assertTrue(exercises.single { it.id == catalogId("jefferson-curl") }.weighted)
        assert(exercises.all { it.primaryMuscle.isNotBlank() })
        assert(exercises.all { it.imageResource != null || it.imageName != null })
        assertTrue(exercises.single { it.id == catalogId("pull-up") }.weighted)
        assertTrue(
            exercises.none {
                it.id in setOf("machine-assisted-pull-up", "band-assisted-pull-up").map(::catalogId)
            }
        )
    }

    @Test
    fun workoutExercise_pauseBehaviour() {
        val movement =
            Exercise(
                catalogId("split"),
                "Split squat",
                ExerciseType.REPETITIONS,
                true,
                "Quads",
                "Glutes",
            )
        val item = WorkoutExercise(exerciseId = movement.id, pauseEverySecondSet = true)
        repeat(4) { index ->
            item.sets.add(LoggedSet(type = SetType.NORMAL, weightKg = 10.0))
            assertEquals(if (index % 2 == 0) 0 else 120, item.restSecondsAfterSet(120, movement))
        }
        item.sets.removeLast()
        assertEquals(0, item.restSecondsAfterSet(120, movement))
        item.pauseEverySecondSet = false
        assertEquals(120, item.restSecondsAfterSet(120, movement))
        item.pauseEverySecondSet = true
        assertEquals(120, item.restSecondsAfterSet(120, movement.copy(asymmetric = false)))
        item.sets.add(LoggedSet(type = SetType.NORMAL, weightKg = 10.0))
        item.restSecondsOverride = 45
        assertEquals(45, item.restSecondsAfterSet(120, movement))
        item.restSecondsOverride = 0
        assertEquals(0, item.restSecondsAfterSet(120, movement))
    }

    @Test
    fun settingSurvivesRoutineStartHistoryAndRoutineUpdates() {
        val movement =
            Exercise(
                catalogId("split"),
                "Split squat",
                ExerciseType.REPETITIONS,
                true,
                "Quads",
                "Glutes",
            )
        val routine =
            Routine(
                name = "Legs",
                exercises =
                    mutableListOf(
                        RoutineExercise(exerciseId = movement.id, pauseEverySecondSet = true)
                    ),
            )
        val data = AppData(routines = mutableListOf(routine))
        val workout = data.workoutFromRoutine(routine)
        val item = workout.exercises.single()
        assertTrue(item.pauseEverySecondSet)
        assertTrue(workout.toRoutine().exercises.single().pauseEverySecondSet)
        assertNull(workout.routineChanges(data.routines))
        item.pauseEverySecondSet = false
        workout.routineChanges(data.routines)!!.apply(updateSets = true, includeAdded = false)
        assertFalse(routine.exercises.single().pauseEverySecondSet)
        item.pauseEverySecondSet = true
        item.sets.add(LoggedSet(type = SetType.NORMAL, weightKg = 10.0))
        workout.finish()
        data.history.add(workout)
        assertTrue(data.lastKnownExercise(movement.id)!!.pauseEverySecondSet)
    }

    @Test
    fun lastKnownSets_usesNewestLoggedSetsAndCopiesAllValues() {
        val older =
            WorkoutSession(
                name = "Older",
                startedAt = 100,
                completedAt = 200,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench"),
                            sets =
                                mutableListOf(
                                    LoggedSet(type = SetType.NORMAL, weightKg = 40.0, reps = 10)
                                ),
                        )
                    ),
            )
        val newer =
            WorkoutSession(
                name = "Newer",
                startedAt = 300,
                completedAt = 400,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench"),
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.WARMUP,
                                        weightKg = 20.0,
                                        reps = 12,
                                        side = Side.LEFT,
                                    ),
                                    LoggedSet(
                                        type = SetType.FAILURE,
                                        weightKg = 62.5,
                                        reps = 4,
                                        side = Side.RIGHT,
                                    ),
                                ),
                        )
                    ),
            )

        val sets =
            AppData(history = mutableListOf(newer, older)).lastKnownSets(catalogId("bench"))!!

        assertEquals(2, sets.size)
        assertEquals(listOf(SetType.WARMUP, SetType.FAILURE), sets.map { it.type })
        assertEquals(listOf(20.0, 62.5), sets.map { it.weightKg })
        assertEquals(listOf(12, 4), sets.map { it.reps })
        assertEquals(listOf(Side.LEFT, Side.RIGHT), sets.map { it.side })
    }

    @Test
    fun lastKnownSets_skipsNewerWorkoutWithoutLoggedSetsForExercise() {
        val data =
            AppData(
                history =
                    mutableListOf(
                        WorkoutSession(
                            name = "Known",
                            startedAt = 100,
                            exercises =
                                mutableListOf(
                                    WorkoutExercise(
                                        exerciseId = catalogId("plank"),
                                        sets =
                                            mutableListOf(
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 5.0,
                                                    holdSeconds = 45,
                                                )
                                            ),
                                    )
                                ),
                        ),
                        WorkoutSession(
                            name = "No plank sets",
                            startedAt = 200,
                            exercises =
                                mutableListOf(WorkoutExercise(exerciseId = catalogId("plank"))),
                        ),
                    )
            )

        val sets = data.lastKnownSets(catalogId("plank"))!!

        assertEquals(1, sets.size)
        assertEquals(5.0, sets.single().weightKg, 0.001)
        assertEquals(45, sets.single().holdSeconds)
    }

    @Test
    fun exerciseRecords_resumedWorkoutAppendsImprovementsWithoutChangingPastSnapshots() {
        val bench =
            Exercise(catalogId("bench"), "Bench", ExerciseType.REPETITIONS, false, "Chest", "")
        val set = LoggedSet(type = SetType.NORMAL, weightKg = 60.0, reps = 5)
        val workout =
            WorkoutSession(
                name = "Resume",
                exercises =
                    mutableListOf(
                        WorkoutExercise(exerciseId = bench.id, sets = mutableListOf(set))
                    ),
            )
        val data = AppData(exercises = mutableListOf(bench))
        workout.finish()
        data.recordWorkout(workout)
        data.history.add(workout)

        val resumed = data.resumeWorkout(workout.id)!!
        assertEquals(60.0, data.exerciseRecords.getValue(bench.id).single().set.weightKg, 0.0)
        resumed.exercises.single().sets.single().weightKg = 70.0
        resumed.finish()
        data.recordWorkout(resumed)
        data.recordWorkout(resumed)

        assertEquals(
            listOf(60.0, 70.0),
            data.exerciseRecords.getValue(bench.id).map { it.set.weightKg },
        )
        assertEquals(
            listOf(70.0),
            data.exerciseTrend(bench.id, TrendSpan.ALL).series.first().points.map { it.value },
        )
    }

    @Test
    fun exerciseRecords_createEntriesOnlyForEligibleSets() {
        val bench =
            Exercise(catalogId("bench"), "Bench", ExerciseType.REPETITIONS, false, "Chest", "")
        val data = AppData(exercises = mutableListOf(bench))
        val workout =
            WorkoutSession(
                name = "Invalid",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = bench.id,
                            sets =
                                mutableListOf(
                                    LoggedSet(type = SetType.NORMAL, weightKg = 100.0, reps = 0),
                                    LoggedSet(type = SetType.NORMAL, weightKg = 0.0, reps = 10),
                                ),
                        ),
                        WorkoutExercise(
                            exerciseId = catalogId("missing"),
                            sets =
                                mutableListOf(
                                    LoggedSet(type = SetType.NORMAL, weightKg = 100.0, reps = 10)
                                ),
                        ),
                    ),
            )

        data.recordWorkout(workout)

        assertTrue(data.exerciseRecords.isEmpty())
        assertTrue(data.oneRepMaxes().isEmpty())
    }

    @Test
    fun exerciseRecords_appendProgressionAndKeepSnapshotsIndependentOfHistory() {
        val bench =
            Exercise(catalogId("bench"), "Bench", ExerciseType.REPETITIONS, false, "Chest", "")
        val unused =
            Exercise(catalogId("unused"), "Unused", ExerciseType.REPETITIONS, false, "Chest", "")
        val first =
            LoggedSet(
                id = catalogId("first"),
                type = SetType.NORMAL,
                weightKg = 60.0,
                reps = 5,
                completedAt = 10,
            )
        val weight =
            LoggedSet(
                id = catalogId("weight"),
                type = SetType.NORMAL,
                weightKg = 80.0,
                reps = 2,
                completedAt = 20,
            )
        val volume =
            LoggedSet(
                id = catalogId("volume"),
                type = SetType.NORMAL,
                weightKg = 50.0,
                reps = 10,
                completedAt = 30,
            )
        val lower =
            LoggedSet(
                id = catalogId("lower"),
                type = SetType.NORMAL,
                weightKg = 40.0,
                reps = 3,
                completedAt = 40,
            )
        val data =
            AppData(
                exercises = mutableListOf(unused, bench),
                history =
                    mutableListOf(
                        WorkoutSession(
                            name = "Newer",
                            exercises =
                                mutableListOf(
                                    WorkoutExercise(
                                        exerciseId = bench.id,
                                        sets = mutableListOf(lower, volume),
                                    )
                                ),
                        ),
                        WorkoutSession(
                            name = "Older",
                            exercises =
                                mutableListOf(
                                    WorkoutExercise(
                                        exerciseId = bench.id,
                                        sets = mutableListOf(weight),
                                    ),
                                    WorkoutExercise(
                                        exerciseId = bench.id,
                                        sets = mutableListOf(first),
                                    ),
                                ),
                        ),
                    ),
                activeWorkout =
                    WorkoutSession(
                        name = "Active",
                        exercises =
                            mutableListOf(
                                WorkoutExercise(
                                    exerciseId = bench.id,
                                    sets =
                                        mutableListOf(
                                            LoggedSet(
                                                type = SetType.NORMAL,
                                                weightKg = 100.0,
                                                reps = 10,
                                                completedAt = 50,
                                            )
                                        ),
                                )
                            ),
                    ),
            )

        assertTrue(data.exerciseRecords.isEmpty())
        assertTrue(data.oneRepMaxes().isEmpty())
        data.history.asReversed().forEach(data::recordWorkout)
        val records = data.exerciseRecords

        assertEquals(setOf(bench.id), records.keys)
        assertEquals(listOf(first, weight, weight), records.getValue(bench.id).map { it.set })
        assertEquals(listOf(first, first, volume), records.getValue(bench.id).map { it.volumeSet })
        assertEquals(listOf(records.getValue(bench.id).last()), data.oneRepMaxes())

        data.history.removeAt(0)
        volume.weightKg = 1.0

        assertEquals(500.0, data.oneRepMaxes().single().volumeSet!!.volume(), 0.0)
        assertEquals(80.0, data.oneRepMaxes().single().set.weightKg, 0.0)
        assertEquals(3, records.getValue(bench.id).size)
    }

    @Test
    fun exerciseRecords_trackHoldsAndBodyweightRepsWithoutVolume() {
        val plank =
            Exercise(catalogId("plank-test"), "Plank", ExerciseType.TIMED, false, "Core", "")
        val pushUp =
            Exercise(
                catalogId("push-up-test"),
                "Push-up",
                ExerciseType.REPETITIONS,
                false,
                "Chest",
                "",
                weighted = false,
            )
        val data =
            AppData(
                exercises = mutableListOf(pushUp, plank),
                history =
                    mutableListOf(
                        WorkoutSession(
                            name = "Records",
                            exercises =
                                mutableListOf(
                                    WorkoutExercise(
                                        exerciseId = plank.id,
                                        sets =
                                            mutableListOf(
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 10.0,
                                                    holdSeconds = 30,
                                                    completedAt = 10,
                                                ),
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 0.0,
                                                    holdSeconds = 45,
                                                    completedAt = 20,
                                                ),
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 20.0,
                                                    holdSeconds = 20,
                                                    completedAt = 30,
                                                ),
                                            ),
                                    ),
                                    WorkoutExercise(
                                        exerciseId = pushUp.id,
                                        sets =
                                            mutableListOf(
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 0.0,
                                                    reps = 8,
                                                    completedAt = 10,
                                                ),
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 0.0,
                                                    reps = 12,
                                                    completedAt = 20,
                                                ),
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 50.0,
                                                    reps = 10,
                                                    completedAt = 30,
                                                ),
                                            ),
                                    ),
                                ),
                        )
                    ),
            )

        data.recordWorkout(data.history.single())
        val records = data.exerciseRecords

        assertEquals(setOf(plank.id, pushUp.id), records.keys)
        assertEquals(listOf(30, 45), records.getValue(plank.id).map { it.set.holdSeconds })
        assertEquals(listOf(8, 12), records.getValue(pushUp.id).map { it.set.reps })
        assertTrue(records.values.flatten().all { it.volumeSet == null })
    }

    @Test
    fun exerciseRecords_keepNewestTiedRecordsAndDoNotDuplicateOnResave() {
        val bench =
            Exercise(catalogId("bench"), "Bench", ExerciseType.REPETITIONS, false, "Chest", "")
        val older =
            LoggedSet(
                id = catalogId("older"),
                type = SetType.NORMAL,
                weightKg = 60.0,
                reps = 5,
                completedAt = 10,
            )
        val newer = older.copy(id = catalogId("newer"), completedAt = 20)
        val sameTime = newer.copy(id = catalogId("same-time"))
        val data =
            AppData(
                exercises = mutableListOf(bench),
                history =
                    mutableListOf(
                        WorkoutSession(
                            name = "Ties",
                            exercises =
                                mutableListOf(
                                    WorkoutExercise(
                                        exerciseId = bench.id,
                                        sets = mutableListOf(newer, older, sameTime),
                                    )
                                ),
                        )
                    ),
            )

        data.recordWorkout(data.history.single())
        data.recordWorkout(data.history.single())
        val records = data.exerciseRecords.getValue(bench.id)

        assertEquals(listOf(older, newer), records.map { it.set })
        assertEquals(newer, data.oneRepMaxes().single().set)
        assertEquals(newer, data.oneRepMaxes().single().volumeSet)
    }

    @Test
    fun oneRepMaxes_useStoredHighestWeightLongestHoldAndSetVolume() {
        val bench =
            Exercise(catalogId("bench"), "Bench", ExerciseType.REPETITIONS, false, "Chest", "")
        val plank =
            Exercise(catalogId("plank-test"), "Plank", ExerciseType.TIMED, false, "Core", "")
        val data =
            AppData(
                exercises = mutableListOf(bench, plank),
                history =
                    mutableListOf(
                        WorkoutSession(
                            name = "Records",
                            exercises =
                                mutableListOf(
                                    WorkoutExercise(
                                        exerciseId = bench.id,
                                        sets =
                                            mutableListOf(
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 60.0,
                                                    reps = 8,
                                                ),
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 75.0,
                                                    reps = 2,
                                                ),
                                            ),
                                    ),
                                    WorkoutExercise(
                                        exerciseId = plank.id,
                                        sets =
                                            mutableListOf(
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 10.0,
                                                    holdSeconds = 20,
                                                ),
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 0.0,
                                                    holdSeconds = 55,
                                                ),
                                            ),
                                    ),
                                ),
                        )
                    ),
                activeWorkout =
                    WorkoutSession(
                        name = "Not finished",
                        exercises =
                            mutableListOf(
                                WorkoutExercise(
                                    exerciseId = bench.id,
                                    sets =
                                        mutableListOf(
                                            LoggedSet(
                                                type = SetType.NORMAL,
                                                weightKg = 100.0,
                                                reps = 1,
                                            )
                                        ),
                                )
                            ),
                    ),
            )

        data.recordWorkout(data.history.single())
        val records = data.oneRepMaxes().associateBy { it.exercise.id }

        assertEquals(75.0, records.getValue(bench.id).set.weightKg, 0.001)
        assertEquals(480.0, records.getValue(bench.id).volumeSet!!.volume(), 0.001)
        assertEquals(55, records.getValue(plank.id).set.holdSeconds)
        assertNull(records.getValue(plank.id).volumeSet)
    }

    @Test
    fun oneRepMaxes_useRepetitionsForBodyweightExercise() {
        val pushUp =
            Exercise(
                catalogId("push-up-test"),
                "Push-up",
                ExerciseType.REPETITIONS,
                false,
                "Chest",
                "",
                weighted = false,
            )
        val data =
            AppData(
                exercises = mutableListOf(pushUp),
                history =
                    mutableListOf(
                        WorkoutSession(
                            name = "Bodyweight records",
                            exercises =
                                mutableListOf(
                                    WorkoutExercise(
                                        exerciseId = pushUp.id,
                                        sets =
                                            mutableListOf(
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 50.0,
                                                    reps = 5,
                                                ),
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 0.0,
                                                    reps = 20,
                                                ),
                                            ),
                                    )
                                ),
                        )
                    ),
            )

        data.recordWorkout(data.history.single())
        val record = data.oneRepMaxes().single()

        assertEquals(20, record.set.reps)
        assertNull(record.volumeSet)
    }

    @Test
    fun recordSetIds_markRepetitionRecordsForBodyweightExercise() {
        val pushUp =
            Exercise(
                catalogId("push-up-test"),
                "Push-up",
                ExerciseType.REPETITIONS,
                false,
                "Chest",
                "",
                weighted = false,
            )
        val data =
            AppData(
                exercises = mutableListOf(pushUp),
                history =
                    mutableListOf(
                        WorkoutSession(
                            name = "Old record",
                            exercises =
                                mutableListOf(
                                    WorkoutExercise(
                                        exerciseId = pushUp.id,
                                        sets =
                                            mutableListOf(
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 0.0,
                                                    reps = 10,
                                                )
                                            ),
                                    )
                                ),
                        )
                    ),
            )
        val record =
            LoggedSet(
                id = catalogId("rep-record"),
                type = SetType.NORMAL,
                weightKg = 0.0,
                reps = 12,
                completedAt = 10,
            )
        val noRecord =
            LoggedSet(
                id = catalogId("no-record"),
                type = SetType.NORMAL,
                weightKg = 0.0,
                reps = 11,
                completedAt = 20,
            )
        val workout =
            WorkoutSession(
                name = "New record",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = pushUp.id,
                            sets = mutableListOf(record, noRecord),
                        )
                    ),
            )

        data.recordWorkout(data.history.single())
        assertEquals(setOf(catalogId("rep-record")), data.recordSetIds(workout))
    }

    @Test
    fun recordSetIds_markRecordsInCompletionOrder() {
        val bench =
            Exercise(catalogId("bench"), "Bench", ExerciseType.REPETITIONS, false, "Chest", "")
        val plank =
            Exercise(catalogId("plank-test"), "Plank", ExerciseType.TIMED, false, "Core", "")
        val weightRecord =
            LoggedSet(
                id = catalogId("weight-record"),
                type = SetType.NORMAL,
                weightKg = 65.0,
                reps = 4,
                completedAt = 10,
            )
        val volumeRecord =
            LoggedSet(
                id = catalogId("volume-record"),
                type = SetType.NORMAL,
                weightKg = 60.0,
                reps = 6,
                completedAt = 20,
            )
        val noRecord =
            LoggedSet(
                id = catalogId("no-record"),
                type = SetType.NORMAL,
                weightKg = 62.0,
                reps = 5,
                completedAt = 30,
            )
        val holdRecord =
            LoggedSet(
                id = catalogId("hold-record"),
                type = SetType.NORMAL,
                weightKg = 0.0,
                holdSeconds = 50,
                completedAt = 40,
            )
        val data =
            AppData(
                exercises = mutableListOf(bench, plank),
                history =
                    mutableListOf(
                        WorkoutSession(
                            name = "Old records",
                            exercises =
                                mutableListOf(
                                    WorkoutExercise(
                                        exerciseId = bench.id,
                                        sets =
                                            mutableListOf(
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 60.0,
                                                    reps = 5,
                                                )
                                            ),
                                    ),
                                    WorkoutExercise(
                                        exerciseId = plank.id,
                                        sets =
                                            mutableListOf(
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 0.0,
                                                    holdSeconds = 45,
                                                )
                                            ),
                                    ),
                                ),
                        )
                    ),
            )
        val workout =
            WorkoutSession(
                name = "New records",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = bench.id,
                            sets = mutableListOf(weightRecord, volumeRecord, noRecord),
                        ),
                        WorkoutExercise(exerciseId = plank.id, sets = mutableListOf(holdRecord)),
                    ),
            )

        data.recordWorkout(data.history.single())
        assertEquals(
            setOf(catalogId("weight-record"), catalogId("volume-record"), catalogId("hold-record")),
            data.recordSetIds(workout),
        )
    }

    @Test
    fun recordSetIds_keepOnlyLatestBestSetForSameRecordType() {
        val squat =
            Exercise(catalogId("squat"), "Squat", ExerciseType.REPETITIONS, false, "Quadriceps", "")
        val data =
            AppData(
                exercises = mutableListOf(squat),
                history =
                    mutableListOf(
                        WorkoutSession(
                            name = "Old record",
                            exercises =
                                mutableListOf(
                                    WorkoutExercise(
                                        exerciseId = squat.id,
                                        sets =
                                            mutableListOf(
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 0.5,
                                                    reps = 5,
                                                )
                                            ),
                                    )
                                ),
                        )
                    ),
            )
        val firstRecord =
            LoggedSet(
                id = catalogId("first-record"),
                type = SetType.NORMAL,
                weightKg = 1.0,
                reps = 5,
                completedAt = 10,
            )
        val secondRecord =
            LoggedSet(
                id = catalogId("second-record"),
                type = SetType.NORMAL,
                weightKg = 2.0,
                reps = 5,
                completedAt = 20,
            )
        val workout =
            WorkoutSession(
                name = "New records",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = squat.id,
                            sets = mutableListOf(firstRecord, secondRecord),
                        )
                    ),
            )

        data.recordWorkout(data.history.single())
        assertEquals(setOf(catalogId("second-record")), data.recordSetIds(workout))
    }

    @Test
    fun recordSetIds_keepEarliestCompletedSetWhenRecordsTie() {
        val weighted =
            Exercise(
                catalogId("weighted"),
                "Weighted",
                ExerciseType.REPETITIONS,
                false,
                "Chest",
                "",
            )
        val bodyweight = weighted.copy(id = catalogId("bodyweight"), weighted = false)
        val timed = weighted.copy(id = catalogId("timed"), type = ExerciseType.TIMED)
        val baseline = LoggedSet(type = SetType.NORMAL, weightKg = 10.0, reps = 5, holdSeconds = 30)
        listOf(
                weighted to baseline.copy(weightKg = 12.0),
                weighted to baseline.copy(reps = 6),
                bodyweight to baseline.copy(reps = 6),
                timed to baseline.copy(holdSeconds = 45),
            )
            .forEach { (exercise, improved) ->
                val data = AppData(exercises = mutableListOf(exercise))
                data.recordWorkout(
                    WorkoutSession(
                        name = "Previous record",
                        exercises =
                            mutableListOf(
                                WorkoutExercise(
                                    exerciseId = exercise.id,
                                    sets = mutableListOf(baseline),
                                )
                            ),
                    )
                )
                val first = improved.copy(id = catalogId("first"), completedAt = 10)
                val tied = improved.copy(id = catalogId("tied"), completedAt = 20)
                val item = WorkoutExercise(exerciseId = exercise.id, sets = mutableListOf(first))
                val workout = WorkoutSession(name = "Tied records", exercises = mutableListOf(item))

                assertEquals(setOf(first.id), data.recordSetIds(workout))
                item.sets.add(tied)
                assertEquals(setOf(first.id), data.recordSetIds(workout))
                item.sets.reverse()
                assertEquals(setOf(first.id), data.recordSetIds(workout))
                item.sets.remove(first)
                assertEquals(setOf(tied.id), data.recordSetIds(workout))
            }
    }

    @Test
    fun recordSetIds_requireEarlierWorkoutWithExercise() {
        val bench =
            Exercise(catalogId("bench"), "Bench", ExerciseType.REPETITIONS, false, "Chest", "")
        val first =
            LoggedSet(
                id = catalogId("first"),
                type = SetType.NORMAL,
                weightKg = 50.0,
                reps = 5,
                completedAt = 10,
            )
        val second =
            LoggedSet(
                id = catalogId("second"),
                type = SetType.NORMAL,
                weightKg = 55.0,
                reps = 5,
                completedAt = 20,
            )
        val data = AppData(exercises = mutableListOf(bench))
        val workout =
            WorkoutSession(
                name = "First workout",
                exercises =
                    mutableListOf(
                        WorkoutExercise(exerciseId = bench.id, sets = mutableListOf(first, second))
                    ),
            )

        assertEquals(emptySet<Long>(), data.recordSetIds(workout))
    }
}
