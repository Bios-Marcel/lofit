package lofit

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import androidx.core.database.sqlite.transaction
import org.json.JSONArray
import org.json.JSONObject

internal class WorkoutStore(context: Context) : LofitDatabase(context) {
    data class Data(val state: JSONObject?, val history: JSONArray)

    fun read(): Data {
        val db = readableDatabase
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // LEGACY: Android 14 needs a regular transaction to read all tables in one snapshot.
            return db.transaction(exclusive = false) { readData() }
        }
        db.beginTransactionReadOnly()
        try {
            return db.readData()
        } finally {
            db.endTransaction()
        }
    }

    data class EncodedState(
        val settings: Map<String, String>,
        val exercises: List<String>,
        val routines: List<String>,
        val records: Map<Long, String>,
        val recency: Map<Long, Long>,
        val activeWorkout: String?,
    )

    // LEGACY: Migrated documents may contain fields unknown to current models. Preserve them.
    fun save(
        state: JSONObject? = null,
        history: JSONArray? = null,
        additionalWrites: SQLiteDatabase.() -> Unit = {},
    ) {
        saveEncoded(state?.let(::legacyState), history?.mapObjects { it.toString() }) {
            // A full JSON replacement also replaces the old catalog snapshots.
            if (state != null) delete("exercise_catalog", "position < 0", null)
            additionalWrites()
        }
    }

    fun saveEncoded(
        state: EncodedState? = null,
        history: List<String>? = null,
        additionalWrites: SQLiteDatabase.() -> Unit = {},
    ) {
        writableDatabase.writeData {
            state?.let { writeState(it) }
            history?.let { writeList("workout_history", it) }
            additionalWrites()
        }
    }

    fun saveHeartRates(id: Long, readings: List<HeartRateReading>) {
        writableDatabase.writeData {
            compileStatement(
                    "INSERT OR REPLACE INTO workout_heart_rates (workout_id, time, bpm) VALUES (?, ?, ?)"
                )
                .use { insert ->
                    insert.bindLong(1, id)
                    for (reading in readings) {
                        insert.bindLong(2, reading.time)
                        insert.bindLong(3, reading.bpm.toLong())
                        insert.executeInsert()
                    }
                }
        }
    }

    fun sensorSamples(workout: WorkoutSession): WorkoutHeartRateSamples {
        val samples = WorkoutHeartRateSamples(workout.intervals, repeatMissingSeconds = true)
        readableDatabase
            .rawQuery(
                "SELECT time, bpm FROM workout_heart_rates WHERE workout_id = ? ORDER BY time",
                arrayOf(workout.id.toString()),
            )
            .use { rows ->
                while (rows.moveToNext()) {
                    // finish() can trim the start into a run of identical readings. In time
                    // order, only the last value at or before that boundary survives.
                    samples.add(maxOf(workout.startedAt, rows.getLong(0)), rows.getDouble(1))
                }
            }
        return samples
    }

    fun importLegacy(
        state: JSONObject,
        history: JSONArray,
        verify: (Data) -> Unit,
        importBody: SQLiteDatabase.() -> Unit,
    ) {
        save(state, history) {
            importBody()
            verify(readData())
        }
    }

    private fun SQLiteDatabase.readData() = Data(readState(), readList("workout_history"))

    private fun SQLiteDatabase.readState(): JSONObject? {
        val state = JSONObject()
        readValues("workout_settings", "name", "value") { name, value ->
            state.put(name, JSONArray(value).get(0))
        }
        if (state.length() == 0) return null
        state.put("exercises", readList("exercise_catalog"))
        state.put("routines", readList("workout_routines"))
        state.put("exerciseRecords", readMap("exercise_records", "payload") { JSONArray(it) })
        state.put(
            "exerciseLastSelectedAt",
            readMap("exercise_recency", "selected_at") { it.toLong() },
        )
        state.put("activeWorkout", JSONObject.NULL)
        readValues("active_workout", "id", "payload") { _, payload ->
            state.put("activeWorkout", JSONObject(payload))
        }
        return state
    }

    private fun SQLiteDatabase.readList(table: String): JSONArray =
        JSONArray().apply {
            val where = if (table == "exercise_catalog") "WHERE position >= 0" else ""
            readValues(table, "position", "payload", where) { _, payload ->
                put(JSONObject(payload))
            }
        }

    private fun SQLiteDatabase.readMap(
        table: String,
        column: String,
        decode: (String) -> Any,
    ): JSONObject =
        JSONObject().apply {
            readValues(table, "exercise_id", column) { id, value ->
                put(id, decode(value))
            }
        }

    private fun legacyState(state: JSONObject): EncodedState {
        val sections =
            setOf(
                "exercises",
                "routines",
                "exerciseRecords",
                "exerciseLastSelectedAt",
                "activeWorkout",
            )
        val settings = buildMap {
            for (key in state.keys()) {
                if (key !in sections) put(key, jsonArray { value(state.get(key)) })
            }
        }
        return EncodedState(
            settings,
            state.optJSONArray("exercises")?.mapObjects { it.toString() }.orEmpty(),
            state.optJSONArray("routines")?.mapObjects { it.toString() }.orEmpty(),
            buildMap {
                state.optJSONObject("exerciseRecords")?.let { records ->
                    for (id in records.keys()) put(id.toLong(), records.getJSONArray(id).toString())
                }
            },
            buildMap {
                state.optJSONObject("exerciseLastSelectedAt")?.let { recency ->
                    for (id in recency.keys()) put(id.toLong(), recency.getLong(id))
                }
            },
            state.optJSONObject("activeWorkout")?.toString(),
        )
    }

    private fun SQLiteDatabase.writeState(state: EncodedState) {
        delete("workout_settings", null, null)
        for ((key, payload) in state.settings) {
            execSQL(
                "INSERT INTO workout_settings (name, value) VALUES (?, ?)",
                arrayOf(key, payload),
            )
        }
        writeList("exercise_catalog", state.exercises)
        writeList("workout_routines", state.routines)

        delete("exercise_records", null, null)
        for ((id, payload) in state.records) {
            execSQL(
                "INSERT INTO exercise_records (exercise_id, payload) VALUES (?, ?)",
                arrayOf<Any>(id, payload),
            )
        }
        delete("exercise_recency", null, null)
        for ((id, time) in state.recency) {
            execSQL(
                "INSERT INTO exercise_recency (exercise_id, selected_at) VALUES (?, ?)",
                arrayOf(id, time),
            )
        }
        delete("active_workout", null, null)
        state.activeWorkout?.let {
            insertOrThrow(
                "active_workout",
                null,
                ContentValues().apply {
                    put("id", 1)
                    put("payload", it)
                },
            )
        }
    }

    private fun SQLiteDatabase.writeList(table: String, records: List<String>) {
        delete(table, "position >= ?", arrayOf(records.size.toString()))
        // Most entries are unchanged on a frequent state save.
        compileStatement(
                """
                INSERT INTO $table (position, payload) VALUES (?, ?)
                ON CONFLICT(position) DO UPDATE SET payload = excluded.payload
                WHERE $table.payload != excluded.payload
                """
                    .trimIndent()
            )
            .use { statement ->
                for (index in records.indices) {
                    statement.bindLong(1, index.toLong())
                    statement.bindString(2, records[index])
                    statement.execute()
                }
            }
    }
}

internal fun SQLiteDatabase.readValues(
    table: String,
    key: String,
    value: String,
    where: String = "",
    read: (String, String) -> Unit,
) {
    // Read large payloads by key so they never have to fit in Android's CursorWindow.
    rawQuery(
            """
            SELECT $key, CASE WHEN length(CAST($value AS BLOB)) <= 262144 THEN $value END
            FROM $table $where ORDER BY $key
            """
                .trimIndent(),
            null,
        )
        .use { rows ->
            compileStatement("SELECT $value FROM $table WHERE $key = ?").use { largeValue ->
                while (rows.moveToNext()) {
                    val id = rows.getString(0)
                    val payload =
                        rows.getString(1)
                            ?: largeValue.run {
                                bindString(1, id)
                                simpleQueryForString()
                            }
                    read(id, payload)
                }
            }
        }
}
