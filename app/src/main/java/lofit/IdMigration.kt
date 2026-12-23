package lofit

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

// LEGACY: Versions 5–10 used text keys. Map each key consistently across tables and JSON.
internal class LegacyIds(private val context: Context? = null) {
    private val hevy by lazy {
        context?.takeUnless { it is AppBackup.BackupContext }?.let { HevySettings(it) }
    }
    private val linkedWorkouts = mutableSetOf<Long>()
    private val assigned = mutableMapOf<String, Long>()
    private val exerciseNames = mutableMapOf<Long, String>()

    fun id(value: Any, exercise: Boolean = false): Long {
        if (value is Number) return value.toLong()
        require(value is String && value.isNotBlank())
        val uuid =
            if (value.length == 36) runCatching { UUID.fromString(value) }.getOrNull() else null
        if (exercise && uuid == null) {
            value.toLongOrNull()?.let {
                return it
            }
            val id = catalogId(value)
            check(exerciseNames.getOrPut(id) { value } == value)
            return id
        }
        return assigned.getOrPut(uuid?.toString() ?: value) { newId() }
    }

    fun convert(value: Any, catalog: Boolean = false, loggedSet: Boolean = false) {
        when (value) {
            is JSONArray ->
                for (i in 0 until value.length()) convert(value.get(i), catalog, loggedSet)
            is JSONObject -> {
                val trimFields = loggedSet || value.has("set")
                val keys = value.keys().asSequence().toList()
                for (key in keys) {
                    val entry = value.get(key)
                    if (trimFields && isEmptyField(entry)) {
                        value.remove(key)
                        continue
                    }
                    if (entry === JSONObject.NULL) continue
                    when (key) {
                        "set",
                        "volumeSet",
                        "bodyweightRepsSet" -> convert(entry, loggedSet = true)
                        // Shared plans also use "sets", but identify exercises by "movement".
                        "sets" -> convert(entry, loggedSet = value.has("exerciseId"))
                        "id",
                        "exerciseId",
                        "plannedSetId",
                        "sourceRoutineExerciseId",
                        "supersetId",
                        "movement" -> {
                            if (
                                key == "id" &&
                                    entry is String &&
                                    entry.startsWith("demo-") &&
                                    (value.has("intervals") || value.has("startedAt"))
                            ) {
                                value.put("demoLabel", entry)
                            }
                            val local =
                                id(entry, catalog || key == "exerciseId" || key == "movement")
                            if (key == "id" && entry is String && value.has("intervals")) {
                                val start =
                                    value
                                        .getJSONArray("intervals")
                                        .getJSONObject(0)
                                        .getLong("startedAt")
                                hevy?.migrateExport(entry, local, start)
                            }
                            value.put(key, local)
                        }
                        "exerciseRecords",
                        "exerciseLastSelectedAt" -> {
                            val old = value.getJSONObject(key)
                            val mapped = JSONObject()
                            for (name in old.keys()) {
                                val record = old.get(name)
                                convert(record)
                                mapped.put(id(name, true).toString(), record)
                            }
                            value.put(key, mapped)
                        }
                        else ->
                            convert(
                                entry,
                                key == "movements" ||
                                    key == "exercises" && value.has("schemaVersion"),
                            )
                    }
                }
            }
        }
    }

    private fun isEmptyField(value: Any): Boolean =
        when (value) {
            is Number -> value.toDouble() == 0.0
            is JSONArray -> value.length() == 0
            is JSONObject -> value.length() == 0
            else -> value === JSONObject.NULL || value == false || value == ""
        }

    // LEGACY: A separate weight database may be opened before the old JSON files.
    // Keep links across process restarts until both imports have committed.
    fun workoutId(value: Any) = id(value).also(linkedWorkouts::add)

    fun readLinks(db: SQLiteDatabase) {
        db.rawQuery("SELECT name FROM sqlite_master WHERE name='legacy_links'", null).use {
            if (!it.moveToFirst()) return
        }
        db.rawQuery("SELECT old_key, local_id FROM legacy_links", null).use {
            while (it.moveToNext()) assigned[it.getString(0)] = it.getLong(1)
        }
    }

    fun saveLinks(db: SQLiteDatabase) {
        if (linkedWorkouts.isEmpty()) return
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS legacy_links(old_key TEXT PRIMARY KEY, local_id INTEGER NOT NULL)"
        )
        for ((key, local) in assigned) {
            if (local !in linkedWorkouts) continue
            db.execSQL(
                "INSERT OR REPLACE INTO legacy_links VALUES (?,?)",
                arrayOf<Any>(key, local),
            )
        }
    }
}

// SQLiteOpenHelper wraps the upgrade in one transaction. Rename parents before children.
internal fun SQLiteDatabase.migrateIds(
    context: Context,
    keepLinks: Boolean,
    createTables: () -> Unit,
) {
    val ids = LegacyIds(context)
    val keys =
        linkedMapOf(
            "ingredients" to listOf("id"),
            "recipes" to listOf("id"),
            "recipe_items" to listOf("recipe", "ingredient"),
            "meals" to listOf("id", "recipe_id", "item_id"),
            "meal_items" to listOf("meal"),
            "body_weights" to listOf("workout_id"),
            "body_measurements" to listOf("id"),
            "exercise_records" to listOf("exercise_id"),
            "exercise_recency" to listOf("exercise_id"),
            "workout_heart_rates" to listOf("workout_id"),
        )
    val existing =
        rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use {
            buildSet { while (it.moveToNext()) add(it.getString(0)) }
        }
    val tables = keys.keys.filter { it in existing }
    for (table in tables) execSQL("ALTER TABLE $table RENAME TO old_$table")
    createTables()
    loadIdSequence()
    for (table in tables) {
        if (table == "workout_heart_rates") copyHeartRates(ids)
        else copyWithIds(table, keys.getValue(table), ids)
    }
    for (table in tables.asReversed()) execSQL("DROP TABLE old_$table")
    for (table in
        listOf(
            "exercise_catalog",
            "workout_history",
            "workout_routines",
            "active_workout",
            "exercise_records",
        )) {
        convertPayloads(table, "payload", ids)
    }
    convertPayloads("workout_settings", "value", ids)
    execSQL(
        "UPDATE workout_settings SET value='[7]' WHERE name='schemaVersion' AND value IN ('[5]', '[6]')"
    )
    if (keepLinks) ids.saveLinks(this)
    saveIdSequence()
    rawQuery("PRAGMA foreign_key_check", null).use { check(!it.moveToFirst()) }
}

private fun SQLiteDatabase.convertPayloads(table: String, column: String, ids: LegacyIds) {
    // Read one document at a time without Android's CursorWindow limit. Snapshot keys
    // before updating to avoid modifying a table under an active cursor.
    val keys =
        rawQuery("SELECT rowid FROM $table", null).use { rows ->
            buildList { while (rows.moveToNext()) add(rows.getLong(0)) }
        }
    compileStatement("SELECT $column FROM $table WHERE rowid=?").use { read ->
        compileStatement("UPDATE $table SET $column=? WHERE rowid=?").use { write ->
            for (key in keys) {
                read.bindLong(1, key)
                val text = read.simpleQueryForString()
                val json =
                    if (text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text)
                ids.convert(json, table == "exercise_catalog")
                val updated = json.toString()
                if (updated != text) {
                    write.bindString(1, updated)
                    write.bindLong(2, key)
                    check(write.executeUpdateDelete() == 1)
                }
            }
        }
    }
}

private fun Cursor.key(index: Int): Any =
    when (getType(index)) {
        Cursor.FIELD_TYPE_INTEGER -> getLong(index)
        else -> getString(index)
    }

private fun SQLiteDatabase.copyWithIds(table: String, keys: List<String>, ids: LegacyIds) {
    val columns =
        rawQuery("PRAGMA table_info($table)", null).use { rows ->
            buildList {
                // Lines have no explicit primary key. Keep their order.
                if (table == "recipe_items" || table == "meal_items") add("rowid")
                while (rows.moveToNext()) add(rows.getString(1))
            }
        }
    val projection = columns.joinToString { if (it in keys) "?${keys.indexOf(it) + 1}" else it }
    val sql =
        "INSERT INTO $table (${columns.joinToString()}) SELECT $projection FROM old_$table WHERE rowid = ?"
    compileStatement(sql).use { insert ->
        rawQuery("SELECT rowid, ${keys.joinToString()} FROM old_$table ORDER BY rowid", null).use {
            rows ->
            while (rows.moveToNext()) {
                keys.forEachIndexed { index, key ->
                    val n = index + 1
                    if (rows.isNull(n)) insert.bindNull(n)
                    else if (key == "workout_id") insert.bindLong(n, ids.workoutId(rows.key(n)))
                    else insert.bindLong(n, ids.id(rows.key(n), key == "exercise_id"))
                }
                insert.bindLong(keys.size + 1, rows.getLong(0))
                check(insert.executeUpdateDelete() == 1)
            }
        }
    }
}

private fun SQLiteDatabase.copyHeartRates(ids: LegacyIds) {
    rawQuery("SELECT DISTINCT workout_id FROM old_workout_heart_rates", null).use { rows ->
        while (rows.moveToNext()) {
            val old = rows.key(0)
            execSQL(
                """INSERT INTO workout_heart_rates (workout_id, time, bpm)
                   SELECT ?, time, bpm FROM old_workout_heart_rates WHERE workout_id = ?""",
                arrayOf(ids.workoutId(old), old),
            )
        }
    }
}
