package lofit

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.util.Xml
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser

internal class AppBackup(private val context: Context) {
    companion object {
        private const val MANIFEST = "lofit-backup.json"
        private const val FORMAT_VERSION = 1
        private val databases =
            listOf(
                LofitDatabase.DATABASE_NAME,
                LofitDatabase.LEGACY_FOOD_DATABASE,
                LofitDatabase.LEGACY_WEIGHT_DATABASE,
            )
        private const val DATABASE = "databases/data.db"
        private val dbFiles = setOf(DATABASE, "$DATABASE-wal", "$DATABASE-shm", "$DATABASE-journal")
        // Only progress photos are user data in no_backup. Other builds also put large
        // downloaded speech models and native runtimes there.
        private val backupRoots =
            listOf("databases", "files", "shared_prefs", "no_backup/progress-photos")

        private fun included(path: String) = backupRoots.any {
            path == it || path.startsWith("$it/")
        }

        private const val WORK = ".lofit-backup-"
        private val foodTables =
            listOf("ingredients", "recipes", "recipe_items", "meals", "meal_items")
    }

    class PreparedRestore
    internal constructor(
        internal val directory: File,
        internal val fullDump: Boolean,
    ) : Closeable {
        override fun close() {
            directory.deleteRecursively()
        }
    }

    fun write(output: OutputStream, password: CharArray = charArrayOf()) =
        withArchive(password) { file -> file.inputStream().use { it.copyTo(output) } }

    fun withArchive(password: CharArray, onProgress: (Int) -> Unit = {}, save: (File) -> Unit) {
        val work = temporaryDirectory()
        try {
            // Fold committed WAL pages into a standalone database.
            LofitRepository(context)
            FoodStore(context).use { it.goals() }
            val snapshot = File(work, "snapshot.db")
            LofitDatabase(context).use {
                it.writableDatabase.execSQL("VACUUM INTO ?", arrayOf(snapshot.path))
            }
            val entries = buildList {
                add(DATABASE to snapshot)
                for (file in dataFiles(context.dataDir)) {
                    val name = file.relativeTo(context.dataDir).invariantSeparatorsPath
                    if (name !in dbFiles) add(name to file)
                }
            }
            val total = entries.sumOf { it.second.length() }.coerceAtLeast(1)
            var written = 0L
            var lastPercent = -1
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            val complete = File(work, "dump.zip")
            ZipOutputStream(complete.outputStream().buffered(), password).use { archive ->
                for ((name, file) in entries) {
                    val params =
                        ZipParameters().apply {
                            fileNameInZip = name
                            if (password.isNotEmpty()) {
                                isEncryptFiles = true
                                encryptionMethod = EncryptionMethod.AES
                                aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                            }
                        }
                    archive.putNextEntry(params)
                    file.inputStream().use { input ->
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            archive.write(buffer, 0, count)
                            written += count
                            val percent = (written * 100 / total).coerceAtMost(99).toInt()
                            if (percent > lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                    archive.closeEntry()
                }
            }
            onProgress(100)
            save(complete)
        } finally {
            work.deleteRecursively()
        }
    }

    private fun dataFiles(root: File) =
        root
            .walkTopDown()
            .onEnter {
                val path = it.relativeTo(root).invariantSeparatorsPath
                !Files.isSymbolicLink(it.toPath()) &&
                    (it == root ||
                        included(path) ||
                        backupRoots.any { dir -> dir.startsWith("$path/") })
            }
            .onFail { _, error -> throw error }
            .filter {
                it.isFile &&
                    !Files.isSymbolicLink(it.toPath()) &&
                    included(it.relativeTo(root).invariantSeparatorsPath)
            }

    fun prepare(input: InputStream, password: CharArray = charArrayOf()): PreparedRestore {
        val directory = temporaryDirectory()
        try {
            val archive = File(directory, "input.zip")
            archive.outputStream().use { input.copyTo(it) }
            val staging = BackupContext(context, File(directory, "data"))
            val fullDump = extract(archive, staging, password)
            validateSource(staging)
            VoiceProfileStore(staging)
                .load() // Reject malformed profiles before replacing live data.
            // Use the startup migrations against the isolated backup, including the legacy JSON.
            LofitRepository(staging)
            FoodStore(staging).use {
                it.initializeGoals(
                    readLegacyGoals(File(staging.dataDir, "shared_prefs/food_goals.xml"))
                )
                it.ingredients()
                it.recipes()
                it.meals()
            }
            BodyStore(staging).use { it.measurements() }
            val database = staging.getDatabasePath(LofitDatabase.DATABASE_NAME)
            inspect(database) { db ->
                requireTables(db, foodTables + listOf("workout_settings", "id_sequence"))
                db.rawQuery("PRAGMA foreign_key_check", null).use {
                    check(!it.moveToFirst()) { "Backup has inconsistent data" }
                }
            }
            return PreparedRestore(directory, fullDump)
        } catch (failure: Exception) {
            directory.deleteRecursively()
            throw failure
        }
    }

    fun restore(backup: PreparedRestore) {
        // BackupActions has stopped writers and closed the stores. Install the staged files
        // on the same filesystem, with the validated database last. Keep originals for rollback.
        val incoming = File(backup.directory, "data")
        val previous = File(backup.directory, "previous")
        val paths = dataFiles(incoming).mapTo(linkedSetOf()) { it.relativeTo(incoming).path }
        if (backup.fullDump) {
            dataFiles(context.dataDir).mapTo(paths) { it.relativeTo(context.dataDir).path }
        }
        paths.addAll(dbFiles)
        paths.remove(DATABASE)
        paths.add(DATABASE)
        val changed = mutableListOf<String>()
        try {
            for (path in paths) {
                val target = File(context.dataDir, path)
                require(target.canonicalFile == File(context.dataDir.canonicalFile, path))
                val source = File(incoming, path)
                if (path == DATABASE) {
                    // The last operation is one atomic replacement. A missing or unreadable
                    // staged database leaves the original in place.
                    target.parentFile!!.mkdirs()
                    Files.move(
                        source.toPath(),
                        target.toPath(),
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                    return
                }
                val old = File(previous, path)
                if (target.exists()) {
                    require(target.isFile)
                    old.parentFile!!.mkdirs()
                    Files.move(target.toPath(), old.toPath(), StandardCopyOption.ATOMIC_MOVE)
                }
                changed.add(path)
                invalidatePreferences(path)
                if (source.isFile) {
                    target.parentFile!!.mkdirs()
                    Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                }
            }
        } catch (failure: Exception) {
            for (path in changed.asReversed()) {
                val target = File(context.dataDir, path)
                val old = File(previous, path)
                invalidatePreferences(path)
                if (old.exists())
                    Files.move(old.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                else target.delete()
            }
            throw failure
        }
    }

    // Android caches SharedPreferences by path for the lifetime of the process.
    // The old file has already been moved aside when this is called.
    private fun invalidatePreferences(path: String) {
        if (path.substringBeforeLast('/') == "shared_prefs" && path.endsWith(".xml")) {
            context.deleteSharedPreferences(path.substringAfterLast('/').removeSuffix(".xml"))
        }
    }

    private fun extract(archive: File, staging: BackupContext, password: CharArray): Boolean {
        ZipFile(archive, password).use { zip ->
            val extracted = mutableSetOf<String>()
            val manifest = File(archive.parentFile, MANIFEST)
            for (entry in zip.fileHeaders) {
                if (entry.isDirectory) continue
                val name = entry.fileName
                require(name.split('/').all(::safeName) && !name.startsWith(WORK)) {
                    "Invalid backup path"
                }
                // LEGACY: Earlier exports stored the database and picture folders at the root.
                val path =
                    when {
                        name in databases ||
                            databases.any { name == "$it-wal" || name == "$it-journal" } ->
                            "databases/$name"
                        name.startsWith("exercise-pictures/") ||
                            name.startsWith("ingredient-pictures/") ||
                            name in
                                setOf(
                                    "lofit-data.json",
                                    "lofit-history.json",
                                    "lofit-data.json.bak",
                                    "lofit-history.json.bak",
                                ) -> "files/$name"
                        name == "food_goals.xml" -> "shared_prefs/$name"
                        else -> name
                    }
                val file = if (name == MANIFEST) manifest else File(staging.dataDir, path)
                require(extracted.add(name) && !file.exists()) { "Duplicate file in backup" }
                // LEGACY: Older full backups also included caches, models and native runtimes.
                if (name != MANIFEST && !included(path)) continue
                check(entry.uncompressedSize in 0..staging.dataDir.usableSpace) {
                    "Not enough space to unpack the backup"
                }
                file.parentFile?.mkdirs()
                zip.getInputStream(entry).use { source ->
                    file.outputStream().buffered().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var remaining = entry.uncompressedSize
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            remaining -= count
                            check(remaining >= 0) { "Invalid backup size" }
                            output.write(buffer, 0, count)
                        }
                        check(remaining == 0L) { "Incomplete backup file" }
                    }
                }
            }
            if (manifest.isFile) {
                val contents = JSONObject(manifest.readText())
                require(contents.getInt("version") == FORMAT_VERSION) {
                    "Unsupported backup format"
                }
                val listed = contents.getJSONArray("entries")
                val expected = (0 until listed.length()).map(listed::getString).toSet()
                require(
                    LofitDatabase.DATABASE_NAME in expected && extracted - MANIFEST == expected
                ) {
                    "Backup is incomplete"
                }
            }
            return DATABASE in extracted && !manifest.isFile
        }
    }

    private fun validateSource(staging: BackupContext) {
        val legacyState =
            listOf("lofit-data.json", "lofit-data.json.bak").any {
                File(staging.filesDir, it).isFile
            }
        val current = staging.getDatabasePath(LofitDatabase.DATABASE_NAME)
        require(current.isFile || legacyState) { "This archive does not contain a LoFit backup" }
        for (name in databases) {
            val database = staging.getDatabasePath(name)
            if (!database.isFile) continue
            inspect(database) { db ->
                when (name) {
                    LofitDatabase.LEGACY_WEIGHT_DATABASE ->
                        requireTables(db, listOf("body_weights"))
                    LofitDatabase.LEGACY_FOOD_DATABASE -> requireTables(db, foodTables)
                    else ->
                        requireTables(
                            db,
                            if (legacyState) foodTables else foodTables + "workout_settings",
                        )
                }
            }
        }
    }

    private fun inspect(database: File, validate: (SQLiteDatabase) -> Unit) {
        // Opening the staging copy read-write lets SQLite recover an archived rollback journal.
        SQLiteDatabase.openDatabase(database.path, null, SQLiteDatabase.OPEN_READWRITE) {}
            .use { db ->
                db.rawQuery("PRAGMA quick_check", null).use {
                    check(it.moveToFirst() && it.getString(0) == "ok" && !it.moveToNext()) {
                        "Backup database is damaged"
                    }
                }
                validate(db)
            }
    }

    private fun requireTables(db: SQLiteDatabase, names: List<String>) {
        val tables =
            db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { rows ->
                buildSet { while (rows.moveToNext()) add(rows.getString(0)) }
            }
        check(tables.containsAll(names)) { "Backup database is missing LoFit tables" }
    }

    // LEGACY: Manual archives can contain food goal preferences from before SQLite stored them.
    private fun readLegacyGoals(file: File): FoodGoals {
        if (!file.isFile) return FoodGoals(null, null)
        val values =
            file.inputStream().use { input ->
                val parser = Xml.newPullParser()
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
                parser.setInput(input, null)
                buildMap {
                    while (parser.next() != XmlPullParser.END_DOCUMENT) {
                        if (parser.eventType != XmlPullParser.START_TAG || parser.depth != 2)
                            continue
                        val key = parser.getAttributeValue(null, "name") ?: continue
                        when (parser.name) {
                            "int" -> put(key, parser.getAttributeValue(null, "value").orEmpty())
                            "string" -> put(key, parser.nextText())
                        }
                    }
                }
            }
        return foodGoalsFromLegacy(
            values["calories"]?.toIntOrNull(),
            values["protein"]?.toIntOrNull(),
            values["salt_limit"],
            values["sugar_limit"],
        )
    }

    private fun safeName(name: String) =
        name.isNotEmpty() &&
            name !in setOf(".", "..") &&
            '/' !in name &&
            '\\' !in name &&
            '\u0000' !in name

    private fun temporaryDirectory(): File =
        Files.createTempDirectory(context.dataDir.toPath(), WORK).toFile()

    internal class BackupContext(base: Context, private val directory: File) :
        ContextWrapper(base) {
        override fun getDataDir(): File = directory.apply { mkdirs() }

        override fun getFilesDir(): File = File(directory, "files").apply { mkdirs() }

        override fun getDatabasePath(name: String): File =
            File(File(directory, "databases").apply { mkdirs() }, name)
    }
}
