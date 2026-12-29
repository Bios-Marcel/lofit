package lofit

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONStringer

internal enum class McpTool(val description: String) {
    GET_ROUTINES("Read saved routines with exercises, planned sets and notes."),
    GET_EXERCISES(
        "List built-in and custom exercises with IDs. Optional query matches all words across names, muscles, aliases and tracking terms, with recent matches first. Omit query for catalog order."
    ),
    GET_HISTORY(
        "Read saved workout history, newest first, including logged sets and notes. Timestamps are Unix milliseconds. Weights are kilograms."
    ),
    CREATE_ROUTINE(
        "Save a new routine using exercise IDs from get_exercises. Omitted plannedSets creates three normal sets (8 reps, zero kg, exercise minimum hold)."
    ),
    CREATE_EXERCISE(
        "Save a new custom exercise. Defaults to repetitions, weighted for repetitions only, symmetric, no cardio or live measurement, 30 seconds minimum hold."
    ),
    EDIT_EXERCISE(
        "Edit a custom exercise by exerciseId. Omitted fields keep their values. Use imageBase64 to attach, replace or remove a picture. Built-ins cannot be edited."
    ),
    EDIT_ROUTINE(
        "Edit by routineId from get_routines. Omitted fields stay unchanged. Supplied arrays replace their lists. Include nested id to keep an existing exercise row or planned set, omit it to create a new one."
    ),
    GET_ACTIVE_WORKOUT(
        "Read the active workout, or null if none. Includes exercise row IDs, planned sets and logged sets."
    ),
    EDIT_WORKOUT_EXERCISE(
        "Edit one active workout row using workoutId and workoutExerciseId (exercises[].id) from get_active_workout. Supply only the fields to change. Changing tag refreshes history defaults. plannedSets replaces this row's plan. Keep existing set IDs, omit id for new sets and use done to log or undo. Use replace_workout_exercise to change the movement."
    ),
    ADD_WORKOUT_EXERCISE(
        "Append exercises to the active workout using workoutId and either one exerciseId or an ordered exerciseIds array from get_exercises. Each uses the app's last logged sets or one default set. The whole batch succeeds or fails together. Returns the updated workout."
    ),
    REPLACE_WORKOUT_EXERCISE(
        "Replace one active workout row. Use workoutId and workoutExerciseId (exercises[].id) from get_active_workout and the new exerciseId from get_exercises. Uses the last logged sets for the new exercise and tag, falling back to compatible values from the current plan. Completed sets transfer only when type, weighting and sidedness match. Otherwise they stay on the original. Returns the updated workout."
    ),
    DELETE_WORKOUT_EXERCISE(
        "Remove one active workout row including its planned and logged sets. Use workoutId and workoutExerciseId (exercises[].id) from get_active_workout. Returns deletedId and the updated activeWorkout. The catalog exercise stays available."
    ),
    GET_ITEMS(
        "Read food items with product weight in grams, product price and nutrients in grams per 100 g."
    ),
    ADD_ITEM(
        "Save a food item. Supply product weight in grams, price per product and nutrients in grams per 100 g. Omitted price and nutrients default to zero."
    ),
    EDIT_ITEM(
        "Edit a food item by itemId from get_items. Omitted fields stay unchanged. Use null to clear defaultPortionGrams."
    ),
    GET_RECIPES("Read recipes with food item IDs and quantities in grams."),
    ADD_RECIPE("Save a recipe with item IDs from get_items and quantities in grams."),
    EDIT_RECIPE(
        "Edit a recipe by recipeId from get_recipes. Omitted fields stay unchanged. Supplied items replace the full list."
    ),
    DELETE_ROUTINE("Delete one saved routine by routineId. Workouts are unchanged."),
    DELETE_EXERCISE(
        "Delete an unused custom exercise by exerciseId. Built-ins and exercises in routines or workouts are protected."
    ),
    DELETE_ACTIVE_WORKOUT(
        "Discard the active workout and its logged sets. Requires its current workoutId."
    ),
    DELETE_HISTORY(
        "Delete one saved workout by workoutId from get_history. Personal records remain separate."
    ),
    DELETE_ITEM(
        "Delete one food item by itemId. Remove it from recipes first. Logged meals stay unchanged."
    ),
    DELETE_RECIPE("Delete one recipe by recipeId. Logged meals stay unchanged.");

    val key = name.lowercase()
    val readOnly = key.startsWith("get_")
    val destructive =
        key.startsWith("delete_") || key.startsWith("edit_") || key.startsWith("replace_")

    private val entity: String
        get() =
            when (this) {
                GET_ROUTINES,
                CREATE_ROUTINE,
                EDIT_ROUTINE,
                DELETE_ROUTINE -> "routine"
                GET_EXERCISES,
                CREATE_EXERCISE,
                EDIT_EXERCISE,
                DELETE_EXERCISE -> "exercise"
                GET_HISTORY,
                DELETE_HISTORY -> "history"
                GET_ACTIVE_WORKOUT,
                ADD_WORKOUT_EXERCISE,
                EDIT_WORKOUT_EXERCISE,
                REPLACE_WORKOUT_EXERCISE,
                DELETE_WORKOUT_EXERCISE,
                DELETE_ACTIVE_WORKOUT -> "workout"
                GET_ITEMS,
                ADD_ITEM,
                EDIT_ITEM,
                DELETE_ITEM -> "food_item"
                GET_RECIPES,
                ADD_RECIPE,
                EDIT_RECIPE,
                DELETE_RECIPE -> "food_recipe"
            }

    val permission: String
        get() = entity + if (readOnly) "_read" else "_write"

    companion object {
        val permissions =
            entries
                .groupBy { it.entity }
                .values
                .flatMap { group -> group.map { it.permission } }
                .toSet()
    }
}

internal fun JSONStringer.toolDefinition(tool: McpTool) {
    key("name").value(tool.key)
    key("description").value(tool.description)
    key("inputSchema").value(tool.inputSchema())
    key("annotations").objectValue {
        key("readOnlyHint").value(tool.readOnly)
        key("destructiveHint").value(tool.destructive)
        key("idempotentHint").value(tool.readOnly)
        key("openWorldHint").value(false)
    }
}

private fun McpTool.inputSchema(): JSONObject =
    when (this) {
        McpTool.GET_ROUTINES,
        McpTool.GET_HISTORY,
        McpTool.GET_ITEMS,
        McpTool.GET_RECIPES -> objectSchema(pageProperties())
        McpTool.GET_EXERCISES ->
            objectSchema(
                pageProperties().put("query", JSONObject("""{"type":"string","maxLength":200}"""))
            )
        McpTool.GET_ACTIVE_WORKOUT -> objectSchema(JSONObject())
        McpTool.CREATE_ROUTINE,
        McpTool.EDIT_ROUTINE,
        McpTool.EDIT_WORKOUT_EXERCISE -> planSchema(this)
        McpTool.CREATE_EXERCISE,
        McpTool.EDIT_EXERCISE -> exerciseSchema(this == McpTool.EDIT_EXERCISE)
        McpTool.ADD_ITEM,
        McpTool.EDIT_ITEM -> itemSchema(this == McpTool.EDIT_ITEM)
        McpTool.ADD_RECIPE,
        McpTool.EDIT_RECIPE -> recipeSchema(this == McpTool.EDIT_RECIPE)
        McpTool.ADD_WORKOUT_EXERCISE ->
            objectSchema(
                    JSONObject()
                        .put("workoutId", idField())
                        .put("exerciseId", idField())
                        .put(
                            "exerciseIds",
                            JSONObject(
                                """{"type":"array","minItems":1,"maxItems":200,"items":{"type":"integer"}}"""
                            ),
                        ),
                    "workoutId",
                )
                .put(
                    "oneOf",
                    JSONArray("""[{"required":["exerciseId"]},{"required":["exerciseIds"]}]"""),
                )
        McpTool.REPLACE_WORKOUT_EXERCISE -> idSchema("workoutId", "workoutExerciseId", "exerciseId")
        McpTool.DELETE_WORKOUT_EXERCISE -> idSchema("workoutId", "workoutExerciseId")
        McpTool.DELETE_EXERCISE -> idSchema("exerciseId")
        McpTool.DELETE_ROUTINE -> idSchema("routineId")
        McpTool.DELETE_ACTIVE_WORKOUT,
        McpTool.DELETE_HISTORY -> idSchema("workoutId")
        McpTool.DELETE_ITEM -> idSchema("itemId")
        McpTool.DELETE_RECIPE -> idSchema("recipeId")
    }

private fun pageProperties() =
    JSONObject(
        """{
            "offset":{"type":"integer","minimum":0,"default":0},
            "limit":{"type":"integer","minimum":1,"maximum":200,"default":100}
        }"""
    )

private fun objectSchema(properties: JSONObject, vararg required: String) =
    JSONObject()
        .put("type", "object")
        .put("additionalProperties", false)
        .put("properties", properties)
        .put("required", JSONArray(required.toList()))

private fun idField() = JSONObject().put("type", "integer")

private fun idSchema(vararg keys: String) =
    objectSchema(JSONObject().apply { keys.forEach { put(it, idField()) } }, *keys)

private fun itemSchema(edit: Boolean): JSONObject {
    val properties =
        JSONObject(
            """{
        "name":{"type":"string","minLength":1,"maxLength":200},
        "weightGrams":{"type":"number","exclusiveMinimum":0},
        "price":{"type":"number","minimum":0},
        "defaultPortionGrams":{"type":["number","null"],"exclusiveMinimum":0}
    }"""
        )
    for (metric in FoodMetric.inputs) {
        if (metric == FoodMetric.WEIGHT || metric == FoodMetric.PRICE) continue
        properties.put(
            metric.mcpField,
            JSONObject("""{"type":"number","minimum":0,"maximum":100}"""),
        )
    }
    return if (edit) objectSchema(properties.put("itemId", idField()), "itemId")
    else objectSchema(properties, "name", "weightGrams")
}

private fun recipeSchema(edit: Boolean): JSONObject {
    val properties =
        JSONObject(
            """{
        "name":{"type":"string","minLength":1,"maxLength":200},
        "items":{"type":"array","minItems":1,"maxItems":200,"items":{
            "type":"object","additionalProperties":false,"required":["itemId","grams"],
            "properties":{"itemId":{"type":"integer"},"grams":{"type":"number","exclusiveMinimum":0}}
        }}
    }"""
        )
    return if (edit) objectSchema(properties.put("recipeId", idField()), "recipeId")
    else objectSchema(properties, "name", "items")
}

private fun planSchema(tool: McpTool): JSONObject {
    val schema =
        JSONObject(
            """{
                    "type":"object", "additionalProperties":false, "required":["name","exercises"],
                    "properties":{
                        "name":{"type":"string","minLength":1,"maxLength":200},
                        "defaultRestSeconds":{"type":"integer","minimum":0,"maximum":2147483647,"default":120},
                        "autoStartCardio":{"type":"boolean","default":true,"description":"Automatically start the next timed cardio set when there is no rest."},
                        "exercises":{"type":"array","minItems":1,"maxItems":200,"items":{
                            "type":"object","additionalProperties":false,"required":["exerciseId"],
                            "properties":{
                                "exerciseId":{"type":"integer"},
                                "tag":{"type":["string","null"],"maxLength":200},
                                "manualMeasurement":{"type":"boolean"},
                                "pauseEverySecondSet":{"type":"boolean"},
                                "restSecondsOverride":{"type":["integer","null"],"minimum":0,"maximum":2147483647},
                                "note":{"type":"string","maxLength":10000},
                                "plannedSets":{"type":"array","minItems":1,"maxItems":100,"items":{
                                    "type":"object","additionalProperties":false,"properties":{
                                        "type":{"type":"string","enum":["WARMUP","NORMAL","FAILURE"],"default":"NORMAL"},
                                        "weightKg":{"type":"number","default":0},
                                        "reps":{"type":"integer","minimum":0,"maximum":2147483647,"default":8},
                                        "holdSeconds":{"type":"integer","minimum":0,"maximum":2147483647},
                                        "targetZone":{"type":["integer","null"],"minimum":1,"maximum":5,"description":"Cardio heart rate zone. Use null to clear."},
                                        "side":{"type":"string","enum":["BOTH","LEFT","RIGHT"],"default":"BOTH"}
                                    }
                                }}
                            }
                        }}
                    }
                }"""
        )
    if (tool == McpTool.CREATE_ROUTINE) return schema
    val fields = schema.getJSONObject("properties")
    val row = fields.getJSONObject("exercises").getJSONObject("items")
    val rowFields = row.getJSONObject("properties")
    val setFields =
        rowFields
            .getJSONObject("plannedSets")
            .getJSONObject("items")
            .getJSONObject("properties")
            .put("id", idField())
    // Defaults apply only to new rows. Omitted fields on existing rows retain their values.
    for (properties in listOf(fields, setFields)) {
        properties.keys().forEach { properties.getJSONObject(it).remove("default") }
    }
    if (tool == McpTool.EDIT_WORKOUT_EXERCISE) {
        rowFields.remove("exerciseId")
        setFields.put(
            "actualHoldSeconds",
            JSONObject("""{"type":"integer","minimum":0,"maximum":2147483647}"""),
        )
        setFields.put("done", JSONObject().put("type", "boolean"))
        rowFields.put("workoutId", idField()).put("workoutExerciseId", idField())
        return objectSchema(rowFields, "workoutId", "workoutExerciseId")
    }
    schema.put("required", JSONArray().put("routineId"))
    fields.put("routineId", idField())
    row.put("anyOf", JSONArray("""[{"required":["id"]},{"required":["exerciseId"]}]"""))
    row.remove("required")
    rowFields.put("id", idField())
    return schema
}

private fun exerciseSchema(edit: Boolean): JSONObject {
    val properties =
        JSONObject(
            """{
            "name":{"type":"string","minLength":1,"maxLength":200},
            "type":{"type":"string","enum":["REPETITIONS","TIMED"]},
            "asymmetric":{"type":"boolean"},
            "primaryMuscle":{"type":"string","maxLength":2000},
            "secondaryMuscles":{"type":"string","maxLength":2000,"description":"Comma-separated muscle groups. An empty string clears the list."},
            "minimumHoldSeconds":{"type":"integer","minimum":0,"maximum":2147483647},
            "weighted":{"type":"boolean"},
            "cardio":{"type":"boolean","description":"Marks cardio exercises eligible for zero-rest timer auto-start when enabled in the workout. Defaults to false."},
            "liveMeasurement":{"type":"boolean","description":"Requires type TIMED and weighted true."}
        }"""
        )
    properties
        .getJSONObject("primaryMuscle")
        .put(
            "description",
            "Required unless cardio is true. Cardio exercises may omit it or use an empty string. Omitted fields on edits keep their current values. Use comma-separated primary groups from ${MuscleGroups.all.joinToString()}. Case-insensitive. Front delts and rear delts are accepted aliases.",
        )
    if (edit) {
        properties.put(
            "exerciseId",
            JSONObject().put("type", "integer"),
        )
        properties.put(
            "imageBase64",
            JSONObject()
                .put("type", JSONArray(listOf("string", "null")))
                .put("minLength", 1)
                .put("maxLength", MAX_IMAGE_BASE64_LENGTH)
                .put(
                    "description",
                    "Attach or replace a picture using standard base64 image bytes (PNG, JPEG, WebP or another Android-supported format), at most 5 MiB decoded. No data URL prefix or whitespace. Omit to keep the current picture; null removes it. Stored as WebP, at most 1024 pixels on the longest edge. Returns imageFile, not the image bytes.",
                ),
        )
    }
    val schema =
        JSONObject()
            .put("type", "object")
            .put("additionalProperties", false)
            .put(
                "required",
                JSONArray(if (edit) listOf("exerciseId") else listOf("name")),
            )
            .put("properties", properties)
    if (!edit)
        schema.put(
            "anyOf",
            JSONArray(
                """[
        {"required":["cardio"],"properties":{"cardio":{"const":true}}},
        {"required":["primaryMuscle"],"properties":{"primaryMuscle":{"minLength":1}}}
    ]"""
            ),
        )
    return schema
}

internal const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
internal const val MAX_IMAGE_BASE64_LENGTH = 4 * ((MAX_IMAGE_BYTES + 2) / 3)
