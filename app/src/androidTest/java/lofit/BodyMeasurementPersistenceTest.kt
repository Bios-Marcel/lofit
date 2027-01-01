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
    fun upgradeAddsImpedanceWithoutChangingEarlierWeights() {
        BodyStore(context).use { store ->
            store.writableDatabase.apply {
                execSQL("DROP TABLE health_measurements")
                execSQL(
                    "CREATE TABLE health_measurements(id INTEGER PRIMARY KEY, measured_at INTEGER, metric TEXT, value INTEGER)"
                )
                execSQL("INSERT INTO health_measurements VALUES (1, 100, 'WEIGHT', 7525)")
                version = 17
            }
        }
        val repo = LofitRepository(context)
        val old = repo.healthMeasurements().single()
        assertEquals(75.25, old.amount, 0.0)
        assertNull(old.impedanceOhms)
        val updated = old.copy(impedanceOhms = 510)
        repo.saveHealthMeasurements(listOf(updated))
        assertEquals(updated, LofitRepository(context).healthMeasurements().single())
        repo.deleteHealthMeasurement(old.id)
        assertTrue(repo.healthMeasurements().isEmpty())
    }

    @Test
    fun upgradeGroupsConsecutivePairsWithoutMixingSameDayValuesOrLosingSingles() {
        BodyStore(context).use { store ->
            store.writableDatabase.apply {
                execSQL("ALTER TABLE health_measurements DROP COLUMN diastolic")
                execSQL(
                    """
                    INSERT INTO health_measurements (id, measured_at, metric, value) VALUES
                    (1, 100, 'SYSTOLIC', 120), (2, 100, 'DIASTOLIC', 80),
                    (3, 100, 'SYSTOLIC', 125), (4, 100, 'DIASTOLIC', 82),
                    (5, 100, 'SYSTOLIC', 115), (6, 200, 'DIASTOLIC', 74)
                    """
                        .trimIndent()
                )
                version = 18
            }
        }
        val repo = LofitRepository(context)
        val readings = repo.healthMeasurements()
        assertEquals(
            listOf("—/74 mmHg", "115/— mmHg", "125/82 mmHg", "120/80 mmHg"),
            readings.map { it.summary },
        )
        val single = readings.first()
        assertEquals("", single.fieldValue(HealthMetric.SYSTOLIC))
        assertEquals("74", single.fieldValue(HealthMetric.DIASTOLIC))
        for (incomplete in readings.take(2)) {
            assertThrows(IllegalArgumentException::class.java) {
                repo.saveHealthMeasurements(listOf(incomplete))
            }
        }
        val completed =
            HealthMeasurement(
                HealthMetric.SYSTOLIC,
                117,
                single.measuredAt,
                single.id,
                diastolic = 74,
            )
        repo.saveHealthMeasurements(listOf(completed))
        repo.deleteHealthMeasurement(3)
        assertEquals(
            listOf(completed, readings[1], readings.last()),
            LofitRepository(context).healthMeasurements(),
        )
    }

    @Test
    fun standaloneWeightsAppearInInsightsAndLeaveWorkoutWeightsIntact() {
        val repo = LofitRepository(context)
        val workout = BodyWeightMeasurement(100, 72.5)
        BodyStore(context).use { it.saveWeight(1, workout) }
        val reading = HealthMeasurement(HealthMetric.WEIGHT, 7215, 200)
        repo.saveHealthMeasurements(
            listOf(reading, HealthMeasurement(HealthMetric.SYSTOLIC, 120, 300, diastolic = 80))
        )
        val latest = BodyWeightMeasurement(200, 72.15)
        assertEquals(latest, repo.latestBodyWeight())
        assertEquals(listOf(workout, latest), repo.bodyWeightsBetween(100, 300))
        assertEquals(listOf(workout), repo.bodyWeightsBetween(100, 200))
        repo.deleteHealthMeasurement(reading.id)
        assertEquals(workout, repo.latestBodyWeight())
    }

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
    fun upgradePreservesCircumferenceAndAddsHealthHistory() {
        val waist =
            BodyMeasurement(
                bodyPart = BodyPart.WAIST,
                side = Side.BOTH,
                centimeters = 80.0,
                measuredAt = 123,
            )
        BodyStore(context).use {
            it.saveMeasurements(listOf(waist))
            it.writableDatabase.execSQL("DROP TABLE health_measurements")
            it.writableDatabase.version = 15
        }
        val repository = LofitRepository(context)
        assertEquals(listOf(waist), repository.bodyMeasurements())
        val pressure = HealthMeasurement(HealthMetric.SYSTOLIC, 120, 123, diastolic = 80)
        val pulse = HealthMeasurement(HealthMetric.RESTING_HEART_RATE, 65, 124)
        repository.saveHealthMeasurements(listOf(pulse, pressure))
        assertEquals(listOf(pulse, pressure), LofitRepository(context).healthMeasurements())
        repository.reset()
        assertTrue(LofitRepository(context).healthMeasurements().isEmpty())
    }

    @Test
    fun upgradeSplitsCombinedReadingsWithoutChangingTimestampsOrLosingSingleValues() {
        BodyStore(context).use { store ->
            store.writableDatabase.apply {
                execSQL("DROP TABLE health_measurements")
                execSQL(
                    "CREATE TABLE health_measurements(id INTEGER PRIMARY KEY, measured_at INTEGER, systolic INTEGER, diastolic INTEGER, resting_bpm INTEGER)"
                )
                execSQL(
                    "INSERT INTO health_measurements VALUES (1, 100, 120, 80, 63), (2, 200, NULL, NULL, 60), (3, 300, 112, 78, NULL)"
                )
                version = 16
            }
        }
        val repo = LofitRepository(context)
        val readings = repo.healthMeasurements()
        assertEquals(4, readings.map { it.id }.distinct().size)
        assertEquals(listOf(300L, 200L, 100L, 100L), readings.map { it.measuredAt })
        assertEquals(
            listOf(112, 120),
            readings.filter { it.metric == HealthMetric.SYSTOLIC }.map { it.value },
        )
        assertEquals(
            listOf(78, 80),
            readings.mapNotNull { it.diastolic },
        )
        assertEquals(
            listOf(60, 63),
            readings.filter { it.metric == HealthMetric.RESTING_HEART_RATE }.map { it.value },
        )
        val pulse = readings.single { it.value == 63 }
        repo.deleteHealthMeasurement(pulse.id)
        assertEquals(readings - pulse, LofitRepository(context).healthMeasurements())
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
            assertEquals(19, store.readableDatabase.version)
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
