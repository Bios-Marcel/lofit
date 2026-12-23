package lofit

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import org.json.JSONArray
import org.json.JSONObject

/** A plan only: no history, completed sets, body metrics, or running timers. */
data class SharedWorkoutPlan(
    val routine: Routine,
    val exercises: List<Exercise>,
    val isRoutine: Boolean = false,
) {
    private fun mapMovements(data: AppData): Map<Long, Long> {
        val referenced = routine.exercises.map { it.exerciseId }.toSet()
        return exercises
            .filter { it.id in referenced }
            .associate { remote ->
                val local =
                    data.exercises.firstOrNull { candidate -> sameMovement(candidate, remote) }
                        ?: remote.copy(id = newId(), custom = true).also(data.exercises::add)
                remote.id to local.id
            }
    }

    private fun Superset.localCopy(groups: MutableMap<Long, Long>) =
        copy(id = groups.getOrPut(id) { newId() })

    fun saveRoutineIn(data: AppData) {
        val mapped = mapMovements(data)
        val groups = mutableMapOf<Long, Long>()
        val rows =
            routine.exercises.map { item ->
                item.copy(
                    id = newId(),
                    superset = item.superset?.localCopy(groups),
                    exerciseId = mapped.getValue(item.exerciseId),
                    plannedSets = item.plannedSets.map { it.freshCopy() }.toMutableList(),
                )
            }
        data.routines.add(routine.copy(id = newId(), exercises = rows.toMutableList()))
    }

    fun startIn(data: AppData, useLastKnownSets: Boolean = false): WorkoutSession {
        check(data.activeWorkout == null) { "Finish or discard the active workout first" }
        val mapped = mapMovements(data)
        val groups = mutableMapOf<Long, Long>()
        return WorkoutSession(
            name = routine.name,
            defaultRestSeconds = routine.defaultRestSeconds,
            autoStartCardio = routine.autoStartCardio,
            exercises =
                routine.exercises
                    .map { item ->
                        val exerciseId = mapped.getValue(item.exerciseId)
                        val lastKnownSets =
                            if (useLastKnownSets) data.lastKnownSets(exerciseId, item.tag) else null
                        WorkoutExercise(
                            exerciseId = exerciseId,
                            note = item.note,
                            tag = item.tag,
                            manualMeasurement = item.manualMeasurement,
                            superset = item.superset?.localCopy(groups),
                            pauseEverySecondSet = item.pauseEverySecondSet,
                            restSecondsOverride = item.restSecondsOverride,
                            // LEGACY: Keep the shared prescription when no history sets are used.
                            plannedSets =
                                lastKnownSets
                                    ?: item.plannedSets.map { it.freshCopy() }.toMutableList(),
                        )
                    }
                    .toMutableList(),
        )
    }

    companion object {
        const val MAX_BYTES = 256 * 1024
        const val MAX_TRANSFER_BYTES = MAX_BYTES + 1024

        fun compressForTransfer(json: ByteArray): ByteArray {
            require(json.size in 1..MAX_BYTES)
            val output = ByteArrayOutputStream()
            GZIPOutputStream(output).use { it.write(json) }
            return output.toByteArray().also { require(it.size <= MAX_TRANSFER_BYTES) }
        }

        fun decodeTransfer(bytes: ByteArray): SharedWorkoutPlan {
            require(bytes.size in 1..MAX_TRANSFER_BYTES)
            val json =
                GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readNBytes(MAX_BYTES + 1) }
            return decode(json)
        }

        private fun sameMovement(a: Exercise, b: Exercise): Boolean =
            a.name == b.name &&
                a.type == b.type &&
                a.asymmetric == b.asymmetric &&
                MuscleGroups.names(a.primaryMuscle) == MuscleGroups.names(b.primaryMuscle) &&
                a.secondaryMuscles == b.secondaryMuscles &&
                a.minimumHoldSeconds == b.minimumHoldSeconds &&
                a.weighted == b.weighted &&
                a.cardio == b.cardio &&
                a.supportsLiveMeasurement == b.supportsLiveMeasurement

        fun encode(workout: WorkoutSession, catalog: List<Exercise>): ByteArray =
            // Keep unfinished prescribed sets even if some sets have been logged.
            encode(workout.toRoutine { it.plannedSets }, catalog, isRoutine = false)

        fun encode(routine: Routine, catalog: List<Exercise>): ByteArray =
            encode(routine, catalog, isRoutine = true)

        private fun encode(
            routine: Routine,
            catalog: List<Exercise>,
            isRoutine: Boolean,
        ): ByteArray {
            val movements =
                routine.exercises
                    .map { item ->
                        requireNotNull(catalog.firstOrNull { it.id == item.exerciseId })
                    }
                    .distinctBy { it.id }
            val root =
                JSONObject()
                    .put("version", 1)
                    .apply { if (isRoutine) put("kind", "routine") }
                    .put("name", routine.name)
                    .put("rest", routine.defaultRestSeconds)
                    .put("autoStartCardio", routine.autoStartCardio)
                    .put(
                        "movements",
                        JSONArray().apply {
                            movements.forEach { e ->
                                put(
                                    JSONObject()
                                        .put("id", e.id)
                                        .put("name", e.name)
                                        .put("type", e.type.name)
                                        .put("asymmetric", e.asymmetric)
                                        .put("primary", e.primaryMuscle)
                                        .put("secondary", e.secondaryMuscles)
                                        .put("hold", e.minimumHoldSeconds)
                                        .put("weighted", e.weighted)
                                        .put("cardio", e.cardio)
                                        .put("liveMeasurement", e.supportsLiveMeasurement)
                                )
                            }
                        },
                    )
                    .put(
                        "exercises",
                        JSONArray().apply {
                            routine.exercises.forEach { item ->
                                put(
                                    JSONObject()
                                        .put("movement", item.exerciseId)
                                        .put("note", item.note)
                                        .put(
                                            "progressionOverride",
                                            item.progressionOverride?.encode(),
                                        )
                                        .put("tag", item.tag)
                                        .put("manualMeasurement", item.manualMeasurement)
                                        .apply { putSuperset(item.superset) }
                                        .put("pauseEverySecondSet", item.pauseEverySecondSet)
                                        .put("rest", item.restSecondsOverride ?: JSONObject.NULL)
                                        .put(
                                            "sets",
                                            JSONArray().apply {
                                                item.plannedSets.forEach { s ->
                                                    put(
                                                        JSONObject()
                                                            .put("type", s.type.name)
                                                            .put("weight", s.weightKg)
                                                            .put("reps", s.reps)
                                                            .put("hold", s.holdSeconds)
                                                            .put("side", s.side.name)
                                                            .put("targetZone", s.targetZone)
                                                    )
                                                }
                                            },
                                        )
                                )
                            }
                        },
                    )
            return root.toString().toByteArray(Charsets.UTF_8).also {
                require(it.size <= MAX_BYTES) { "Workout plan is too large to share" }
                decode(it) // Apply the same bounds on both ends.
            }
        }

        fun decode(bytes: ByteArray): SharedWorkoutPlan {
            require(bytes.size in 1..MAX_BYTES)
            val root = JSONObject(bytes.toString(Charsets.UTF_8))
            require(root.getInt("version") == 1) { "Unsupported workout plan version" }
            // LEGACY: Remap string movement references and superset groups from old plans.
            LegacyIds().convert(root)
            // LEGACY: Original .workout files and Bluetooth plans have no kind.
            val isRoutine =
                when (root.optString("kind", "workout")) {
                    "workout" -> false
                    "routine" -> true
                    else -> throw IllegalArgumentException("Unknown plan kind")
                }
            val movements =
                root.getJSONArray("movements").objects(200).map { e ->
                    Exercise(
                        id = e.getLong("id"),
                        name = e.text("name"),
                        type = ExerciseType.valueOf(e.getString("type")),
                        asymmetric = e.getBoolean("asymmetric"),
                        primaryMuscle =
                            e.text(
                                "primary",
                                allowBlank = e.optBoolean("cardio", false),
                                maxLength = 500,
                            ),
                        secondaryMuscles =
                            e.getString("secondary").also { require(it.length <= 500) },
                        minimumHoldSeconds = e.number("hold", 1, 3_600),
                        weighted = e.getBoolean("weighted"),
                        // LEGACY: Older shared plans have no cardio metadata.
                        cardio = e.optBoolean("cardio", false),
                        liveMeasurement = e.optBoolean("liveMeasurement", false),
                        custom = true,
                    )
                }
            require(movements.map { it.id }.distinct().size == movements.size)
            val routine =
                Routine(
                    name = root.text("name"),
                    defaultRestSeconds = root.number("rest", 0, 3_600),
                    // LEGACY: Older shared plans predate the optional cardio auto-start switch.
                    autoStartCardio = root.optBoolean("autoStartCardio", true),
                    exercises =
                        root
                            .getJSONArray("exercises")
                            .objects(200)
                            .map { e ->
                                val movement = e.getLong("movement")
                                require(movements.any { it.id == movement })
                                RoutineExercise(
                                    exerciseId = movement,
                                    note = e.optString("note", ""),
                                    progressionOverride =
                                        e.optJSONObject("progressionOverride")
                                            ?.progressionOverride(),
                                    // LEGACY: Older shared plans have untagged exercises.
                                    tag = e.optString("tag", "").trim().ifEmpty { null },
                                    manualMeasurement = e.optBoolean("manualMeasurement", false),
                                    superset = e.readSuperset(),
                                    pauseEverySecondSet =
                                        e.optBoolean("pauseEverySecondSet", false),
                                    restSecondsOverride =
                                        if (e.isNull("rest")) null else e.number("rest", 0, 3_600),
                                    plannedSets =
                                        e.getJSONArray("sets")
                                            .objects(200)
                                            .map { s ->
                                                PlannedSet(
                                                    type = SetType.valueOf(s.getString("type")),
                                                    weightKg =
                                                        s.getDouble("weight").also {
                                                            require(
                                                                it.isFinite() &&
                                                                    it in -100_000.0..100_000.0
                                                            )
                                                        },
                                                    reps = s.number("reps", 0, 100_000),
                                                    holdSeconds = s.number("hold", 0, 86_400),
                                                    side = Side.valueOf(s.getString("side")),
                                                    targetZone =
                                                        if (s.isNull("targetZone")) null
                                                        else s.number("targetZone", 1, 5),
                                                )
                                            }
                                            .toMutableList(),
                                )
                            }
                            .toMutableList(),
                )
            return SharedWorkoutPlan(routine, movements, isRoutine)
        }

        private fun JSONArray.objects(max: Int): List<JSONObject> {
            require(length() <= max)
            return List(length()) { getJSONObject(it) }
        }

        private fun JSONObject.text(
            key: String,
            allowBlank: Boolean = false,
            maxLength: Int = 200,
        ): String =
            getString(key).also {
                require((allowBlank || it.isNotBlank()) && it.length <= maxLength)
            }

        private fun JSONObject.number(key: String, min: Int, max: Int): Int =
            getInt(key).also {
                require(it in min..max)
            }
    }
}
