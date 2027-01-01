package lofit

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONObject

internal open class LofitDatabase(private val context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, 19) {
    companion object {
        const val DATABASE_NAME = "data.db"
        const val LEGACY_FOOD_DATABASE = "food.db"
        const val LEGACY_WEIGHT_DATABASE = "body-weight.db"
        private val renameLock = Any()
    }

    init {
        synchronized(renameLock) {
            val current = context.getDatabasePath(DATABASE_NAME)
            val previous = context.getDatabasePath(LEGACY_FOOD_DATABASE)
            if (!current.exists() && previous.isFile) {
                // LEGACY: Fold any WAL into the main file before moving the original food database.
                SQLiteDatabase.openDatabase(previous.path, null, SQLiteDatabase.OPEN_READWRITE) {}
                    .use { db ->
                        db.rawQuery("PRAGMA journal_mode = DELETE", null).use {
                            check(
                                it.moveToFirst() &&
                                    it.getString(0).equals("delete", ignoreCase = true)
                            ) {
                                "Could not checkpoint the food database"
                            }
                        }
                    }
                Files.move(previous.toPath(), current.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }
        }
    }

    private val amountColumns = FoodMetric.inputs.joinToString { "${it.name} REAL NOT NULL" }
    private val mealRecipeColumn = "recipe_id INTEGER REFERENCES recipes(id) ON DELETE SET NULL"
    private val mealRecipeIndex = "CREATE INDEX meal_recipe_day ON meals(recipe_id, day)"
    private val mealItemColumn = "item_id INTEGER REFERENCES ingredients(id) ON DELETE SET NULL"
    private val mealItemIndex = "CREATE INDEX meal_item_day ON meals(item_id, day)"
    private val singleItemColumn = "single_item INTEGER NOT NULL DEFAULT 0"
    private val freeEntryColumn = "free_entry INTEGER NOT NULL DEFAULT 0"
    private val manualCaloriesColumn = "manual_calories REAL"
    private val itemCountColumn = "item_count INTEGER NOT NULL DEFAULT 1 CHECK (item_count >= 1)"

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        createTables(db)
        createIndexes(db)
    }

    private fun createTables(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS id_sequence (last_id INTEGER NOT NULL CHECK (last_id >= 0))"
        )
        db.execSQL("INSERT INTO id_sequence SELECT 0 WHERE NOT EXISTS (SELECT 1 FROM id_sequence)")
        db.execSQL(
            "CREATE TABLE ingredients (id INTEGER PRIMARY KEY, name TEXT NOT NULL, image TEXT, $amountColumns, crop TEXT, default_portion_grams REAL)"
        )
        db.execSQL("CREATE TABLE recipes (id INTEGER PRIMARY KEY, name TEXT NOT NULL)")
        db.execSQL(
            "CREATE TABLE recipe_items (recipe INTEGER NOT NULL REFERENCES recipes(id) ON DELETE CASCADE, ingredient INTEGER NOT NULL REFERENCES ingredients(id), grams REAL NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE meals (id INTEGER PRIMARY KEY, name TEXT NOT NULL, day TEXT NOT NULL, $mealRecipeColumn, $mealItemColumn, $singleItemColumn, $freeEntryColumn)"
        )
        // Store the actual quantities and cost at cooking time, including substitutions.
        db.execSQL(
            "CREATE TABLE meal_items (meal INTEGER NOT NULL REFERENCES meals(id) ON DELETE CASCADE, name TEXT NOT NULL, $amountColumns, $manualCaloriesColumn, $itemCountColumn)"
        )
        createFoodGoals(db)
        createBodyTables(db)
        createHealthMeasurements(db)
        createWorkoutTables(db)
        createHeartRateTable(db)
    }

    private fun createIndexes(db: SQLiteDatabase) {
        db.execSQL("CREATE INDEX recipe_item_parent ON recipe_items(recipe)")
        db.execSQL("CREATE INDEX meal_item_parent ON meal_items(meal)")
        db.execSQL("CREATE INDEX meal_day ON meals(day)")
        db.execSQL(mealRecipeIndex)
        db.execSQL(mealItemIndex)
        db.execSQL("CREATE INDEX body_weight_time ON body_weights(time, id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 5..18) { "Unsupported food database schema: $oldVersion" }
        if (oldVersion == 5) {
            // LEGACY: Version 5 identified single-item meals by their source item alone.
            db.execSQL("ALTER TABLE meals ADD COLUMN $singleItemColumn")
            db.execSQL("UPDATE meals SET single_item = 1 WHERE item_id IS NOT NULL")
        }
        if (oldVersion < 7) {
            // LEGACY: Earlier schemas calculate every meal's calories from its item macros.
            db.execSQL("ALTER TABLE meals ADD COLUMN $freeEntryColumn")
            db.execSQL("ALTER TABLE meal_items ADD COLUMN $manualCaloriesColumn")
        }
        // LEGACY: Earlier meals stored only the total weight, treated as one portion.
        if (oldVersion < 9) db.execSQL("ALTER TABLE meal_items ADD COLUMN $itemCountColumn")
        if (oldVersion < 11) {
            val legacyWeights = context.getDatabasePath(LEGACY_WEIGHT_DATABASE).isFile
            db.migrateIds(context, hasLegacyFiles() || legacyWeights) { createTables(db) }
            createIndexes(db)
        }
        if (oldVersion < 12) db.migrateCardioRecords()
        if (oldVersion < 15) db.migrateExerciseCatalog()
        when (oldVersion) {
            16 -> splitHealthMeasurements(db)
            17,
            18 -> {
                // LEGACY: Earlier weight entries have no paired impedance.
                if (oldVersion == 17)
                    db.execSQL("ALTER TABLE health_measurements ADD COLUMN impedance_ohms INTEGER")
                mergeBloodPressure(db)
            }
            else -> createHealthMeasurements(db)
        }
    }

    private fun mergeBloodPressure(db: SQLiteDatabase) {
        // LEGACY: Versions 17–18 saved a pair as consecutive IDs, systolic first.
        // Match the exact timestamp too. Leave unmatched values available for correction.
        db.execSQL("ALTER TABLE health_measurements ADD COLUMN diastolic INTEGER")
        db.execSQL(
            """
            UPDATE health_measurements AS upper
            SET diastolic = lower.value
            FROM health_measurements AS lower
            WHERE upper.metric = 'SYSTOLIC' AND lower.metric = 'DIASTOLIC'
              AND lower.id = upper.id + 1 AND lower.measured_at = upper.measured_at
            """
                .trimIndent()
        )
        db.execSQL(
            """
            DELETE FROM health_measurements WHERE metric = 'DIASTOLIC'
            AND id IN (SELECT id + 1 FROM health_measurements WHERE diastolic IS NOT NULL)
            """
                .trimIndent()
        )
    }

    private fun splitHealthMeasurements(db: SQLiteDatabase) {
        // LEGACY: Version 16 stored pressure and pulse together. Separate only the pulse.
        db.execSQL("ALTER TABLE health_measurements RENAME TO combined_health")
        createHealthMeasurements(db)
        db.loadIdSequence()
        db.rawQuery(
                "SELECT measured_at, systolic, diastolic, resting_bpm FROM combined_health ORDER BY id",
                null,
            )
            .use { rows ->
                while (rows.moveToNext()) {
                    val time = rows.getLong(0)
                    val lower = if (rows.isNull(2)) null else rows.getInt(2)
                    if (!rows.isNull(1)) {
                        db.saveHealthMeasurement(
                            HealthMeasurement(
                                HealthMetric.SYSTOLIC,
                                rows.getInt(1),
                                time,
                                diastolic = lower,
                            )
                        )
                    } else if (lower != null) {
                        db.saveHealthMeasurement(
                            HealthMeasurement(HealthMetric.DIASTOLIC, lower, time)
                        )
                    }
                    if (!rows.isNull(3))
                        db.saveHealthMeasurement(
                            HealthMeasurement(HealthMetric.RESTING_HEART_RATE, rows.getInt(3), time)
                        )
                }
            }
        db.saveIdSequence()
        db.execSQL("DROP TABLE combined_health")
    }

    private fun createHealthMeasurements(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS health_measurements (
                id INTEGER PRIMARY KEY,
                measured_at INTEGER NOT NULL,
                metric TEXT NOT NULL,
                value INTEGER NOT NULL CHECK (value > 0),
                impedance_ohms INTEGER,
                diastolic INTEGER
            )
            """
                .trimIndent()
        )
    }

    private fun createHeartRateTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS workout_heart_rates (
                workout_id INTEGER NOT NULL,
                time INTEGER NOT NULL,
                bpm INTEGER NOT NULL CHECK (bpm > 0),
                PRIMARY KEY (workout_id, time)
            ) WITHOUT ROWID
            """
                .trimIndent()
        )
    }

    private fun createFoodGoals(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS food_goals (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                calories INTEGER,
                protein INTEGER,
                salt_limit REAL NOT NULL,
                sugar_limit REAL NOT NULL
            )
            """
                .trimIndent()
        )
    }

    private fun createBodyTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE body_weights (
                id INTEGER PRIMARY KEY,
                workout_id INTEGER UNIQUE,
                time INTEGER NOT NULL,
                kilograms REAL NOT NULL CHECK (kilograms > 0)
            )
            """
                .trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE body_measurements (
                id INTEGER PRIMARY KEY,
                body_part TEXT NOT NULL,
                side TEXT NOT NULL,
                centimeters REAL NOT NULL CHECK (centimeters > 0),
                measured_at INTEGER NOT NULL
            )
            """
                .trimIndent()
        )
    }

    private fun createWorkoutTables(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS workout_settings (name TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)"
        )
        for (table in listOf("exercise_catalog", "workout_routines", "workout_history")) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS $table (position INTEGER PRIMARY KEY, payload TEXT NOT NULL)"
            )
        }
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS exercise_records (exercise_id INTEGER PRIMARY KEY NOT NULL, payload TEXT NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS exercise_recency (exercise_id INTEGER PRIMARY KEY NOT NULL, selected_at INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS active_workout (id INTEGER PRIMARY KEY CHECK (id = 1), payload TEXT NOT NULL)"
        )
    }

    private fun hasLegacyFiles() =
        listOf("lofit-data.json", "lofit-history.json").any { name ->
            java.io.File(context.filesDir, name).exists() ||
                java.io.File(context.filesDir, "$name.bak").exists()
        }

    override fun onOpen(db: SQLiteDatabase) {
        db.loadIdSequence()
        if (db.isReadOnly) return
        // LEGACY: Earlier schema 8 builds created only the food and body tables.
        val tables =
            db.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name IN ('workout_settings', 'food_goals')",
                    null,
                )
                .use { rows -> buildSet { while (rows.moveToNext()) add(rows.getString(0)) } }
        if ("workout_settings" !in tables) db.transaction { createWorkoutTables(this) }
        if ("food_goals" !in tables) createFoodGoals(db)

        val previous = context.getDatabasePath(LEGACY_WEIGHT_DATABASE)
        if (!previous.isFile) return
        // LEGACY: Preserve weights saved by builds that used a dedicated SQLite file.
        SQLiteDatabase.openDatabase(previous.path, null, SQLiteDatabase.OPEN_READONLY) {}
            .use { old ->
                db.writeData {
                    val ids = LegacyIds().apply { readLinks(db) }
                    old.rawQuery(
                            "SELECT workout_id, time, kilograms FROM body_weights ORDER BY id",
                            null,
                        )
                        .use { rows ->
                            while (rows.moveToNext()) {
                                val workoutId = rows.getString(0)?.let(ids::workoutId)
                                val time = rows.getLong(1)
                                val kilograms = rows.getDouble(2)
                                execSQL(
                                    """
                                    INSERT OR IGNORE INTO body_weights (workout_id, time, kilograms)
                                    SELECT ?, ?, ?
                                    WHERE ? IS NOT NULL OR NOT EXISTS (
                                        SELECT 1 FROM body_weights WHERE time = ? AND kilograms = ?
                                    )
                                    """
                                        .trimIndent(),
                                    arrayOf<Any?>(
                                        workoutId,
                                        time,
                                        kilograms,
                                        workoutId,
                                        time,
                                        kilograms,
                                    ),
                                )
                            }
                        }
                    ids.saveLinks(db)
                }
            }
        SQLiteDatabase.deleteDatabase(previous)
        if (!hasLegacyFiles()) db.execSQL("DROP TABLE IF EXISTS legacy_links")
    }
}

private fun SQLiteDatabase.referencedExerciseIds(): Set<Long> {
    val used = mutableSetOf<Long>()
    fun collect(plan: JSONObject) {
        val rows = plan.optJSONArray("exercises") ?: return
        for (i in 0 until rows.length()) used.add(rows.getJSONObject(i).getLong("exerciseId"))
    }
    fun collectRows(table: String, key: String) {
        readValues(table, key, "payload") { _, payload ->
            val row = JSONObject(payload)
            collect(row)
            row.optJSONObject("sourceRoutine")?.let(::collect)
        }
    }
    rawQuery("SELECT exercise_id FROM exercise_records", null).use { rows ->
        while (rows.moveToNext()) used.add(rows.getLong(0))
    }
    collectRows("workout_routines", "position")
    collectRows("active_workout", "id")
    collectRows("workout_history", "position")
    return used
}

// LEGACY: Schemas through 12 saved every default, 13 saved none, and 14 tracked
// references on every save. Freeze used definitions once, keyed by their negative
// catalog IDs. Normal list reads and writes own only nonnegative positions.
internal fun SQLiteDatabase.migrateExerciseCatalog() {
    val missing = referencedExerciseIds().toMutableSet()
    val bundled = mutableListOf<String>()
    val snapshots = mutableMapOf<Long, String>()
    readValues("exercise_catalog", "position", "payload") { position, payload ->
        val exercise = JSONObject(payload)
        val id = exercise.getLong("id")
        if (!exercise.optBoolean("custom") && id in DefaultData.exerciseIds) {
            bundled.add(position)
            if (missing.remove(id)) snapshots[id] = payload
        }
    }
    for (position in bundled) delete("exercise_catalog", "position = ?", arrayOf(position))
    for (id in missing) {
        val exercise = DefaultData.exercise(id) ?: continue
        snapshots[id] = encodeExercise(exercise)
    }
    for ((id, payload) in snapshots) {
        execSQL(
            "INSERT INTO exercise_catalog(position, payload) VALUES (?, ?)",
            arrayOf<Any>(id, payload),
        )
    }
}

// Call from the upgrade that removes a movement, supplying its last bundled definition.
// Prefer a frozen copy. A movement first used after the migration has no copy yet.
internal fun SQLiteDatabase.retireExercises(removed: List<Exercise>) {
    val used = referencedExerciseIds()
    val existing = mutableSetOf<Long>()
    var next = 0L
    // An upgrade that skips versions may already have the definition in the normal list.
    readValues("exercise_catalog", "position", "payload", "WHERE position >= 0") { key, payload ->
        existing.add(JSONObject(payload).getLong("id"))
        next = key.toLong() + 1
    }
    for (exercise in removed) {
        val id = exercise.id
        require(id < 0 && id !in DefaultData.exerciseIds && !exercise.custom)
        if (!existing.add(id)) continue
        val promoted =
            compileStatement("UPDATE exercise_catalog SET position = ? WHERE position = ?").use {
                it.bindLong(1, next)
                it.bindLong(2, id)
                it.executeUpdateDelete()
            }
        if (promoted == 0) {
            if (id !in used) continue
            execSQL(
                "INSERT INTO exercise_catalog(position, payload) VALUES (?, ?)",
                arrayOf<Any>(next, encodeExercise(exercise)),
            )
        }
        next++
    }
}

// LEGACY: Before schema 12, cardio sets earned records like other timed or rep sets.
// Only remove record snapshots. Workout history and sensor readings remain intact.
internal fun SQLiteDatabase.migrateCardioRecords() {
    readValues("exercise_catalog", "position", "payload") { _, payload ->
        val exercise = JSONObject(payload)
        if (exercise.optBoolean("cardio", false)) {
            delete(
                "exercise_records",
                "exercise_id = ?",
                arrayOf(exercise.getLong("id").toString()),
            )
        }
    }
}
