package lofit

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import java.io.File
import java.time.LocalDate
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import org.json.JSONArray
import org.json.JSONObject

class LofitRepository(internal val context: Context) {
    private companion object {
        const val SCHEMA_VERSION = 7
        const val OLDEST_SUPPORTED_SCHEMA = 5
        private val writer = Executors.newSingleThreadExecutor()
        private val importLock = Any()
    }

    private val legacyState = AtomicFile(File(context.filesDir, "lofit-data.json"))
    private val legacyHistory = AtomicFile(File(context.filesDir, "lofit-history.json"))
    var data: AppData = load()
        private set

    private val saveHandler by lazy { Handler(Looper.getMainLooper()) }
    private var savePending = false
    private var stateWrite: Future<*>? = null
    private var sensorWrite: Future<*>? = null
    private val deferredSave = Runnable { enqueueStateSave() }

    // Save exercises, routines, the active workout, and settings. Call
    // saveHistory()
    // separately whenever history changes so frequent saves do not encode or write it.
    fun save() = saveState()

    internal fun saveHeartRates(workoutId: Long, readings: List<HeartRateReading>) {
        sensorWrite = writer.submit {
            WorkoutStore(context).use { it.saveHeartRates(workoutId, readings) }
        }
    }

    internal fun sensorSamples(workout: WorkoutSession): WorkoutHeartRateSamples {
        sensorWrite?.get()
        sensorWrite = null
        return savedSensorSamples(workout)
    }

    internal fun savedSensorSamples(workout: WorkoutSession): WorkoutHeartRateSamples =
        WorkoutStore(context).use { it.sensorSamples(workout) }

    internal fun finishSensorHeartRate(workout: WorkoutSession) {
        // finish() trims the start and end to logged sets. Rebuild across all intervals on resume.
        val samples = sensorSamples(workout)
        workout.hasSensorHeartRate = samples.hasSamples
        if (samples.hasSamples) workout.appendHeartRates(samples.summary())
    }

    internal fun saveDiscardedWorkout(id: Long, fromHistory: Boolean = false) {
        saveState(if (fromHistory) encodeHistory(data.history) else null) {
            execSQL("DELETE FROM workout_heart_rates WHERE workout_id = ?", arrayOf(id))
        }
    }

    fun saveWorkoutChange() = saveState(encodeHistory(data.history))

    private fun saveState(
        history: List<String>? = null,
        additionalWrites: SQLiteDatabase.() -> Unit = {},
    ) {
        cancelDeferredSave()
        enqueueStateSave(history, additionalWrites)
        awaitStateWrite()
    }

    /** Keep typing in memory; capture one owned snapshot after a burst of edits. */
    fun saveDeferred() {
        savePending = true
        saveHandler.removeCallbacks(deferredSave)
        saveHandler.postDelayed(deferredSave, 200)
    }

    fun flushPendingSave() {
        if (savePending) {
            cancelDeferredSave()
            enqueueStateSave()
        }
        awaitStateWrite()
    }

    private fun cancelDeferredSave() {
        if (savePending) saveHandler.removeCallbacks(deferredSave)
        savePending = false
    }

    private fun enqueueStateSave(
        history: List<String>? = null,
        additionalWrites: SQLiteDatabase.() -> Unit = {},
    ) {
        savePending = false
        val snapshot = data.stateSnapshot()
        stateWrite = writer.submit {
            WorkoutStore(context).use {
                it.saveEncoded(encode(snapshot), history, additionalWrites)
            }
        }
    }

    private fun awaitStateWrite() {
        try {
            sensorWrite?.get()
            sensorWrite = null
            stateWrite?.get()
            stateWrite = null
        } catch (failure: ExecutionException) {
            throw (failure.cause ?: failure)
        }
    }

    fun saveHistory() {
        WorkoutStore(context).use { it.saveEncoded(history = encodeHistory(data.history)) }
    }

    fun latestBodyWeight(): BodyWeightMeasurement? = BodyStore(context).use { it.latestWeight() }

    internal fun bodyWeightsBetween(start: Long, endExclusive: Long): List<BodyWeightMeasurement> =
        BodyStore(context).use { it.weightsBetween(start, endExclusive) }

    fun saveBodyWeight(workout: WorkoutSession, kilograms: Double) {
        val weight = roundBodyWeight(kilograms)
        require(weight > 0) { "Enter a positive body weight" }
        val reading = BodyWeightMeasurement(workout.startedAt, weight)
        val writeWeight: SQLiteDatabase.() -> Unit = { saveBodyWeight(workout.id, reading) }
        val previous = workout.bodyWeightKg
        workout.bodyWeightKg = weight
        try {
            if (workout === data.activeWorkout) saveState(additionalWrites = writeWeight)
            else
                WorkoutStore(context).use {
                    it.saveEncoded(
                        history = encodeHistory(data.history),
                        additionalWrites = writeWeight,
                    )
                }
        } catch (failure: Exception) {
            workout.bodyWeightKg = previous
            throw failure
        }
    }

    internal fun healthMeasurements() = BodyStore(context).use { it.healthMeasurements() }

    internal fun saveHealthMeasurements(readings: List<HealthMeasurement>) =
        BodyStore(context).use { it.saveHealthMeasurements(readings) }

    internal fun deleteHealthMeasurement(id: Long) =
        BodyStore(context).use { it.deleteHealthMeasurement(id) }

    fun bodyMeasurements(): List<BodyMeasurement> = BodyStore(context).use { it.measurements() }

    fun saveBodyMeasurements(measurements: List<BodyMeasurement>) {
        BodyStore(context).use { it.saveMeasurements(measurements) }
    }

    fun updateBodyMeasurement(measurement: BodyMeasurement) {
        BodyStore(context).use { it.updateMeasurement(measurement) }
    }

    fun deleteBodyMeasurement(id: Long) {
        BodyStore(context).use { it.deleteMeasurement(id) }
    }

    // LEGACY: Keep the internal reset API after removing the reset action from settings.
    fun reset() {
        flushPendingSave()
        val fresh = AppData()
        WorkoutStore(context).use {
            it.saveEncoded(encode(fresh.stateSnapshot()), emptyList()) {
                delete("exercise_catalog", "position < 0", null)
                clearBodyData()
                delete("workout_heart_rates", null, null)
            }
        }
        data = fresh
    }

    private fun load(): AppData =
        synchronized(importLock) {
            WorkoutStore(context).use { store ->
                val saved = store.read()
                if (saved.state != null) {
                    val loaded = decodeSaved(saved.state, saved.history)
                    // The database wins if the app stopped after committing the import.
                    if (exists(legacyState) || exists(legacyHistory)) {
                        store.writableDatabase.execSQL("DROP TABLE IF EXISTS legacy_links")
                    }
                    legacyState.delete()
                    legacyHistory.delete()
                    return loaded
                }
                val hasLegacyState = exists(legacyState)
                val hasLegacyHistory = exists(legacyHistory)
                if (!hasLegacyState && !hasLegacyHistory) {
                    return AppData(
                        history = saved.history.mapObjects(::decodeWorkout).toMutableList()
                    )
                }
                val root =
                    if (hasLegacyState) JSONObject(legacyState.readFully().toString(Charsets.UTF_8))
                    else legacyDefaults()
                validateSchema(root)
                val history = JSONArray(legacyHistory.readFully().toString(Charsets.UTF_8))
                val ids = LegacyIds(context).apply { readLinks(store.readableDatabase) }
                ids.convert(root)
                ids.convert(history)
                val loaded = decodeSaved(root, history)
                importLegacy(store, root, history, loaded)
                legacyState.delete()
                legacyHistory.delete()
                loaded
            }
        }

    private fun validateSchema(root: JSONObject) {
        val version = root.optInt("schemaVersion", 0)
        check(version in OLDEST_SUPPORTED_SCHEMA..SCHEMA_VERSION) {
            "Unsupported data schema: $version"
        }
    }

    private fun decodeSaved(root: JSONObject, history: JSONArray): AppData {
        validateSchema(root)
        return decode(root, history.mapObjects(::decodeWorkout).toMutableList())
    }

    // LEGACY: Import both JSON files and their body readings in the same SQLite transaction.
    private fun importLegacy(
        store: WorkoutStore,
        root: JSONObject,
        history: JSONArray,
        loaded: AppData,
    ) {
        val cached =
            root.optJSONObject("latestBodyWeight")?.let {
                val kg = it.optDouble("kilograms")
                if (kg.isFinite() && kg > 0) BodyWeightMeasurement(it.getLong("time"), kg) else null
            }
        val measurements =
            root
                .optJSONArray("bodyMeasurements")
                ?.mapObjects { value ->
                    BodyMeasurement(
                        id = value.getLong("id"),
                        bodyPart = BodyPart.valueOf(value.getString("bodyPart")),
                        side = Side.valueOf(value.getString("side")),
                        centimeters = value.getDouble("centimeters"),
                        measuredAt = value.getLong("measuredAt"),
                    )
                }
                .orEmpty()
        root.remove("latestBodyWeight")
        root.remove("bodyMeasurements")
        root.put("schemaVersion", SCHEMA_VERSION)
        store.importLegacy(
            root,
            history,
            verify = { saved ->
                check(saved.state != null && decodeSaved(saved.state, saved.history) == loaded) {
                    "The imported workouts do not match the legacy data"
                }
            },
        ) {
            execSQL("DROP TABLE IF EXISTS legacy_links")
            // LEGACY: JSON imports populate the catalog after database upgrades have run.
            migrateCardioRecords()
            migrateExerciseCatalog()
            importBodyData(
                listOfNotNull(loaded.activeWorkout) + loaded.history,
                cached,
                measurements,
            )
        }
    }

    private fun exists(file: AtomicFile): Boolean =
        file.baseFile.exists() || File("${file.baseFile.path}.bak").exists()

    private fun encode(data: AppData) =
        WorkoutStore.EncodedState(
            settings = encodeSettings(data, SCHEMA_VERSION),
            exercises = data.exercises.map(::encodeExercise),
            routines = data.routines.map { routine -> jsonObject { routineFields(routine) } },
            records = data.exerciseRecords.mapValues { encodeRecords(it.value) },
            recency = data.exerciseLastSelectedAt,
            activeWorkout = data.activeWorkout?.let { encodeWorkout(it) },
        )

    private fun encodeHistory(history: List<WorkoutSession>) = history.map {
        encodeWorkout(it, includeExerciseOptions = false)
    }

    // LEGACY: A history-only file needs a mutable default state for ID conversion.
    private fun legacyDefaults(): JSONObject {
        val defaults = AppData(mcpPermissions = emptySet())
        return JSONObject().apply {
            encodeSettings(defaults, SCHEMA_VERSION).forEach { (name, payload) ->
                put(name, JSONArray(payload).get(0))
            }
            put("exercises", JSONArray())
            put("routines", JSONArray())
        }
    }

    private fun decode(root: JSONObject, history: MutableList<WorkoutSession>): AppData {
        val savedExercises = root.getJSONArray("exercises").mapObjects(::decodeExercise)
        val defaults = DefaultData.exercises()
        // LEGACY: Keep removed built-ins for saved plans and history, but retire them from
        // selection.
        // Their old drawable IDs and names may no longer identify bundled images.
        val savedExtras =
            savedExercises
                .filter { it.id !in DefaultData.exerciseIds }
                .map { exercise ->
                    if (exercise.custom) exercise
                    else exercise.copy(retired = true, imageResource = null, imageName = null)
                }
        val exercises = (defaults + savedExtras).toMutableList()
        return AppData(
            exercises = exercises,
            routines = root.getJSONArray("routines").mapObjects(::decodeRoutine).toMutableList(),
            history = history,
            // LEGACY: Saves without tile preferences use the current Home defaults.
            homeTiles =
                root.optJSONArray("homeTiles")?.let { tiles ->
                    (0 until tiles.length())
                        .mapNotNull { index ->
                            HomeTile.entries.find { it.name == tiles.optString(index) }
                        }
                        .distinct()
                        .take(HomeTile.LIMIT)
                } ?: HomeTile.defaults,
            // LEGACY: Saves without hidden cards show all cards, including newly added ones.
            hiddenInsightCards =
                root.optJSONArray("hiddenInsightCards")?.let { hidden ->
                    (0 until hidden.length()).mapNotNullTo(mutableSetOf()) { index ->
                        InsightCard.entries.find { it.name == hidden.optString(index) }
                    }
                } ?: emptySet(),
            activeWorkout =
                if (root.isNull("activeWorkout")) null
                else
                    decodeActiveWorkout(root.getJSONObject("activeWorkout")).apply {
                        // LEGACY: Removing the global switch must not enable a previously muted
                        // workout.
                        if (
                            root.has("voiceCommandsEnabled") &&
                                !root.optBoolean("voiceCommandsEnabled", false)
                        ) {
                            voiceCommandsEnabled = false
                        }
                    },
            // LEGACY: Workout cues always vibrated before vibration had its own setting.
            vibrationCuesEnabled = root.optBoolean("vibrationCuesEnabled", true),
            soundCuesEnabled = root.getBoolean("soundCuesEnabled"),
            mediaControlsEnabled = root.optBoolean("mediaControlsEnabled", false),
            mediaButtons =
                buildMap {
                    val buttons = root.optJSONObject("mediaButtons") ?: return@buildMap
                    for (control in WorkoutControl.entries) {
                        val name = buttons.optString(control.name)
                        val button = MediaButton.entries.firstOrNull { it.name == name } ?: continue
                        if (
                            none { (other, key) ->
                                key == button && !control.canShareMediaButtonWith(other)
                            }
                        ) {
                            put(control, button)
                        }
                    }
                },
            lockScreenControlsEnabled = root.optBoolean("lockScreenControlsEnabled", true),
            // LEGACY: Swipe up was always available on earlier installs.
            lockScreenSwipeEnabled = root.optBoolean("lockScreenSwipeEnabled", true),
            // LEGACY: Earlier saves left both lock screen behaviors to Android.
            lockScreenSleep =
                LockScreenSleep.entries.find { it.name == root.optString("lockScreenSleep") }
                    ?: LockScreenSleep.AUTO,
            lockScreenDimming =
                LockScreenDimming.entries.find { it.name == root.optString("lockScreenDimming") }
                    ?: LockScreenDimming.AUTO,
            // LEGACY: Saves without progression keep the original last-set defaults.
            progression =
                root.optJSONObject("progression")?.let(::decodeProgression)
                    ?: ProgressionSettings(),
            // LEGACY: Older saves have no opt-in for GPS-based workout suggestions.
            suggestedWorkoutsEnabled = root.optBoolean("suggestedWorkoutsEnabled", false),
            // LEGACY: Older saves have no suggested workout lookback.
            suggestedWorkoutLookback =
                root
                    .optString("suggestedWorkoutLookback")
                    .takeIf(suggestedWorkoutLookbackPattern::matches)
                    ?: DEFAULT_SUGGESTED_WORKOUT_LOOKBACK,
            // LEGACY: Older saves used a fixed target of 30 sets.
            suggestedWorkoutSets =
                root.optString("suggestedWorkoutSets").toIntOrNull()?.takeIf { it > 0 }
                    ?: DEFAULT_SUGGESTED_WORKOUT_SETS,
            debugMode = root.optBoolean("debugMode", false),
            mcpEnabled = root.optBoolean("mcpEnabled", false),
            mcpNetworks =
                McpNetwork.entries.associateWith { network ->
                    val value =
                        root.optString("mcpNetwork_${network.name}", McpTransport.HTTPS.name)
                    McpTransport.entries.firstOrNull { it.name == value } ?: McpTransport.OFF
                },
            mcpAuth = root.optBoolean("mcpAuth", true),
            // LEGACY: Discard all old mcpTools grants, including earlier workout groups.
            mcpPermissions =
                root.optJSONArray("mcpPermissions")?.let { names ->
                    (0 until names.length())
                        .map { names.optString(it) }
                        .intersect(McpTool.permissions)
                } ?: emptySet(),
            mcpPort =
                root.optInt("mcpPort", BuildConfig.MCP_PORT).takeIf { it in 1..65535 }
                    ?: BuildConfig.MCP_PORT,
            heartRateSensor =
                root.optJSONObject("heartRateSensor")?.let { sensor ->
                    sensor
                        .optString("address")
                        .uppercase()
                        .takeIf {
                            it.matches(Regex("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}"))
                        }
                        ?.let {
                            HeartRateSensor(
                                it,
                                sensor.optString("name", "Heart rate monitor"),
                                sensor.optBoolean("bonded"),
                            )
                        }
                },
            craneScale = root.scaleDevice("craneScale", "WH-C06"),
            bodyScale = root.pairedBodyScale(),
            bodyMetricsEnabled =
                if (root.isNull("bodyMetricsEnabled")) null
                else root.getBoolean("bodyMetricsEnabled"),
            heightCm = root.optDouble("heightCm").takeIf { it in HEIGHT_CM_RANGE },
            birthDate =
                if (root.isNull("birthDate")) null
                else LocalDate.parse(root.getString("birthDate")),
            maximumHeartRateBpm =
                root.optInt("maximumHeartRateBpm").takeIf { it in MAXIMUM_HEART_RATE_RANGE },
            biologicalGender =
                BiologicalGender.valueOf(
                    root.optString("biologicalGender", BiologicalGender.MALE.name)
                ),
            onboardingComplete = root.optBoolean("onboardingComplete", false),
            weeklyCardioGoals = decodeWeeklyCardioGoals(root),
            exerciseRecords = decodeRecords(root.optJSONObject("exerciseRecords"), exercises),
            exerciseLastSelectedAt =
                mutableMapOf<Long, Long>().apply {
                    root.optJSONObject("exerciseLastSelectedAt")?.let { timestamps ->
                        val known = exercises.mapTo(mutableSetOf()) { it.id }
                        timestamps.keys().forEach { key ->
                            val id = key.toLong()
                            if (id in known) put(id, timestamps.getLong(key))
                        }
                    }
                },
        )
    }

    private fun decodeWeeklyCardioGoals(root: JSONObject): Map<Int, Int> {
        // LEGACY: Older versions saved an empty object by default. Null means explicitly cleared.
        if (root.opt("weeklyCardioGoals") === JSONObject.NULL) return emptyMap()
        val goals = root.optJSONObject("weeklyCardioGoals")
        if (goals == null || goals.length() == 0) return DefaultData.weeklyCardioGoals()
        return buildMap {
            for (zone in 1..5) {
                val minutes = goals.optInt(zone.toString())
                if (minutes > 0) put(zone, minutes)
            }
        }
    }

    private fun decodeRecords(
        value: JSONObject?,
        exercises: List<Exercise>,
    ): MutableMap<Long, MutableList<ExerciseRecord>> {
        val records = mutableMapOf<Long, MutableList<ExerciseRecord>>()
        if (value == null) return records
        val exercisesById = exercises.associateBy { it.id }
        value.keys().forEach { key ->
            val exerciseId = key.toLong()
            val exercise = exercisesById[exerciseId] ?: return@forEach
            if (exercise.cardio) return@forEach
            // LEGACY: These exercises stored only a reps record before supporting added weight.
            val wasRepsOnly =
                exerciseId == catalogId("seated-leg-raise") ||
                    exerciseId == catalogId("single-leg-glute-bridge")
            val entries =
                value.getJSONArray(key).mapObjects { entry ->
                    val set = decodeLoggedSet(entry.getJSONObject("set"))
                    ExerciseRecord(
                        exercise = exercise,
                        set = set,
                        volumeSet = entry.optJSONObject("volumeSet")?.let(::decodeLoggedSet),
                        bodyweightRepsSet =
                            entry.optJSONObject("bodyweightRepsSet")?.let(::decodeLoggedSet)
                                ?: set.takeIf { wasRepsOnly && it.weightKg == 0.0 },
                    )
                }
            if (entries.isNotEmpty()) records[exerciseId] = entries.toMutableList()
        }
        return records
    }

    private fun decodeExercise(value: JSONObject) =
        Exercise(
            id = value.getLong("id"),
            name = value.getString("name"),
            type = ExerciseType.valueOf(value.getString("type")),
            asymmetric = value.getBoolean("asymmetric"),
            primaryMuscle = value.getString("primaryMuscle"),
            secondaryMuscles = value.getString("secondaryMuscles"),
            minimumHoldSeconds = value.getInt("minimumHoldSeconds"),
            custom = value.getBoolean("custom"),
            imageResource =
                if (value.isNull("imageResource")) null else value.getInt("imageResource"),
            imageName = if (value.isNull("imageName")) null else value.getString("imageName"),
            weighted = value.getBoolean("weighted"),
            // LEGACY: Exercises saved before cardio metadata was added default to false.
            cardio = value.optBoolean("cardio", false),
            liveMeasurement = value.optBoolean("liveMeasurement", false),
            imageFile = if (value.isNull("imageFile")) null else value.getString("imageFile"),
        )

    private fun decodeRoutine(value: JSONObject) =
        Routine(
            id = value.getLong("id"),
            name = value.getString("name"),
            defaultRestSeconds = value.getInt("defaultRestSeconds"),
            // LEGACY: Plans saved before this switch keep automatic cardio transitions enabled.
            autoStartCardio = value.optBoolean("autoStartCardio", true),
            exercises =
                value
                    .getJSONArray("exercises")
                    .mapObjects { item ->
                        RoutineExercise(
                            id = item.getLong("id"),
                            // LEGACY: Older routines inherit exercise and global settings.
                            progressionOverride =
                                item.optJSONObject("progressionOverride")?.progressionOverride(),
                            note = item.optString("note", ""),
                            // LEGACY: Exercises saved before tags are untagged.
                            tag = item.optString("tag", "").trim().ifEmpty { null },
                            exerciseId = item.getLong("exerciseId"),
                            manualMeasurement = item.optBoolean("manualMeasurement", false),
                            superset = item.readSuperset(),
                            pauseEverySecondSet = item.optBoolean("pauseEverySecondSet", false),
                            restSecondsOverride =
                                if (item.isNull("restSecondsOverride")) null
                                else item.getInt("restSecondsOverride"),
                            plannedSets = decodePlannedSets(item.getJSONArray("plannedSets")),
                        )
                    }
                    .toMutableList(),
        )

    private fun decodeActiveWorkout(value: JSONObject) =
        decodeWorkout(value).apply {
            // LEGACY: Recover timing from surviving sets in workouts already in progress.
            if (completedAt == null && !value.has("firstSetLoggedTime")) {
                val loggedTimes = exercises.flatMap { item -> item.sets.map { it.completedAt } }
                firstSetLoggedTime = loggedTimes.filter { it >= startedAt }.minOrNull()
                lastSetLoggedTime =
                    loggedTimes.filter { it >= intervals.last().startedAt }.maxOrNull()
            }
            // LEGACY: Active workouts saved before the first hold was stored separately.
            if (firstSetLoggedTime != null && !value.has("firstSetHoldSeconds")) {
                firstSetHoldSeconds =
                    exercises.firstNotNullOfOrNull { item ->
                        item.sets.firstOrNull { it.completedAt == firstSetLoggedTime }?.holdSeconds
                    } ?: 0
            }
        }

    private fun decodeWorkout(value: JSONObject): WorkoutSession {
        return WorkoutSession(
            id = value.getLong("id"),
            demoLabel = value.optString("demoLabel").takeIf { it.isNotBlank() },
            name = value.getString("name"),
            // LEGACY: Older workouts have no recorded start location.
            startLocation =
                if (value.isNull("latitude") || value.isNull("longitude")) null
                else WorkoutLocation(value.getDouble("latitude"), value.getDouble("longitude")),
            // LEGACY: Workouts recorded before Wi-Fi matching can still match by GPS.
            startWifiName =
                if (value.isNull("startWifiName")) null else value.getString("startWifiName"),
            // LEGACY: Workouts saved before workout notes have no note.
            note = value.optString("note", ""),
            firstSetLoggedTime =
                if (value.isNull("firstSetLoggedTime")) null
                else value.getLong("firstSetLoggedTime"),
            firstSetHoldSeconds = value.optInt("firstSetHoldSeconds", 0),
            lastSetLoggedTime =
                if (value.isNull("lastSetLoggedTime")) null else value.getLong("lastSetLoggedTime"),
            bodyWeightKg =
                if (value.isNull("bodyWeightKg")) null
                else roundBodyWeight(value.getDouble("bodyWeightKg")),
            hasSensorHeartRate = value.optBoolean("hasSensorHeartRate"),
            // LEGACY: Older summaries have no sample timestamp or count.
            heartRateProgress =
                value.optJSONObject("heartRateProgress")?.let {
                    HeartRateProgress(
                        lastTime = it.getLong("lastTime"),
                        lastBpm = it.getInt("lastBpm"),
                        count = it.getLong("count"),
                        totalBpm = it.getLong("totalBpm"),
                    )
                },
            // LEGACY: A saved average alone cannot tell us time spent in a zone.
            heartRateMillisByBpm =
                value
                    .optJSONObject("heartRateMillisByBpm")
                    ?.let { times ->
                        times.keys().asSequence().associate { it.toInt() to times.getLong(it) }
                    }
                    .orEmpty(),
            // LEGACY: Workouts saved before heart rate support have no average.
            averageHeartRateBpm =
                if (value.isNull("averageHeartRateBpm")) null
                else value.getDouble("averageHeartRateBpm"),
            sourceRoutine =
                if (value.isNull("sourceRoutine")) null
                else decodeRoutine(value.getJSONObject("sourceRoutine")),
            intervals =
                value
                    .getJSONArray("intervals")
                    .mapObjects { interval ->
                        WorkoutInterval(
                            startedAt = interval.getLong("startedAt"),
                            endedAt =
                                if (interval.isNull("endedAt")) null
                                else interval.getLong("endedAt"),
                        )
                    }
                    .toMutableList(),
            defaultRestSeconds = value.getInt("defaultRestSeconds"),
            // LEGACY: Workouts saved before this switch keep automatic cardio transitions
            // enabled.
            autoStartCardio = value.optBoolean("autoStartCardio", true),
            // LEGACY: Workouts without a saved voice choice remain opted out.
            voiceCommandsEnabled = value.optBoolean("voiceCommandsEnabled", false),
            exercises =
                value
                    .getJSONArray("exercises")
                    .mapObjects { item ->
                        WorkoutExercise(
                            id = item.getLong("id"),
                            note = item.optString("note", ""),
                            // LEGACY: Older workouts saved carried notes as plain text.
                            noteCarriedForward = item.optBoolean("noteCarriedForward", false),
                            // LEGACY: Exercises saved before tags are untagged.
                            tag = item.optString("tag", "").trim().ifEmpty { null },
                            previousNote = item.optString("previousNote", ""),
                            exerciseId = item.getLong("exerciseId"),
                            manualMeasurement = item.optBoolean("manualMeasurement", false),
                            superset = item.readSuperset(),
                            pauseEverySecondSet = item.optBoolean("pauseEverySecondSet", false),
                            sourceRoutineExerciseId =
                                if (item.isNull("sourceRoutineExerciseId")) null
                                else item.getLong("sourceRoutineExerciseId"),
                            restSecondsOverride =
                                if (item.isNull("restSecondsOverride")) null
                                else item.getInt("restSecondsOverride"),
                            plannedSets = decodePlannedSets(item.getJSONArray("plannedSets")),
                            sets =
                                item
                                    .getJSONArray("sets")
                                    .mapObjects(::decodeLoggedSet)
                                    .toMutableList(),
                        )
                    }
                    .toMutableList(),
        )
    }

    private fun decodeLoggedSet(set: JSONObject) =
        LoggedSet(
            id = set.optLong("id", 0L),
            type = SetType.valueOf(set.getString("type")),
            weightKg = set.optDouble("weightKg", 0.0),
            reps = set.optInt("reps", 0),
            holdSeconds = set.optInt("holdSeconds", 0),
            side = Side.valueOf(set.getString("side")),
            completedAt = set.optLong("completedAt", 0L),
            plannedSetId = set.optLong("plannedSetId", 0L).takeIf { it != 0L },
        )

    private fun decodePlannedSets(value: JSONArray): MutableList<PlannedSet> =
        value
            .mapObjects { set ->
                PlannedSet(
                    id = set.getLong("id"),
                    type = SetType.valueOf(set.getString("type")),
                    weightKg = set.getDouble("weightKg"),
                    reps = set.getInt("reps"),
                    holdSeconds = set.getInt("holdSeconds"),
                    actualHoldSeconds =
                        if (set.isNull("actualHoldSeconds")) null
                        else set.getInt("actualHoldSeconds"),
                    side = Side.valueOf(set.getString("side")),
                    // LEGACY: Sets saved before cardio targets have no zone.
                    targetZone = set.optInt("targetZone").takeIf { it in 1..5 },
                    // LEGACY: Older plans have no previous active duration.
                    previousHoldSeconds =
                        if (set.isNull("previousHoldSeconds")) null
                        else set.getInt("previousHoldSeconds"),
                )
            }
            .toMutableList()
}

// The writer never traverses the mutable model owned by the UI and voice service.
private fun AppData.stateSnapshot(): AppData =
    copy(
        exercises =
            exercises.mapNotNullTo(mutableListOf()) {
                if (it.id in DefaultData.exerciseIds) null else it.copy()
            },
        routines = routines.map { it.storageCopy() }.toMutableList(),
        history = mutableListOf(),
        activeWorkout =
            activeWorkout?.let { workout ->
                workout.copy(
                    intervals = workout.intervals.toMutableList(),
                    sourceRoutine = workout.sourceRoutine?.storageCopy(),
                    exercises =
                        workout.exercises
                            .map { item ->
                                item.copy(
                                    sets = item.sets.map { it.copy() }.toMutableList(),
                                    plannedSets =
                                        item.plannedSets.map { it.copy() }.toMutableList(),
                                )
                            }
                            .toMutableList(),
                )
            },
        exerciseRecords =
            exerciseRecords
                .mapValues { (_, records) ->
                    records
                        .map {
                            it.copy(
                                exercise = it.exercise.copy(),
                                set = it.set.copy(),
                                volumeSet = it.volumeSet?.copy(),
                                bodyweightRepsSet = it.bodyweightRepsSet?.copy(),
                            )
                        }
                        .toMutableList()
                }
                .toMutableMap(),
        exerciseLastSelectedAt = exerciseLastSelectedAt.toMutableMap(),
        weeklyCardioGoals = weeklyCardioGoals.toMap(),
    )

private fun Routine.storageCopy(): Routine =
    copy(
        exercises =
            exercises
                .map { item ->
                    item.copy(plannedSets = item.plannedSets.map { it.copy() }.toMutableList())
                }
                .toMutableList()
    )

internal fun <T> JSONArray.mapObjects(transform: (JSONObject) -> T): List<T> =
    (0 until length()).map { transform(getJSONObject(it)) }

private fun JSONObject.progressionRule(kind: ProgressionKind) =
    ProgressionRule(
            optInt("step"),
            optInt("minimum"),
            optInt("maximum"),
            optDouble("weightStep", 0.0),
            optBoolean("gradual"),
        )
        .takeIf(kind::valid)

internal fun JSONObject.progressionOverride(): ProgressionOverride? {
    val kind = ProgressionKind.entries.firstOrNull { it.name == optString("kind") } ?: return null
    val rule = progressionRule(kind) ?: return null
    val sessions = optInt("sessions").takeIf { it > 0 } ?: return null
    return ProgressionOverride(kind, rule, sessions)
}

private fun decodeProgression(json: JSONObject) =
    ProgressionSettings(
        enabled = json.optBoolean("enabled"),
        sessions = json.optInt("sessions").takeIf { it > 0 } ?: ProgressionSettings().sessions,
        rules =
            buildMap {
                for (kind in ProgressionKind.entries) {
                    val rule = json.optJSONObject(kind.name)?.progressionRule(kind) ?: continue
                    put(kind, rule)
                }
            },
        overrides =
            buildMap {
                val entries = json.optJSONArray("overrides") ?: return@buildMap
                for (index in 0 until entries.length()) {
                    val item = entries.optJSONObject(index) ?: continue
                    val id = item.optLong("exerciseId").takeUnless { it == 0L } ?: continue
                    val tag = item.optString("tag", "").trim().ifEmpty { null }
                    put(ProgressionKey(id, tag), item.progressionOverride() ?: continue)
                }
            },
    )

private fun JSONObject.scaleDevice(key: String, model: String): ScaleDevice? {
    val scale = optJSONObject(key) ?: return null
    val address = scale.optString("address").uppercase()
    if (!address.matches(Regex("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}"))) return null
    return ScaleDevice(address, scale.optString("name", model))
}

private fun JSONObject.pairedBodyScale(): PairedBodyScale? {
    val scale = optJSONObject("bodyScale") ?: return null
    // LEGACY: Pairings saved before model selection only supported the Xiaomi XMTZC05HM.
    val code = scale.optString("model", BodyScaleModel.XMTZC05HM.name)
    val model = BodyScaleModel.entries.firstOrNull { it.name == code } ?: return null
    val device = scaleDevice("bodyScale", model.label) ?: return null
    return PairedBodyScale(model, device)
}
