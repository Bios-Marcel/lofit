package lofit

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.util.Xml
import androidx.core.database.sqlite.transaction
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONArray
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
        private val pictures = listOf("exercise-pictures", "ingredient-pictures")
        private val foodTables =
            listOf("ingredients", "recipes", "recipe_items", "meals", "meal_items")
        private val dataTables =
            foodTables +
                listOf(
                    "food_goals",
                    "body_weights",
                    "body_measurements",
                    "workout_settings",
                    "exercise_catalog",
                    "workout_routines",
                    "exercise_records",
                    "exercise_recency",
                    "active_workout",
                    "workout_history",
                    "workout_heart_rates",
                )
    }

    class PreparedRestore
    internal constructor(
        internal val directory: File,
        internal val database: File,
    ) : Closeable {
        override fun close() {
            directory.deleteRecursively()
        }
    }

    fun write(output: OutputStream) {
        val directory = temporaryDirectory()
        try {
            LofitRepository(context)
            FoodStore(context).use { it.goals() }
            val snapshot = BackupContext(context, directory)
            val database = snapshot.getDatabasePath(LofitDatabase.DATABASE_NAME)
            LofitDatabase(context).use {
                it.writableDatabase.execSQL("VACUUM INTO ?", arrayOf(database.path))
            }
            val files =
                linkedMapOf(LofitDatabase.DATABASE_NAME to database).apply {
                    putAll(snapshotPictures(snapshot))
                }
            val manifest =
                JSONObject()
                    .put("version", FORMAT_VERSION)
                    .put("entries", JSONArray(files.keys.toList()))
            ZipOutputStream(output.buffered()).use { archive ->
                archive.putNextEntry(ZipEntry(MANIFEST))
                archive.write(manifest.toString().toByteArray())
                archive.closeEntry()
                for ((name, file) in files) {
                    archive.putNextEntry(ZipEntry(name))
                    file.inputStream().use { it.copyTo(archive) }
                    archive.closeEntry()
                }
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    fun prepare(input: InputStream): PreparedRestore {
        val directory = temporaryDirectory()
        try {
            val archive = File(directory, "input.zip")
            archive.outputStream().use { input.copyTo(it) }
            val staging = BackupContext(context, directory)
            extract(archive, staging, directory)
            validateSource(staging)
            // Use the startup migrations against the isolated backup, including the legacy JSON.
            LofitRepository(staging)
            FoodStore(staging).use {
                it.initializeGoals(readLegacyGoals(File(directory, "food_goals.xml")))
                it.ingredients()
                it.recipes()
                it.meals()
            }
            BodyStore(staging).use { it.measurements() }
            val database = staging.getDatabasePath(LofitDatabase.DATABASE_NAME)
            inspect(database) { db ->
                requireTables(db, dataTables)
                db.rawQuery("PRAGMA foreign_key_check", null).use {
                    check(!it.moveToFirst()) { "Backup has inconsistent data" }
                }
            }
            return PreparedRestore(directory, database)
        } catch (failure: Exception) {
            directory.deleteRecursively()
            throw failure
        }
    }

    fun restore(backup: PreparedRestore) {
        val added = mutableListOf<File>()
        var committed = false
        try {
            for (folder in pictures) {
                val source = File(backup.directory, "files/$folder")
                source.listFiles()?.forEach { file ->
                    installPicture(folder, file)?.let(added::add)
                }
            }
            LofitDatabase(context).use { store ->
                val db = store.writableDatabase
                db.execSQL("ATTACH DATABASE ? AS restored", arrayOf(backup.database.path))
                db.transaction {
                    for (table in dataTables.asReversed()) delete(table, null, null)
                    for (table in dataTables) {
                        val columns =
                            rawQuery("PRAGMA main.table_info($table)", null).use { rows ->
                                buildList {
                                    while (rows.moveToNext()) add("\"${rows.getString(1)}\"")
                                }
                                    .joinToString()
                            }
                        execSQL(
                            "INSERT INTO main.$table ($columns) SELECT $columns FROM restored.$table ORDER BY rowid"
                        )
                    }
                }
                committed = true
            }
        } catch (failure: Exception) {
            if (!committed) added.forEach(File::delete)
            throw failure
        }
    }

    private fun snapshotPictures(snapshot: Context): Map<String, File> {
        val exercises = WorkoutStore(snapshot).use { it.read().state?.optJSONArray("exercises") }
        val exerciseNames =
            (0 until (exercises?.length() ?: 0)).mapNotNull { index ->
                exercises?.getJSONObject(index)?.optString("imageFile", "")?.takeIf(::safeName)
            }
        val ingredientNames =
            FoodStore(snapshot).use { it.ingredients().mapNotNull(Ingredient::image) }
        return buildMap {
            for ((folder, names) in pictures.zip(listOf(exerciseNames, ingredientNames))) {
                for (name in names.filter(::safeName)) {
                    val path = "$folder/$name"
                    val picture = File(context.filesDir, path)
                    if (picture.isFile) put(path, picture)
                }
            }
        }
    }

    private fun extract(archive: File, staging: BackupContext, directory: File) {
        ZipFile(archive).use { zip ->
            val extracted = mutableSetOf<String>()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val name =
                    entry.name
                        .removePrefix("databases/")
                        .removePrefix("files/")
                        .removePrefix("shared_prefs/")
                val file =
                    when {
                        name == MANIFEST || name == "food_goals.xml" -> File(directory, name)
                        databases.any {
                            name == it || name == "$it-wal" || name == "$it-journal"
                        } -> staging.getDatabasePath(name)
                        name in
                            setOf(
                                "lofit-data.json",
                                "lofit-history.json",
                                "lofit-data.json.bak",
                                "lofit-history.json.bak",
                            ) -> File(staging.filesDir, name)
                        pictures.any { name.startsWith("$it/") } -> {
                            require(safeName(name.substringAfter('/'))) {
                                "Invalid backup picture name"
                            }
                            File(staging.filesDir, name)
                        }
                        else -> continue
                    }
                check(extracted.add(name)) { "Duplicate file in backup" }
                check(entry.size >= 0 && entry.size <= directory.usableSpace) {
                    "Not enough space to unpack the backup"
                }
                file.parentFile?.mkdirs()
                val crc = CRC32()
                val size =
                    CheckedInputStream(zip.getInputStream(entry), crc).use { source ->
                        file.outputStream().use { source.copyTo(it) }
                    }
                check(size == entry.size && crc.value == entry.crc) {
                    "Backup contains a damaged file"
                }
            }
            val manifest = File(directory, MANIFEST)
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

    private fun installPicture(folder: String, file: File): File? {
        val directory = File(context.filesDir, folder).apply { mkdirs() }
        val target = File(directory, file.name)
        if (target.exists()) {
            check(target.length() == file.length() && digest(target).contentEquals(digest(file))) {
                "Backup contains a conflicting picture"
            }
            return null
        }
        val temp = File.createTempFile("restore-", ".tmp", directory)
        try {
            temp.outputStream().use { output ->
                file.inputStream().use { it.copyTo(output) }
                output.fd.sync()
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return target
        } finally {
            temp.delete()
        }
    }

    private fun digest(file: File): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(file.inputStream(), digest).use {
            it.transferTo(OutputStream.nullOutputStream())
        }
        return digest.digest()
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
        Files.createTempDirectory(context.cacheDir.toPath(), "lofit-backup-").toFile()

    private class BackupContext(base: Context, private val directory: File) : ContextWrapper(base) {
        override fun getFilesDir(): File = File(directory, "files").apply { mkdirs() }

        override fun getDatabasePath(name: String): File =
            File(File(directory, "databases").apply { mkdirs() }, name)
    }
}
