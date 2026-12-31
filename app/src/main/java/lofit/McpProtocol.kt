package lofit

import android.graphics.ImageDecoder
import java.util.Base64
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONStringer
import org.json.JSONTokener

// A tool executes once. Only its output fields are written twice, for text and structured content.
internal typealias McpResult = JSONStringer.() -> Unit

/** Invoked on the UI thread, so reads and writes share the UI's repository and ordering. */
internal class McpProtocol(
    private val repository: LofitRepository,
    private val pictures: ExercisePictures,
    private val beforeWrite: (McpTool, JSONObject) -> Unit = { _, _ -> },
    private val onDataChanged: (McpTool) -> Unit = {},
) {
    fun handle(body: String, permissions: Set<String> = data.mcpPermissions): String? {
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
            jsonObject {
                key("jsonrpc").value("2.0")
                key("id").value(id)
                key("result").objectValue {
                    when (request.getString("method")) {
                        "initialize" -> initialize(params)
                        "ping" -> Unit
                        "tools/list" ->
                            key("tools").arrayValue {
                                enabledTools(permissions).forEach { tool ->
                                    objectValue { toolDefinition(tool) }
                                }
                            }
                        "tools/call" -> callTool(params, permissions)
                        else -> throw RpcFailure(-32601, "Method not found")
                    }
                }
            }
        } catch (failure: RpcFailure) {
            error(id, failure.code, failure.message.orEmpty())
        } catch (_: Exception) {
            error(id, -32603, "Internal error")
        }
    }

    private val data
        get() = repository.data

    private fun enabledTools(permissions: Set<String>) =
        McpTool.entries.filter { it.permission in permissions }

    private fun JSONStringer.initialize(params: JSONObject) {
        val version =
            params.opt("protocolVersion") as? String
                ?: throw RpcFailure(-32602, "protocolVersion required")
        if (params.opt("capabilities") !is JSONObject || params.opt("clientInfo") !is JSONObject) {
            throw RpcFailure(-32602, "capabilities and clientInfo required")
        }
        key("protocolVersion")
            .value(
                version.takeIf { it in McpHttpServer.PROTOCOL_VERSIONS }
                    ?: McpHttpServer.PROTOCOL_VERSIONS.last()
            )
        key("capabilities").objectValue {
            key("tools").objectValue { key("listChanged").value(false) }
        }
        key("serverInfo").objectValue {
            key("name").value("lofit")
            key("version").value("1.0")
        }
    }

    private fun JSONStringer.callTool(params: JSONObject, permissions: Set<String>) {
        val name = params.opt("name") as? String ?: throw RpcFailure(-32602, "Tool name required")
        val tool =
            enabledTools(permissions).find { it.key == name }
                ?: throw RpcFailure(-32602, "Unknown or disabled tool: $name")
        val arguments =
            if (params.has("arguments"))
                params.opt("arguments") as? JSONObject
                    ?: throw RpcFailure(-32602, "Expected object arguments")
            else JSONObject()
        val result: McpResult =
            try {
                if (!tool.readOnly) beforeWrite(tool, arguments)
                when (tool) {
                    McpTool.GET_ROUTINES ->
                        page(arguments, "routines", data.routines) { routineFields(it) }
                    McpTool.GET_EXERCISES -> {
                        val query =
                            if (arguments.has("query")) arguments.string("query", 200) else ""
                        val exercises = data.exercises.filter { !it.retired }
                        val matches =
                            if (query.isBlank()) exercises
                            else
                                exercises.searchExercises(
                                    query,
                                    exercises.associate { it.id to exerciseSearchTerms(it) },
                                    data.exerciseLastUsedAt(),
                                )
                        page(
                            arguments,
                            "exercises",
                            matches,
                            "query",
                            encode = JSONStringer::exerciseFields,
                        )
                    }
                    McpTool.GET_HISTORY ->
                        page(
                            arguments,
                            "history",
                            data.history.sortedByDescending {
                                it.completedAt ?: it.startedAt
                            },
                        ) {
                            workoutFields(it)
                            key("startedAt").value(it.startedAt)
                            key("completedAt").value(it.completedAt)
                        }
                    McpTool.CREATE_ROUTINE -> saveRoutine(arguments, false)
                    McpTool.EDIT_ROUTINE -> saveRoutine(arguments, true)
                    McpTool.GET_ACTIVE_WORKOUT -> {
                        arguments.only()
                        activeResult()
                    }
                    McpTool.EDIT_WORKOUT_EXERCISE,
                    McpTool.ADD_WORKOUT_EXERCISE,
                    McpTool.REPLACE_WORKOUT_EXERCISE,
                    McpTool.DELETE_WORKOUT_EXERCISE,
                    McpTool.DELETE_ACTIVE_WORKOUT -> changeActiveWorkout(arguments, tool)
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
            } catch (failure: IllegalArgumentException) {
                textContent(failure.message ?: "Invalid arguments")
                key("isError").value(true)
                return
            }
        textContent(jsonObject(result))
        key("structuredContent").objectValue(result)
        key("isError").value(false)
        if (!tool.readOnly) onDataChanged(tool)
    }

    private fun <T> page(
        args: JSONObject,
        field: String,
        items: List<T>,
        vararg filters: String,
        encode: JSONStringer.(T) -> Unit,
    ): McpResult {
        args.only("offset", "limit", *filters)
        val offset = args.integer("offset", 0)
        val limit = args.integer("limit", 100, 1, 200)
        val slice = items.drop(offset).take(limit)
        val total = items.size
        return {
            key(field).arrayValue { slice.forEach { objectValue { encode(it) } } }
            key("total").value(total)
            key("nextOffset").value((offset + slice.size).takeIf { it < total })
        }
    }

    private fun food(tool: McpTool, args: JSONObject) =
        FoodStore(repository.context).use { store ->
            when (tool) {
                McpTool.GET_ITEMS ->
                    page(
                        args,
                        "items",
                        store.ingredients(),
                        encode = JSONStringer::ingredientFields,
                    )
                McpTool.GET_RECIPES ->
                    page(args, "recipes", store.recipes(), encode = JSONStringer::recipeFields)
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

    private fun deleted(id: Long): McpResult = { key("deletedId").value(id) }

    private fun saveRoutine(args: JSONObject, edit: Boolean): McpResult {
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
        return { key("routine").objectValue { routineFields(routine) } }
    }

    private fun deleteRoutine(args: JSONObject): McpResult {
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

    private fun activeResult(deletedRowId: Long? = null): McpResult {
        val workout = data.activeWorkout ?: return { key("activeWorkout").value(null) }
        // Keep location and sensor data out of the editable plan.
        return {
            deletedRowId?.let { key("deletedId").value(it) }
            key("activeWorkout").objectValue {
                key("startedAt").value(workout.startedAt)
                key("id").value(workout.id)
                key("name").value(workout.name)
                key("note").value(workout.note)
                key("defaultRestSeconds").value(workout.defaultRestSeconds)
                key("autoStartCardio").value(workout.autoStartCardio)
                workoutExercises(workout)
            }
        }
    }

    private fun changeActiveWorkout(args: JSONObject, tool: McpTool): McpResult {
        val delete = tool == McpTool.DELETE_ACTIVE_WORKOUT
        if (delete) args.only("workoutId")
        val id = args.id("workoutId")
        val old =
            requireNotNull(data.activeWorkout?.takeIf { it.id == id }) {
                "No active workout with workoutId: $id"
            }
        data.activeWorkout =
            when (tool) {
                McpTool.DELETE_ACTIVE_WORKOUT -> null
                McpTool.DELETE_WORKOUT_EXERCISE -> old.deleteWorkoutExercise(args)
                McpTool.EDIT_WORKOUT_EXERCISE -> data.editWorkoutExercise(args, old)
                McpTool.ADD_WORKOUT_EXERCISE -> data.addWorkoutExercises(args, old)
                McpTool.REPLACE_WORKOUT_EXERCISE -> data.replaceWorkoutExercise(args, old)
                else -> error("Expected an active workout tool")
            }
        try {
            if (delete) repository.saveDiscardedWorkout(id) else repository.save()
        } catch (failure: Exception) {
            data.activeWorkout = old
            throw failure
        }
        return when (tool) {
            McpTool.DELETE_ACTIVE_WORKOUT -> deleted(id)
            McpTool.DELETE_WORKOUT_EXERCISE -> activeResult(args.id("workoutExerciseId"))
            else -> activeResult()
        }
    }

    private fun deleteHistory(args: JSONObject): McpResult {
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

    private fun deleteExercise(args: JSONObject): McpResult {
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

    private fun createExercise(args: JSONObject): McpResult {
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
        return { key("exercise").objectValue { exerciseFields(exercise) } }
    }

    private fun editExercise(args: JSONObject): McpResult {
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
        return { key("exercise").objectValue { exerciseFields(exercise) } }
    }

    private fun JSONStringer.textContent(text: String) {
        key("content").arrayValue {
            objectValue {
                key("type").value("text")
                key("text").value(text)
            }
        }
    }

    private fun error(id: Any?, code: Int, message: String) = jsonObject {
        key("jsonrpc").value("2.0")
        key("id").value(id)
        key("error").objectValue {
            key("code").value(code)
            key("message").value(message)
        }
    }

    private class RpcFailure(val code: Int, message: String) : Exception(message)
}
