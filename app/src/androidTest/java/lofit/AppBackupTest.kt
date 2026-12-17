package lofit

import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppBackupTest {
    private val source = RepositoryTestContext("backup-source")
    private val target = RepositoryTestContext("backup-target")
    private val day = LocalDate.of(2026, 12, 8)
    private val amounts = FoodMetric.inputs.associateWith { 10.0 }
    private val photo = byteArrayOf(1, 2, 3, 4)
    private val waist =
        BodyMeasurement("waist", BodyPart.WAIST, centimeters = 81.5, measuredAt = 500)
    private val savedGoal = FoodGoals(2100, 130, 4.5, 40.0)

    @Before
    fun clear() {
        for (context in listOf(source, target)) {
            context.clearRepositoryTestData()
            context.getSharedPreferences("food_goals", 0).edit().clear().commit()
            File(context.filesDir, "exercise-pictures").deleteRecursively()
            File(context.filesDir, "ingredient-pictures").deleteRecursively()
        }
    }

    @Test
    fun backupRestoresWorkoutFoodAndBodyDataGoalsAndPhotos() {
        seedSource()
        seedTarget()
        val credentials = HevySettings(target).apply { apiKey = "device-local-test-key" }
        val export = ByteArrayOutputStream()
        AppBackup(source).write(export)
        val backups = AppBackup(target)

        backups.prepare(export.toByteArray().inputStream()).use(backups::restore)

        val restored = LofitRepository(target)
        assertEquals("Active", restored.data.activeWorkout!!.name)
        assertEquals("Completed", restored.data.history.single().name)
        assertEquals(72.5, restored.data.history.single().bodyWeightKg!!, 0.0)
        assertEquals("Routine", restored.data.routines.single().name)
        assertEquals(
            "exercise.webp",
            restored.data.exercises.single { it.id == "custom" }.imageFile,
        )
        assertEquals(BodyWeightMeasurement(100, 72.5), restored.latestBodyWeight())
        assertEquals(listOf(waist), restored.bodyMeasurements())
        FoodStore(target).use {
            assertEquals("backup-meal", it.meals().single().id)
            assertEquals(2, it.meals().single().items.single().count)
            assertEquals(savedGoal, it.goals())
            assertEquals("ingredient.webp", it.ingredients().single().image)
        }
        assertArrayEquals(
            photo,
            File(target.filesDir, "exercise-pictures/exercise.webp").readBytes(),
        )
        assertArrayEquals(
            photo,
            File(target.filesDir, "ingredient-pictures/ingredient.webp").readBytes(),
        )
        assertEquals("device-local-test-key", credentials.apiKey)
    }

    @Test
    fun legacyArchiveUsesStartupMigrationBeforeReplacingCurrentData() {
        seedSource()
        seedTarget()
        val root =
            checkNotNull(source.readRepositoryState())
                .put("schemaVersion", 5)
                .put("latestBodyWeight", JSONObject().put("time", 200).put("kilograms", 72.25))
                .put(
                    "bodyMeasurements",
                    JSONArray(
                        """[{"id":"waist","bodyPart":"WAIST","side":"BOTH","centimeters":81.5,"measuredAt":500}]"""
                    ),
                )
        val history = source.readRepositoryHistory().toString()
        FoodStore(source).use { store ->
            store.writableDatabase.apply {
                execSQL("DROP TABLE body_weights")
                execSQL("DROP TABLE body_measurements")
                execSQL("DROP TABLE food_goals")
                execSQL("ALTER TABLE meal_items DROP COLUMN item_count")
                delete("workout_settings", null, null)
                version = 7
            }
        }
        val archive =
            zip(
                "files/lofit-data.json" to root.toString().toByteArray(),
                "files/lofit-history.json" to history.toByteArray(),
                "databases/food.db" to
                    source.getDatabasePath(LofitDatabase.DATABASE_NAME).readBytes(),
                "shared_prefs/food_goals.xml" to
                    """<map><int name="calories" value="2100"/><int name="protein" value="130"/><string name="salt_limit">4.5</string><string name="sugar_limit">40</string></map>"""
                        .toByteArray(),
            )
        val backups = AppBackup(target)
        backups.prepare(archive.inputStream()).use { prepared ->
            assertEquals("Existing", LofitRepository(target).data.routines.single().name)
            backups.restore(prepared)
        }

        val restored = LofitRepository(target)
        assertEquals("Completed", restored.data.history.single().name)
        assertEquals("Active", restored.data.activeWorkout!!.name)
        assertEquals(BodyWeightMeasurement(200, 72.25), restored.latestBodyWeight())
        assertEquals(listOf(waist), restored.bodyMeasurements())
        assertEquals(6, contextSchema())
        assertFalse(target.legacyRepositoryStateFile.exists())
        assertFalse(target.legacyRepositoryHistoryFile.exists())
        FoodStore(target).use {
            assertEquals("backup-meal", it.meals().single().id)
            assertEquals(savedGoal, it.goals())
        }
    }

    @Test
    fun invalidBackupAndFailedInstallKeepExistingData() {
        seedSource()
        seedTarget()
        val backups = AppBackup(target)
        val invalid =
            zip(
                "lofit-data.json" to """{"schemaVersion":7}""".toByteArray(),
                "lofit-history.json" to "[]".toByteArray(),
            )
        assertThrows(IllegalStateException::class.java) { backups.prepare(invalid.inputStream()) }
        assertEquals("Existing", LofitRepository(target).data.routines.single().name)
        val export = ByteArrayOutputStream()
        AppBackup(source).write(export)

        backups.prepare(export.toByteArray().inputStream()).use { prepared ->
            target.blockRepositoryWrites("workout_history").use {
                assertThrows(SQLiteConstraintException::class.java) { backups.restore(prepared) }
            }
        }

        assertEquals("Existing", LofitRepository(target).data.routines.single().name)
        FoodStore(target).use {
            assertEquals("current-meal", it.meals().single().id)
            assertEquals(FoodGoals(1800, 90), it.goals())
        }
        assertFalse(File(target.filesDir, "exercise-pictures/exercise.webp").exists())
    }

    private fun seedSource() {
        val repository = LofitRepository(source)
        val finished = WorkoutSession(name = "Completed", startedAt = 100, completedAt = 150)
        repository.data.history.add(finished)
        repository.data.activeWorkout = WorkoutSession(name = "Active", startedAt = 300)
        repository.data.routines.add(Routine(name = "Routine"))
        repository.data.exercises.add(
            Exercise(
                "custom",
                "Custom",
                ExerciseType.REPETITIONS,
                false,
                "Chest",
                "",
                custom = true,
                imageFile = "exercise.webp",
            )
        )
        repository.saveWorkoutChange()
        repository.saveBodyWeight(finished, 72.5)
        repository.saveBodyMeasurements(listOf(waist))
        source
            .getSharedPreferences("food_goals", 0)
            .edit()
            .putInt("calories", 2100)
            .putInt("protein", 130)
            .putString("salt_limit", "4.5")
            .putString("sugar_limit", "40")
            .commit()
        FoodStore(source).use {
            it.save(Ingredient("rice", "Rice", "ingredient.webp", amounts))
            it.log(
                CookedMeal(
                    "backup-meal",
                    "Rice",
                    day,
                    listOf(CookedItem("Rice", amounts, count = 2)),
                    itemId = "rice",
                )
            )
        }
        listOf("exercise-pictures/exercise.webp", "ingredient-pictures/ingredient.webp").forEach {
            File(source.filesDir, it).apply {
                parentFile?.mkdirs()
                writeBytes(photo)
            }
        }
    }

    private fun seedTarget() {
        LofitRepository(target).apply {
            data.routines.add(Routine(name = "Existing"))
            save()
        }
        FoodStore(target).use {
            it.log(CookedMeal("current-meal", "Current meal", day, emptyList()))
            it.saveGoals(FoodGoals(1800, 90))
        }
    }

    private fun contextSchema() = checkNotNull(target.readRepositoryState()).getInt("schemaVersion")

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((name, value) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
