package lofit

import android.graphics.ImageDecoder
import java.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/** Invoked on the UI thread, so reads and writes share the UI's repository and ordering. */
internal class McpProtocol(
    private val repository: LofitRepository,
    private val pictures: ExercisePictures,
    private val beforeWrite: (McpTool, JSONObject) -> Unit = { _, _ -> },
    private val onDataChanged: (McpTool) -> Unit = {},
) {
    fun handle(body: String): JSONObject? {
        val request =
            try {
                val tokens = JSONTokener(body)
                val value = tokens.nextValue()
                if (tokens.nextClean() != '\u0000') throw JSONException("Trailing data")
                value as? JSONObject
                    ?: return error(JSONObject.NULL, -32600, "Expected a JSON-RPC object")
            } catch (_: JSONException) {
                return error(JSONObject.NULL, -32700, "Invalid JSON")
            }
        val id = request.opt("id")
        if (
            request.opt("jsonrpc") != "2.0" ||
                request.opt("method") !is String ||
                (request.has("id") && id !is String && id !is Number)
        ) {
            return error(JSONObject.NULL, -32600, "Invalid JSON-RPC request")
        }
        // Notifications never have a response and never invoke a tool.
        if (!request.has("id")) return null
        return try {
            val params =
                if (request.has("params"))
                    request.opt("params") as? JSONObject
                        ?: throw RpcFailure(-32602, "Expected object params")
                else JSONObject()
            val result =
                when (request.getString("method")) {
                    "initialize" -> {
                        val version =
                            params.opt("protocolVersion") as? String
                                ?: throw RpcFailure(-32602, "protocolVersion required")
                        if (
                            params.opt("capabilities") !is JSONObject ||
                                params.opt("clientInfo") !is JSONObject
                        ) {
                            throw RpcFailure(-32602, "capabilities and clientInfo required")
                        }
                        JSONObject().apply {
                            put(
                                "protocolVersion",
                                version.takeIf { it in McpHttpServer.PROTOCOL_VERSIONS }
                                    ?: McpHttpServer.PROTOCOL_VERSIONS.last(),
                            )
                            put(
                                "capabilities",
                                JSONObject().put("tools", JSONObject().put("listChanged", false)),
                            )
                            put(
                                "serverInfo",
                                JSONObject().put("name", "lofit").put("version", "1.0"),
                            )
                        }
                    }
                    "ping" -> JSONObject()
                    "tools/list" -> JSONObject().put("tools", toolDefinitions())
                    "tools/call" -> callTool(params)
                    else -> throw RpcFailure(-32601, "Method not found")
                }
            JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result)
        } catch (failure: RpcFailure) {
            error(id, failure.code, failure.message.orEmpty())
        } catch (_: Exception) {
            error(id, -32603, "Internal error")
        }
    }

    private val data
        get() = repository.data

    private fun enabledTools() = McpTool.entries.filter { it.key in data.mcpTools }

    private fun toolDefinitions() = JSONArray(enabledTools().map { it.definition() })

    private fun callTool(params: JSONObject): JSONObject {
        val name = params.opt("name") as? String ?: throw RpcFailure(-32602, "Tool name required")
        val tool =
            enabledTools().find { it.key == name }
                ?: throw RpcFailure(-32602, "Unknown or disabled tool: $name")
        val arguments =
            if (params.has("arguments"))
                params.opt("arguments") as? JSONObject
                    ?: throw RpcFailure(-32602, "Expected object arguments")
            else JSONObject()
        return try {
            if (!tool.readOnly) beforeWrite(tool, arguments)
            val result =
                when (tool) {
                    McpTool.GET_ROUTINES ->
                        page(
                            arguments,
                            "routines",
                            data.routines,
                            repository::encodeRoutine,
                        )
                    McpTool.GET_EXERCISES ->
                        page(
                            arguments,
                            "exercises",
                            data.exercises.filter { !it.retired },
                            repository::encodeExercise,
                        )
                    McpTool.GET_HISTORY ->
                        page(
                            arguments,
                            "history",
                            data.history.sortedByDescending {
                                it.completedAt ?: it.startedAt
                            },
                        ) {
                            repository
                                .encodeWorkout(it)
                                .put("startedAt", it.startedAt)
                                .put("completedAt", it.completedAt ?: JSONObject.NULL)
                        }
                    McpTool.CREATE_ROUTINE -> saveRoutine(arguments, false)
                    McpTool.EDIT_ROUTINE -> saveRoutine(arguments, true)
                    McpTool.GET_ACTIVE_WORKOUT -> {
                        arguments.only()
                        activeResult()
                    }
                    McpTool.EDIT_ACTIVE_WORKOUT -> changeActiveWorkout(arguments, false)
                    McpTool.DELETE_ACTIVE_WORKOUT -> changeActiveWorkout(arguments, true)
                    McpTool.DELETE_HISTORY -> deleteHistory(arguments)
                    McpTool.DELETE_ROUTINE -> deleteRoutine(arguments)
                    McpTool.DELETE_EXERCISE -> deleteExercise(arguments)
                    McpTool.CREATE_EXERCISE -> createExercise(arguments)
                    McpTool.EDIT_EXERCISE -> editExercise(arguments)
                    McpTool.GET_ITEMS,
                    McpTool.GET_RECIPES,
                    McpTool.ADD_ITEM,
                    McpTool.EDIT_ITEM,
                    McpTool.ADD_RECIPE,
                    McpTool.EDIT_RECIPE,
                    McpTool.DELETE_ITEM,
                    McpTool.DELETE_RECIPE -> food(tool, arguments)
                }
            if (!tool.readOnly) onDataChanged(tool)
            JSONObject()
                .put("content", textContent(result.toString()))
                .put("structuredContent", result)
                .put("isError", false)
        } catch (failure: IllegalArgumentException) {
            JSONObject()
                .put("content", textContent(failure.message ?: "Invalid arguments"))
                .put("isError", true)
        }
    }

    private fun <T> page(
        args: JSONObject,
        key: String,
        items: List<T>,
        encode: (T) -> JSONObject,
    ): JSONObject {
        args.only("offset", "limit")
        val offset = args.integer("offset", 0)
        val limit = args.integer("limit", 100, 1, 200)
        val slice = items.drop(offset).take(limit)
        return JSONObject()
            .put(key, JSONArray().apply { slice.forEach { put(encode(it)) } })
            .put("total", items.size)
            .put("nextOffset", (offset + slice.size).takeIf { it < items.size } ?: JSONObject.NULL)
    }

    private fun food(tool: McpTool, args: JSONObject) =
        FoodStore(repository.context).use { store ->
            when (tool) {
                McpTool.GET_ITEMS -> page(args, "items", store.ingredients(), Ingredient::toMcp)
                McpTool.GET_RECIPES -> page(args, "recipes", store.recipes(), FoodRecipe::toMcp)
                McpTool.ADD_ITEM,
                McpTool.EDIT_ITEM -> store.writeItem(args, tool == McpTool.EDIT_ITEM)
                McpTool.ADD_RECIPE,
                McpTool.EDIT_RECIPE -> store.writeRecipe(args, tool == McpTool.EDIT_RECIPE)
                McpTool.DELETE_ITEM -> {
                    args.only("itemId")
                    val id = args.id("itemId")
                    val items = store.ingredients()
                    require(items.any { it.id == id }) { "Unknown itemId: $id" }
                    require(
                        store.recipes().none { recipe ->
                            recipe.items.any { it.ingredientId == id }
                        }
                    ) {
                        "Remove this item from recipes first"
                    }
                    store
                        .deleteIngredient(id)
                        ?.takeIf { image -> items.none { it.id != id && it.image == image } }
                        ?.let { ingredientPictures(repository.context).delete(it) }
                    deleted(id)
                }
                McpTool.DELETE_RECIPE -> {
                    args.only("recipeId")
                    val id = args.id("recipeId")
                    require(store.recipes().any { it.id == id }) { "Unknown recipeId: $id" }
                    store.deleteRecipe(id)
                    deleted(id)
                }
                else -> error("Expected a food tool")
            }
        }

    private fun deleted(id: Long) = JSONObject().put("deletedId", id)

    private fun saveRoutine(args: JSONObject, edit: Boolean): JSONObject {
        val index =
            if (edit) {
                val id = args.id("routineId")
                data.routines
                    .indexOfFirst { it.id == id }
                    .also { require(it >= 0) { "Unknown routineId: $id" } }
            } else -1
        val existing = data.routines.getOrNull(index)
        val routine = data.routineFromMcp(args, existing)
        if (existing == null) data.routines.add(routine) else data.routines[index] = routine
        try {
            repository.save()
        } catch (failure: Exception) {
            if (existing == null) data.routines.remove(routine) else data.routines[index] = existing
            throw failure
        }
        return JSONObject().put("routine", repository.encodeRoutine(routine))
    }

    private fun deleteRoutine(args: JSONObject): JSONObject {
        args.only("routineId")
        val id = args.id("routineId")
        val index = data.routines.indexOfFirst { it.id == id }
        require(index >= 0) { "Unknown routineId: $id" }
        val routine = data.routines.removeAt(index)
        try {
            repository.save()
        } catch (failure: Exception) {
            data.routines.add(index, routine)
            throw failure
        }
        return deleted(id)
    }

    private fun activeResult(): JSONObject {
        val workout =
            data.activeWorkout ?: return JSONObject().put("activeWorkout", JSONObject.NULL)
        val encoded = repository.encodeWorkout(workout)
        // The editable plan does not need the session's location or sensor data.
        val plan = JSONObject().put("startedAt", workout.startedAt)
        for (field in
            listOf("id", "name", "note", "defaultRestSeconds", "autoStartCardio", "exercises")) {
            plan.put(field, encoded.get(field))
        }
        return JSONObject().put("activeWorkout", plan)
    }

    private fun changeActiveWorkout(args: JSONObject, delete: Boolean): JSONObject {
        if (delete) args.only("workoutId")
        val id = args.id("workoutId")
        val old =
            requireNotNull(data.activeWorkout?.takeIf { it.id == id }) {
                "No active workout with workoutId: $id"
            }
        data.activeWorkout = if (delete) null else data.workoutFromMcp(args, old)
        try {
            if (delete) repository.saveDiscardedWorkout(id) else repository.save()
        } catch (failure: Exception) {
            data.activeWorkout = old
            throw failure
        }
        return if (delete) deleted(id) else activeResult()
    }

    private fun deleteHistory(args: JSONObject): JSONObject {
        args.only("workoutId")
        val id = args.id("workoutId")
        val index = data.history.indexOfFirst { it.id == id }
        require(index >= 0) { "Unknown history workoutId: $id" }
        val workout = data.history.removeAt(index)
        try {
            repository.saveDiscardedWorkout(id, fromHistory = true)
        } catch (failure: Exception) {
            data.history.add(index, workout)
            throw failure
        }
        return deleted(id)
    }

    private fun deleteExercise(args: JSONObject): JSONObject {
        args.only("exerciseId")
        val id = args.id("exerciseId")
        val index = data.exercises.indexOfFirst { it.id == id && it.custom }
        require(index >= 0) { "Expected a custom exerciseId" }
        fun WorkoutSession.usesExercise() =
            exercises.any { it.exerciseId == id } ||
                sourceRoutine?.exercises?.any { it.exerciseId == id } == true
        require(
            data.routines.none { routine -> routine.exercises.any { it.exerciseId == id } } &&
                data.activeWorkout?.usesExercise() != true &&
                data.history.none { it.usesExercise() }
        ) {
            "Exercise is used by a routine or workout"
        }
        val exercise = data.exercises.removeAt(index)
        val records = data.exerciseRecords.remove(id)
        val recency = data.exerciseLastSelectedAt.remove(id)
        val progression = data.progression
        data.progression =
            progression.copy(overrides = progression.overrides.filterKeys { it.exerciseId != id })
        try {
            repository.save()
        } catch (failure: Exception) {
            data.exercises.add(index, exercise)
            if (records != null) data.exerciseRecords[id] = records
            if (recency != null) data.exerciseLastSelectedAt[id] = recency
            data.progression = progression
            throw failure
        }
        exercise.imageFile
            ?.takeIf { image -> data.exercises.none { it.imageFile == image } }
            ?.let(pictures::delete)
        return deleted(id)
    }

    private fun exerciseFields(args: JSONObject, existing: Exercise? = null): Exercise {
        val name = args.title(existing?.name)
        val cardio = args.boolean("cardio", existing?.cardio ?: false)
        val primary =
            if (args.has("primaryMuscle"))
                MuscleGroups.canonicalPrimary(args.string("primaryMuscle", 2000), cardio)
            else existing?.primaryMuscle ?: MuscleGroups.canonicalPrimary("", cardio)
        require(primary != null && (cardio || primary.isNotBlank())) {
            "primaryMuscle requires one or more comma-separated muscle groups unless cardio is true. Allowed groups: ${MuscleGroups.all.joinToString()}"
        }
        val secondary =
            if (args.has("secondaryMuscles"))
                MuscleGroups.canonicalList(args.string("secondaryMuscles", 2000))
            else existing?.secondaryMuscles ?: ""
        require(secondary != null) {
            "secondaryMuscles must be a comma-separated list of muscle groups: ${MuscleGroups.all.joinToString()}"
        }
        val type = args.enum("type", existing?.type ?: ExerciseType.REPETITIONS)
        return Exercise(
            id = existing?.id ?: newId(),
            name = name,
            type = type,
            asymmetric = args.boolean("asymmetric", existing?.asymmetric ?: false),
            primaryMuscle = primary,
            secondaryMuscles = secondary,
            minimumHoldSeconds =
                args.integer("minimumHoldSeconds", existing?.minimumHoldSeconds ?: 30),
            custom = true,
            imageResource = existing?.imageResource,
            imageName = existing?.imageName,
            imageFile = existing?.imageFile,
            weighted =
                args.boolean("weighted", existing?.weighted ?: (type == ExerciseType.REPETITIONS)),
            liveMeasurement = args.boolean("liveMeasurement", existing?.liveMeasurement ?: false),
            cardio = cardio,
        )
    }

    private fun createExercise(args: JSONObject): JSONObject {
        args.only(
            "name",
            "type",
            "asymmetric",
            "primaryMuscle",
            "secondaryMuscles",
            "minimumHoldSeconds",
            "weighted",
            "liveMeasurement",
            "cardio",
        )
        val exercise = exerciseFields(args)
        data.exercises.add(exercise)
        try {
            repository.save()
        } catch (failure: Exception) {
            data.exercises.remove(exercise)
            throw failure
        }
        return JSONObject().put("exercise", repository.encodeExercise(exercise))
    }

    private fun editExercise(args: JSONObject): JSONObject {
        args.only(
            "exerciseId",
            "name",
            "type",
            "asymmetric",
            "primaryMuscle",
            "secondaryMuscles",
            "minimumHoldSeconds",
            "weighted",
            "liveMeasurement",
            "cardio",
            "imageBase64",
        )
        val id = args.exerciseKey()
        val index = data.exercises.indexOfFirst { it.id == id }
        require(index >= 0) { "Unknown exerciseId: $id. Read get_exercises first." }
        val existing = data.exercises[index]
        require(existing.custom) {
            "Only custom exercises can be edited. Create a custom exercise instead."
        }
        val exercise = exerciseFields(args, existing)
        if (args.has("imageBase64")) {
            exercise.imageFile =
                if (args.isNull("imageBase64")) null
                else {
                    val bytes =
                        Base64.getDecoder()
                            .decode(args.string("imageBase64", MAX_IMAGE_BASE64_LENGTH))
                    require(bytes.isNotEmpty() && bytes.size <= MAX_IMAGE_BYTES) {
                        "imageBase64 must encode an image of 1 byte to 5 MiB"
                    }
                    try {
                        pictures.importPicture(bytes)
                    } catch (_: ImageDecoder.DecodeException) {
                        throw IllegalArgumentException(
                            "imageBase64 must encode a valid image, such as PNG, JPEG or WebP"
                        )
                    }
                }
        }
        data.exercises[index] = exercise
        val records = if (exercise.cardio) data.exerciseRecords.remove(id) else null
        try {
            repository.save()
        } catch (failure: Exception) {
            data.exercises[index] = existing
            if (records != null) data.exerciseRecords[id] = records
            exercise.imageFile?.takeIf { it != existing.imageFile }?.let(pictures::delete)
            throw failure
        }
        existing.imageFile
            ?.takeIf { old ->
                old != exercise.imageFile && data.exercises.none { it.imageFile == old }
            }
            ?.let(pictures::delete)
        return JSONObject().put("exercise", repository.encodeExercise(exercise))
    }

    private fun textContent(text: String) =
        JSONArray().put(JSONObject().put("type", "text").put("text", text))

    private fun error(id: Any?, code: Int, message: String) =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id ?: JSONObject.NULL)
            .put("error", JSONObject().put("code", code).put("message", message))

    private class RpcFailure(val code: Int, message: String) : Exception(message)
}
