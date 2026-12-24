package lofit

import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.sqlite.SQLiteConstraintException
import android.util.AtomicFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.io.FileNotFoundException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JsonStorageTest {
    private val context = RepositoryTestContext("json-storage")
    private val preferences = context.getSharedPreferences("lofit-data", 0)
    private val stateFile
        get() = context.legacyRepositoryStateFile

    private val historyFile
        get() = context.legacyRepositoryHistoryFile

    private val jsonOnlyContext =
        object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                error("Repository must not access XML preferences")
        }

    @Before
    fun clearTestData() {
        context.clearRepositoryTestData()
    }

    @Test
    fun bothJsonFilesImportAndRetainSettingsRecordsAndWorkoutSnapshots() {
        val raw = sampleJson()
        val history = context.readRepositoryHistory().toString()
        val expected = LofitRepository(context).data
        context.seedLegacyRepository(raw, history)
        val xml = seedXml("stale XML data")

        val loaded = LofitRepository(jsonOnlyContext)

        assertEquals(expected, loaded.data)
        assertFalse(stateFile.exists())
        assertFalse(historyFile.exists())
        assertArrayEquals(xml, context.legacyXmlFile.readBytes())
        assertEquals(
            "custom.webp",
            loaded.data.exercises.single { it.id == catalogId("custom") }.imageFile,
        )
        assertEquals(123L, loaded.data.exerciseLastSelectedAt[catalogId("custom")])
        assertFalse(loaded.data.exerciseRecords.isEmpty())
        assertEquals(72.25, loaded.data.history.single().bodyWeightKg!!, 0.0)

        // Simulate interruption after the commit and before removal of both source files.
        stateFile.writeText(raw)
        historyFile.writeText(history)
        loaded.data.routines.single().name = "Edited SQLite"
        loaded.save()
        val reopened = LofitRepository(jsonOnlyContext)
        assertEquals("Edited SQLite", reopened.data.routines.single().name)
        assertEquals(expected.history, reopened.data.history)
        assertFalse(stateFile.exists())
        assertFalse(historyFile.exists())
        assertArrayEquals(xml, context.legacyXmlFile.readBytes())
    }

    @Test
    fun legacyImportTrimsLoggedSetsBeforeWritingToSqlite() {
        fun logged(workout: JSONObject) =
            workout.getJSONArray("exercises").getJSONObject(0).getJSONArray("sets").getJSONObject(0)
        fun record(state: JSONObject) =
            state
                .getJSONObject("exerciseRecords")
                .getJSONArray(catalogId("custom").toString())
                .getJSONObject(0)

        val state = JSONObject(sampleJson()).put("schemaVersion", 6)
        val history = context.readRepositoryHistory()
        val expected = LofitRepository(context).data
        logged(state.getJSONObject("activeWorkout")).put("reps", 0)
        logged(history.getJSONObject(0)).put("reps", 0)
        record(state).put("bodyweightRepsSet", JSONObject.NULL).getJSONObject("set").put("reps", 0)
        context.seedLegacyRepository(state.toString(), history.toString())

        assertEquals(expected, LofitRepository(context).data)
        val saved = checkNotNull(context.readRepositoryState())
        assertFalse(logged(saved.getJSONObject("activeWorkout")).has("reps"))
        assertFalse(logged(context.readRepositoryHistory().getJSONObject(0)).has("reps"))
        assertFalse(record(saved).getJSONObject("set").has("reps"))
        assertFalse(record(saved).has("bodyweightRepsSet"))
    }

    @Test
    fun largeWorkoutNotesRemainReadableAfterImport() {
        val state = JSONObject(sampleJson())
        val history = context.readRepositoryHistory()
        val note = "Workout note ☀️\n".repeat(250_000)
        state.getJSONObject("activeWorkout").put("note", note)
        history.getJSONObject(0).put("note", note)
        context.seedLegacyRepository(state.toString(), history.toString())

        LofitRepository(context)
        val reopened = LofitRepository(context).data

        assertTrue(
            "Active workout retains its complete note",
            reopened.activeWorkout!!.note == note,
        )
        assertTrue("History retains its complete note", reopened.history.single().note == note)
        assertFalse(stateFile.exists())
        assertFalse(historyFile.exists())
    }

    @Test
    fun importMismatchRollsBackBeforeRemovingEitherLegacyFile() {
        val state = sampleJson()
        val history = context.readRepositoryHistory().toString()
        context.seedLegacyRepository(state, history)
        WorkoutStore(context).use {
            it.writableDatabase.execSQL(
                """
                CREATE TRIGGER change_imported_workout AFTER INSERT ON active_workout
                BEGIN
                    UPDATE active_workout
                    SET payload = replace(NEW.payload, '"name":"Past"', '"name":"Changed"')
                    WHERE id = NEW.id;
                END
                """
                    .trimIndent()
            )
        }
        try {
            assertThrows(IllegalStateException::class.java) { LofitRepository(context) }
            assertEquals(state, stateFile.readText())
            assertEquals(history, historyFile.readText())
            assertNull(context.readRepositoryState())
            assertEquals(0, context.readRepositoryHistory().length())
        } finally {
            WorkoutStore(context).use {
                it.writableDatabase.execSQL("DROP TRIGGER change_imported_workout")
            }
        }

        assertEquals("Past", LofitRepository(context).data.activeWorkout!!.name)
        assertFalse(stateFile.exists())
        assertFalse(historyFile.exists())
    }

    @Test
    fun resetClearsWorkoutRowsWithoutDeletingXmlOrRestoringOldWorkouts() {
        val xml = seedXml(sampleJson())
        val repository = LofitRepository(context)
        assertFalse(repository.data.history.isEmpty())

        repository.reset()

        assertEquals(AppData(), repository.data)
        assertEquals(AppData(), LofitRepository(context).data)
        assertArrayEquals(xml, context.legacyXmlFile.readBytes())
    }

    @Test
    fun newInstallSavesSQLiteWithoutCreatingJsonOrReadingXml() {
        val repository = LofitRepository(jsonOnlyContext)
        assertEquals(AppData(), repository.data)
        assertTrue(repository.data.recordCelebrationsEnabled)
        assertTrue(repository.data.progression.enabled)
        val xml = context.legacyXmlFile.readBytes()
        repository.data.soundCuesEnabled = false
        repository.data.recordCelebrationsEnabled = false
        repository.data.progression = repository.data.progression.copy(enabled = false)

        repository.save()

        assertFalse(checkNotNull(context.readRepositoryState()).getBoolean("soundCuesEnabled"))
        val saved = LofitRepository(jsonOnlyContext).data
        assertFalse(saved.soundCuesEnabled)
        assertFalse(saved.recordCelebrationsEnabled)
        assertFalse(saved.progression.enabled)
        assertFalse(stateFile.exists())
        assertFalse(historyFile.exists())
        assertArrayEquals(xml, context.legacyXmlFile.readBytes())
        assertFalse(preferences.contains("state"))
    }

    @Test
    fun legacyCelebrationsAndProgression_defaultToOffAndPersistExplicitChoice() {
        val raw =
            JSONObject(sampleJson()).apply {
                remove("recordCelebrationsEnabled")
                remove("progression")
            }
        context.seedLegacyRepository(raw.toString(), context.readRepositoryHistory().toString())
        val repository = LofitRepository(context)
        assertFalse(repository.data.recordCelebrationsEnabled)
        assertFalse(repository.data.progression.enabled)
        repository.data.recordCelebrationsEnabled = true
        repository.save()
        assertTrue(LofitRepository(context).data.recordCelebrationsEnabled)
        repository.data.recordCelebrationsEnabled = false
        repository.save()
        assertFalse(LofitRepository(context).data.recordCelebrationsEnabled)
    }

    @Test
    fun regularSavesTouchOnlyTheirOwnRows() {
        val repository = LofitRepository(context)
        repository.data.history.add(WorkoutSession(name = "Past", completedAt = 200))
        repository.saveWorkoutChange()
        val history = context.readRepositoryHistory().toString()
        context.blockRepositoryWrites("workout_history").use {
            repository.data.activeWorkout = WorkoutSession(name = "Active")
            repository.save()
            assertEquals(history, context.readRepositoryHistory().toString())
        }

        val state = context.readRepositoryStateText()
        context.blockRepositoryWrites().use {
            repository.data.history.add(WorkoutSession(name = "New past", completedAt = 300))
            repository.saveHistory()
            assertEquals(state, context.readRepositoryStateText())
        }
        val loaded = LofitRepository(context)
        assertEquals("Active", loaded.data.activeWorkout!!.name)
        assertEquals(listOf("Past", "New past"), loaded.data.history.map { it.name })
    }

    @Test
    fun failureInHistoryRollsBackACombinedWorkoutSave() {
        val repository = LofitRepository(context)
        val workout = WorkoutSession(name = "Strength")
        repository.data.activeWorkout = workout
        repository.save()
        val state = context.readRepositoryStateText()

        workout.finish()
        repository.data.activeWorkout = null
        repository.data.history.add(workout)
        context.blockRepositoryWrites("workout_history").use {
            assertThrows(SQLiteConstraintException::class.java) { repository.saveWorkoutChange() }
            assertEquals(state, context.readRepositoryStateText())
            assertEquals(0, context.readRepositoryHistory().length())
        }
        repository.saveWorkoutChange()
        val loaded = LofitRepository(context)
        assertNull(loaded.data.activeWorkout)
        assertEquals("Strength", loaded.data.history.single().name)
    }

    @Test
    fun missingLegacyHistoryRejectsCurrentStateWithoutRemovingIt() {
        val raw = sampleJson()
        context.seedLegacyRepository(raw, "[]")
        AtomicFile(historyFile).delete()

        assertThrows(FileNotFoundException::class.java) { LofitRepository(context) }
        assertEquals(raw, stateFile.readText())
        assertNull(context.readRepositoryState())
    }

    @Test
    fun invalidOrFutureJsonPreservesBothSourcesAndIgnoresXml() {
        val xml = seedXml(sampleJson())
        val history = context.readRepositoryHistory().toString()
        listOf("broken JSON", """{"schemaVersion":8}""").forEach { raw ->
            context.seedLegacyRepository(raw, history)

            assertThrows(Exception::class.java) { LofitRepository(context) }

            assertEquals(raw, stateFile.readText())
            assertEquals(history, historyFile.readText())
            assertNull(context.readRepositoryState())
            assertArrayEquals(xml, context.legacyXmlFile.readBytes())
        }
    }

    @Test
    fun unsupportedOldSchemasLeaveStateHistoryAndBackupsUntouched() {
        val current = sampleJson()
        val history = context.readRepositoryHistory().toString()
        val backup = File(context.filesDir, "state-before-migration-v4.json")
        val historyBackup = File(context.filesDir, "history-before-migration-v4.json")
        backup.writeText("original backup")
        historyBackup.writeText("original history backup")
        listOf(null, 0, 1, 2, 3, 4).forEach { version ->
            val raw =
                JSONObject(current)
                    .apply {
                        if (version == null) remove("schemaVersion")
                        else put("schemaVersion", version)
                    }
                    .toString()
            context.seedLegacyRepository(raw, history)
            val xml = seedXml(current)

            assertThrows(IllegalStateException::class.java) { LofitRepository(jsonOnlyContext) }

            assertEquals(raw, stateFile.readText())
            assertEquals(history, historyFile.readText())
            assertEquals("original backup", backup.readText())
            assertEquals("original history backup", historyBackup.readText())
            assertArrayEquals(xml, context.legacyXmlFile.readBytes())
        }
    }

    @Test
    fun interruptedFirstWriteStartsFreshWithoutImportingXml() {
        val xml = seedXml("""{"schemaVersion":6}""")
        File("${stateFile.path}.new").writeText("partial JSON")

        val repository = LofitRepository(jsonOnlyContext)

        assertEquals(AppData(), repository.data)
        assertNull(context.readRepositoryState())
        repository.save()
        assertEquals(AppData(), LofitRepository(jsonOnlyContext).data)
        assertArrayEquals(xml, context.legacyXmlFile.readBytes())
    }

    @Test
    fun interruptedReplacementImportsAtomicBackupInsteadOfPartialJson() {
        val raw = sampleJson()
        val xml = seedXml(raw)
        val rawHistory = context.readRepositoryHistory().toString()
        context.seedLegacyRepository(raw, rawHistory)
        assertTrue(stateFile.renameTo(File("${stateFile.path}.bak")))
        stateFile.writeText("partial replacement")

        assertEquals("Strength", LofitRepository(jsonOnlyContext).data.routines.single().name)

        assertFalse(stateFile.exists())
        assertFalse(historyFile.exists())
        assertFalse(File("${stateFile.path}.bak").exists())
        assertArrayEquals(xml, context.legacyXmlFile.readBytes())
    }

    private fun seedXml(raw: String): ByteArray {
        assertTrue(preferences.edit().putString("state", raw).commit())
        return context.legacyXmlFile.readBytes()
    }

    private fun sampleJson(): String {
        val repository = LofitRepository(context)
        val exercise =
            Exercise(
                catalogId("custom"),
                "Hold 🏋 & <test>",
                ExerciseType.TIMED,
                true,
                "Core",
                "Glutes",
                custom = true,
                weighted = true,
                imageFile = "custom.webp",
            )
        val planned =
            PlannedSet(weightKg = 12.5, holdSeconds = 30, actualHoldSeconds = 25, side = Side.LEFT)
        val routine =
            Routine(
                name = "Strength",
                exercises =
                    mutableListOf(
                        RoutineExercise(
                            exerciseId = exercise.id,
                            note = "Brace & breathe\n\"Slow\"",
                            plannedSets = mutableListOf(planned.copy(actualHoldSeconds = null)),
                        )
                    ),
            )
        val workout =
            WorkoutSession(
                name = "Past",
                startedAt = 100,
                completedAt = 200,
                bodyWeightKg = 72.25,
                sourceRoutine = routine,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = exercise.id,
                            sourceRoutineExerciseId = routine.exercises.single().id,
                            note = "Keep",
                            previousNote = "Previous",
                            plannedSets = mutableListOf(planned),
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 12.5,
                                        holdSeconds = 25,
                                        side = Side.LEFT,
                                        plannedSetId = planned.id,
                                    )
                                ),
                        )
                    ),
            )
        repository.data.apply {
            exercises.add(exercise)
            routines.add(routine)
            history.add(workout)
            activeWorkout =
                workout.copy(
                    id = newId(),
                    intervals = mutableListOf(WorkoutInterval(300)),
                )
            recordWorkout(workout)
            exerciseLastSelectedAt[exercise.id] = 123
            soundCuesEnabled = false
            bodyMetricsEnabled = true
            biologicalGender = BiologicalGender.FEMALE
            onboardingComplete = true
        }
        repository.saveHistory()
        repository.save()
        return context.readRepositoryStateText()
    }
}
