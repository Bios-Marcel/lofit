package lofit

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BodyMeasurementPersistenceTest {
    private val context = RepositoryTestContext("body-measurements")

    @Before fun clear() = context.clearRepositoryTestData()

    @Test
    fun everyBodyPartAndSideSurvivesSaveEditDeleteAndReset() {
        val repository = LofitRepository(context)
        val entries =
            BodyPart.entries.flatMap { part ->
                part.sides.map { side ->
                    BodyMeasurement(
                        bodyPart = part,
                        side = side,
                        centimeters = 35.75,
                        measuredAt = 123456,
                    )
                }
            }
        repository.saveBodyMeasurements(entries)
        val loaded = LofitRepository(context)
        assertEquals(entries, loaded.bodyMeasurements())
        val edited = entries[0].copy(centimeters = 34.5, measuredAt = 654321)
        loaded.updateBodyMeasurement(edited)
        loaded.deleteBodyMeasurement(entries[1].id)
        assertEquals(
            listOf(edited) + entries.drop(2),
            LofitRepository(context).bodyMeasurements(),
        )
        loaded.reset()
        assertTrue(LofitRepository(context).bodyMeasurements().isEmpty())
    }

    @Test
    fun oldFilesWithoutMeasurementsLoadAsEmpty() {
        LofitRepository(context).save()
        val root = checkNotNull(context.readRepositoryState()).put("schemaVersion", 5)
        context.seedLegacyRepository(root.toString(), "[]")
        assertTrue(LofitRepository(context).bodyMeasurements().isEmpty())
    }

    @Test
    fun existingFoodWeightAndVersionSixMeasurementsConsolidateInOneUpgrade() {
        val meal =
            CookedMeal(
                newId(),
                "Rice",
                LocalDate.of(2026, 3, 31),
                listOf(CookedItem("Rice", FoodMetric.inputs.associateWith { 10.0 })),
            )
        FoodStore(context).use { store ->
            store.log(meal)
            store.writableDatabase.apply {
                execSQL("DROP TABLE body_weights")
                execSQL("DROP TABLE body_measurements")
                execSQL("ALTER TABLE meal_items DROP COLUMN item_count")
                version = 7
            }
        }
        val currentDb = context.getDatabasePath(LofitDatabase.DATABASE_NAME)
        val oldFood = context.getDatabasePath(LofitDatabase.LEGACY_FOOD_DATABASE)
        val oldWeight = context.getDatabasePath(LofitDatabase.LEGACY_WEIGHT_DATABASE)
        assertTrue(currentDb.renameTo(oldFood))
        SQLiteDatabase.openOrCreateDatabase(oldWeight, null).use { db ->
            db.execSQL(
                "CREATE TABLE body_weights (id INTEGER PRIMARY KEY, workout_id TEXT UNIQUE, time INTEGER, kilograms REAL)"
            )
            db.execSQL("INSERT INTO body_weights VALUES (1, NULL, 400, 74.2)")
            db.version = 1
        }
        val oldWeightBytes = oldWeight.readBytes()
        val root =
            JSONObject()
                .put("schemaVersion", 6)
                .put("exercises", JSONArray())
                .put("routines", JSONArray())
                .put("soundCuesEnabled", true)
        root.put(
            "bodyMeasurements",
            JSONArray(
                """[{"id":"legacy","bodyPart":"WRIST","side":"LEFT","centimeters":17.4,"measuredAt":200}]"""
            ),
        )
        context.legacyRepositoryStateFile.writeText(root.toString())
        context.legacyRepositoryHistoryFile.writeText("[]")

        val loaded = LofitRepository(context)
        val wrist =
            BodyMeasurement(
                loaded.bodyMeasurements().single().id,
                BodyPart.WRIST,
                Side.LEFT,
                17.4,
                200,
            )
        assertEquals(listOf(wrist), loaded.bodyMeasurements())
        assertEquals(BodyWeightMeasurement(400, 74.2), loaded.latestBodyWeight())
        val migrated = checkNotNull(context.readRepositoryState())
        assertEquals(7, migrated.getInt("schemaVersion"))
        assertFalse(migrated.has("bodyMeasurements"))
        assertFalse(oldFood.exists())
        assertFalse(oldWeight.exists())
        FoodStore(context).use { store ->
            assertEquals(12, store.readableDatabase.version)
            assertEquals(currentDb.path, store.readableDatabase.path)
            assertEquals(listOf(meal), store.meals())
        }
        oldWeight.writeBytes(oldWeightBytes)
        BodyStore(context).use { store ->
            store.readableDatabase.rawQuery("SELECT COUNT(*) FROM body_weights", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }
        }
        assertFalse(oldWeight.exists())
        assertEquals(listOf(wrist), LofitRepository(context).bodyMeasurements())
        loaded.reset()
        FoodStore(context).use { assertEquals(listOf(meal), it.meals()) }
    }
}
