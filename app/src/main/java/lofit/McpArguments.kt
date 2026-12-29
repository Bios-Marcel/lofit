package lofit

import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.only(vararg allowed: String) {
    keys().forEach { require(it in allowed) { "Unknown field: $it" } }
}

internal fun JSONObject.string(key: String, maxLength: Int): String {
    val value = opt(key) as? String ?: throw IllegalArgumentException("$key must be a string")
    require(value.length <= maxLength) { "$key is too long" }
    return value
}

internal fun JSONObject.boolean(key: String, default: Boolean): Boolean {
    if (!has(key)) return default
    return opt(key) as? Boolean ?: throw IllegalArgumentException("$key must be a boolean")
}

internal fun JSONObject.integer(
    key: String,
    default: Int,
    min: Int = 0,
    max: Int = Int.MAX_VALUE,
): Int {
    if (!has(key)) return default
    val value =
        (opt(key) as? Number)?.toDouble()
            ?: throw IllegalArgumentException("$key must be an integer")
    require(value.isFinite() && value >= min && value <= max && value == value.toInt().toDouble()) {
        "$key must be an integer between $min and $max"
    }
    return value.toInt()
}

internal fun JSONObject.array(key: String, min: Int, max: Int): JSONArray {
    val value = opt(key) as? JSONArray ?: throw IllegalArgumentException("$key must be an array")
    require(value.length() in min..max) { "$key must contain $min to $max items" }
    return value
}

internal inline fun <reified T : Enum<T>> JSONObject.enum(key: String, default: T): T {
    if (!has(key)) return default
    return enumValues<T>().firstOrNull { it.name == opt(key) }
        ?: throw IllegalArgumentException(
            "Invalid $key; use ${enumValues<T>().joinToString { it.name }}"
        )
}

internal fun JSONObject.exerciseKey(): Long =
    when (val key = opt("exerciseId")) {
        is Long -> key
        is Int -> key.toLong()
        // LEGACY: Older MCP clients send the exercise slug or the decimal ID as text.
        is String -> key.toLongOrNull() ?: catalogId(key)
        else -> throw IllegalArgumentException("Invalid exerciseId")
    }

internal fun JSONObject.id(key: String): Long = requireId(opt(key), key)

internal fun requireId(value: Any?, key: String): Long =
    when (value) {
        is Long -> value
        is Int -> value.toLong()
        else -> throw IllegalArgumentException("$key must be an integer")
    }

internal fun JSONObject.number(key: String): Double =
    (opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() }
        ?: throw IllegalArgumentException("$key must be a finite number")

internal fun JSONObject.title(existing: String?): String {
    val value = if (has("name")) string("name", 200).trim() else existing
    require(!value.isNullOrBlank()) { "name must not be blank" }
    return value
}

internal fun JSONArray.row(index: Int): JSONObject =
    optJSONObject(index) ?: throw IllegalArgumentException("Expected an object at index $index")
