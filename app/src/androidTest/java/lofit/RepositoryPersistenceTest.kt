package lofit

import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepositoryPersistenceTest {
    private val context = RepositoryTestContext("repository-persistence")
    private val backupKey = "state-before-migration-v4"

    @Before
    fun clearData() {
        context.clearRepositoryTestData()
    }

    @Test
    fun sensorBatchesSurviveRestartAndUseOnlyWorkoutIntervals() {
        val sensor = HeartRateSensor("00:11:22:33:44:55", "Chest strap", true)
        val active = WorkoutSession(name = "Intervals", startedAt = 1000)
        val repo = LofitRepository(context)
        repo.data.activeWorkout = active
        repo.data.heartRateSensor = sensor
        repo.save()
        val live = LiveHeartRate(repo::saveHeartRates)
        live.record(active.id, 100, 1100, 0)
        live.record(active.id, 120, 1200, 100)
        live.tick(15_000)
        repo.flushPendingSave()
        val restarted = LofitRepository(context)
        assertEquals(sensor, restarted.data.heartRateSensor)
        val workout = restarted.data.activeWorkout!!
        workout.finish(1300)
        workout.intervals.add(WorkoutInterval(2000, 2500))
        restarted.saveHeartRates(
            workout.id,
            listOf(HeartRateReading(1500, 190), HeartRateReading(2100, 140)),
        )
        restarted.finishSensorHeartRate(workout)
        restarted.data.activeWorkout = null
        restarted.data.history.add(workout)
        restarted.saveWorkoutChange()
        val loaded = LofitRepository(context)
        val saved = loaded.data.history.single()
        assertTrue(saved.hasSensorHeartRate)
        assertEquals(120.0, saved.averageHeartRateBpm!!, 0.0)
        assertEquals(mapOf(100 to 100L, 120 to 100L, 140 to 400L), saved.heartRateMillisByBpm)
        assertEquals(
            listOf(100, 120, 140),
            loaded.sensorSamples(saved).workoutReadings().map { it.bpm },
        )
        val update = HistoryHealthUpdate(loaded.data.history)
        assertTrue(update.heartRates.isEmpty())
        assertNull(update.lastHeartRateTime)
        assertEquals(listOf(saved), update.weights)
    }

    @Test
    fun consecutiveEqualReadingsShareARowWithinEachBatchAndRestoreEverySample() {
        val repo = LofitRepository(context)
        val workout = WorkoutSession(name = "Steady", startedAt = 1000, completedAt = 17_000)
        val live = LiveHeartRate(repo::saveHeartRates)
        val expected =
            List(16) { index ->
                HeartRateReading(1000L + index * 1000, if (index == 5) 130 else 100)
            }
        expected.forEach { live.record(workout.id, it.bpm, it.time, it.time - 1000) }
        live.disconnect()
        repo.flushPendingSave()
        WorkoutStore(context).use { store ->
            store.readableDatabase
                .rawQuery("SELECT * FROM workout_heart_rates ORDER BY time", null)
                .use { rows ->
                    assertEquals(listOf("workout_id", "time", "bpm"), rows.columnNames.toList())
                    val stored = buildList {
                        while (rows.moveToNext()) add(
                            HeartRateReading(rows.getLong(1), rows.getInt(2))
                        )
                    }
                    assertEquals(
                        listOf(expected[0], expected[5], expected[6], expected[15]),
                        stored,
                    )
                }
        }
        val samples = LofitRepository(context).sensorSamples(workout)
        assertEquals(expected, samples.workoutReadings())
        assertEquals(1, samples.graphPoints().count { it.startsSegment })
        assertEquals(101.875, samples.summary().average!!, 0.0)
        assertEquals(mapOf(100 to 15_000L, 130 to 1000L), samples.summary().millisByBpm)
    }

    @Test
    fun trimmingWorkoutStartKeepsTheBpmAlreadyInEffect() {
        val workout = WorkoutSession(name = "Trimmed", startedAt = 5000, completedAt = 9000)
        WorkoutStore(context).use { store ->
            store.saveHeartRates(
                workout.id,
                listOf(
                    HeartRateReading(1000, 71),
                    HeartRateReading(2000, 62),
                    HeartRateReading(8000, 71),
                ),
            )
            val readings = store.sensorSamples(workout).workoutReadings()
            assertEquals(5000L, readings.first().time)
            assertEquals(listOf(62, 62, 62, 71), readings.map { it.bpm })
        }
    }

    @Test
    fun upgradingVersionNineAddsSensorStorageAndDiscardClearsPendingWrites() {
        val repo = LofitRepository(context)
        val workout = WorkoutSession(name = "Discard", startedAt = 100)
        repo.data.activeWorkout = workout
        repo.save()
        WorkoutStore(context).use {
            it.writableDatabase.execSQL("DROP TABLE workout_heart_rates")
            it.writableDatabase.version = 9
        }
        val upgraded = LofitRepository(context)
        assertEquals(workout.id, upgraded.data.activeWorkout!!.id)
        upgraded.saveHeartRates(workout.id, listOf(HeartRateReading(150, 88)))
        workout.finish(200)
        assertTrue(upgraded.sensorSamples(workout).hasSamples)
        upgraded.saveHeartRates(workout.id, listOf(HeartRateReading(175, 99)))
        upgraded.data.activeWorkout = null
        upgraded.saveDiscardedWorkout(workout.id)
        assertFalse(upgraded.sensorSamples(workout).hasSamples)
        assertNull(LofitRepository(context).data.activeWorkout)
    }

    @Test
    fun workoutNotesPersistInActiveWorkoutAndHistoryAndDefaultEmptyForOlderData() {
        val repository = LofitRepository(context)
        val note = "Felt strong\nRest more next time"
        val workout = WorkoutSession(name = "Strength", note = note)
        repository.data.activeWorkout = workout
        repository.data.history.add(
            workout.copy(intervals = mutableListOf(WorkoutInterval(100, 200)))
        )
        repository.save()
        repository.saveHistory()

        val loaded = LofitRepository(context).data
        assertEquals(note, loaded.activeWorkout!!.note)
        assertEquals(note, loaded.history.single().note)

        val root = JSONObject(stored())
        root.getJSONObject("activeWorkout").remove("note")
        store(root.toString())
        val history = context.readRepositoryHistory()
        history.getJSONObject(0).remove("note")
        context.writeRepositoryHistory(history)
        val legacy = LofitRepository(context).data
        assertEquals("", legacy.activeWorkout!!.note)
        assertEquals("", legacy.history.single().note)
    }

    @Test
    fun upgradeAndLegacyImportDeleteOnlyCardioRecords() {
        val repo = LofitRepository(context)
        val run =
            Exercise(
                newId(),
                "Run",
                ExerciseType.TIMED,
                false,
                "",
                "",
                custom = true,
                cardio = true,
            )
        val plank = repo.data.exercises.single { it.id == catalogId("plank") }
        repo.data.exercises.add(run)
        val workout = WorkoutSession(name = "Mixed", startedAt = 100, completedAt = 200)
        for (movement in listOf(run, plank)) {
            val set = LoggedSet(type = SetType.NORMAL, weightKg = 0.0, holdSeconds = 60)
            workout.exercises.add(
                WorkoutExercise(exerciseId = movement.id, sets = mutableListOf(set))
            )
            repo.data.exerciseRecords[movement.id] =
                mutableListOf(ExerciseRecord(movement, set.copy(), null))
        }
        repo.data.history.add(workout)
        repo.saveWorkoutChange()
        val state = context.readRepositoryStateText()
        val history = context.readRepositoryHistory().toString()
        assertEquals(2, JSONObject(state).getJSONObject("exerciseRecords").length())

        fun assertMigrated() {
            val data = LofitRepository(context).data
            assertEquals(setOf(plank.id), data.exerciseRecords.keys)
            assertEquals(workout.exercises, data.history.single().exercises)
            val stored = context.readRepositoryState()!!.getJSONObject("exerciseRecords")
            assertEquals(setOf(plank.id.toString()), stored.keys().asSequence().toSet())
        }

        WorkoutStore(context).use { it.writableDatabase.version = 11 }
        assertMigrated()
        context.seedLegacyRepository(state, history)
        assertMigrated()
    }

    @Test
    fun singleLegGluteBridgeKeepsOldRepRecordAfterAddingWeight() {
        val repo = LofitRepository(context)
        val id = catalogId("single-leg-glute-bridge")
        val bridge = repo.data.exercises.single { it.id == id }
        val reps = LoggedSet(type = SetType.NORMAL, weightKg = 0.0, reps = 15)
        repo.data.exerciseRecords[id] =
            mutableListOf(ExerciseRecord(bridge.copy(weighted = false), reps, null))
        repo.saveWorkoutChange()

        val loaded = LofitRepository(context)
        val weighted = LoggedSet(type = SetType.NORMAL, weightKg = 10.0, reps = 8)
        val item = WorkoutExercise(exerciseId = id, sets = mutableListOf(weighted))
        loaded.data.recordWorkout(WorkoutSession(name = "Bridges", exercises = mutableListOf(item)))
        loaded.saveWorkoutChange()

        val record = LofitRepository(context).data.exerciseRecords.getValue(id).last()
        assertEquals(reps, record.bodyweightRepsSet)
        assertEquals(weighted, record.set)
        assertEquals(weighted, record.volumeSet)
    }

    @Test
    fun recordsAndWorkoutsOmitEmptyLoggedSetFieldsAndRestoreDefaults() {
        val repo = LofitRepository(context)
        val exercise = repo.data.exercises.single { it.id == catalogId("bench-press") }
        val plan = PlannedSet(reps = 0, holdSeconds = 0)
        val bodyweight = LoggedSet(type = SetType.NORMAL, weightKg = 0.0, reps = 9, completedAt = 0)
        val timed =
            LoggedSet(
                type = SetType.WARMUP,
                weightKg = -2.5,
                holdSeconds = 12,
                side = Side.LEFT,
                completedAt = 100,
                plannedSetId = plan.id,
            )
        val item =
            WorkoutExercise(
                exerciseId = exercise.id,
                plannedSets = mutableListOf(plan),
                sets = mutableListOf(bodyweight, timed),
            )
        repo.data.activeWorkout = WorkoutSession(name = "Active", exercises = mutableListOf(item))
        repo.data.history.add(
            WorkoutSession(
                name = "Done",
                startedAt = 0,
                completedAt = 200,
                exercises = mutableListOf(item),
            )
        )
        repo.data.exerciseRecords[exercise.id] =
            mutableListOf(
                ExerciseRecord(exercise, bodyweight, null),
                ExerciseRecord(exercise, timed, timed, bodyweight),
            )
        repo.saveWorkoutChange()

        val state = checkNotNull(context.readRepositoryState())
        val records = state.getJSONObject("exerciseRecords").getJSONArray(exercise.id.toString())
        val first = records.getJSONObject(0)
        val second = records.getJSONObject(1)
        assertEquals(setOf("set"), first.keys().asSequence().toSet())
        val reps = first.getJSONObject("set")
        val hold = second.getJSONObject("set")
        assertEquals(setOf("id", "type", "side", "reps"), reps.keys().asSequence().toSet())
        assertFalse(hold.has("reps"))
        assertEquals(hold.toString(), second.getJSONObject("volumeSet").toString())
        assertEquals(reps.toString(), second.getJSONObject("bodyweightRepsSet").toString())
        for (workout in
            listOf(
                state.getJSONObject("activeWorkout"),
                context.readRepositoryHistory().getJSONObject(0),
            )) {
            val saved = workout.getJSONArray("exercises").getJSONObject(0)
            assertEquals(reps.toString(), saved.getJSONArray("sets").getJSONObject(0).toString())
            assertEquals(hold.toString(), saved.getJSONArray("sets").getJSONObject(1).toString())
            assertEquals(0, saved.getJSONArray("plannedSets").getJSONObject(0).getInt("reps"))
        }

        val restored = LofitRepository(context).data
        assertEquals(item.sets, restored.activeWorkout!!.exercises.single().sets)
        assertEquals(item.sets, restored.history.single().exercises.single().sets)
        assertEquals(repo.data.exerciseRecords, restored.exerciseRecords)
    }

    @Test
    fun activeWorkoutRecoversSetTimesFromOlderData() {
        val repository = LofitRepository(context)
        val item = WorkoutExercise(exerciseId = catalogId("bench-press"))
        val workout =
            WorkoutSession(name = "Strength", startedAt = 100_000, exercises = mutableListOf(item))
        val first =
            LoggedSet(type = SetType.NORMAL, weightKg = 60.0, reps = 8, completedAt = 300_000)
        workout.addLoggedSet(item, first)
        workout.addLoggedSet(item, first.copy(id = catalogId("second"), completedAt = 400_000))
        repository.data.activeWorkout = workout
        repository.save()

        val root = JSONObject(stored())
        root.getJSONObject("activeWorkout").apply {
            remove("firstSetLoggedTime")
            remove("lastSetLoggedTime")
        }
        store(root.toString())

        val loaded = LofitRepository(context).data.activeWorkout!!
        loaded.finish(500_000)
        assertEquals(300_000L, loaded.firstSetLoggedTime)
        assertEquals(400_000L, loaded.lastSetLoggedTime)
        assertEquals(listOf(WorkoutInterval(180_000, 400_000)), loaded.intervals)
    }

    @Test
    fun firstTimedSetDurationSurvivesReloadAndSetRemoval() {
        val repository = LofitRepository(context)
        val item = WorkoutExercise(exerciseId = catalogId("plank"))
        val workout =
            WorkoutSession(name = "Plank", startedAt = 100_000, exercises = mutableListOf(item))
        workout.addLoggedSet(
            item,
            LoggedSet(
                type = SetType.NORMAL,
                weightKg = 0.0,
                holdSeconds = 300,
                completedAt = 500_000,
            ),
        )
        repository.data.activeWorkout = workout
        repository.save()

        val legacy = JSONObject(stored())
        legacy.getJSONObject("activeWorkout").remove("firstSetHoldSeconds")
        store(legacy.toString())
        val reloaded = LofitRepository(context)
        reloaded.data.activeWorkout!!.exercises.single().sets.clear()
        reloaded.save()

        val loaded = LofitRepository(context).data.activeWorkout!!
        loaded.finish(600_000)
        assertEquals(WorkoutInterval(200_000, 500_000), loaded.intervals.single())
    }

    @Test
    fun cardioPersistsAndDefaultsOffForExistingExercises() {
        val repository = LofitRepository(context)
        val bundledCardio = DefaultData.exercises().filter { it.cardio }.map { it.id }.toSet()
        fun checkBundledCardio(data: AppData) {
            assertEquals(
                bundledCardio,
                data.exercises.filter { !it.custom && it.cardio }.map { it.id }.toSet(),
            )
        }
        checkBundledCardio(repository.data)
        val exercise =
            repository.data.exercises
                .first()
                .copy(id = catalogId("custom-cardio"), custom = true, cardio = true)
        repository.data.exercises.add(exercise)
        repository.save()
        val loaded = LofitRepository(context)
        assertEquals(exercise, loaded.data.exercises.single { it.id == exercise.id })
        checkBundledCardio(loaded.data)

        loaded.data.exercises.single { it.id == exercise.id }.cardio = false
        loaded.save()
        assertEquals(
            exercise.copy(cardio = false),
            LofitRepository(context).data.exercises.single { it.id == exercise.id },
        )

        val root = JSONObject(stored())
        val exercises = root.getJSONArray("exercises")
        for (index in 0 until exercises.length()) exercises.getJSONObject(index).remove("cardio")
        store(root.toString())
        val legacy = LofitRepository(context).data
        checkBundledCardio(legacy)
        assertEquals(
            exercise.copy(cardio = false),
            legacy.exercises.single { it.id == exercise.id },
        )
    }

    @Test
    fun cardioAutoStartPersistsAcrossPlansAndHistoryAndDefaultsOnForOlderData() {
        val repository = LofitRepository(context)
        val routine = Routine(name = "Cardio", autoStartCardio = false)
        val workout = repository.data.workoutFromRoutine(routine)
        repository.data.routines.add(routine)
        repository.data.activeWorkout = workout
        repository.data.history.add(
            workout.copy(intervals = mutableListOf(WorkoutInterval(100, 200)))
        )
        repository.save()
        repository.saveHistory()
        val loaded = LofitRepository(context).data
        assertFalse(loaded.routines.single().autoStartCardio)
        assertFalse(loaded.activeWorkout!!.autoStartCardio)
        assertFalse(loaded.activeWorkout!!.sourceRoutine!!.autoStartCardio)
        assertFalse(loaded.history.single().autoStartCardio)
        val root = JSONObject(stored())
        root.getJSONArray("routines").getJSONObject(0).remove("autoStartCardio")
        root.getJSONObject("activeWorkout").apply {
            remove("autoStartCardio")
            getJSONObject("sourceRoutine").remove("autoStartCardio")
        }
        store(root.toString())
        val legacy = LofitRepository(context).data
        assertTrue(legacy.routines.single().autoStartCardio)
        assertTrue(legacy.activeWorkout!!.autoStartCardio)
        assertTrue(legacy.activeWorkout!!.sourceRoutine!!.autoStartCardio)
    }

    @Test
    fun pairedRestPersistsAndDefaultsOffForOldPlans() {
        val repository = LofitRepository(context)
        val item =
            WorkoutExercise(exerciseId = catalogId("pistol-squat"), pauseEverySecondSet = true)
        val workout = WorkoutSession(name = "Legs", exercises = mutableListOf(item))
        repository.data.activeWorkout = workout
        repository.data.routines.add(workout.toRoutine())
        repository.save()
        val loaded = LofitRepository(context)
        assertTrue(loaded.data.activeWorkout!!.exercises.single().pauseEverySecondSet)
        assertTrue(loaded.data.routines.single().exercises.single().pauseEverySecondSet)
        val root = JSONObject(stored())
        root
            .getJSONObject("activeWorkout")
            .getJSONArray("exercises")
            .getJSONObject(0)
            .remove("pauseEverySecondSet")
        root
            .getJSONArray("routines")
            .getJSONObject(0)
            .getJSONArray("exercises")
            .getJSONObject(0)
            .remove("pauseEverySecondSet")
        store(root.toString())
        val old = LofitRepository(context)
        assertFalse(old.data.activeWorkout!!.exercises.single().pauseEverySecondSet)
        assertFalse(old.data.routines.single().exercises.single().pauseEverySecondSet)
    }

    @Test
    fun exerciseOptionsPersistInPlansButAreOmittedFromHistory() {
        val repository = LofitRepository(context)
        val item =
            WorkoutExercise(
                exerciseId = catalogId("pistol-squat"),
                manualMeasurement = true,
                pauseEverySecondSet = true,
            )
        val routine = WorkoutSession(name = "Legs", exercises = mutableListOf(item)).toRoutine()
        val workout =
            WorkoutSession(
                name = "Legs",
                exercises = mutableListOf(item),
                sourceRoutine = routine,
            )
        repository.data.routines.add(routine)
        repository.data.activeWorkout = workout
        repository.data.history.add(
            workout.copy(intervals = mutableListOf(WorkoutInterval(startedAt = 100, endedAt = 200)))
        )
        repository.save()
        repository.saveHistory()

        val history = context.readRepositoryHistory().getJSONObject(0)
        listOf(history, history.getJSONObject("sourceRoutine")).forEach { saved ->
            val exercise = saved.getJSONArray("exercises").getJSONObject(0)
            assertFalse(exercise.has("manualMeasurement"))
            assertFalse(exercise.has("pauseEverySecondSet"))
        }

        val loaded = LofitRepository(context).data
        assertTrue(loaded.activeWorkout!!.exercises.single().manualMeasurement)
        assertTrue(loaded.activeWorkout!!.exercises.single().pauseEverySecondSet)
        assertTrue(loaded.activeWorkout!!.sourceRoutine!!.exercises.single().manualMeasurement)
        assertTrue(loaded.activeWorkout!!.sourceRoutine!!.exercises.single().pauseEverySecondSet)
        assertTrue(loaded.routines.single().exercises.single().manualMeasurement)
        assertTrue(loaded.routines.single().exercises.single().pauseEverySecondSet)
        assertFalse(loaded.history.single().exercises.single().manualMeasurement)
        assertFalse(loaded.history.single().exercises.single().pauseEverySecondSet)
        assertFalse(loaded.history.single().sourceRoutine!!.exercises.single().manualMeasurement)
        assertFalse(loaded.history.single().sourceRoutine!!.exercises.single().pauseEverySecondSet)
    }

    @Test
    fun homeTiles_defaultToFourAndPreserveSavedSelections() {
        val defaults =
            listOf(HomeTile.ROUTINES, HomeTile.MEAL_TRACKING, HomeTile.INSIGHTS, HomeTile.HISTORY)
        val repository = LofitRepository(context)
        assertEquals(defaults, repository.data.homeTiles)
        val saved = listOf(HomeTile.ROUTINES, HomeTile.MEAL_TRACKING)
        repository.data.homeTiles = saved
        repository.save()
        assertEquals(saved, LofitRepository(context).data.homeTiles)
        val root = JSONObject(stored())
        root.remove("homeTiles")
        store(root.toString())
        assertEquals(defaults, LofitRepository(context).data.homeTiles)
        val names =
            listOf(
                "HISTORY",
                "UNKNOWN",
                "HISTORY",
                "INSIGHTS",
                "RECORDS",
                "ROUTINES",
                "MEAL_TRACKING",
            )
        root.put("homeTiles", JSONArray(names))
        store(root.toString())
        assertEquals(
            listOf(HomeTile.HISTORY, HomeTile.INSIGHTS, HomeTile.RECORDS, HomeTile.ROUTINES),
            LofitRepository(context).data.homeTiles,
        )
    }

    @Test
    fun insightCardsOnlyHideSavedNamesAndDefaultToAllVisible() {
        val repository = LofitRepository(context)
        assertTrue(repository.data.hiddenInsightCards.isEmpty())
        val hidden = setOf(InsightCard.CARDIO, InsightCard.STRENGTH_RHYTHM)
        repository.data.hiddenInsightCards = hidden
        repository.save()
        assertEquals(hidden, LofitRepository(context).data.hiddenInsightCards)

        val root = JSONObject(stored())
        root.put("hiddenInsightCards", JSONArray(listOf("CARDIO", "UNKNOWN", "CARDIO")))
        store(root.toString())
        assertEquals(setOf(InsightCard.CARDIO), LofitRepository(context).data.hiddenInsightCards)
        root.put("hiddenInsightCards", JSONArray())
        store(root.toString())
        assertTrue(LofitRepository(context).data.hiddenInsightCards.isEmpty())
        root.remove("hiddenInsightCards")
        store(root.toString())
        assertTrue(LofitRepository(context).data.hiddenInsightCards.isEmpty())
    }

    @Test
    fun cardioGoalsDefaultForNewAndLegacyDataAndStayClearedAfterSave() {
        val defaults = mapOf(2 to 150, 4 to 75)
        val repository = LofitRepository(context)
        assertEquals(defaults, repository.data.weeklyCardioGoals)
        repository.data.weeklyCardioGoals = emptyMap()
        repository.save()
        assertTrue(LofitRepository(context).data.weeklyCardioGoals.isEmpty())

        val root = JSONObject(stored())
        root.remove("weeklyCardioGoals")
        store(root.toString())
        assertEquals(defaults, LofitRepository(context).data.weeklyCardioGoals)
        root.put("weeklyCardioGoals", JSONObject())
        store(root.toString())
        assertEquals(defaults, LofitRepository(context).data.weeklyCardioGoals)
    }

    @Test
    fun bodyScaleRemembersModelAndLoadsEarlierXiaomiPairings() {
        val repo = LofitRepository(context)
        val pairing =
            PairedBodyScale(BodyScaleModel.XMTZC05HM, ScaleDevice("AA:BB:CC:DD:EE:FF", "MIBFS"))
        repo.data.bodyScale = pairing
        repo.save()
        val root = JSONObject(stored())
        val scale = root.getJSONObject("bodyScale")
        assertEquals("XMTZC05HM", scale.getString("model"))
        scale.remove("model")
        store(root.toString())
        assertEquals(pairing, LofitRepository(context).data.bodyScale)
        scale.put("model", "unknown")
        store(root.toString())
        assertNull(LofitRepository(context).data.bodyScale)
    }

    @Test
    fun craneScaleSelectionIsOptionalPersistsAndResets() {
        val repository = LofitRepository(context)
        assertNull(repository.data.craneScale)
        val scale = CraneScaleDevice("AA:BB:CC:DD:EE:FF", "IF_B7")
        repository.data.craneScale = scale
        repository.save()
        assertEquals(scale, LofitRepository(context).data.craneScale)
        val root = JSONObject(stored()).apply { remove("craneScale") }
        store(root.toString())
        assertNull(LofitRepository(context).data.craneScale)
        root.put("craneScale", JSONObject().put("address", "bad address").put("name", "IF_B7"))
        store(root.toString())
        assertNull(LofitRepository(context).data.craneScale)
        repository.reset()
        assertNull(LofitRepository(context).data.craneScale)
    }

    @Test
    fun onboarding_oldDataKeepsWorkoutsAndHealthChoiceAndNewChoicesPersist() {
        val repository = LofitRepository(context)
        repository.data.history.add(WorkoutSession(name = "Existing workout", completedAt = 200))
        repository.data.bodyMetricsEnabled = true
        repository.saveHistory()
        repository.save()
        val root =
            JSONObject(stored()).apply {
                remove("biologicalGender")
                remove("onboardingComplete")
            }
        store(root.toString())

        val loaded = LofitRepository(context)
        assertFalse(loaded.data.onboardingComplete)
        assertEquals(BiologicalGender.MALE, loaded.data.biologicalGender)
        assertEquals(true, loaded.data.bodyMetricsEnabled)
        assertEquals("Existing workout", loaded.data.history.single().name)
        loaded.data.biologicalGender = BiologicalGender.FEMALE
        loaded.data.onboardingComplete = true
        loaded.save()

        val restarted = LofitRepository(context)
        assertTrue(restarted.data.onboardingComplete)
        assertEquals(BiologicalGender.FEMALE, restarted.data.biologicalGender)
        assertEquals(true, restarted.data.bodyMetricsEnabled)
        assertEquals("Existing workout", restarted.data.history.single().name)
    }

    @Test
    fun bodyMetricsConsent_remembersAllChoicesAndDefaultsToUndecidedForOldData() {
        listOf(null, false, true).forEach { choice ->
            val repository = LofitRepository(context)
            repository.data.bodyMetricsEnabled = choice
            repository.save()
            assertEquals(choice, LofitRepository(context).data.bodyMetricsEnabled)
        }
        val root = JSONObject(stored()).apply { remove("bodyMetricsEnabled") }
        store(root.toString())
        assertNull(LofitRepository(context).data.bodyMetricsEnabled)
    }

    @Test
    fun workoutVoiceChoicePersistsAndNewWorkoutsDefaultOff() {
        val repository = LofitRepository(context)
        repository.data.activeWorkout = WorkoutSession(name = "Workout")
        assertFalse(repository.data.activeWorkout!!.voiceCommandsEnabled)
        for (enabled in listOf(true, false, true)) {
            repository.data.activeWorkout!!.voiceCommandsEnabled = enabled
            repository.save()
            val loaded = LofitRepository(context).data
            assertEquals(enabled, loaded.activeWorkout!!.voiceCommandsEnabled)
            assertFalse(
                loaded.workoutFromRoutine(loaded.activeWorkout!!.toRoutine()).voiceCommandsEnabled
            )
            assertFalse(JSONObject(stored()).has("voiceCommandsEnabled"))
        }
    }

    @Test
    fun legacyVoiceSettingsKeepMutedWorkoutsOffAndAreRemovedOnSave() {
        val repository = LofitRepository(context)
        repository.data.onboardingComplete = true
        repository.data.activeWorkout = WorkoutSession(name = "Existing workout")
        repository.save()
        val saved = stored()
        for (globalEnabled in listOf(false, true)) {
            for (workoutEnabled in listOf(null, false, true)) {
                val root = JSONObject(saved).apply { put("voiceCommandsEnabled", globalEnabled) }
                root.getJSONObject("activeWorkout").apply {
                    if (workoutEnabled == null) remove("voiceCommandsEnabled")
                    else put("voiceCommandsEnabled", workoutEnabled)
                }
                store(root.toString())
                val loaded = LofitRepository(context)
                val expected = globalEnabled && workoutEnabled == true
                assertEquals(expected, loaded.data.activeWorkout!!.voiceCommandsEnabled)
                assertTrue(loaded.data.onboardingComplete)
                assertEquals("Existing workout", loaded.data.activeWorkout!!.name)
                loaded.save()
                assertFalse(JSONObject(stored()).has("voiceCommandsEnabled"))
                assertEquals(
                    expected,
                    LofitRepository(context).data.activeWorkout!!.voiceCommandsEnabled,
                )
            }
        }
        val root = JSONObject(saved)
        root.getJSONObject("activeWorkout").remove("voiceCommandsEnabled")
        store(root.toString())
        assertFalse(LofitRepository(context).data.activeWorkout!!.voiceCommandsEnabled)
    }

    @Test
    fun bodyWeight_survivesRestartFinishAndResume() {
        val repository = LofitRepository(context)
        val active = WorkoutSession(name = "Weighted")
        repository.data.activeWorkout = active
        repository.saveBodyWeight(active, 72.25)
        val restarted = LofitRepository(context)
        assertEquals(
            BodyWeightMeasurement(active.startedAt, 72.25),
            restarted.latestBodyWeight(),
        )
        val state = JSONObject(stored())
        assertFalse(state.has("latestBodyWeight"))
        assertEquals(72.25, state.getJSONObject("activeWorkout").getDouble("bodyWeightKg"), 0.0)
        val workout = restarted.data.activeWorkout!!
        assertEquals(72.25, workout.bodyWeightKg!!, 0.0)
        workout.finish()
        restarted.data.activeWorkout = null
        restarted.data.history.add(workout)
        restarted.saveHistory()
        restarted.save()

        val saved = LofitRepository(context)
        assertEquals(72.25, saved.data.history.single().bodyWeightKg!!, 0.0)
        assertEquals(72.25, saved.data.resumeWorkout(workout.id)!!.bodyWeightKg!!, 0.0)
    }

    @Test
    fun bodyWeight_migratesOlderStateWithoutCacheAndUpsertsHistoryRefreshes() {
        val repository = LofitRepository(context)
        val newest = WorkoutSession(name = "Recent", startedAt = 300, bodyWeightKg = 60.0)
        val older = WorkoutSession(name = "Older", startedAt = 100, bodyWeightKg = 80.0)
        repository.data.history.addAll(listOf(newest, older))
        repository.data.activeWorkout = WorkoutSession(name = "Active", startedAt = 400)
        repository.saveHistory()
        repository.save()
        val history = context.readRepositoryHistory().toString()
        context.seedLegacyRepository(
            JSONObject(stored()).put("schemaVersion", 5).toString(),
            history,
        )

        val migrated = LofitRepository(context)
        assertEquals(BodyWeightMeasurement(300, 60.0), migrated.latestBodyWeight())
        assertFalse(JSONObject(stored()).has("latestBodyWeight"))
        assertEquals(history, context.readRepositoryHistory().toString())
        assertEquals(
            listOf(BodyWeightMeasurement(100, 80.0), BodyWeightMeasurement(300, 60.0)),
            bodyWeightReadings(),
        )
        migrated.saveBodyWeight(migrated.data.history.last(), 79.0)
        assertEquals(BodyWeightMeasurement(300, 60.0), migrated.latestBodyWeight())
        migrated.saveBodyWeight(migrated.data.history.first(), 60.25)
        assertEquals(
            listOf(BodyWeightMeasurement(100, 79.0), BodyWeightMeasurement(300, 60.25)),
            bodyWeightReadings(),
        )
        assertEquals(60.25, LofitRepository(context).data.history.first().bodyWeightKg!!, 0.0)
        migrated.data.history.clear()
        migrated.saveHistory()
        assertEquals(
            BodyWeightMeasurement(300, 60.25),
            LofitRepository(context).latestBodyWeight(),
        )
    }

    @Test
    fun bodyWeight_migrationRetainsUnmatchedCacheAndCanRetryStateWrite() {
        val repository = LofitRepository(context)
        repository.data.activeWorkout =
            WorkoutSession(name = "Active", startedAt = 200, bodyWeightKg = 71.5)
        repository.save()
        val legacy =
            JSONObject(stored())
                .put("schemaVersion", 5)
                .put("latestBodyWeight", JSONObject().put("time", 300L).put("kilograms", 70.0))
                .put(
                    "bodyMeasurements",
                    org.json.JSONArray(
                        """[{"id":"waist","bodyPart":"WAIST","side":"BOTH","centimeters":81.25,"measuredAt":250}]"""
                    ),
                )
                .toString()
        context.seedLegacyRepository(legacy, "[]")
        context.blockRepositoryWrites("body_measurements").use {
            assertThrows(SQLiteConstraintException::class.java) { LofitRepository(context) }
            assertEquals(legacy, context.legacyRepositoryStateFile.readText())
            assertEquals("[]", context.legacyRepositoryHistoryFile.readText())
            assertNull(context.readRepositoryState())
            assertTrue(bodyWeightReadings().isEmpty())
        }

        val migrated = LofitRepository(context)
        assertEquals(7, JSONObject(stored()).getInt("schemaVersion"))
        assertFalse(context.legacyRepositoryStateFile.exists())
        assertFalse(context.legacyRepositoryHistoryFile.exists())
        assertFalse(JSONObject(stored()).has("latestBodyWeight"))
        assertFalse(JSONObject(stored()).has("bodyMeasurements"))
        assertEquals(
            listOf(
                BodyMeasurement(
                    migrated.bodyMeasurements().single().id,
                    BodyPart.WAIST,
                    centimeters = 81.25,
                    measuredAt = 250,
                )
            ),
            migrated.bodyMeasurements(),
        )
        assertEquals(71.5, migrated.data.activeWorkout!!.bodyWeightKg!!, 0.0)
        assertEquals(BodyWeightMeasurement(300, 70.0), migrated.latestBodyWeight())
        assertEquals(
            listOf(BodyWeightMeasurement(200, 71.5), BodyWeightMeasurement(300, 70.0)),
            bodyWeightReadings(),
        )

        migrated.reset()
        assertNull(LofitRepository(context).latestBodyWeight())
        assertTrue(LofitRepository(context).bodyMeasurements().isEmpty())
    }

    private fun bodyWeightReadings(): List<BodyWeightMeasurement> =
        BodyStore(context).use { store ->
            store.readableDatabase
                .rawQuery("SELECT time, kilograms FROM body_weights ORDER BY time, id", null)
                .use { rows ->
                    buildList {
                        while (rows.moveToNext()) add(
                            BodyWeightMeasurement(rows.getLong(0), rows.getDouble(1))
                        )
                    }
                }
        }

    @Test
    fun bodyWeight_roundsStoredAndExistingWorkoutsToTwoDecimalPlaces() {
        val repository = LofitRepository(context)
        repository.data.activeWorkout =
            WorkoutSession(name = "Active", bodyWeightKg = 64.020001002032)
        repository.data.history.add(WorkoutSession(name = "Past", bodyWeightKg = 72.255))
        repository.saveHistory()
        repository.save()

        val root = JSONObject(stored())
        assertEquals(64.02, root.getJSONObject("activeWorkout").getDouble("bodyWeightKg"), 0.0)
        val history = context.readRepositoryHistory()
        assertEquals(72.26, history.getJSONObject(0).getDouble("bodyWeightKg"), 0.0)

        root.getJSONObject("activeWorkout").put("bodyWeightKg", 64.020001002032)
        history.getJSONObject(0).put("bodyWeightKg", 72.255)
        store(root.toString())
        context.writeRepositoryHistory(history)
        val loaded = LofitRepository(context)
        assertEquals(64.02, loaded.data.activeWorkout!!.bodyWeightKg!!, 0.0)
        assertEquals(72.26, loaded.data.history.single().bodyWeightKg!!, 0.0)
        loaded.save()
        assertEquals(
            64.02,
            JSONObject(stored()).getJSONObject("activeWorkout").getDouble("bodyWeightKg"),
            0.0,
        )
    }

    @Test
    fun oldWorkoutsWithoutBodyWeight_stillLoad() {
        val repository = LofitRepository(context)
        repository.data.history.add(WorkoutSession(name = "Old", completedAt = 200))
        repository.data.activeWorkout = WorkoutSession(name = "Active")
        repository.saveHistory()
        repository.save()
        val root = JSONObject(stored())
        val history = context.readRepositoryHistory()
        history.getJSONObject(0).remove("bodyWeightKg")
        root.getJSONObject("activeWorkout").remove("bodyWeightKg")
        store(root.toString())
        context.writeRepositoryHistory(history)

        val loaded = LofitRepository(context).data
        assertNull(loaded.history.single().bodyWeightKg)
        assertNull(loaded.activeWorkout!!.bodyWeightKg)
    }

    @Test
    fun workoutIntervals_surviveRestartsWhileActiveAndAfterFinishing() {
        val repository = LofitRepository(context)
        repository.data.activeWorkout =
            WorkoutSession(
                name = "Resumed",
                intervals =
                    mutableListOf(
                        WorkoutInterval(100, 250),
                        WorkoutInterval(500, 700),
                        WorkoutInterval(900),
                    ),
            )
        repository.save()

        val restarted = LofitRepository(context)
        assertEquals(repository.data, restarted.data)
        val workout = restarted.data.activeWorkout!!
        assertEquals(450L, workout.durationMillis(1_000))
        workout.finish(1_100)
        restarted.data.history.add(workout)
        restarted.data.activeWorkout = null
        restarted.saveHistory()
        restarted.save()

        val saved = LofitRepository(context).data.history.single()
        assertEquals(
            listOf(
                WorkoutInterval(100, 250),
                WorkoutInterval(500, 700),
                WorkoutInterval(900, 1_100),
            ),
            saved.intervals,
        )
        assertEquals(100L, saved.startedAt)
        assertEquals(1_100L, saved.completedAt)
        assertEquals(550L, saved.durationMillis(5_000))
    }

    @Test
    fun startup_currentSchemaDoesNotRepairOrRewriteData() {
        val repository = LofitRepository(context)
        val plan = PlannedSet(id = catalogId("p"), holdSeconds = 45)
        repository.data.history.add(
            WorkoutSession(
                name = "Current",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("plank"),
                            plannedSets = mutableListOf(plan),
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 0.0,
                                        holdSeconds = 42,
                                        plannedSetId = plan.id,
                                    )
                                ),
                        )
                    ),
            )
        )
        repository.saveHistory()
        repository.save()
        val raw = stored()

        val loaded = LofitRepository(context)

        assertNull(
            loaded.data.history.single().exercises.single().plannedSets.single().actualHoldSeconds
        )
        assertEquals(raw, stored())
        assertFalse(File(context.filesDir, "$backupKey.json").exists())
    }

    @Test
    fun startup_badJsonAndNewerSchemaNeverBecomeEmptyData() {
        listOf("broken JSON", """{"schemaVersion":8,"exercises":[]}""").forEach { raw ->
            context.seedLegacyRepository(raw, "[]")
            assertThrows(Exception::class.java) { LofitRepository(context) }
            assertEquals(raw, context.legacyRepositoryStateFile.readText())
            assertFalse(File(context.filesDir, "$backupKey.json").exists())
        }
    }

    @Test
    fun startup_versionedLegacyTypesAreRejectedWithoutChangingState() {
        val repository = LofitRepository(context)
        repository.data.exercises.add(
            Exercise(
                id = catalogId("custom"),
                name = "Custom",
                type = ExerciseType.TIMED,
                asymmetric = false,
                primaryMuscle = "Core",
                secondaryMuscles = "",
                custom = true,
            )
        )
        repository.save()
        val root = JSONObject(stored())
        val exercises = root.getJSONArray("exercises")
        exercises.getJSONObject(exercises.length() - 1).put("type", "STRETCH")
        val raw = root.toString()
        store(raw)

        assertThrows(IllegalArgumentException::class.java) { LofitRepository(context) }
        assertEquals(raw, stored())
        assertFalse(File(context.filesDir, "$backupKey.json").exists())
    }

    private fun store(raw: String) {
        context.writeRepositoryState(JSONObject(raw))
    }

    private fun stored(): String = context.readRepositoryStateText()
}
