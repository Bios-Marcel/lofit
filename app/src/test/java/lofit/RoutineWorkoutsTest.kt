package lofit

import org.junit.Assert.*
import org.junit.Test

class RoutineWorkoutsTest {
    private fun routine() =
        Routine(
            name = "Strength",
            exercises =
                mutableListOf(
                    RoutineExercise(
                        exerciseId = catalogId("bench"),
                        plannedSets =
                            MutableList(3) {
                                PlannedSet(
                                    weightKg = 60.0,
                                    reps = 5,
                                    type = SetType.NORMAL,
                                    side = Side.RIGHT,
                                )
                            },
                    )
                ),
        )

    private fun data(routine: Routine) =
        AppData(
            routines = mutableListOf(routine),
            history =
                mutableListOf(
                    WorkoutSession(
                        name = "Previous",
                        completedAt = 200,
                        sourceRoutine = routine,
                        exercises =
                            mutableListOf(
                                WorkoutExercise(
                                    exerciseId = catalogId("bench"),
                                    restSecondsOverride = 45,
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
                                                weightKg = 80.0,
                                                reps = 6,
                                                side = Side.LEFT,
                                            ),
                                        ),
                                )
                            ),
                    )
                ),
        )

    @Test
    fun estimatedWorkoutTimeIncludesPlannedWorkAndRestBetweenSets() {
        val reps =
            Exercise(catalogId("bench"), "Bench", ExerciseType.REPETITIONS, true, "Chest", "")
        val timed = Exercise(catalogId("plank"), "Plank", ExerciseType.TIMED, false, "Core", "")
        val routine =
            routine().apply {
                defaultRestSeconds = 90
                exercises.single().apply {
                    pauseEverySecondSet = true
                    restSecondsOverride = 45
                    plannedSets.removeAt(2)
                }
                exercises.add(
                    RoutineExercise(
                        exerciseId = timed.id,
                        plannedSets =
                            mutableListOf(
                                PlannedSet(holdSeconds = 40),
                                PlannedSet(holdSeconds = 60),
                            ),
                    )
                )
                exercises.add(RoutineExercise(exerciseId = timed.id, plannedSets = mutableListOf()))
            }
        val catalog = listOf(reps, timed).associateBy(Exercise::id)
        assertEquals(305L, routine.estimatedWorkoutSeconds(catalog))
        routine.exercises.first().restSecondsOverride = 0
        assertEquals(260L, routine.estimatedWorkoutSeconds(catalog))
    }

    @Test
    fun cardioAutoStartIsInheritedWithoutWorkoutChangesAlteringTheRoutine() {
        val routine = routine().apply { autoStartCardio = false }
        val workout = data(routine).workoutFromRoutine(routine)
        assertFalse(workout.autoStartCardio)
        assertFalse(workout.sourceRoutine!!.autoStartCardio)
        assertFalse(workout.toRoutine().autoStartCardio)
        workout.autoStartCardio = true
        assertFalse(routine.autoStartCardio)
        assertFalse(workout.sourceRoutine!!.autoStartCardio)
        assertTrue(workout.toRoutine().autoStartCardio)
        assertTrue(
            data(routine).workoutFromRoutine(routine.copy(autoStartCardio = true)).autoStartCardio
        )
    }

    @Test
    fun routineKeepsCountAndKindsButUsesLatestLoadsAndLastRowForExtraSets() {
        val saved = routine()
        val data = data(saved)
        val workout = data.workoutFromRoutine(saved)
        val sets = workout.exercises.single().plannedSets
        assertEquals(3, sets.size)
        assertEquals(listOf(20.0, 80.0, 80.0), sets.map { it.weightKg })
        assertEquals(listOf(12, 6, 6), sets.map { it.reps })
        assertTrue(sets.all { it.type == SetType.NORMAL && it.side == Side.RIGHT })
        assertTrue(sets.all { it.actualHoldSeconds == null })
        assertEquals(List(3) { 60.0 }, saved.exercises.single().plannedSets.map { it.weightKg })
        assertNull(workout.routineChanges(data.routines))
        sets.first().actualHoldSeconds = 15
        workout.exercises
            .single()
            .sets
            .add(LoggedSet(type = SetType.NORMAL, weightKg = 20.0, reps = 12))
        assertNull(workout.routineChanges(data.routines))
    }

    @Test
    fun newestMatchingHistoryWinsOverOlderRoutineWorkouts() {
        val saved = routine()
        val other = Routine(name = saved.name)
        val data = AppData(routines = mutableListOf(saved))
        fun session(
            at: Long,
            source: Routine?,
            weight: Double,
            count: Int,
            note: String = "",
            restSeconds: Int = 120,
        ) =
            WorkoutSession(
                name = saved.name,
                completedAt = at,
                sourceRoutine = source,
                defaultRestSeconds = restSeconds,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench"),
                            note = note,
                            sets =
                                MutableList(count) {
                                    LoggedSet(type = SetType.NORMAL, weightKg = weight, reps = 7)
                                },
                        )
                    ),
            )
        data.history.addAll(
            listOf(
                session(500, other, 150.0, 4),
                session(100, saved, 50.0, 1),
                session(600, null, 120.0, 5, note = "Open workout cue", restSeconds = 90),
                session(300, saved, 70.0, 2, note = "Routine cue", restSeconds = 45),
                session(700, saved, 0.0, 0),
            )
        )
        val started = data.workoutFromRoutine(saved).exercises.single()
        val added = data.lastKnownExercise(catalogId("bench"), copyRest = true)!!
        val sets = started.plannedSets
        assertEquals(List(3) { 120.0 }, sets.map { it.weightKg })
        assertEquals(List(3) { 7 }, sets.map { it.reps })
        assertEquals("Open workout cue", started.previousNote)
        assertEquals("Open workout cue", added.previousNote)
        assertEquals(90, added.restSecondsOverride)
        assertEquals(5, added.plannedSets.size)
        assertEquals(
            List(5) { 120.0 },
            data.lastKnownSets(catalogId("bench"))!!.map { it.weightKg },
        )
    }

    @Test
    fun routineWithoutOwnLoggedSetsUsesLatestMatchingHistory() {
        val saved = routine()
        saved.exercises.add(
            RoutineExercise(
                exerciseId = catalogId("plank"),
                plannedSets = mutableListOf(PlannedSet(holdSeconds = 30)),
            )
        )
        val data =
            AppData(
                routines = mutableListOf(saved),
                history =
                    mutableListOf(
                        WorkoutSession(
                            name = "Own",
                            completedAt = 100,
                            sourceRoutine = saved,
                            exercises =
                                mutableListOf(
                                    WorkoutExercise(
                                        exerciseId = catalogId("bench"),
                                        sets =
                                            mutableListOf(
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 70.0,
                                                    reps = 8,
                                                )
                                            ),
                                    ),
                                    WorkoutExercise(exerciseId = catalogId("plank")),
                                ),
                        ),
                        WorkoutSession(
                            name = "Open",
                            completedAt = 300,
                            exercises =
                                mutableListOf(
                                    WorkoutExercise(
                                        exerciseId = catalogId("bench"),
                                        sets =
                                            mutableListOf(
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 120.0,
                                                    reps = 2,
                                                )
                                            ),
                                    ),
                                    WorkoutExercise(
                                        exerciseId = catalogId("plank"),
                                        sets =
                                            mutableListOf(
                                                LoggedSet(
                                                    type = SetType.NORMAL,
                                                    weightKg = 0.0,
                                                    holdSeconds = 90,
                                                )
                                            ),
                                    ),
                                ),
                        ),
                    ),
            )
        val workout = data.workoutFromRoutine(saved)
        assertEquals(List(3) { 120.0 }, workout.exercises.first().plannedSets.map { it.weightKg })
        assertEquals(90, workout.exercises.last().plannedSets.single().holdSeconds)
    }

    @Test
    fun routineWithoutOwnHistoryRefreshesTargetsAndKeepsSetCounts() {
        val saved = routine()
        val bench = saved.exercises.single()
        bench.plannedSets.first().type = SetType.WARMUP
        bench.plannedSets.last().type = SetType.FAILURE
        val plank =
            RoutineExercise(
                exerciseId = catalogId("plank"),
                plannedSets =
                    mutableListOf(PlannedSet(holdSeconds = 45), PlannedSet(holdSeconds = 60)),
            )
        saved.exercises.add(plank)
        val data = AppData(routines = mutableListOf(saved))
        fun presses(count: Int, kg: Double, reps: Int) =
            WorkoutExercise(
                exerciseId = bench.exerciseId,
                sets =
                    MutableList(count) {
                        LoggedSet(type = SetType.NORMAL, weightKg = kg, reps = reps)
                    },
            )
        fun holds(count: Int, seconds: Int) =
            WorkoutExercise(
                exerciseId = plank.exerciseId,
                sets =
                    MutableList(count) {
                        LoggedSet(type = SetType.NORMAL, weightKg = 0.0, holdSeconds = seconds)
                    },
            )
        data.history.add(
            WorkoutSession(
                name = saved.name,
                sourceRoutine = Routine(name = saved.name),
                completedAt = 500,
                exercises = mutableListOf(presses(4, 150.0, 1), holds(4, 120)),
            )
        )
        data.history.add(
            WorkoutSession(
                name = "Open workout",
                completedAt = 600,
                exercises = mutableListOf(presses(5, 200.0, 2), holds(1, 180)),
            )
        )

        val workout = data.workoutFromRoutine(saved)
        val (press, hold) = workout.exercises
        assertEquals(listOf(3, 2), workout.exercises.map { it.plannedSets.size })
        assertEquals(
            listOf(SetType.WARMUP, SetType.NORMAL, SetType.FAILURE),
            press.plannedSets.map { it.type },
        )
        assertEquals(List(3) { 200.0 }, press.plannedSets.map { it.weightKg })
        assertEquals(List(3) { 2 }, press.plannedSets.map { it.reps })
        assertEquals(listOf(180, 180), hold.plannedSets.map { it.holdSeconds })
        assertEquals(
            listOf("3m00", "3m00"),
            hold.plannedSets.map { formatExerciseTime(it.holdSeconds) },
        )

        val openSets = data.lastKnownExercise(bench.exerciseId)!!.plannedSets
        assertEquals(List(5) { 200.0 }, openSets.map { it.weightKg })
        assertEquals(List(5) { 2 }, openSets.map { it.reps })
    }

    @Test
    fun routineWithoutMatchingTagKeepsExactSavedPrescription() {
        val saved = routine()
        saved.exercises.single().tag = "Competition"
        saved.exercises.single().plannedSets.apply {
            clear()
            add(
                PlannedSet(
                    type = SetType.WARMUP,
                    weightKg = 20.0,
                    reps = 12,
                    holdSeconds = 15,
                    side = Side.LEFT,
                )
            )
            add(
                PlannedSet(
                    type = SetType.NORMAL,
                    weightKg = 60.0,
                    reps = 5,
                    holdSeconds = 30,
                    side = Side.RIGHT,
                )
            )
            add(PlannedSet(type = SetType.FAILURE, weightKg = 65.0, reps = 3, holdSeconds = 45))
        }
        val data = data(saved)
        data.history[0] = data.history[0].copy(sourceRoutine = null)
        data.history.add(data.history[0].copy(sourceRoutine = Routine(name = saved.name)))
        val sets = data.workoutFromRoutine(saved).exercises.single().plannedSets
        assertEquals(
            saved.exercises.single().plannedSets.map { it.copy(id = catalogId("")) },
            sets.map { it.copy(id = catalogId("")) },
        )
        assertNotEquals(saved.exercises.single().plannedSets.first().id, sets.first().id)
        assertNull(data.workoutFromRoutine(saved).routineChanges(data.routines))
    }

    @Test
    fun matchingWorkingSetsDoNotUseWarmupLoads() {
        val saved = routine()
        val data = data(saved)
        data.history.single().exercises.single().sets.last().apply {
            type = SetType.NORMAL
            weightKg = 67.5
        }
        val sets = data.workoutFromRoutine(saved).exercises.single().plannedSets
        assertEquals(List(3) { SetType.NORMAL }, sets.map { it.type })
        assertEquals(List(3) { 67.5 }, sets.map { it.weightKg })
        assertEquals(List(3) { 6 }, sets.map { it.reps })
    }

    @Test
    fun routineWithFewerRowsTruncatesHistoryAndEmptyPrescriptionStaysEmpty() {
        val saved = routine()
        saved.exercises.single().plannedSets.removeAt(2)
        saved.exercises.single().plannedSets.removeAt(1)
        val data = data(saved)
        assertEquals(1, data.workoutFromRoutine(saved).exercises.single().plannedSets.size)
        saved.exercises.single().plannedSets.clear()
        assertTrue(data.workoutFromRoutine(saved).exercises.single().plannedSets.isEmpty())
    }

    @Test
    fun noHistoryUsesSavedPrescriptionAndCopiesWithoutMutatingRoutine() {
        val saved = routine()
        val data = AppData(routines = mutableListOf(saved))
        val workout = data.workoutFromRoutine(saved)
        assertEquals(List(3) { 60.0 }, workout.exercises.single().plannedSets.map { it.weightKg })
        workout.exercises.single().plannedSets.first().weightKg = 90.0
        assertEquals(60.0, saved.exercises.single().plannedSets.first().weightKg, 0.0)
    }

    @Test
    fun emptyWorkoutCopiesLoggedSetsWithoutRestOverride() {
        val data = data(routine())
        val item = data.lastKnownExercise(catalogId("bench"))!!
        assertNull(item.restSecondsOverride)
        assertEquals(2, item.plannedSets.size)
        assertEquals(listOf(SetType.WARMUP, SetType.FAILURE), item.plannedSets.map { it.type })
        assertEquals(listOf(20.0, 80.0), item.plannedSets.map { it.weightKg })
        assertEquals(listOf(12, 6), item.plannedSets.map { it.reps })
        assertTrue(item.plannedSets.all { it.side == Side.LEFT })
        assertTrue(item.sets.isEmpty())
        assertNull(item.sourceRoutineExerciseId)
        item.plannedSets.first().weightKg = 100.0
        assertEquals(20.0, data.history.single().exercises.single().sets.first().weightKg, 0.0)
    }

    @Test
    fun emptyWorkoutDoesNotCopyPreviousInheritedRest() {
        val data = data(routine())
        data.history.single().defaultRestSeconds = 75
        data.history.single().exercises.single().restSecondsOverride = null
        assertNull(data.lastKnownExercise(catalogId("bench"))!!.restSecondsOverride)
    }

    @Test
    fun emptyWorkoutDoesNotCopyRestFromOpenWorkoutHistory() {
        val data = data(routine())
        data.history[0] = data.history[0].copy(sourceRoutine = null)
        for (rest in listOf(45, 0, null)) {
            data.history.single().exercises.single().restSecondsOverride = rest
            assertNull(data.lastKnownExercise(catalogId("bench"))!!.restSecondsOverride)
        }
    }

    @Test
    fun routineExerciseCopiesPreviousEffectiveRest() {
        val saved = routine()
        val data = data(saved)
        assertEquals(
            45,
            data.lastKnownExercise(catalogId("bench"), copyRest = true)!!.restSecondsOverride,
        )
        data.history.single().defaultRestSeconds = 75
        data.history.single().exercises.single().restSecondsOverride = null
        assertEquals(
            75,
            data.lastKnownExercise(catalogId("bench"), copyRest = true)!!.restSecondsOverride,
        )
    }

    @Test
    fun notesUseSavedRoutineUntilMatchingHistoryIsAvailable() {
        val saved = routine()
        saved.exercises.single().note = "Keep elbows tucked"
        val data = AppData(routines = mutableListOf(saved))
        assertEquals("Keep elbows tucked", data.workoutFromRoutine(saved).exercises.single().note)
        val previous =
            WorkoutSession(
                name = "Open",
                completedAt = 200,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench"),
                            note = "Pause at the bottom",
                            sets =
                                mutableListOf(
                                    LoggedSet(type = SetType.NORMAL, weightKg = 70.0, reps = 8)
                                ),
                        )
                    ),
            )
        data.history.add(previous)
        assertEquals("", data.lastKnownExercise(catalogId("bench"))!!.note)
        assertEquals(
            "Pause at the bottom",
            data.lastKnownExercise(catalogId("bench"))!!.previousNote,
        )
        val workout = data.workoutFromRoutine(saved)
        assertEquals("", workout.exercises.single().note)
        assertEquals("Pause at the bottom", workout.exercises.single().previousNote)
        assertEquals("Pause at the bottom", workout.toRoutine().exercises.single().note)
        assertNull(workout.routineChanges(data.routines))
        assertEquals("Keep elbows tucked", saved.exercises.single().note)
        previous.exercises.single().note = ""
        assertEquals("", data.workoutFromRoutine(saved).exercises.single().note)
        assertEquals("", data.workoutFromRoutine(saved).exercises.single().previousNote)
    }

    @Test
    fun noteEditsCanUpdateRoutineAndHistoryCanBecomeRoutineWithoutLosingNotes() {
        val saved = routine()
        saved.exercises.single().note = "Old cue"
        val data = AppData(routines = mutableListOf(saved))
        val workout = data.workoutFromRoutine(saved)
        workout.exercises.single().note = "New cue\nSlow descent"
        val changes = workout.routineChanges(data.routines)!!
        changes.apply(updateSets = false, includeAdded = false)
        assertEquals("Old cue", saved.exercises.single().note)
        changes.apply(updateSets = true, includeAdded = false)
        assertEquals("New cue\nSlow descent", saved.exercises.single().note)
        assertEquals("New cue\nSlow descent", workout.toRoutine().exercises.single().note)
        val added = WorkoutExercise(exerciseId = catalogId("plank"), note = "Brace core")
        workout.exercises.add(added)
        workout.routineChanges(data.routines)!!.apply(updateSets = false, includeAdded = true)
        assertEquals("Brace core", saved.exercises.last().note)
    }

    @Test
    fun decliningBothChangesKeepsTheOriginalRoutine() =
        checkRoutineChanges(updateSets = false, includeAdded = false)

    @Test
    fun updatingSetsAloneKeepsTheOriginalExerciseList() =
        checkRoutineChanges(updateSets = true, includeAdded = false)

    @Test
    fun addingExercisesAloneKeepsExistingSets() =
        checkRoutineChanges(updateSets = false, includeAdded = true)

    @Test
    fun acceptingBothChangesPreservesUnchangedRows() =
        checkRoutineChanges(updateSets = true, includeAdded = true)

    private fun checkRoutineChanges(updateSets: Boolean, includeAdded: Boolean) {
        val saved = routine()
        saved.exercises.add(
            RoutineExercise(
                exerciseId = catalogId("bench"),
                plannedSets = mutableListOf(PlannedSet(weightKg = 30.0)),
            )
        )
        val data = data(saved)
        val workout = data.workoutFromRoutine(saved)
        val trained = workout.exercises.first()
        trained.plannedSets.first().weightKg = 85.0
        trained.plannedSets.add(PlannedSet(weightKg = 85.0, reps = 7))
        val added =
            WorkoutExercise(
                exerciseId = catalogId("plank"),
                restSecondsOverride = 15,
                plannedSets = mutableListOf(PlannedSet(holdSeconds = 45, actualHoldSeconds = 12)),
            )
        workout.exercises.add(added)
        val changes = workout.routineChanges(data.routines)!!
        assertEquals(1, changes.changed.size)
        assertEquals(listOf(added), changes.added)
        changes.apply(updateSets, includeAdded)
        val sets = saved.exercises.first().plannedSets
        assertEquals(if (updateSets) 4 else 3, sets.size)
        assertEquals(if (updateSets) 85.0 else 60.0, sets.first().weightKg, 0.0)
        assertEquals(if (updateSets) 85.0 else 60.0, sets.last().weightKg, 0.0)
        assertEquals(30.0, saved.exercises[1].plannedSets.single().weightKg, 0.0)
        assertEquals(if (includeAdded) 3 else 2, saved.exercises.size)
        if (!includeAdded) {
            assertNull(added.sourceRoutineExerciseId)
            return
        }
        assertEquals(catalogId("plank"), saved.exercises.last().exerciseId)
        assertEquals(45, saved.exercises.last().plannedSets.single().holdSeconds)
        assertNull(saved.exercises.last().plannedSets.single().actualHoldSeconds)
        assertEquals(saved.exercises.last().id, added.sourceRoutineExerciseId)
    }

    @Test
    fun declinedChangesAndDeletedSourceNeverAlterRoutine() {
        val saved = routine()
        val data = data(saved)
        val workout = data.workoutFromRoutine(saved)
        workout.exercises.single().plannedSets.clear()
        val changes = workout.routineChanges(data.routines)!!
        changes.apply(updateSets = false, includeAdded = false)
        assertEquals(3, saved.exercises.single().plannedSets.size)
        data.routines.clear()
        assertNull(workout.routineChanges(data.routines))
    }

    @Test
    fun resumedWorkoutUsesFreshBaselineAndDoesNotAskAgainAboutOldEdits() {
        val saved = routine()
        val data = data(saved)
        val workout = data.workoutFromRoutine(saved)
        workout.exercises.single().plannedSets.first().weightKg = 85.0
        workout.finish()
        data.history.add(workout)
        val resumed = data.resumeWorkout(workout.id)!!
        assertNull(resumed.routineChanges(data.routines))
        resumed.exercises.single().plannedSets.first().weightKg = 90.0
        assertNotNull(resumed.routineChanges(data.routines))
    }
}
