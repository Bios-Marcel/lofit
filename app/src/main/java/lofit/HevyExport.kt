package lofit

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONStringer

internal fun normalizeHevyBearer(token: String) =
    token.trim().replace(Regex("^Bearer\\s+", RegexOption.IGNORE_CASE), "")

/** Credentials stay in private app preferences, outside workout files and shared plans. */
class HevySettings(context: Context, preferenceName: String = "hevy-export") {
    private val preferences = context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)

    init {
        // LEGACY: Remove the retired Pro credential without losing tokens or export history.
        if (preferences.contains("api-key")) preferences.edit().remove("api-key").apply()
    }

    val accessToken: String
        get() = preferences.getString("access-token", "").orEmpty()

    val refreshToken: String
        get() = preferences.getString("refresh-token", "").orEmpty()

    fun saveTokenPair(access: String, refresh: String) {
        // LEGACY: Saving only the new access token loses the rotating refresh-token chain.
        val saved =
            preferences
                .edit()
                .putString("access-token", normalizeHevyBearer(access))
                .putString("refresh-token", refresh.trim())
                .commit()
        check(saved) { "Could not save Hevy tokens" }
    }

    // Local row numbers can overlap across restored databases.
    private fun key(workout: WorkoutSession) = "workout-${workout.id}-${workout.startedAt}"

    fun remoteWorkoutId(workout: WorkoutSession) = preferences.getString(key(workout), null)

    fun canExport(workout: WorkoutSession): Boolean =
        accessToken.isNotBlank() && remoteWorkoutId(workout) == null

    fun markExported(workout: WorkoutSession, remoteId: String) =
        preferences.edit().putString(key(workout), remoteId).apply()

    // LEGACY: Keep existing remote links when local UUIDs are replaced.
    internal fun migrateExport(old: String, local: Long, startedAt: Long) {
        val remote = preferences.getString("workout-$old", null) ?: return
        preferences.edit().putString("workout-$local-$startedAt", remote).apply()
    }

    fun clear() = preferences.edit().clear().apply()
}

internal data class HevyResponse(val status: Int, val body: String) {
    fun json() = JSONObject(body)

    fun requireSuccess(): HevyResponse {
        if (status !in 200..299) {
            val detail = runCatching { json().optString("error") }.getOrNull().orEmpty()
            val message =
                when (status) {
                    401 ->
                        "Hevy rejected the token (401). Save a fresh access and refresh token pair."
                    403 -> "Hevy denied export (403)."
                    else ->
                        "Hevy returned HTTP $status${if (detail.isBlank()) "" else ": $detail"}."
                }
            error(message)
        }
        return this
    }
}

internal class HevySession(
    private val settings: HevySettings,
    private val send: (String, String, String?, String, Boolean) -> HevyResponse,
) {
    fun request(method: String, path: String, body: String? = null): HevyResponse {
        val first = send(method, path, body, settings.accessToken, false)
        if (first.status != 401 || settings.refreshToken.isBlank()) return first
        refreshAccessToken()
        return send(method, path, body, settings.accessToken, false)
    }

    private fun refreshAccessToken() {
        val response =
            send(
                "POST",
                "/auth/refresh_token",
                jsonObject { key("refresh_token").value(settings.refreshToken) },
                settings.accessToken,
                true,
            )
        if (response.status !in 200..299) {
            error("Hevy token refresh failed (HTTP ${response.status}). Save a fresh token pair.")
        }
        val pair = runCatching { response.json() }.getOrNull()
        val access = pair?.optString("access_token").orEmpty()
        val refresh = pair?.optString("refresh_token").orEmpty()
        check(
            access.isNotBlank() && refresh.isNotBlank() && access != "null" && refresh != "null"
        ) {
            "Hevy returned an incomplete token pair. Save fresh tokens from the same session."
        }
        settings.saveTokenPair(access, refresh)
    }
}

class HevyExport(private val context: Context, private val settings: HevySettings) {
    private val session = HevySession(settings, ::requestRaw)

    fun export(workout: WorkoutSession, catalog: List<Exercise>): String {
        check(workout.completedAt != null) { "Finish the workout first" }
        check(settings.accessToken.isNotBlank()) { "Set a Hevy bearer token in Settings" }
        if (settings.remoteWorkoutId(workout) != null) return "Already exported to Hevy"
        val templates = loadBundledTemplates()
        var accountTemplatesLoaded = false
        val exercises = catalog.associateBy { it.id }
        // The private Hevy API uses a client-supplied UUID.
        val externalId = UUID.randomUUID().toString()
        val body =
            hevyWorkoutJson(workout, externalId) {
                workout.exercises
                    .filter { it.sets.isNotEmpty() }
                    .forEach { item ->
                        val exercise =
                            exercises[item.exerciseId] ?: error("Exercise missing from library")
                        HevyExerciseMapping.setGroups(exercise, item.sets).forEach { sets ->
                            if (
                                !accountTemplatesLoaded &&
                                    HevyExerciseMapping.find(exercise, sets, templates) == null
                            ) {
                                appendCustomTemplates(templates)
                                accountTemplatesLoaded = true
                            }
                            val template = resolveTemplate(exercise, sets, templates)
                            objectValue {
                                key("exercise_template_id").value(template.id)
                                key("notes").value(exerciseNote(exercise, item, sets, template))
                                key("sets").hevySets(exercise, sets, template)
                                key("title").value(template.title)
                                key("rest_timer_seconds")
                                    .value(item.restSeconds(workout.defaultRestSeconds))
                                key("volume_doubling_enabled").value(false)
                                key("superset_id").value(null)
                            }
                        }
                    }
            }
        session.request("POST", "/v2/workout", body).requireSuccess()
        settings.markExported(workout, externalId)
        return "Exported to Hevy"
    }

    internal fun exerciseNote(
        exercise: Exercise,
        item: WorkoutExercise,
        sets: List<LoggedSet>,
        template: HevyTemplate,
    ): String {
        return buildString {
            // LEGACY: Generic templates need the Lofit name to keep the specific movement visible.
            if (
                template.title.startsWith("Placeholder ") ||
                    (template.title in setOf("Stretching", "Warm Up") &&
                        exercise.name != template.title)
            ) {
                append(exercise.name)
            }
            if (HevyExerciseMapping.isAssisted(exercise, sets) && !template.supportsWeight) {
                if (isNotEmpty()) append("\n")
                append("Assistance (kg) by set: ")
                append(sets.joinToString(", ") { formatWeight(-it.weightKg) })
            }
            if (exercise.asymmetric && sets.any { it.side != Side.BOTH }) {
                if (isNotEmpty()) append("\n")
                append("Set sides: ")
                append(
                    sets
                        .mapIndexed { index, set -> "${index + 1} ${set.side.label}" }
                        .joinToString(", ")
                )
            }
            if (!item.noteCarriedForward && item.note.isNotBlank()) {
                if (isNotEmpty()) append("\n")
                append(item.note)
            }
        }
    }

    private fun loadBundledTemplates(): MutableList<HevyTemplate> {
        val templates = mutableListOf<HevyTemplate>()
        val bundled =
            JSONArray(
                context.assets.open("hevy_exercise_templates.json").bufferedReader().use {
                    it.readText()
                }
            )
        for (index in 0 until bundled.length()) {
            val item = bundled.getJSONObject(index)
            templates.add(
                HevyTemplate(item.getString("id"), item.getString("title"), item.getString("type"))
            )
        }
        return templates
    }

    private fun appendCustomTemplates(templates: MutableList<HevyTemplate>) {
        val custom =
            JSONArray(session.request("GET", "/custom_exercise_templates").requireSuccess().body)
        for (index in 0 until custom.length()) {
            val item = custom.getJSONObject(index)
            if (!item.optBoolean("is_archived")) {
                templates.add(
                    HevyTemplate(
                        item.getString("id"),
                        item.getString("title"),
                        item.getString("exercise_type"),
                        true,
                    )
                )
            }
        }
    }

    private fun resolveTemplate(
        exercise: Exercise,
        sets: List<LoggedSet>,
        templates: MutableList<HevyTemplate>,
    ): HevyTemplate {
        HevyExerciseMapping.find(exercise, sets, templates)?.let {
            return it
        }
        val type = HevyExerciseMapping.fallbackType(exercise, sets)
        val name =
            HevyExerciseMapping.placeholder(
                type,
                assisted = HevyExerciseMapping.isAssisted(exercise, sets),
            )
        templates
            .firstOrNull { it.title == name && it.type == type }
            ?.let {
                return it
            }
        val body = jsonObject {
            key("exercise").objectValue {
                key("title").value(name)
                key("exercise_type").value(type)
                key("muscle_group").value("other")
                key("equipment_category").value("other")
                key("other_muscles").array().endArray()
            }
        }
        val response = session.request("POST", "/custom_exercise_template", body).requireSuccess()
        val id =
            runCatching {
                val result = response.json()
                result.optJSONObject("exercise")?.optString("id")
                    ?: result.optJSONObject("exercise_template")?.optString("id")
                    ?: result.optString("id")
            }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: Regex(
                        "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
                    )
                    .find(response.body)
                    ?.value
                ?: error("Could not read new Hevy exercise ID")
        return HevyTemplate(id, name, type, true).also { templates.add(it) }
    }

    private fun requestRaw(
        method: String,
        path: String,
        body: String?,
        bearer: String,
        refresh: Boolean,
    ): HevyResponse {
        val connection = URL("https://api.hevyapp.com$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $bearer")
            connection.setRequestProperty(
                "X-Api-Key",
                if (refresh) "with_great_power" else "klean_kanteen_insulated",
            )
            if (!refresh) {
                connection.setRequestProperty("Hevy-App-Version", "2.5.6")
                connection.setRequestProperty("Hevy-App-Build", "1819922")
                connection.setRequestProperty("Hevy-Platform", "android 36")
            }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use {
                    it.write(body.toByteArray(Charsets.UTF_8))
                }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            return HevyResponse(status, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally {
            connection.disconnect()
        }
    }
}

internal fun hevyWorkoutJson(
    workout: WorkoutSession,
    externalId: String,
    exercises: JSONStringer.() -> Unit,
): String = jsonObject {
    val end = checkNotNull(workout.completedAt)
    key("share_to_strava").value(false)
    key("workout").objectValue {
        key("workout_id").value(externalId)
        key("title").value(workout.name)
        key("description").value("")
        key("start_time").value(workout.startedAt / 1000)
        key("end_time").value(end / 1000)
        key("exercises").arrayValue(exercises)
        key("apple_watch").value(false)
        key("wearos_watch").value(false)
        key("biometrics").objectValue {
            key("heart_rate_samples").array().endArray()
            key("total_calories").value(0)
        }
        key("gym").value(null)
        key("is_biometrics_public").value(false)
        key("is_private").value(false)
        key("media").array().endArray()
        key("routine_id").value(null)
        key("trainer_program_id").value(null)
    }
}

internal fun JSONStringer.hevySets(
    exercise: Exercise,
    sets: List<LoggedSet>,
    template: HevyTemplate,
) = arrayValue {
    sets.forEachIndexed { index, set ->
        objectValue {
            val weight = HevyExerciseMapping.weight(exercise, template, set)
            key("type").value(set.type.name.lowercase())
            key("index").value(index)
            key("weight_kg").value(weight)
            key("reps").value(set.reps.takeUnless { exercise.type.tracksDuration })
            key("duration_seconds").value(set.holdSeconds.takeIf { exercise.type.tracksDuration })
            key("distance_meters").value(null)
            key("rpe").value(null)
            key("custom_metric").value(null)
            key("completed_at").value(Instant.ofEpochMilli(set.completedAt).toString())
        }
    }
}
