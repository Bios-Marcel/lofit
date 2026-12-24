package lofit

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.util.AtomicFile
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue

internal val Context.legacyRepositoryStateFile: File
    get() = File(filesDir, "lofit-data.json")

internal val Context.legacyRepositoryHistoryFile: File
    get() = File(filesDir, "lofit-history.json")

internal fun Context.readRepositoryState(): JSONObject? = WorkoutStore(this).use { it.read().state }

internal fun Context.readRepositoryHistory(): JSONArray =
    WorkoutStore(this).use { it.read().history }

internal fun Context.readRepositoryStateText(): String =
    checkNotNull(readRepositoryState()).toString()

internal fun Context.writeRepositoryState(state: JSONObject?) {
    WorkoutStore(this).use { it.save(state = state ?: JSONObject()) }
}

internal fun Context.writeRepositoryHistory(history: JSONArray) {
    WorkoutStore(this).use { it.save(history = history) }
}

/** Persist fixtures before launch so the activity reads them through normal storage. */
internal fun seedWorkout(vararg exercises: WorkoutExercise) {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    LofitRepository(context).apply {
        data.activeWorkout =
            WorkoutSession(name = "Open workout", exercises = exercises.toMutableList())
        save()
    }
}

internal fun Context.seedLegacyRepository(state: String, history: String) {
    WorkoutStore(this).use { it.save(JSONObject(), JSONArray()) }
    legacyRepositoryStateFile.writeText(state)
    legacyRepositoryHistoryFile.writeText(history)
}

internal fun Context.blockRepositoryWrites(table: String = "workout_settings"): AutoCloseable {
    WorkoutStore(this).use {
        it.writableDatabase.execSQL(
            """
            CREATE TRIGGER reject_test_write BEFORE INSERT ON $table
            BEGIN SELECT RAISE(ABORT, 'Blocked repository write'); END
            """
                .trimIndent()
        )
    }
    return AutoCloseable {
        WorkoutStore(this).use { it.writableDatabase.execSQL("DROP TRIGGER reject_test_write") }
    }
}

internal fun Context.clearRepositoryTestData() {
    if (this !is RepositoryTestContext) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync { WorkoutVoiceService.stop() }
        instrumentation.waitForIdleSync()
    }
    assertTrue(getSharedPreferences("lofit-data", 0).edit().clear().commit())
    AtomicFile(legacyRepositoryStateFile).delete()
    AtomicFile(legacyRepositoryHistoryFile).delete()
    if (this is RepositoryTestContext) {
        listOf(
                LofitDatabase.DATABASE_NAME,
                LofitDatabase.LEGACY_FOOD_DATABASE,
                LofitDatabase.LEGACY_WEIGHT_DATABASE,
            )
            .forEach { SQLiteDatabase.deleteDatabase(getDatabasePath(it)) }
    } else {
        WorkoutStore(this).use { it.save(JSONObject(), JSONArray()) { clearBodyData() } }
    }
    AtomicFile(File(filesDir, "state-before-migration-v4.json")).delete()
    AtomicFile(File(filesDir, "history-before-migration-v4.json")).delete()
}

// Storage tests must not clear the installed app's workouts or migration backups.
internal open class RepositoryTestContext(private val suite: String) :
    ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
    override fun getFilesDir(): File =
        File(baseContext.cacheDir, "repository-tests/$suite").apply { mkdirs() }

    override fun getDatabasePath(name: String): File = File(filesDir, name)

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        super.getSharedPreferences("repository-test-$suite-$name", mode)

    override fun deleteSharedPreferences(name: String): Boolean =
        super.deleteSharedPreferences("repository-test-$suite-$name")

    val legacyXmlFile: File
        get() =
            File(
                baseContext.applicationInfo.dataDir,
                "shared_prefs/repository-test-$suite-lofit-data.xml",
            )
}
