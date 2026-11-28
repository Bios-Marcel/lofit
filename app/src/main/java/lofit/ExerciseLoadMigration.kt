package lofit

import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

// LEGACY: Schema 4 and older shared plans used separate IDs for load and assistance.
internal object ExerciseLoadMigration {
    private val assistedNames =
        mapOf(
            "machine-assisted-pull-up" to "Machine-assisted pull-up",
            "band-assisted-pull-up" to "Band-assisted pull-up",
        )

    fun exerciseId(id: String): String =
        when {
            id in assistedNames -> "pull-up"
            id.startsWith("weighted-") &&
                id.removePrefix("weighted-") in ExerciseCatalog.mergedLoadIds ->
                id.removePrefix("weighted-")
            else -> id
        }

    fun weight(id: String, weightKg: Double): Double =
        if (id in assistedNames && weightKg != 0.0) -abs(weightKg) else weightKg

    fun note(id: String, note: String): String {
        val name = assistedNames[id] ?: return note
        return if (note.isBlank()) name else "$note\n$name"
    }

    fun matchesOldMovement(local: Exercise, remote: Exercise): Boolean {
        if (local.id !in ExerciseCatalog.bodyweightLoadIds || local.id != exerciseId(remote.id))
            return false
        val oldName =
            assistedNames[remote.id]
                ?: if (local.id == remote.id) local.name else "Weighted ${local.name}"
        return remote.name == oldName
    }

    fun migrateState(root: JSONObject) {
        val exercises = root.getJSONArray("exercises")
        for (index in exercises.length() - 1 downTo 0) {
            val id = exercises.getJSONObject(index).getString("id")
            if (id != exerciseId(id)) exercises.remove(index)
        }
        root.getJSONArray("routines").mapObjects(::migratePlan)
        root.optJSONObject("activeWorkout")?.let(::migrateWorkout)
        root.optJSONObject("exerciseLastSelectedAt")?.let { timestamps ->
            timestamps.keys().asSequence().toList().forEach { oldId ->
                val id = exerciseId(oldId)
                if (id != oldId) {
                    timestamps.put(id, maxOf(timestamps.optLong(id), timestamps.getLong(oldId)))
                    timestamps.remove(oldId)
                }
            }
        }
    }

    fun migrateWorkout(workout: JSONObject) {
        migratePlan(workout)
        workout.optJSONObject("sourceRoutine")?.let(::migratePlan)
    }

    private fun migratePlan(plan: JSONObject) {
        plan.getJSONArray("exercises").mapObjects { item ->
            val oldId = item.getString("exerciseId")
            val id = exerciseId(oldId)
            if (id != oldId) {
                item.put("exerciseId", id)
                if (oldId in assistedNames) {
                    // Old assisted workouts often only stored reps. Keep their recorded weight
                    // and identify the original movement in the note.
                    val originalNote =
                        item.optString("note").ifBlank {
                            item.optString("previousNote")
                        }
                    item.put("note", note(oldId, originalNote))
                    migrateSets(oldId, item.optJSONArray("plannedSets"))
                    migrateSets(oldId, item.optJSONArray("sets"))
                }
            }
        }
    }

    private fun migrateSets(id: String, sets: JSONArray?) {
        sets?.mapObjects { set -> set.put("weightKg", weight(id, set.getDouble("weightKg"))) }
    }
}
