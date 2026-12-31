package lofit

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class McpProtocolTest {
    private val context = RepositoryTestContext("mcp")
    private lateinit var repository: LofitRepository
    private lateinit var protocol: McpProtocol
    private var changes = 0

    @Before
    fun setup() {
        context.clearRepositoryTestData()
        repository = LofitRepository(context)
        changes = 0
        protocol = McpProtocol(repository, ExercisePictures(context)) { changes++ }
    }

    private fun request(method: String, params: JSONObject = JSONObject()): JSONObject =
        protocol.handleJson(
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", "test")
                .put("method", method)
                .put("params", params)
                .toString()
        )!!

    private fun call(name: String, args: JSONObject = JSONObject()): JSONObject =
        request(
                "tools/call",
                JSONObject().put("name", name).put("arguments", args),
            )
            .getJSONObject("result")

    private fun routineArgs() =
        JSONObject()
            .put("name", "Strength")
            .put(
                "exercises",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("exerciseId", "bench-press")
                            .put("note", "Slow descent")
                            .put(
                                "plannedSets",
                                JSONArray()
                                    .put(
                                        JSONObject()
                                            .put("type", "WARMUP")
                                            .put("reps", 10)
                                            .put("weightKg", -20.25)
                                    ),
                            )
                    ),
            )

    @Test
    fun initializationDiscoveryAndNotificationsFollowMcp() {
        val initialized =
            request(
                    "initialize",
                    JSONObject()
                        .put("protocolVersion", "2025-11-25")
                        .put("capabilities", JSONObject())
                        .put("clientInfo", JSONObject().put("name", "test").put("version", "1")),
                )
                .getJSONObject("result")
        assertEquals("2025-11-25", initialized.getString("protocolVersion"))
        assertTrue(initialized.getJSONObject("capabilities").has("tools"))
        val tools = request("tools/list").getJSONObject("result").getJSONArray("tools")
        assertEquals(
            listOf(
                "get_routines",
                "get_exercises",
                "get_history",
                "create_routine",
                "create_exercise",
                "edit_exercise",
                "edit_routine",
                "get_active_workout",
                "edit_workout_exercise",
                "add_workout_exercise",
                "replace_workout_exercise",
                "delete_workout_exercise",
                "get_items",
                "add_item",
                "edit_item",
                "get_recipes",
                "add_recipe",
                "edit_recipe",
                "delete_routine",
                "delete_exercise",
                "delete_active_workout",
                "delete_history",
                "delete_item",
                "delete_recipe",
            ),
            (0 until tools.length()).map { tools.getJSONObject(it).getString("name") },
        )
        val byName =
            (0 until tools.length())
                .map { tools.getJSONObject(it) }
                .associateBy { it.getString("name") }
        fun annotations(name: String) = byName.getValue(name).getJSONObject("annotations")
        assertTrue(annotations("get_routines").getBoolean("readOnlyHint"))
        assertTrue(annotations("get_exercises").getBoolean("readOnlyHint"))
        assertTrue(annotations("get_exercises").getBoolean("idempotentHint"))
        assertFalse(annotations("get_exercises").getBoolean("destructiveHint"))
        val schema = byName.getValue("get_exercises").getJSONObject("inputSchema")
        assertEquals(
            "string",
            schema.getJSONObject("properties").getJSONObject("query").getString("type"),
        )
        assertEquals(0, schema.getJSONArray("required").length())
        val edit = byName.getValue("edit_workout_exercise").getJSONObject("inputSchema")
        val editFields = edit.getJSONObject("properties")
        assertEquals(
            listOf("workoutId", "workoutExerciseId"),
            (0 until edit.getJSONArray("required").length()).map {
                edit.getJSONArray("required").getString(it)
            },
        )
        assertFalse(editFields.has("exercises"))
        assertFalse(editFields.has("exerciseId"))
        assertTrue(
            editFields
                .getJSONObject("plannedSets")
                .getJSONObject("items")
                .getJSONObject("properties")
                .has("done")
        )
        val addFields =
            byName
                .getValue("add_workout_exercise")
                .getJSONObject("inputSchema")
                .getJSONObject("properties")
        assertTrue(addFields.has("exerciseId"))
        assertEquals(
            "integer",
            addFields.getJSONObject("exerciseIds").getJSONObject("items").getString("type"),
        )
        assertFalse(annotations("create_routine").getBoolean("readOnlyHint"))
        assertFalse(annotations("create_exercise").getBoolean("readOnlyHint"))
        assertTrue(annotations("edit_exercise").getBoolean("destructiveHint"))
        assertTrue(annotations("delete_workout_exercise").getBoolean("destructiveHint"))
        assertFalse(annotations("edit_exercise").getBoolean("idempotentHint"))
        assertNull(
            protocol.handleJson("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        )
        // Even a tools/call notification must never perform a write.
        assertNull(
            protocol.handleJson(
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("method", "tools/call")
                    .put(
                        "params",
                        JSONObject().put("name", "create_routine").put("arguments", routineArgs()),
                    )
                    .toString()
            )
        )
        assertTrue(repository.data.routines.isEmpty())
        assertEquals(0, request("ping").getJSONObject("result").length())
    }

    @Test
    fun getExercisesKeepsCatalogOrderUnlessFilteredAndPaginatesMatchesByRecency() {
        val data = repository.data
        val facePull = data.exercises.single { it.id == catalogId("face-pull") }
        val custom = facePull.copy(id = newId(), name = "Cable row", custom = true)
        val retired = custom.copy(id = newId(), retired = true)
        data.exercises.retainAll { it == facePull }
        data.exercises.addAll(listOf(custom, retired))
        data.exerciseLastSelectedAt[custom.id] = 100
        data.exerciseLastSelectedAt[retired.id] = 200
        val catalog = success("get_exercises")
        assertEquals(2, catalog.getInt("total"))
        assertEquals(facePull.id, catalog.getJSONArray("exercises").getJSONObject(0).getLong("id"))
        assertEquals(
            catalog.toString(),
            success("get_exercises", JSONObject().put("query", "  ")).toString(),
        )
        val args = JSONObject().put("query", "  cAbLe  back weighted ").put("limit", 1)
        val first = success("get_exercises", args)
        assertEquals(2, first.getInt("total"))
        assertEquals(1, first.getInt("nextOffset"))
        assertEquals(custom.id, first.getJSONArray("exercises").getJSONObject(0).getLong("id"))
        val second = success("get_exercises", args.put("offset", 1))
        assertEquals(facePull.id, second.getJSONArray("exercises").getJSONObject(0).getLong("id"))
        assertTrue(second.isNull("nextOffset"))
        val empty = success("get_exercises", JSONObject().put("query", "cable timed"))
        assertEquals(0, empty.getInt("total"))
        assertEquals(0, empty.getJSONArray("exercises").length())
        assertTrue(call("get_exercises", JSONObject().put("query", 42)).getBoolean("isError"))
        assertTrue(
            call("get_exercises", JSONObject().put("query", "x".repeat(201))).getBoolean("isError")
        )
        assertTrue(call("get_exercises", args.put("unknown", true)).getBoolean("isError"))
        assertTrue(call("get_routines", JSONObject().put("query", "cable")).getBoolean("isError"))
        assertEquals(0, changes)
    }

    @Test
    fun createsRoutineWithGeneratedIdsPersistsAndReadsAllData() {
        val created = call("create_routine", routineArgs().put("autoStartCardio", false))
        assertFalse(created.getBoolean("isError"))
        val routine = LofitRepository(context).data.routines.single()
        assertEquals("Strength", routine.name)
        assertFalse(routine.autoStartCardio)
        assertEquals("Slow descent", routine.exercises.single().note)
        assertEquals(-20.25, routine.exercises.single().plannedSets.single().weightKg, 0.0)
        assertEquals(SetType.WARMUP, routine.exercises.single().plannedSets.single().type)
        assertEquals(1, changes)
        val routines =
            call("get_routines").getJSONObject("structuredContent").getJSONArray("routines")
        assertEquals(routine.id, routines.getJSONObject(0).getLong("id"))
        assertFalse(routines.getJSONObject(0).getBoolean("autoStartCardio"))
        assertEquals(
            created.getJSONObject("structuredContent").toString(),
            created.getJSONArray("content").getJSONObject(0).getString("text"),
        )

        val exercises =
            call("get_exercises", JSONObject().put("limit", 1)).getJSONObject("structuredContent")
        assertEquals(1, exercises.getJSONArray("exercises").length())
        assertEquals(1, exercises.getInt("nextOffset"))
        assertEquals(repository.data.exercises.size, exercises.getInt("total"))
        val second =
            call("get_exercises", JSONObject().put("offset", 1).put("limit", 1))
                .getJSONObject("structuredContent")
        assertNotEquals(
            exercises.getJSONArray("exercises").getJSONObject(0).getLong("id"),
            second.getJSONArray("exercises").getJSONObject(0).getLong("id"),
        )

        repository.data.history.add(WorkoutSession(name = "Old", startedAt = 10, completedAt = 20))
        repository.data.history.add(
            WorkoutSession(
                name = "New",
                startedAt = 30,
                completedAt = 40,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            note = "Felt strong",
                            sets =
                                mutableListOf(
                                    LoggedSet(type = SetType.NORMAL, weightKg = 50.0, reps = 8)
                                ),
                        )
                    ),
            )
        )
        val history = call("get_history").getJSONObject("structuredContent").getJSONArray("history")
        assertEquals("New", history.getJSONObject(0).getString("name"))
        assertEquals(40L, history.getJSONObject(0).getLong("completedAt"))
        assertEquals(
            8,
            history
                .getJSONObject(0)
                .getJSONArray("exercises")
                .getJSONObject(0)
                .getJSONArray("sets")
                .getJSONObject(0)
                .getInt("reps"),
        )
    }

    @Test
    fun invalidRoutineArgumentsNeverPartiallySave() {
        val invalid =
            listOf(
                routineArgs().put("name", "  "),
                routineArgs().put("defaultRestSeconds", -1),
                routineArgs().put("defaultRestSeconds", 1.5),
                routineArgs().put("defaultRestSeconds", "120"),
                routineArgs().put("exercises", JSONArray()),
                routineArgs().put("id", "overwrite"),
                routineArgs().apply {
                    getJSONArray("exercises").put(JSONObject().put("exerciseId", "missing"))
                },
                routineArgs().apply {
                    getJSONArray("exercises")
                        .getJSONObject(0)
                        .put(
                            "plannedSets",
                            JSONArray().put(JSONObject().put("weightKg", "invalid")),
                        )
                },
                routineArgs().apply {
                    getJSONArray("exercises")
                        .getJSONObject(0)
                        .getJSONArray("plannedSets")
                        .getJSONObject(0)
                        .put("side", "INVALID")
                },
            )
        invalid.forEach { args ->
            assertTrue(args.toString(), call("create_routine", args).getBoolean("isError"))
            assertTrue(repository.data.routines.isEmpty())
            assertTrue(LofitRepository(context).data.routines.isEmpty())
        }
        assertEquals(0, changes)
        assertTrue(call("get_history", JSONObject().put("limit", 0)).getBoolean("isError"))
    }

    @Test
    fun createsCustomExercisesWithDefaultsAndUsesThemInRoutines() {
        val result =
            call(
                "create_exercise",
                JSONObject().put("name", "  Custom press  ").put("primaryMuscle", " chest "),
            )
        assertFalse(result.getBoolean("isError"))
        val saved = result.getJSONObject("structuredContent").getJSONObject("exercise")
        val exercise =
            LofitRepository(context).data.exercises.single { it.id == saved.getLong("id") }
        assertEquals("Custom press", exercise.name)
        assertEquals("Chest", exercise.primaryMuscle)
        assertEquals("", exercise.secondaryMuscles)
        assertEquals(ExerciseType.REPETITIONS, exercise.type)
        assertTrue(exercise.custom)
        assertTrue(exercise.weighted)
        assertFalse(exercise.asymmetric)
        assertFalse(exercise.liveMeasurement)
        assertFalse(exercise.cardio)
        assertFalse(saved.getBoolean("cardio"))
        assertEquals(30, exercise.minimumHoldSeconds)
        assertEquals(1, changes)
        assertEquals(
            result.getJSONObject("structuredContent").toString(),
            result.getJSONArray("content").getJSONObject(0).getString("text"),
        )
        val routine =
            call(
                "create_routine",
                JSONObject()
                    .put("name", "Custom routine")
                    .put("exercises", JSONArray().put(JSONObject().put("exerciseId", exercise.id))),
            )
        assertFalse(routine.getBoolean("isError"))
        assertEquals(
            exercise.id,
            LofitRepository(context).data.routines.single().exercises.single().exerciseId,
        )
        val timed =
            call(
                "create_exercise",
                JSONObject()
                    .put("name", "Custom hold")
                    .put("primaryMuscle", "Core")
                    .put("type", "TIMED"),
            )
        assertFalse(
            timed
                .getJSONObject("structuredContent")
                .getJSONObject("exercise")
                .getBoolean("weighted")
        )
        assertNotEquals(
            exercise.id,
            timed.getJSONObject("structuredContent").getJSONObject("exercise").getLong("id"),
        )
    }

    @Test
    fun editsCustomExerciseAndPreservesOmittedFieldsPictureAndReferences() {
        val existing =
            Exercise(
                catalogId("custom-hold"),
                "Hold",
                ExerciseType.TIMED,
                true,
                "Grip",
                "Forearms",
                minimumHoldSeconds = 45,
                custom = true,
                weighted = true,
                imageFile = "custom.webp",
                liveMeasurement = true,
                cardio = true,
            )
        repository.data.exercises.add(existing)
        repository.data.routines.add(
            Routine(
                name = "Holds",
                exercises = mutableListOf(RoutineExercise(exerciseId = existing.id)),
            )
        )
        repository.save()
        val args =
            JSONObject()
                .put("exerciseId", existing.id)
                .put("name", "New hold")
                .put("secondaryMuscles", "")
        val edited = call("edit_exercise", args)
        assertFalse(edited.getBoolean("isError"))
        val reloaded = LofitRepository(context).data
        val exercise = reloaded.exercises.single { it.id == existing.id }
        assertEquals(existing.copy(name = "New hold", secondaryMuscles = ""), exercise)
        assertEquals(existing.id, reloaded.routines.single().exercises.single().exerciseId)
        assertEquals(1, changes)
        val repeated = call("edit_exercise", args)
        assertEquals(
            edited.getJSONObject("structuredContent").toString(),
            repeated.getJSONObject("structuredContent").toString(),
        )
        val changed =
            call(
                "edit_exercise",
                JSONObject()
                    .put("exerciseId", existing.id)
                    .put("type", "REPETITIONS")
                    .put("liveMeasurement", false)
                    .put("weighted", false)
                    .put("asymmetric", false)
                    .put("cardio", false)
                    .put("primaryMuscle", "front delts, Biceps, Front deltoids")
                    .put("secondaryMuscles", "Triceps, chest, Triceps")
                    .put("minimumHoldSeconds", 0),
            )
        assertFalse(changed.getBoolean("isError"))
        val updated = LofitRepository(context).data.exercises.single { it.id == existing.id }
        assertEquals(ExerciseType.REPETITIONS, updated.type)
        assertFalse(updated.weighted)
        assertFalse(updated.asymmetric)
        assertFalse(updated.liveMeasurement)
        assertFalse(updated.cardio)
        assertEquals("Front deltoids, Biceps", updated.primaryMuscle)
        assertEquals("Triceps, Chest", updated.secondaryMuscles)
        assertEquals(0, updated.minimumHoldSeconds)
        val page =
            call(
                    "get_exercises",
                    JSONObject()
                        .put(
                            "offset",
                            repository.data.exercises.indexOfFirst { it.id == existing.id },
                        ),
                )
                .getJSONObject("structuredContent")
        assertEquals(
            changed.getJSONObject("structuredContent").getJSONObject("exercise").toString(),
            page.getJSONArray("exercises").getJSONObject(0).toString(),
        )
    }

    @Test
    fun invalidExerciseWritesNeverChangeStoredData() {
        val existing =
            Exercise(
                catalogId("custom"),
                "Hold",
                ExerciseType.TIMED,
                false,
                "Grip",
                "",
                custom = true,
                weighted = true,
                liveMeasurement = true,
            )
        repository.data.exercises.add(existing)
        repository.save()
        val stored = context.readRepositoryStateText()
        val before = repository.data.exercises.toList()
        val invalid =
            listOf(
                JSONObject().put("name", "  "),
                JSONObject().put("name", JSONObject.NULL),
                JSONObject().put("name", "a".repeat(201)),
                JSONObject().put("primaryMuscle", "Unknown"),
                JSONObject().put("secondaryMuscles", "Chest, Unknown"),
                JSONObject().put("type", "INVALID"),
                JSONObject().put("weighted", "true"),
                JSONObject().put("asymmetric", 1),
                JSONObject().put("cardio", "true"),
                JSONObject().put("cardio", JSONObject.NULL),
                JSONObject().put("liveMeasurement", JSONObject.NULL),
                JSONObject().put("minimumHoldSeconds", -1),
                JSONObject().put("minimumHoldSeconds", 1.5),
                JSONObject().put("minimumHoldSeconds", 2147483648L),
                JSONObject().put("id", "overwrite"),
                JSONObject().put("custom", false),
                JSONObject().put("imageFile", "/tmp/picture"),
                JSONObject().put("type", "REPETITIONS").put("liveMeasurement", true),
                JSONObject().put("weighted", false).put("liveMeasurement", true),
            )
        invalid.forEach { fields ->
            val create = JSONObject().put("name", "New exercise").put("primaryMuscle", "Chest")
            val edit = JSONObject().put("exerciseId", existing.id)
            fields.keys().forEach { key ->
                create.put(key, fields.get(key))
                edit.put(key, fields.get(key))
            }
            assertTrue(create.toString(), call("create_exercise", create).getBoolean("isError"))
            assertTrue(edit.toString(), call("edit_exercise", edit).getBoolean("isError"))
            assertEquals(before, repository.data.exercises)
            assertEquals(stored, context.readRepositoryStateText())
        }
        assertTrue(
            call("create_exercise", JSONObject().put("name", "Missing muscle"))
                .getBoolean("isError")
        )
        assertTrue(
            call("create_exercise", JSONObject().put("primaryMuscle", "Chest"))
                .getBoolean("isError")
        )
        assertTrue(
            call("edit_exercise", JSONObject().put("exerciseId", "missing")).getBoolean("isError")
        )
        assertTrue(
            call(
                    "edit_exercise",
                    JSONObject().put("exerciseId", "bench-press").put("name", "Changed"),
                )
                .getBoolean("isError")
        )
        assertTrue(
            call("edit_exercise", JSONObject().put("name", "Missing ID")).getBoolean("isError")
        )
        assertTrue(
            call(
                    "edit_exercise",
                    JSONObject().put("exerciseId", existing.id).put("type", "REPETITIONS"),
                )
                .getBoolean("isError")
        )
        assertEquals(before, repository.data.exercises)
        assertEquals(stored, context.readRepositoryStateText())
        assertEquals(0, changes)
    }

    @Test
    fun cardioPrimaryMuscleIsOptionalButDisablingCardioRequiresOne() {
        val created = call("create_exercise", JSONObject().put("name", "Run").put("cardio", true))
        assertFalse(created.getBoolean("isError"))
        val saved = created.getJSONObject("structuredContent").getJSONObject("exercise")
        val id = saved.getLong("id")
        fun loaded() = LofitRepository(context).data.exercises.single { it.id == id }
        assertEquals("", loaded().primaryMuscle)
        assertEquals("", saved.getString("primaryMuscle"))
        assertFalse(
            call("edit_exercise", JSONObject().put("exerciseId", id).put("name", "Easy run"))
                .getBoolean("isError")
        )
        val before = loaded()
        assertTrue(
            call("edit_exercise", JSONObject().put("exerciseId", id).put("cardio", false))
                .getBoolean("isError")
        )
        assertEquals(before, loaded())
        assertTrue(
            call(
                    "edit_exercise",
                    JSONObject().put("exerciseId", id).put("primaryMuscle", "Unknown"),
                )
                .getBoolean("isError")
        )
        assertEquals(before, loaded())
        assertFalse(
            call(
                    "edit_exercise",
                    JSONObject()
                        .put("exerciseId", id)
                        .put("cardio", false)
                        .put("primaryMuscle", " core "),
                )
                .getBoolean("isError")
        )
        assertEquals("Core", loaded().primaryMuscle)
        assertFalse(loaded().cardio)
        assertFalse(
            call(
                    "edit_exercise",
                    JSONObject()
                        .put("exerciseId", id)
                        .put("cardio", true)
                        .put("primaryMuscle", "  "),
                )
                .getBoolean("isError")
        )
        assertEquals("", loaded().primaryMuscle)
        assertTrue(loaded().cardio)
        assertTrue(
            call(
                    "create_exercise",
                    JSONObject()
                        .put("name", "Bad cardio")
                        .put("cardio", true)
                        .put("primaryMuscle", "Unknown"),
                )
                .getBoolean("isError")
        )
    }

    @Test
    fun createsTimedExerciseWithAllOptions() {
        val result =
            call(
                "create_exercise",
                JSONObject()
                    .put("name", "Measured hold")
                    .put("primaryMuscle", "grip")
                    .put("secondaryMuscles", "Forearms, rear delts")
                    .put("type", "TIMED")
                    .put("weighted", true)
                    .put("liveMeasurement", true)
                    .put("asymmetric", true)
                    .put("cardio", true)
                    .put("minimumHoldSeconds", 15),
            )
        assertFalse(result.getBoolean("isError"))
        val id = result.getJSONObject("structuredContent").getJSONObject("exercise").getLong("id")
        assertEquals(
            Exercise(
                id,
                "Measured hold",
                ExerciseType.TIMED,
                true,
                "Grip",
                "Forearms, Rear deltoids",
                minimumHoldSeconds = 15,
                custom = true,
                weighted = true,
                liveMeasurement = true,
                cardio = true,
            ),
            LofitRepository(context).data.exercises.single { it.id == id },
        )
    }

    @Test
    fun failedExerciseStorageWritesRollBackWithoutNotifying() {
        val existing =
            Exercise(
                catalogId("custom"),
                "Original",
                ExerciseType.REPETITIONS,
                false,
                "Chest",
                "",
                custom = true,
            )
        repository.data.exercises.add(existing)
        repository.save()
        val stored = context.readRepositoryStateText()
        val before = repository.data.exercises.toList()
        context.blockRepositoryWrites().use {
            listOf(
                    "create_exercise" to
                        JSONObject().put("name", "New").put("primaryMuscle", "Chest"),
                    "edit_exercise" to
                        JSONObject().put("exerciseId", existing.id).put("name", "Changed"),
                )
                .forEach { (name, args) ->
                    val result =
                        request("tools/call", JSONObject().put("name", name).put("arguments", args))
                    assertEquals(-32603, result.getJSONObject("error").getInt("code"))
                    assertEquals(before, repository.data.exercises)
                    assertEquals(stored, context.readRepositoryStateText())
                    assertEquals(0, changes)
                }
        }
    }

    @Test
    fun exerciseWriteNotificationsNeverMutateData() {
        val before = repository.data.exercises.toList()
        listOf("create_exercise", "edit_exercise").forEach { name ->
            assertNull(
                protocol.handleJson(
                    JSONObject()
                        .put("jsonrpc", "2.0")
                        .put("method", "tools/call")
                        .put(
                            "params",
                            JSONObject()
                                .put("name", name)
                                .put(
                                    "arguments",
                                    JSONObject()
                                        .put("name", "Ignored")
                                        .put("primaryMuscle", "Chest"),
                                ),
                        )
                        .toString()
                )
            )
        }
        assertEquals(before, repository.data.exercises)
        assertEquals(0, changes)
    }

    @Test
    fun malformedRequestsReturnJsonRpcErrors() {
        assertEquals(-32700, protocol.handleJson("{")!!.getJSONObject("error").getInt("code"))
        assertEquals(-32600, protocol.handleJson("[]")!!.getJSONObject("error").getInt("code"))
        assertEquals(
            -32600,
            protocol
                .handleJson("""{"jsonrpc":"1.0","id":1,"method":"ping"}""")!!
                .getJSONObject("error")
                .getInt("code"),
        )
        assertEquals(-32601, request("missing").getJSONObject("error").getInt("code"))
        assertEquals(
            -32602,
            request("tools/call", JSONObject().put("name", "missing"))
                .getJSONObject("error")
                .getInt("code"),
        )
    }

    @Test
    fun oldDataDefaultsOffAndEnabledStatePersistsAndResets() {
        repository.save()
        val old =
            JSONObject(context.readRepositoryStateText()).apply {
                remove("mcpEnabled")
                remove("mcpAuth")
                McpNetwork.entries.forEach { remove("mcpNetwork_${it.name}") }
            }
        context.writeRepositoryState(old)
        val upgraded = LofitRepository(context).data
        assertFalse(upgraded.mcpEnabled)
        assertTrue(upgraded.mcpAuth)
        assertEquals(McpNetwork.entries.associateWith { McpTransport.HTTPS }, upgraded.mcpNetworks)
        repository.data.mcpEnabled = true
        repository.save()
        assertTrue(LofitRepository(context).data.mcpEnabled)
        repository.reset()
        assertFalse(LofitRepository(context).data.mcpEnabled)
    }

    private fun success(name: String, args: JSONObject = JSONObject()): JSONObject {
        val result = call(name, args)
        assertFalse(result.toString(), result.getBoolean("isError"))
        val structured = result.getJSONObject("structuredContent")
        assertEquals(
            structured.toString(),
            result.getJSONArray("content").getJSONObject(0).getString("text"),
        )
        return structured
    }

    @Test
    fun toolPermissionsPersistAndBlockDirectCallsIncludingDeletes() {
        val routine = Routine(name = "Keep")
        repository.data.routines.add(routine)
        repository.data.mcpPermissions = emptySet()
        repository.save()
        assertTrue(LofitRepository(context).data.mcpPermissions.isEmpty())
        assertEquals(
            0,
            request("tools/list").getJSONObject("result").getJSONArray("tools").length(),
        )
        McpTool.entries.forEach { tool ->
            val response =
                request(
                    "tools/call",
                    JSONObject()
                        .put("name", tool.key)
                        .put("arguments", JSONObject().put("routineId", routine.id)),
                )
            assertEquals(-32602, response.getJSONObject("error").getInt("code"))
        }
        assertEquals(0, changes)
        assertEquals(routine, repository.data.routines.single())
        repository.data.mcpPermissions = setOf("routine_write")
        val tools = request("tools/list").getJSONObject("result").getJSONArray("tools")
        assertEquals(3, tools.length())
        val delete =
            (0 until tools.length())
                .map { tools.getJSONObject(it) }
                .single { it.getString("name") == "delete_routine" }
        assertTrue(delete.getJSONObject("annotations").getBoolean("destructiveHint"))
        success("delete_routine", JSONObject().put("routineId", routine.id))
        assertTrue(LofitRepository(context).data.routines.isEmpty())
    }

    @Test
    fun entityPermissionsExposeOnlyTheirOwnTools() {
        val groups =
            mapOf(
                "routine_read" to setOf("get_routines"),
                "routine_write" to setOf("create_routine", "edit_routine", "delete_routine"),
                "exercise_read" to setOf("get_exercises"),
                "exercise_write" to setOf("create_exercise", "edit_exercise", "delete_exercise"),
                "history_read" to setOf("get_history"),
                "history_write" to setOf("delete_history"),
                "food_item_read" to setOf("get_items"),
                "food_item_write" to setOf("add_item", "edit_item", "delete_item"),
                "food_recipe_read" to setOf("get_recipes"),
                "food_recipe_write" to setOf("add_recipe", "edit_recipe", "delete_recipe"),
            )
        assertEquals(groups.keys + setOf("workout_read", "workout_write"), McpTool.permissions)
        for ((permission, expected) in groups) {
            repository.data.mcpPermissions = setOf(permission)
            val tools = request("tools/list").getJSONObject("result").getJSONArray("tools")
            assertEquals(
                permission,
                expected,
                (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }.toSet(),
            )
        }
    }

    @Test
    fun workoutPermissionsControlDiscoveryAndCallsIndependently() {
        fun enabled(): Set<String> {
            val tools = request("tools/list").getJSONObject("result").getJSONArray("tools")
            return (0 until tools.length())
                .map { tools.getJSONObject(it).getString("name") }
                .toSet()
        }
        val writes =
            setOf(
                "edit_workout_exercise",
                "add_workout_exercise",
                "replace_workout_exercise",
                "delete_workout_exercise",
                "delete_active_workout",
            )
        repository.data.mcpPermissions = setOf("workout_read")
        assertEquals(setOf("get_active_workout"), enabled())
        assertTrue(success("get_active_workout").isNull("activeWorkout"))
        writes.forEach { name ->
            assertEquals(
                -32602,
                request("tools/call", JSONObject().put("name", name))
                    .getJSONObject("error")
                    .getInt("code"),
            )
        }
        repository.data.mcpPermissions = setOf("workout_write")
        assertEquals(writes, enabled())
        assertEquals(
            -32602,
            request("tools/call", JSONObject().put("name", "get_active_workout"))
                .getJSONObject("error")
                .getInt("code"),
        )
        assertEquals(0, changes)
    }

    @Test
    fun upgradeClearsAllOldGrantsAndNewSelectionsSurviveReload() {
        repository.data.mcpEnabled = true
        repository.data.mcpPort = 9876
        repository.save()
        val state = context.readRepositoryState()!!.apply { remove("mcpPermissions") }
        context.writeRepositoryState(state)
        assertTrue(LofitRepository(context).data.mcpPermissions.isEmpty())
        val old =
            JSONArray(
                listOf(
                    "get_routines",
                    "create_routine",
                    "edit_routine",
                    "delete_routine",
                    "get_exercises",
                    "get_history",
                    "workout_read",
                    "workout_write",
                    "edit_active_workout",
                    "food_item_write",
                )
            )
        for (enabled in listOf(false, true)) {
            context.writeRepositoryState(state.put("mcpEnabled", enabled).put("mcpTools", old))
            repository = LofitRepository(context)
            assertEquals(enabled, repository.data.mcpEnabled)
            assertEquals(9876, repository.data.mcpPort)
            assertTrue(repository.data.mcpPermissions.isEmpty())
        }
        protocol = McpProtocol(repository, ExercisePictures(context))
        assertEquals(
            0,
            request("tools/list").getJSONObject("result").getJSONArray("tools").length(),
        )
        assertEquals(
            -32602,
            request("tools/call", JSONObject().put("name", "get_active_workout"))
                .getJSONObject("error")
                .getInt("code"),
        )
        repository.save()
        assertFalse(context.readRepositoryState()!!.has("mcpTools"))
        assertTrue(LofitRepository(context).data.mcpPermissions.isEmpty())
        val selected = setOf("workout_read", "food_item_write")
        repository.data.mcpPermissions = selected
        repository.save()
        assertEquals(selected, LofitRepository(context).data.mcpPermissions)
    }

    @Test
    fun routineEditsKeepIdsAndOmittedFieldsAndProtectReferencedExercises() {
        val id =
            success(
                    "create_exercise",
                    JSONObject().put("name", "Press").put("primaryMuscle", "Chest"),
                )
                .getJSONObject("exercise")
                .getLong("id")
        val input = routineArgs()
        input.getJSONArray("exercises").getJSONObject(0).put("exerciseId", id)
        success("create_routine", input)
        val before = repository.data.routines.single()
        val row = before.exercises.single()
        val set = row.plannedSets.single()
        val edit = JSONObject().put("routineId", before.id).put("name", "Heavy")
        success("edit_routine", edit)
        assertEquals(before.copy(name = "Heavy"), LofitRepository(context).data.routines.single())
        val update =
            JSONObject()
                .put("id", row.id)
                .put("tag", "Wide")
                .put(
                    "plannedSets",
                    JSONArray().put(JSONObject().put("id", set.id).put("weightKg", 70)),
                )
        edit.put("exercises", JSONArray().put(update))
        success("edit_routine", edit)
        val saved = LofitRepository(context).data.routines.single()
        assertEquals(
            row.copy(tag = "Wide", plannedSets = mutableListOf(set.copy(weightKg = 70.0))),
            saved.exercises.single(),
        )
        edit.getJSONArray("exercises").put(update)
        assertTrue(call("edit_routine", edit).getBoolean("isError"))
        assertEquals(saved, repository.data.routines.single())
        val delete = JSONObject().put("exerciseId", id)
        assertTrue(call("delete_exercise", delete).getBoolean("isError"))
        success("delete_routine", JSONObject().put("routineId", before.id))
        success("delete_exercise", delete)
        assertFalse(LofitRepository(context).data.exercises.any { it.id == id })
        assertTrue(
            call("delete_exercise", JSONObject().put("exerciseId", catalogId("bench-press")))
                .getBoolean("isError")
        )
    }

    @Test
    fun addAndReplaceTargetOnlyTheChosenWorkoutRow() {
        val bench = catalogId("bench-press")
        val curl = catalogId("dumbbell-bicep-curl")
        val first = WorkoutExercise(exerciseId = bench, note = "keep")
        val workout = WorkoutSession(name = "Active", exercises = mutableListOf(first))
        repository.data.activeWorkout = workout
        repository.data.history.add(
            WorkoutSession(
                name = "Past",
                completedAt = 42,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = bench,
                            sets =
                                mutableListOf(
                                    LoggedSet(type = SetType.NORMAL, weightKg = 45.0, reps = 9)
                                ),
                        )
                    ),
            )
        )
        repository.saveWorkoutChange()
        val args = JSONObject().put("workoutId", workout.id).put("exerciseId", bench)
        val rows =
            success("add_workout_exercise", args)
                .getJSONObject("activeWorkout")
                .getJSONArray("exercises")
        assertEquals(2, rows.length())
        val added = LofitRepository(context).data.activeWorkout!!.exercises.last()
        assertEquals(rows.getJSONObject(1).getLong("id"), added.id)
        assertTrue(added.sets.isEmpty())
        assertEquals(45.0, added.plannedSets.single().weightKg, 0.0)
        args.put("workoutExerciseId", added.id).put("exerciseId", curl)
        success("replace_workout_exercise", args)
        val saved = LofitRepository(context).data.activeWorkout!!.exercises
        assertEquals(first, saved.first())
        assertEquals(curl, saved.last().exerciseId)
        assertEquals(9, saved.last().plannedSets.single().reps)
        assertEquals(45.0, saved.last().plannedSets.single().weightKg, 0.0)
        assertTrue(call("replace_workout_exercise", args).getBoolean("isError"))
        assertTrue(call("add_workout_exercise", args).getBoolean("isError"))
        args.remove("workoutExerciseId")
        assertTrue(call("add_workout_exercise", args.put("workoutId", -1)).getBoolean("isError"))
        assertEquals(saved, repository.data.activeWorkout!!.exercises)
        assertEquals(2, changes)
    }

    @Test
    fun deleteWorkoutExerciseRemovesOnlyTheTargetAndUnlinksItsPartner() {
        val bench = catalogId("bench-press")
        val group = Superset(restSeconds = 30)
        val keep = WorkoutExercise(exerciseId = bench, note = "keep", superset = group)
        val target =
            WorkoutExercise(
                exerciseId = bench,
                superset = group,
                sets = mutableListOf(LoggedSet(type = SetType.NORMAL, weightKg = 45.0, reps = 9)),
            )
        val workout = WorkoutSession(name = "Active", exercises = mutableListOf(keep, target))
        repository.data.activeWorkout = workout
        repository.data.mcpPermissions = setOf("workout_write")
        repository.save()
        val tool = "delete_workout_exercise"
        val args = JSONObject().put("workoutId", workout.id)
        assertTrue(call(tool, args).getBoolean("isError"))
        assertTrue(call(tool, args.put("workoutExerciseId", bench)).getBoolean("isError"))
        args.put("workoutExerciseId", target.id)
        assertTrue(call(tool, args.put("workoutId", -1)).getBoolean("isError"))
        args.put("workoutId", workout.id)
        assertTrue(call(tool, args.put("exerciseId", bench)).getBoolean("isError"))
        args.remove("exerciseId")
        assertEquals(workout, LofitRepository(context).data.activeWorkout)
        assertEquals(0, changes)
        val result = success(tool, args)
        assertEquals(target.id, result.getLong("deletedId"))
        val remaining = result.getJSONObject("activeWorkout").getJSONArray("exercises")
        assertEquals(1, remaining.length())
        assertEquals(keep.id, remaining.getJSONObject(0).getLong("id"))
        assertTrue(call(tool, args).getBoolean("isError"))
        assertEquals(
            keep.copy(superset = null),
            LofitRepository(context).data.activeWorkout!!.exercises.single(),
        )
        success(tool, args.put("workoutExerciseId", keep.id))
        assertEquals(
            workout.copy(exercises = mutableListOf()),
            LofitRepository(context).data.activeWorkout,
        )
        assertEquals(2, changes)
    }

    @Test
    fun batchAppendRejectsInvalidListsAndSavesValidRowsTogether() {
        val bench = catalogId("bench-press")
        val plank = catalogId("plank")
        val existing = WorkoutExercise(exerciseId = bench, note = "keep")
        val workout = WorkoutSession(name = "Active", exercises = mutableListOf(existing))
        repository.data.activeWorkout = workout
        repository.save()
        val tool = "add_workout_exercise"
        val args = JSONObject().put("workoutId", workout.id)
        assertTrue(call(tool, args).getBoolean("isError"))
        for (invalid in
            listOf(
                JSONArray(),
                JSONArray().put(bench).put(Long.MAX_VALUE),
                JSONArray().put(bench).put("bad"),
                JSONArray().put(bench).put(1.5),
                JSONArray().put(JSONObject().put("exerciseId", bench)),
            )) {
            assertTrue(call(tool, args.put("exerciseIds", invalid)).getBoolean("isError"))
        }
        args.put("exerciseIds", JSONArray().put(plank).put(bench))
        assertTrue(call(tool, args.put("exerciseId", bench)).getBoolean("isError"))
        args.remove("exerciseId")
        assertEquals(0, changes)
        assertEquals(listOf(existing), repository.data.activeWorkout!!.exercises)
        assertEquals(workout, LofitRepository(context).data.activeWorkout)
        val rows = success(tool, args).getJSONObject("activeWorkout").getJSONArray("exercises")
        val saved = LofitRepository(context).data.activeWorkout!!.exercises
        assertEquals(existing, saved.first())
        assertEquals(listOf(bench, plank, bench), saved.map { it.exerciseId })
        assertEquals(
            saved.map { it.id },
            (0 until rows.length()).map { rows.getJSONObject(it).getLong("id") },
        )
        assertEquals(1, changes)
    }

    @Test
    fun editsCannotAddRemoveOrSwapWorkoutRows() {
        val bench = catalogId("bench-press")
        val row = WorkoutExercise(exerciseId = bench)
        val workout = WorkoutSession(name = "Active", exercises = mutableListOf(row))
        repository.data.activeWorkout = workout
        val args = JSONObject().put("workoutId", workout.id)
        val tool = "edit_workout_exercise"
        assertEquals(
            -32602,
            request("tools/call", JSONObject().put("name", "edit_active_workout"))
                .getJSONObject("error")
                .getInt("code"),
        )
        assertTrue(call(tool, args).getBoolean("isError"))
        assertTrue(call(tool, args.put("workoutExerciseId", bench)).getBoolean("isError"))
        args.put("workoutExerciseId", row.id)
        for (field in
            listOf(
                "exerciseId",
                "exercises",
                "name",
                "defaultRestSeconds",
                "autoStartCardio",
                "sets",
                "id",
            )) {
            assertTrue(call(tool, args.put(field, 1)).getBoolean("isError"))
            args.remove(field)
        }
        assertEquals(0, changes)
        assertEquals(listOf(row), repository.data.activeWorkout!!.exercises)
    }

    @Test
    fun activeEditsLinkSetsAndOnlyDiscardTheRequestedSession() {
        assertTrue(success("get_active_workout").isNull("activeWorkout"))
        val row =
            WorkoutExercise(
                exerciseId = catalogId("bench-press"),
                plannedSets = mutableListOf(PlannedSet()),
            )
        val workout =
            WorkoutSession(name = "Bench", note = "keep", exercises = mutableListOf(row)).apply {
                startWifiName = "private"
                startLocation = WorkoutLocation(50.0, 5.0)
            }
        repository.data.activeWorkout = workout
        val past = WorkoutSession(name = "Old", completedAt = 42)
        repository.data.history.add(past)
        repository.saveWorkoutChange()
        val current = success("get_active_workout").getJSONObject("activeWorkout")
        assertFalse(current.has("startWifiName"))
        assertFalse(current.has("latitude"))
        val id = current.getLong("id")
        val set =
            JSONObject()
                .put("id", row.plannedSets.single().id)
                .put("weightKg", 45)
                .put("done", true)
        val edit =
            JSONObject()
                .put("workoutId", id)
                .put("workoutExerciseId", row.id)
                .put("plannedSets", JSONArray().put(set))
        success("edit_workout_exercise", edit)
        val logged = LofitRepository(context).data.activeWorkout!!
        assertEquals("keep", logged.note)
        assertEquals(workout.startLocation, logged.startLocation)
        assertEquals(workout.startWifiName, logged.startWifiName)
        val savedRow = logged.exercises.single()
        val savedSet = savedRow.plannedSets.single()
        val log = savedRow.sets.single()
        assertEquals(savedSet.id, log.plannedSetId)
        assertEquals(row.id, savedRow.id)
        set.put("id", savedSet.id).put("reps", 12)
        success("edit_workout_exercise", edit)
        assertEquals(
            log.copy(reps = 12),
            repository.data.activeWorkout!!.exercises.single().sets.single(),
        )
        assertTrue(
            call(
                    "edit_workout_exercise",
                    JSONObject()
                        .put("workoutId", id)
                        .put("workoutExerciseId", row.id)
                        .put("plannedSets", JSONArray().put(JSONObject().put("reps", 10))),
                )
                .getBoolean("isError")
        )
        assertTrue(
            call("delete_active_workout", JSONObject().put("workoutId", past.id))
                .getBoolean("isError")
        )
        assertTrue(call("delete_history", JSONObject().put("workoutId", id)).getBoolean("isError"))
        assertEquals(1, LofitRepository(context).data.activeWorkout!!.setCount())
        set.put("done", false)
        success("edit_workout_exercise", edit)
        assertEquals(0, repository.data.activeWorkout!!.setCount())
        success("delete_active_workout", JSONObject().put("workoutId", id))
        assertNull(LofitRepository(context).data.activeWorkout)
        assertEquals(past.id, LofitRepository(context).data.history.single().id)
        success("delete_history", JSONObject().put("workoutId", past.id))
        assertTrue(LofitRepository(context).data.history.isEmpty())
    }

    @Test
    fun foodToolsValidateQuantitiesAndPreserveRecipesOnFailure() {
        val input =
            JSONObject()
                .put("name", "Oats")
                .put("weightGrams", 500)
                .put("price", 1.99)
                .put("proteinPer100g", 12)
                .put("carbsPer100g", 60)
                .put("defaultPortionGrams", 70)
        val id = success("add_item", input).getJSONObject("item").getLong("id")
        val key = JSONObject().put("itemId", id)
        val edit =
            JSONObject()
                .put("itemId", id)
                .put("name", "Rolled oats")
                .put("defaultPortionGrams", JSONObject.NULL)
        success("edit_item", edit)
        val saved = success("get_items").getJSONArray("items").getJSONObject(0)
        assertEquals("Rolled oats", saved.getString("name"))
        assertTrue(saved.isNull("defaultPortionGrams"))
        assertEquals(12, saved.getInt("proteinPer100g"))
        assertTrue(call("edit_item", edit.put("sugarPer100g", 61)).getBoolean("isError"))
        assertTrue(call("add_item", input.put("weightGrams", 0)).getBoolean("isError"))
        val portion = JSONObject().put("itemId", id).put("grams", 50)
        val rows = JSONArray().put(portion)
        val recipeId =
            success("add_recipe", JSONObject().put("name", "Breakfast").put("items", rows))
                .getJSONObject("recipe")
                .getLong("id")
        val recipeKey = JSONObject().put("recipeId", recipeId)
        val patch = JSONObject().put("recipeId", recipeId).put("items", rows)
        portion.put("grams", 60)
        success("edit_recipe", patch)
        portion.put("grams", -1)
        assertTrue(call("edit_recipe", patch).getBoolean("isError"))
        portion.put("grams", 5).put("itemId", -1)
        assertTrue(call("edit_recipe", patch).getBoolean("isError"))
        assertTrue(call("delete_item", key).getBoolean("isError"))
        val recipe = success("get_recipes").getJSONArray("recipes").getJSONObject(0)
        assertEquals("Breakfast", recipe.getString("name"))
        assertEquals(60, recipe.getJSONArray("items").getJSONObject(0).getInt("grams"))
        success("delete_recipe", recipeKey)
        success("delete_item", key)
        FoodStore(context).use {
            assertTrue(it.ingredients().isEmpty())
            assertTrue(it.recipes().isEmpty())
        }
    }

    @Test
    fun failedEditsAndDeletesRollBackInMemoryAndOnDisk() {
        val routine = Routine(name = "Keep")
        val row = WorkoutExercise(exerciseId = catalogId("bench-press"))
        val active = WorkoutSession(name = "Active", exercises = mutableListOf(row))
        val past = WorkoutSession(name = "Past", completedAt = 50)
        repository.data.routines.add(routine)
        repository.data.activeWorkout = active
        repository.data.history.add(past)
        repository.saveWorkoutChange()
        context.blockRepositoryWrites().use {
            for ((tool, args) in
                listOf(
                    "edit_routine" to JSONObject().put("routineId", routine.id).put("name", "Bad"),
                    "delete_routine" to JSONObject().put("routineId", routine.id),
                    "edit_workout_exercise" to
                        JSONObject()
                            .put("workoutId", active.id)
                            .put("workoutExerciseId", row.id)
                            .put("note", "Bad"),
                    "add_workout_exercise" to
                        JSONObject()
                            .put("workoutId", active.id)
                            .put(
                                "exerciseIds",
                                JSONArray().put(row.exerciseId).put(row.exerciseId),
                            ),
                    "delete_workout_exercise" to
                        JSONObject().put("workoutId", active.id).put("workoutExerciseId", row.id),
                    "delete_active_workout" to JSONObject().put("workoutId", active.id),
                    "delete_history" to JSONObject().put("workoutId", past.id),
                )) {
                val result =
                    request("tools/call", JSONObject().put("name", tool).put("arguments", args))
                assertEquals(-32603, result.getJSONObject("error").getInt("code"))
            }
        }
        for (data in listOf(repository.data, LofitRepository(context).data)) {
            assertEquals(routine, data.routines.single())
            assertEquals(active, data.activeWorkout)
            assertEquals(past, data.history.single())
        }
        assertEquals(0, changes)
    }
}

internal fun McpProtocol.handleJson(body: String): JSONObject? = handle(body)?.let(::JSONObject)
