package lofit

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppBackupTest {
    private class DumpContext(private val folder: String) : RepositoryTestContext(folder) {
        override fun getDataDir() =
            File(baseContext.cacheDir, "repository-tests/$folder").apply { mkdirs() }

        override fun getFilesDir() = File(dataDir, "files").apply { mkdirs() }

        override fun getDatabasePath(name: String) =
            File(File(dataDir, "databases").apply { mkdirs() }, name)

        override fun getNoBackupFilesDir() = File(dataDir, "no_backup").apply { mkdirs() }

        override fun getCacheDir() = File(dataDir, "cache").apply { mkdirs() }

        override fun getCodeCacheDir() = File(dataDir, "code_cache").apply { mkdirs() }
    }

    private val source = DumpContext("backup-source")
    private val target = DumpContext("backup-target")
    private val day = LocalDate.of(2026, 12, 8)
    private val amounts = FoodMetric.inputs.associateWith { 10.0 }
    private val photo = byteArrayOf(1, 2, 3, 4)
    private val waist = BodyMeasurement(7L, BodyPart.WAIST, centimeters = 81.5, measuredAt = 500)
    private val savedGoal = FoodGoals(2100, 130, 4.5, 40.0)

    @Before
    fun clear() {
        for (context in listOf(source, target)) {
            context.dataDir.deleteRecursively()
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
        val embedding = FloatArray(256).apply { this[0] = 1f }
        val training = VoiceTraining()
        repeat(15) { assertTrue(training.add(VoiceSample(training.command, embedding))) }
        VoiceProfileStore(source).save(training.profile!!)
        val health =
            listOf(
                HealthMeasurement(HealthMetric.WEIGHT, 7315, 90, impedanceOhms = 478),
                HealthMeasurement(HealthMetric.SYSTOLIC, 118, 100),
                HealthMeasurement(HealthMetric.DIASTOLIC, 76, 100),
                HealthMeasurement(HealthMetric.RESTING_HEART_RATE, 63, 100),
            )
        LofitRepository(source).apply {
            data.heightCm = 174.5
            save()
            saveHealthMeasurements(health)
        }
        val samples = listOf(HeartRateReading(110, 125), HeartRateReading(120, 139))
        LofitRepository(source).apply {
            val workout = data.history.single()
            saveHeartRates(workout.id, samples)
            finishSensorHeartRate(workout)
            saveHistory()
        }
        val export = ByteArrayOutputStream()
        File(source.filesDir, "exercise-pictures/extra.webp").writeBytes(photo)
        FoodStore(source).use {
            it.writableDatabase.execSQL("CREATE TABLE extra_data(value INTEGER)")
            it.writableDatabase.execSQL("INSERT INTO extra_data VALUES(123)")
        }
        File(target.filesDir, "not-in-source").writeText("old")
        AppBackup(source).write(export)
        ZipInputStream(export.toByteArray().inputStream()).use { zip ->
            val names = generateSequence { zip.nextEntry?.name }.toSet()
            assertTrue(
                names.containsAll(
                    setOf(
                        "databases/data.db",
                        "files/voice-profile",
                        "files/exercise-pictures/exercise.webp",
                        "files/exercise-pictures/extra.webp",
                        "files/ingredient-pictures/ingredient.webp",
                    )
                )
            )
            assertFalse("lofit-backup.json" in names)
        }
        val backups = AppBackup(target)

        backups.prepare(export.toByteArray().inputStream()).use(backups::restore)

        assertTrue(VoiceProfileStore(target).load()!!.matches(VoiceCommand.DONE, embedding))
        val restored = LofitRepository(target)
        assertEquals("Active", restored.data.activeWorkout!!.name)
        assertFalse(File(target.filesDir, "not-in-source").exists())
        FoodStore(target).use {
            assertEquals(
                123L,
                it.readableDatabase.compileStatement("SELECT value FROM extra_data").use {
                    it.simpleQueryForLong()
                },
            )
        }
        assertEquals("Completed", restored.data.history.single().name)
        assertEquals(72.5, restored.data.history.single().bodyWeightKg!!, 0.0)
        assertEquals(
            samples,
            restored.sensorSamples(restored.data.history.single()).workoutReadings(),
        )
        assertEquals("Routine", restored.data.routines.single().name)
        assertEquals(
            "exercise.webp",
            restored.data.exercises.single { it.id == catalogId("custom") }.imageFile,
        )
        assertEquals(BodyWeightMeasurement(100, 72.5), restored.latestBodyWeight())
        assertEquals(listOf(waist), restored.bodyMeasurements())
        assertEquals(health.reversed(), restored.healthMeasurements())
        assertEquals(174.5, restored.data.heightCm!!, 0.0)
        FoodStore(target).use {
            assertEquals(8L, it.meals().single().id)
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
        assertArrayEquals(photo, File(target.filesDir, "exercise-pictures/extra.webp").readBytes())
    }

    @Test
    fun backupsOmitVoiceModelAndRestoreKeepsTheLocalCopy() {
        seedSource()
        val model = "no_backup/${TimeKeywordDetector.MODEL_NAME}"
        val installed = "$model/am/final.mdl"
        val staging = "$model.tmp/am/final.mdl"
        val progress = "no_backup/progress-photos/FRONT/1.webp"
        for (path in listOf(installed, "$model/.ready", staging, progress)) {
            File(source.dataDir, path).apply {
                parentFile!!.mkdirs()
                writeBytes(photo)
            }
        }
        val export = ByteArrayOutputStream()
        AppBackup(source).write(export)
        ZipInputStream(export.toByteArray().inputStream()).use { zip ->
            val names = generateSequence { zip.nextEntry?.name }.toSet()
            assertTrue(progress in names)
            assertFalse(names.any { it.startsWith("$model/") || it.startsWith("$model.tmp/") })
        }

        val local = File(target.dataDir, installed)
        local.parentFile!!.mkdirs()
        local.writeText("local")
        val backups = AppBackup(target)
        backups.prepare(export.toByteArray().inputStream()).use(backups::restore)
        assertEquals("local", local.readText())
        assertArrayEquals(photo, File(target.dataDir, progress).readBytes())

        val older =
            zip(
                "databases/data.db" to
                    source.getDatabasePath(LofitDatabase.DATABASE_NAME).readBytes(),
                installed to photo,
                staging to photo,
                "$model/.ready" to photo,
            )
        backups.prepare(older.inputStream()).use(backups::restore)
        assertEquals("local", local.readText())
        assertFalse(File(target.dataDir, staging).exists())
        assertFalse(File(target.dataDir, "$model/.ready").exists())
    }

    @Test
    fun archivesOnlyUserDataAndLeavesLocalRuntimesAloneOnRestore() {
        seedSource()
        val excluded =
            listOf(
                "no_backup/qwen3-asr-0.6b-int8-2026-03-25/decoder.int8.onnx",
                "no_backup/voice-runtimes/sherpa/library.so",
                "no_backup/progress-photos-saved/FRONT/1.jpg",
                "app_dxmaker_cache/temp.dex",
                "unrelated.bin",
            )
        for (path in excluded) {
            for (context in listOf(source, target)) {
                File(context.dataDir, path).apply {
                    parentFile!!.mkdirs()
                    writeText(if (context === source) "old" else "local")
                }
            }
        }
        val progress = mutableListOf<Int>()
        AppBackup(source).withArchive(charArrayOf(), { progress.add(it) }) { file ->
            net.lingala.zip4j.ZipFile(file).use { zip ->
                assertTrue(zip.fileHeaders.none { it.fileName in excluded })
            }
        }
        assertTrue(progress.any { it in 1..99 })
        assertTrue(progress.zipWithNext().all { (a, b) -> a < b })
        assertEquals(100, progress.last())

        val older =
            zip(
                "databases/data.db" to
                    source.getDatabasePath(LofitDatabase.DATABASE_NAME).readBytes(),
                *excluded.map { it to photo }.toTypedArray(),
            )
        val backups = AppBackup(target)
        backups.prepare(older.inputStream()).use { prepared ->
            excluded.forEach { assertFalse(File(prepared.directory, "data/$it").exists()) }
            backups.restore(prepared)
        }
        excluded.forEach { assertEquals("local", File(target.dataDir, it).readText()) }
    }

    @Test
    fun backupsSkipCachesAndOlderArchivesLeaveLocalCachesAlone() {
        seedSource()
        val cached = "cache/shared-workouts/example.workout"
        val compiled = "code_cache/example.dex"
        val durable = "files/cache/example"
        for (path in listOf(cached, compiled, durable)) {
            File(source.dataDir, path).apply {
                parentFile!!.mkdirs()
                writeBytes(photo)
            }
        }
        val export = ByteArrayOutputStream()
        AppBackup(source).write(export)
        ZipInputStream(export.toByteArray().inputStream()).use { zip ->
            val names = generateSequence { zip.nextEntry?.name }.toSet()
            assertTrue(durable in names)
            assertFalse(names.any { it.startsWith("cache/") || it.startsWith("code_cache/") })
        }

        val local = File(target.dataDir, cached)
        local.parentFile!!.mkdirs()
        local.writeText("local")
        val localCode = File(target.codeCacheDir, "local.dex").apply { writeText("local") }
        val older =
            zip(
                "databases/data.db" to
                    source.getDatabasePath(LofitDatabase.DATABASE_NAME).readBytes(),
                cached to photo,
                compiled to photo,
                durable to photo,
            )
        val backups = AppBackup(target)
        backups.prepare(older.inputStream()).use { backup ->
            assertFalse(File(backup.directory, "data/$cached").exists())
            assertFalse(File(backup.directory, "data/$compiled").exists())
            backups.restore(backup)
        }
        assertEquals("local", local.readText())
        assertEquals("local", localCode.readText())
        assertFalse(File(target.dataDir, compiled).exists())
        assertArrayEquals(photo, File(target.dataDir, durable).readBytes())
    }

    @Test
    fun passwordProtectsEveryFileAndWrongPasswordKeepsCurrentData() {
        seedSource()
        seedTarget()
        File(source.cacheDir, "example").writeBytes(photo)
        val files =
            listOf(
                "no_backup/progress-photos/FRONT/1.webp",
                "shared_prefs/hevy-export.xml",
                "files/unknown/future.bin",
            )
        files.forEach { path ->
            File(source.dataDir, path).apply {
                parentFile!!.mkdirs()
                writeBytes(photo)
            }
        }
        val export = ByteArrayOutputStream()
        val password = "test passphrase".toCharArray()
        AppBackup(source).write(export, password)
        val zip = File(target.cacheDir, "test.zip").apply { writeBytes(export.toByteArray()) }
        net.lingala.zip4j.ZipFile(zip).use { archive ->
            assertFalse(archive.fileHeaders.any { it.fileName.startsWith("cache/") })
            assertTrue(
                archive.fileHeaders.all {
                    it.isEncrypted &&
                        it.encryptionMethod == net.lingala.zip4j.model.enums.EncryptionMethod.AES
                }
            )
        }
        val backups = AppBackup(target)
        for (invalid in listOf(charArrayOf(), "wrong".toCharArray())) {
            assertThrows(java.io.IOException::class.java) {
                backups.prepare(zip.inputStream(), invalid).close()
            }
            assertEquals("Existing", LofitRepository(target).data.routines.single().name)
            assertFalse(File(target.dataDir, files.first()).exists())
        }
        zip.inputStream().use { backups.prepare(it, password) }.use(backups::restore)
        assertTrue(zip.isFile)
        files.forEach { path -> assertArrayEquals(photo, File(target.dataDir, path).readBytes()) }
        assertEquals("Completed", LofitRepository(target).data.history.single().name)
    }

    @Test
    fun rejectsEscapingArchivePaths() {
        val raw = zip("files/../../escape" to photo)
        assertThrows(IllegalArgumentException::class.java) {
            AppBackup(target).prepare(raw.inputStream()).close()
        }
        assertFalse(File(target.dataDir, "escape").exists())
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
        assertEquals(
            waist.copy(id = restored.bodyMeasurements().single().id),
            restored.bodyMeasurements().single(),
        )
        assertEquals(7, contextSchema())
        assertFalse(target.legacyRepositoryStateFile.exists())
        assertFalse(target.legacyRepositoryHistoryFile.exists())
        FoodStore(target).use {
            assertEquals(8L, it.meals().single().id)
            assertEquals(savedGoal, it.goals())
        }
    }

    @Test
    fun previousManifestFormatStillChecksCompleteness() {
        seedSource()
        val database = source.getDatabasePath(LofitDatabase.DATABASE_NAME).readBytes()
        val manifest =
            """{"version":1,"entries":["data.db","exercise-pictures/exercise.webp"]}"""
                .toByteArray()
        val files = arrayOf("lofit-backup.json" to manifest, "data.db" to database)
        val backups = AppBackup(target)
        assertThrows(IllegalArgumentException::class.java) {
            backups.prepare(zip(*files).inputStream()).close()
        }
        val archive = zip(*files, "exercise-pictures/exercise.webp" to photo)
        backups.prepare(archive.inputStream()).use(backups::restore)
        assertEquals("Completed", LofitRepository(target).data.history.single().name)
        assertArrayEquals(
            photo,
            File(target.filesDir, "exercise-pictures/exercise.webp").readBytes(),
        )
    }

    @Test
    fun invalidBackupAndFailedInstallKeepExistingData() {
        seedSource()
        seedTarget()
        val backups = AppBackup(target)
        val invalid =
            zip(
                "lofit-data.json" to """{"schemaVersion":8}""".toByteArray(),
                "lofit-history.json" to "[]".toByteArray(),
            )
        assertThrows(IllegalStateException::class.java) { backups.prepare(invalid.inputStream()) }
        assertEquals("Existing", LofitRepository(target).data.routines.single().name)
        val export = ByteArrayOutputStream()
        AppBackup(source).write(export)

        backups.prepare(export.toByteArray().inputStream()).use { prepared ->
            // Simulate a failed final move after the other files have been installed.
            assertTrue(File(prepared.directory, "data/databases/data.db").delete())
            assertThrows(java.io.IOException::class.java) { backups.restore(prepared) }
        }

        assertEquals("Existing", LofitRepository(target).data.routines.single().name)
        FoodStore(target).use {
            assertEquals(9L, it.meals().single().id)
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
                catalogId("custom"),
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
            it.save(Ingredient(1L, "Rice", "ingredient.webp", amounts))
            it.log(
                CookedMeal(
                    8L,
                    "Rice",
                    day,
                    listOf(CookedItem("Rice", amounts, count = 2)),
                    itemId = 1L,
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
            it.log(CookedMeal(9L, "Current meal", day, emptyList()))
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
