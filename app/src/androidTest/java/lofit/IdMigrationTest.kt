package lofit

import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class IdMigrationTest {
    private val context = RepositoryTestContext("integer-upgrade")
    private val file = context.getDatabasePath(LofitDatabase.DATABASE_NAME)
    private val workout = WorkoutSession(name = "Intervals", startedAt = 100, completedAt = 3100)
    private val oldId = UUID.randomUUID().toString()
    private val item = UUID.randomUUID()
    private val recipe = UUID.randomUUID()
    private val meal = UUID.randomUUID()
    private val measurement = UUID.randomUUID()
    private val custom = UUID.randomUUID()
    private val samples = listOf(HeartRateReading(100, 91), HeartRateReading(1100, 120))

    @Before fun clear() = context.clearRepositoryTestData()

    @Test
    fun exerciseKeysRoundTripWithLargeJson() {
        val key = newId().toString()
        val large = "x".repeat(300_000)
        val state =
            JSONObject()
                .put("schemaVersion", 6)
                .put("exercises", JSONArray().put(JSONObject().put("id", key.toLong())))
                .put("exerciseRecords", JSONObject().put(key, JSONArray().put(large)))
                .put(
                    "exerciseLastSelectedAt",
                    JSONObject().put(catalogId("plank").toString(), 10).put(key, 20),
                )
        WorkoutStore(context).use { it.save(state = state) }
        WorkoutStore(context).use { store ->
            val saved = store.read().state!!
            assertEquals(
                large,
                saved.getJSONObject("exerciseRecords").getJSONArray(key).getString(0),
            )
            val recency = saved.getJSONObject("exerciseLastSelectedAt")
            assertEquals(10, recency.getInt(catalogId("plank").toString()))
            assertEquals(20, recency.getInt(key))
            store.readableDatabase.rawQuery("SELECT exercise_id FROM exercise_records", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(key.toLong(), it.getLong(0))
            }
        }
    }

    @Test
    fun upgradePreservesRelationsSamplesAndJson() {
        val history = LofitRepository(context).encodeWorkout(workout).put("id", oldId).toString()
        context.clearRepositoryTestData()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val amounts = FoodMetric.inputs.joinToString { "${it.name} REAL NOT NULL DEFAULT 1" }
            db.execSQL(
                "CREATE TABLE ingredients (id TEXT PRIMARY KEY, name TEXT NOT NULL, image TEXT, $amounts, crop TEXT, default_portion_grams REAL)"
            )
            db.execSQL("CREATE TABLE recipes (id TEXT PRIMARY KEY, name TEXT NOT NULL)")
            db.execSQL(
                "CREATE TABLE recipe_items (recipe TEXT REFERENCES recipes(id) ON DELETE CASCADE, ingredient TEXT REFERENCES ingredients(id), grams REAL)"
            )
            db.execSQL("CREATE INDEX recipe_item_parent ON recipe_items(recipe)")
            db.execSQL(
                "CREATE TABLE meals (id TEXT PRIMARY KEY, name TEXT, day TEXT, recipe_id TEXT REFERENCES recipes(id) ON DELETE SET NULL, item_id TEXT REFERENCES ingredients(id) ON DELETE SET NULL, single_item INTEGER, free_entry INTEGER)"
            )
            db.execSQL(
                "CREATE TABLE meal_items (meal TEXT REFERENCES meals(id) ON DELETE CASCADE, name TEXT, $amounts, manual_calories REAL, item_count INTEGER)"
            )
            db.execSQL("INSERT INTO ingredients(id,name) VALUES ('$item','Rice')")
            db.execSQL("INSERT INTO recipes VALUES ('$recipe','Bowl')")
            db.execSQL("INSERT INTO recipe_items VALUES ('$recipe','$item',200)")
            db.execSQL("INSERT INTO meals VALUES ('$meal','Bowl','2026-03-31','$recipe',NULL,0,0)")
            db.execSQL(
                "INSERT INTO meal_items(meal,name,item_count) VALUES ('$meal','Rice',2),('$meal','Salt',1)"
            )
            db.execSQL(
                "CREATE TABLE body_weights (id INTEGER PRIMARY KEY, workout_id TEXT UNIQUE, time INTEGER, kilograms REAL)"
            )
            db.execSQL("INSERT INTO body_weights VALUES (3, NULL, 10, 70), (7, '$oldId', 100, 71)")
            db.execSQL(
                "CREATE TABLE body_measurements (id TEXT PRIMARY KEY, body_part TEXT, side TEXT, centimeters REAL, measured_at INTEGER)"
            )
            db.execSQL(
                "INSERT INTO body_measurements VALUES ('$measurement','WAIST','BOTH',81,100)"
            )
            db.execSQL(
                "CREATE TABLE workout_history (position INTEGER PRIMARY KEY, payload TEXT NOT NULL)"
            )
            db.execSQL("INSERT INTO workout_history VALUES (0,?)", arrayOf(history))
            db.execSQL(
                "CREATE TABLE exercise_records (exercise_id TEXT PRIMARY KEY, payload TEXT NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE exercise_recency (exercise_id TEXT PRIMARY KEY, selected_at INTEGER NOT NULL)"
            )
            db.execSQL("INSERT INTO exercise_records VALUES ('$custom','[]'), ('bench-press','[]')")
            db.execSQL("INSERT INTO exercise_recency VALUES ('$custom',123), ('bench-press',456)")
            db.execSQL(
                "CREATE TABLE workout_heart_rates (workout_id TEXT, time INTEGER, bpm INTEGER, PRIMARY KEY(workout_id,time))"
            )
            for (sample in samples) {
                db.execSQL(
                    "INSERT INTO workout_heart_rates VALUES ('$oldId',${sample.time},${sample.bpm})"
                )
            }
            db.execSQL("INSERT INTO workout_heart_rates VALUES ('${UUID.randomUUID()}',100,88)")
            db.version = 10
        }
        FoodStore(context).use { store ->
            val db = store.writableDatabase
            assertEquals(11, db.version)
            db.rawQuery("PRAGMA foreign_key_check", null).use { assertFalse(it.moveToFirst()) }
            val savedId =
                db.compileStatement(
                        "SELECT workout_id FROM body_weights WHERE workout_id IS NOT NULL"
                    )
                    .use { it.simpleQueryForLong() }
            val saved =
                JSONObject(
                    db.compileStatement("SELECT payload FROM workout_history").use {
                        it.simpleQueryForString()
                    }
                )
            assertTrue(saved.get("id") is Number)
            assertEquals(savedId, saved.getLong("id"))
            db.rawQuery(
                    "SELECT selected_at FROM exercise_records JOIN exercise_recency USING(exercise_id) WHERE typeof(exercise_id)='integer' ORDER BY selected_at",
                    null,
                )
                .use {
                    assertTrue(it.moveToFirst())
                    assertEquals(123, it.getInt(0))
                    assertTrue(it.moveToNext())
                    assertEquals(456, it.getInt(0))
                }
            val item = store.ingredients().single().id
            val recipe = store.recipes().single().id
            val meal = store.meals().single().id
            assertEquals(
                FoodRecipe(recipe, "Bowl", listOf(RecipeItem(item, 200.0))),
                store.recipes().single(),
            )
            val logged = store.meals(meal).single()
            assertEquals(recipe, logged.recipeId)
            assertNull(logged.itemId)
            assertEquals(listOf("Rice", "Salt"), logged.items.map { it.name })
            store.deleteRecipe(recipe)
            assertNull(store.meals(meal).single().recipeId)
            assertThrows(android.database.sqlite.SQLiteException::class.java) {
                db.execSQL("INSERT INTO recipes VALUES (zeroblob(15),'Invalid')")
            }
        }
        val repository = LofitRepository(context)
        val workout = repository.data.history.single()
        assertEquals(
            samples + HeartRateReading(2100, 120),
            repository.sensorSamples(workout).workoutReadings(),
        )
        assertTrue(repository.bodyMeasurements().single().id > 0L)
        repository.saveBodyWeight(repository.data.history.single(), 72.0)
        assertEquals(listOf(70.0, 72.0), repository.bodyWeightsBetween(0, 200).map { it.kilograms })
    }

    @Test
    fun textKeysAndNestedJsonShareTheSameMapping() {
        val routineRow = UUID.randomUUID().toString()
        val plan = UUID.randomUUID().toString()
        val logged = UUID.randomUUID().toString()
        val loggedJson =
            """{"id":"$logged","plannedSetId":"$plan","type":"NORMAL","side":"BOTH","weightKg":0.0,"reps":8,"holdSeconds":0,"completedAt":123}"""
        val group = UUID.randomUUID().toString()
        val routine =
            JSONObject(
                """{"id":"routine","exercises":[{"id":"$routineRow","exerciseId":"$custom","supersetId":"$group"}]}"""
            )
        val history =
            JSONObject(
                    """{
            "id":"$oldId", "intervals":[{"startedAt":100}], "note":"$custom",
            "exercises":[{"id":"row","exerciseId":"$custom","sourceRoutineExerciseId":"$routineRow",
                "supersetId":"$group","plannedSets":[{"id":"$plan","weightKg":0,"reps":0}],
                "sets":[$loggedJson]}]
        }"""
                )
                .put("sourceRoutine", routine)
        val large = "x".repeat(300_000)
        val prefs = context.getSharedPreferences("hevy-export", 0)
        prefs.edit().putString("workout-$oldId", "remote").commit()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE workout_settings(name TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("INSERT INTO workout_settings VALUES ('schemaVersion', '[6]')")
            db.execSQL(
                "INSERT INTO workout_settings VALUES ('progression', ?)",
                arrayOf("""[{"overrides":[{"exerciseId":"$custom"}]}]"""),
            )
            for ((table, json) in
                mapOf(
                    "workout_history" to history,
                    "workout_routines" to routine,
                    "exercise_catalog" to
                        JSONObject().put("id", custom.toString().uppercase()).put("name", large),
                )) {
                db.execSQL(
                    "CREATE TABLE $table(position INTEGER PRIMARY KEY, payload TEXT NOT NULL)"
                )
                db.execSQL("INSERT INTO $table VALUES (0,?)", arrayOf(json.toString()))
            }
            db.execSQL("CREATE TABLE active_workout(id INTEGER PRIMARY KEY, payload TEXT NOT NULL)")
            db.execSQL("INSERT INTO active_workout VALUES (1,?)", arrayOf(history.toString()))
            db.execSQL(
                "CREATE TABLE exercise_records(exercise_id TEXT PRIMARY KEY, payload TEXT NOT NULL)"
            )
            db.execSQL(
                "INSERT INTO exercise_records VALUES (?,?)",
                arrayOf<Any>(
                    custom.toString(),
                    """[{"set":$loggedJson,"volumeSet":null,"bodyweightRepsSet":null},
                        {"set":$loggedJson,"volumeSet":$loggedJson,
                        "bodyweightRepsSet":{"id":"b","plannedSetId":null,"type":"NORMAL","side":"BOTH",
                        "reps":10,"weightKg":0,"holdSeconds":0,"completedAt":123,"note":"","flag":false}}]""",
                ),
            )
            db.execSQL(
                "CREATE TABLE workout_heart_rates(workout_id TEXT, time INTEGER, bpm INTEGER, PRIMARY KEY(workout_id,time))"
            )
            db.execSQL(
                "INSERT INTO workout_heart_rates VALUES (?,100,125)",
                arrayOf(oldId),
            )
            db.version = 10
        }
        WorkoutStore(context).use { store ->
            val saved = store.read()
            val state = saved.state!!
            assertEquals(7, state.getInt("schemaVersion"))
            val catalog = state.getJSONArray("exercises").getJSONObject(0)
            val id = catalog.getLong("id")
            assertEquals(large, catalog.getString("name"))
            val entry = saved.history.getJSONObject(0)
            val row = entry.getJSONArray("exercises").getJSONObject(0)
            val source = state.getJSONArray("routines").getJSONObject(0)
            val original = source.getJSONArray("exercises").getJSONObject(0)
            assertEquals(custom.toString(), entry.getString("note"))
            assertEquals(source.toString(), entry.getJSONObject("sourceRoutine").toString())
            assertEquals(id, row.getLong("exerciseId"))
            assertEquals(
                id,
                state
                    .getJSONObject("progression")
                    .getJSONArray("overrides")
                    .getJSONObject(0)
                    .getLong("exerciseId"),
            )
            assertEquals(original.getLong("id"), row.getLong("sourceRoutineExerciseId"))
            assertEquals(original.getLong("supersetId"), row.getLong("supersetId"))
            val set = row.getJSONArray("sets").getJSONObject(0)
            assertFalse(set.has("weightKg"))
            assertFalse(set.has("holdSeconds"))
            assertEquals(8, set.getInt("reps"))
            assertEquals(0, row.getJSONArray("plannedSets").getJSONObject(0).getInt("reps"))
            assertEquals(entry.toString(), state.getJSONObject("activeWorkout").toString())
            assertEquals(
                set.getLong("plannedSetId"),
                row.getJSONArray("plannedSets").getJSONObject(0).getLong("id"),
            )
            val records = state.getJSONObject("exerciseRecords").getJSONArray(id.toString())
            assertEquals(1, records.getJSONObject(0).length())
            assertEquals(set.toString(), records.getJSONObject(0).getJSONObject("set").toString())
            assertEquals(
                set.toString(),
                records.getJSONObject(1).getJSONObject("volumeSet").toString(),
            )
            assertEquals(
                setOf("id", "type", "side", "reps", "completedAt"),
                records
                    .getJSONObject(1)
                    .getJSONObject("bodyweightRepsSet")
                    .keys()
                    .asSequence()
                    .toSet(),
            )
            val db = store.readableDatabase
            val workoutId = entry.getLong("id")
            assertEquals(
                workoutId,
                db.compileStatement(
                        "SELECT workout_id FROM workout_heart_rates WHERE typeof(workout_id)='integer'"
                    )
                    .use { it.simpleQueryForLong() },
            )
            assertEquals(
                "remote",
                HevySettings(context).remoteWorkoutId(workout.copy(id = workoutId)),
            )
            val last =
                db.compileStatement("SELECT last_id FROM id_sequence").use {
                    it.simpleQueryForLong()
                }
            assertTrue(last >= maxOf(id, workoutId, set.getLong("id"), row.getLong("id")))
            assertTrue(newId() > last)
        }
    }

    @Test
    fun separateWeightsKeepTheirWorkoutLinkWhenFoodOpensFirst() {
        val history =
            LofitRepository(context)
                .encodeWorkout(workout)
                .put("id", oldId)
                .put("bodyWeightKg", 72.0)
        context.seedLegacyRepository(
            """{"schemaVersion":6,"soundCuesEnabled":true,"exercises":[],"routines":[]}""",
            JSONArray().put(history).toString(),
        )
        val old = context.getDatabasePath(LofitDatabase.LEGACY_WEIGHT_DATABASE)
        SQLiteDatabase.openOrCreateDatabase(old, null).use { db ->
            db.execSQL(
                "CREATE TABLE body_weights(id INTEGER PRIMARY KEY, workout_id TEXT UNIQUE, time INTEGER, kilograms REAL)"
            )
            db.execSQL("INSERT INTO body_weights VALUES (1,?,100,72)", arrayOf(oldId))
        }
        FoodStore(context).use { it.ingredients() }
        assertFalse(old.exists())
        val repo = LofitRepository(context)
        val session = repo.data.history.single()
        repo.saveBodyWeight(session, 73.0)
        assertEquals(listOf(73.0), repo.bodyWeightsBetween(0, 200).map { it.kilograms })
        assertTrue(context.readRepositoryHistory().getJSONObject(0).get("id") is Number)
        WorkoutStore(context).use { store ->
            store.readableDatabase
                .rawQuery("SELECT name FROM sqlite_master WHERE name='legacy_links'", null)
                .use {
                    assertFalse(it.moveToFirst())
                }
        }
    }

    @Test
    fun failedUpgradeRollsBackSchemaAndData() {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE workout_heart_rates (workout_id TEXT, time INTEGER, bpm INTEGER, PRIMARY KEY(workout_id,time))"
            )
            db.execSQL("INSERT INTO workout_heart_rates VALUES ('$oldId',100,0)")
            db.version = 10
        }
        assertThrows(SQLiteConstraintException::class.java) {
            WorkoutStore(context).use { it.writableDatabase }
        }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            assertEquals(10, db.version)
            db.rawQuery("SELECT workout_id FROM workout_heart_rates", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(oldId, it.getString(0))
            }
        }
    }
}
