package lofit

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RetiredExercisePersistenceTest {
    private val context = RepositoryTestContext("retired-exercises")

    @Before
    fun clearData() {
        context.clearRepositoryTestData()
    }

    @Test
    fun onlyReferencedDefaultsSurviveUpgradeImportAndSave() {
        val repo = LofitRepository(context)
        val squat = repo.data.exercises.single { it.id == catalogId("barbell-squat") }
        val custom = squat.copy(id = newId(), custom = true, name = "Custom squat")
        val obsolete = squat.copy(id = catalogId("old-squat"), name = "Old squat")
        repo.data.exercises.addAll(listOf(custom, obsolete))
        val set = LoggedSet(type = SetType.NORMAL, weightKg = 80.0, reps = 5, completedAt = 200)
        val workout =
            WorkoutSession(
                name = "Squats",
                startedAt = 100,
                completedAt = 200,
                exercises =
                    mutableListOf(
                        WorkoutExercise(exerciseId = squat.id, sets = mutableListOf(set))
                    ),
            )
        fun plan(slug: String) =
            Routine(
                name = slug,
                exercises = mutableListOf(RoutineExercise(exerciseId = catalogId(slug))),
            )
        val bench = repo.data.exercises.single { it.id == catalogId("bench-press") }
        val unused = repo.data.exercises.single { it.id == catalogId("wall-sit") }
        repo.data.routines.add(plan("plank"))
        repo.data.history.add(workout.copy(sourceRoutine = plan("pull-up")))
        repo.data.activeWorkout =
            WorkoutSession(
                name = "Active",
                exercises = mutableListOf(WorkoutExercise(exerciseId = catalogId("deadlift"))),
                sourceRoutine = plan("push-up"),
            )
        repo.data.exerciseRecords[bench.id] = mutableListOf(ExerciseRecord(bench, set, set))
        repo.data.exerciseLastSelectedAt[unused.id] = 200L
        repo.saveWorkoutChange()

        val referenced =
            setOf(
                squat.id,
                bench.id,
                catalogId("plank"),
                catalogId("pull-up"),
                catalogId("deadlift"),
                catalogId("push-up"),
            )
        fun checkCatalog() {
            val saved = context.readRepositoryState()!!.getJSONArray("exercises")
            assertEquals(listOf(custom.id, obsolete.id), saved.mapObjects { it.getLong("id") })
            assertEquals(referenced, snapshots().keys)
        }
        assertTrue(snapshots().isEmpty())
        val oldState = context.readRepositoryState()!!
        for (movement in repo.data.exercises.filter { it.id in referenced || it.id == unused.id }) {
            val row = JSONObject(encodeExercise(movement))
            if (movement.id == squat.id) row.put("name", "Original name")
            oldState.getJSONArray("exercises").put(row)
        }
        val history = context.readRepositoryHistory().toString()
        context.writeRepositoryState(oldState)
        WorkoutStore(context).use { it.writableDatabase.version = 12 }

        fun checkReferences() {
            val data = LofitRepository(context).data
            checkCatalog()
            assertEquals(squat, data.exercises.single { it.id == squat.id })
            assertEquals(custom, data.exercises.single { it.id == custom.id })
            assertTrue(data.exercises.single { it.id == obsolete.id }.retired)
            assertEquals(catalogId("plank"), data.routines.single().exercises.single().exerciseId)
            assertEquals(catalogId("deadlift"), data.activeWorkout!!.exercises.single().exerciseId)
            assertEquals(squat.id, data.history.single().exercises.single().exerciseId)
            assertEquals(listOf(set), data.history.single().exercises.single().sets)
            assertEquals(repo.data.exerciseRecords, data.exerciseRecords)
            assertEquals(200L, data.exerciseLastSelectedAt[unused.id])
        }
        checkReferences()
        val frozen = snapshots()
        assertEquals("Original name", JSONObject(frozen.getValue(squat.id)).getString("name"))
        val loaded = LofitRepository(context)
        loaded.data.routines.add(plan("wall-sit"))
        loaded.save()
        loaded.saveHistory()
        assertEquals(frozen, snapshots())
        loaded.data.routines.removeAt(1)
        loaded.save()
        checkReferences()
        context.seedLegacyRepository(oldState.toString(), history)
        checkReferences()

        // Schema 13 stored only custom and retired exercises.
        val sparse = context.readRepositoryState()!!
        sparse.put(
            "exercises",
            org.json
                .JSONArray()
                .put(JSONObject(encodeExercise(custom)))
                .put(JSONObject(encodeExercise(obsolete))),
        )
        context.writeRepositoryState(sparse)
        WorkoutStore(context).use { it.writableDatabase.version = 13 }
        checkReferences()
        LofitRepository(context).reset()
        assertTrue(snapshots().isEmpty())
        assertEquals(0, context.readRepositoryState()!!.getJSONArray("exercises").length())
        assertEquals(DefaultData.exercises(), LofitRepository(context).data.exercises)
    }

    private fun snapshots(): Map<Long, String> =
        WorkoutStore(context).use { store ->
            buildMap {
                store.readableDatabase.readValues("exercise_catalog", "position", "payload") {
                    key,
                    payload ->
                    if (key.toLong() < 0) put(key.toLong(), payload)
                }
            }
        }

    @Test
    fun removalUsesFrozenCopyOrLastDefinitionForLaterReferences() {
        val repo = LofitRepository(context)
        fun movement(name: String) =
            repo.data.exercises.first().copy(id = catalogId(name), name = name)
        val frozen = movement("first")
        val later = movement("later")
        val unused = movement("unused")
        repo.data.routines.add(
            Routine(
                name = "Plan",
                exercises =
                    mutableListOf(
                        RoutineExercise(exerciseId = frozen.id),
                        RoutineExercise(exerciseId = later.id),
                    ),
            )
        )
        repo.save()
        WorkoutStore(context).use { store ->
            val db = store.writableDatabase
            db.execSQL(
                "INSERT INTO exercise_catalog(position,payload) VALUES (?,?)",
                arrayOf<Any>(frozen.id, encodeExercise(frozen)),
            )
            val removed = listOf(frozen.copy(name = "New name"), later, unused)
            db.retireExercises(removed)
            // Already retired entries must survive skipped upgrades without duplication.
            db.retireExercises(removed)
        }
        assertTrue(snapshots().isEmpty())
        val reopened = LofitRepository(context)
        reopened.save()
        val retired = LofitRepository(context).data.exercises.filter { it.retired }
        assertEquals(listOf(frozen.name, later.name), retired.map { it.name })
    }

    @Test
    fun newReferencesNeverWriteBundledDefinitionsDuringNormalSaves() {
        val repo = LofitRepository(context)
        val bench = repo.data.exercises.single { it.id == catalogId("bench-press") }
        val set = LoggedSet(type = SetType.NORMAL, weightKg = 80.0, reps = 5)
        val workout =
            WorkoutSession(
                name = "Bench",
                exercises =
                    mutableListOf(
                        WorkoutExercise(exerciseId = bench.id, sets = mutableListOf(set))
                    ),
            )
        repo.save()
        context.blockRepositoryWrites("exercise_catalog").use {
            repo.data.history.add(workout)
            repo.saveHistory()
            repo.data.routines.add(workout.toRoutine())
            repo.data.activeWorkout = repo.data.workoutFromRoutine(repo.data.routines.single())
            repo.data.exerciseRecords[bench.id] = mutableListOf(ExerciseRecord(bench, set, set))
            repo.save()
            repo.saveWorkoutChange()
        }
        assertEquals(0, context.readRepositoryState()!!.getJSONArray("exercises").length())
        val loaded = LofitRepository(context).data
        assertEquals(bench, loaded.exerciseRecords.getValue(bench.id).single().exercise)
        assertEquals(bench.id, loaded.history.single().exercises.single().exerciseId)
        assertEquals(bench.id, loaded.activeWorkout!!.exercises.single().exerciseId)
        assertEquals(bench.id, loaded.routines.single().exercises.single().exerciseId)
    }

    @Test
    fun removedBuiltInsKeepSavedWorkAndRecordsButLeaveSelection() {
        val repository = LofitRepository(context)
        val obsolete =
            Exercise(
                id = catalogId("obsolete-builtin"),
                name = "Old built-in movement",
                type = ExerciseType.REPETITIONS,
                asymmetric = true,
                primaryMuscle = "Biceps",
                secondaryMuscles = "Forearms",
                imageResource = Int.MAX_VALUE,
                imageName = "removed_exercise_image",
            )
        val custom =
            obsolete.copy(
                id = catalogId("custom-movement"),
                name = "My movement",
                custom = true,
                imageResource = null,
                imageName = null,
                imageFile = "custom.webp",
            )
        repository.data.exercises.addAll(listOf(obsolete, custom))
        val set = LoggedSet(type = SetType.NORMAL, weightKg = 12.0, reps = 8, completedAt = 200)
        val item =
            WorkoutExercise(
                exerciseId = obsolete.id,
                sets = mutableListOf(set),
                plannedSets = mutableListOf(PlannedSet(weightKg = 12.0, reps = 8)),
                note = "Keep this note",
            )
        val history =
            WorkoutSession(
                name = "Past workout",
                startedAt = 100,
                completedAt = 200,
                exercises = mutableListOf(item),
            )
        val routine = history.toRoutine()
        repository.data.routines.add(routine)
        repository.data.history.add(history.copy(sourceRoutine = routine))
        repository.data.activeWorkout =
            WorkoutSession(
                name = "Current workout",
                startedAt = 300,
                sourceRoutine = routine,
                exercises = mutableListOf(item.copy()),
            )
        repository.data.exerciseRecords[obsolete.id] =
            mutableListOf(ExerciseRecord(obsolete, set, set))
        repository.data.exerciseLastSelectedAt[obsolete.id] = 200L
        repository.save()
        repository.saveHistory()

        val loaded = LofitRepository(context)
        val data = loaded.data
        val retired = data.exercises.single { it.id == obsolete.id }
        assertTrue(retired.retired)
        assertFalse(retired.custom)
        assertEquals(obsolete.name, retired.name)
        assertTrue(retired.asymmetric)
        assertTrue(retired.weighted)
        assertNull(retired.imageResource)
        assertNull(retired.imageName)
        assertNull(ExercisePictures(context).bundledResource(retired, BiologicalGender.MALE))
        assertNull(ExercisePictures(context).bundledResource(retired, BiologicalGender.FEMALE))
        assertEquals(custom, data.exercises.single { it.id == custom.id })
        assertFalse(data.exercises.single { it.id == custom.id }.retired)
        val defaultIds = DefaultData.exercises().map { it.id }.toSet()
        assertTrue(data.exercises.filter { it.id in defaultIds }.none { it.retired })
        assertEquals(obsolete.id, data.routines.single().exercises.single().exerciseId)
        val active = requireNotNull(data.activeWorkout)
        assertEquals(obsolete.id, active.exercises.single().exerciseId)
        assertEquals(obsolete.id, active.sourceRoutine!!.exercises.single().exerciseId)
        assertEquals(item.plannedSets, active.exercises.single().plannedSets)
        assertEquals(item.sets, active.exercises.single().sets)
        val past = data.history.single()
        assertEquals(obsolete.id, past.exercises.single().exerciseId)
        assertEquals(obsolete.id, past.sourceRoutine!!.exercises.single().exerciseId)
        assertEquals("Keep this note", past.exercises.single().note)
        assertEquals(item.sets, past.exercises.single().sets)
        assertEquals(192.0, past.totalVolume(data.exercises), 0.0)
        val record = data.exerciseRecords.getValue(obsolete.id).single()
        assertEquals(retired, record.exercise)
        assertEquals(set, record.set)
        assertEquals(set, record.volumeSet)
        assertEquals(200L, data.exerciseLastSelectedAt[obsolete.id])
        assertEquals(12.0, data.lastKnownSets(obsolete.id)!!.single().weightKg, 0.0)
        assertFalse(data.exercisesByRecency().any { it.id == obsolete.id })

        val protocol = McpProtocol(loaded, ExercisePictures(context))
        val response =
            protocol.handleJson(
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", "retired-selection")
                    .put("method", "tools/call")
                    .put(
                        "params",
                        JSONObject()
                            .put("name", "get_exercises")
                            .put("arguments", JSONObject().put("offset", defaultIds.size)),
                    )
                    .toString()
            )!!
        val page = response.getJSONObject("result").getJSONObject("structuredContent")
        assertEquals(defaultIds.size + 1, page.getInt("total"))
        assertEquals(1, page.getJSONArray("exercises").length())
        assertEquals(custom.id, page.getJSONArray("exercises").getJSONObject(0).getLong("id"))

        loaded.save()
        loaded.saveHistory()
        val serialized = JSONObject(context.readRepositoryStateText()).getJSONArray("exercises")
        for (index in 0 until serialized.length()) {
            assertFalse(serialized.getJSONObject(index).has("retired"))
        }
        assertEquals(data, LofitRepository(context).data)
    }
}
