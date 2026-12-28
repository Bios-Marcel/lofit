package lofit

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONStringer

/** Credentials stay in private app preferences, outside workout files and shared plans. */
class HevySettings(context: Context, preferenceName: String = "hevy-export") {
    private val preferences = context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)

    val accessToken: String
        get() = preferences.getString("access-token", "").orEmpty()

    val refreshToken: String
        get() = preferences.getString("refresh-token", "").orEmpty()

    fun saveTokenPair(access: String, refresh: String) {
        // LEGACY: Saving only the new access token loses the rotating refresh-token chain.
        val saved =
            preferences
                .edit()
                .putString(
                    "access-token",
                    access.trim().replace(Regex("^Bearer\\s+", RegexOption.IGNORE_CASE), ""),
                )
                .putString("refresh-token", refresh.trim())
                .commit()
        check(saved) { "Could not save Hevy tokens" }
    }

    var apiKey: String
        get() = preferences.getString("api-key", "").orEmpty()
        set(value) = preferences.edit().putString("api-key", value.trim()).apply()

    // Local row numbers can overlap across restored databases.
    private fun key(workout: WorkoutSession) = "workout-${workout.id}-${workout.startedAt}"

    fun remoteWorkoutId(workout: WorkoutSession) = preferences.getString(key(workout), null)

    fun canExport(workout: WorkoutSession): Boolean =
        apiKey.isNotBlank() || (accessToken.isNotBlank() && remoteWorkoutId(workout) == null)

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
    private val send: (String, String, String?, String?, String?, Boolean) -> HevyResponse,
) {
    fun request(
        method: String,
        path: String,
        body: String?,
        key: String?,
        bearer: Boolean,
    ): HevyResponse {
        val first = send(method, path, body, key, if (bearer) settings.accessToken else null, false)
        if (!bearer || first.status != 401 || settings.refreshToken.isBlank()) return first
        refreshAccessToken()
        return send(method, path, body, key, settings.accessToken, false)
    }

    private fun refreshAccessToken() {
        val response =
            send(
                "POST",
                "/auth/refresh_token",
                jsonObject { key("refresh_token").value(settings.refreshToken) },
                null,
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
        val key = settings.apiKey.takeIf { it.isNotBlank() }
        val bearer = settings.accessToken.takeIf { it.isNotBlank() }
        check(key != null || bearer != null) { "Set a Hevy bearer token or API key in Settings" }
        val remoteId = settings.remoteWorkoutId(workout)
        if (key == null && remoteId != null) return "Already exported to Hevy"
        val templates = loadBundledTemplates()
        var accountTemplatesLoaded = false
        val exercises = catalog.associateBy { it.id }
        // The private Hevy API uses a client-supplied UUID.
        val externalId = if (key == null) UUID.randomUUID().toString() else null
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
                                // LEGACY: Account templates still cover custom exercises and
                                // missing
                                // defaults.
                                if (key == null) appendPrivateTemplates(bearer!!, templates)
                                else templates.addAll(loadPublicTemplates(key))
                                accountTemplatesLoaded = true
                            }
                            val template = resolveTemplate(exercise, sets, templates, key, bearer)
                            objectValue {
                                key("exercise_template_id").value(template.id)
                                key("notes").value(exerciseNote(exercise, item, sets, template))
                                key("sets")
                                    .hevySets(exercise, sets, template, privateApi = key == null)
                                if (key == null) {
                                    key("title").value(template.title)
                                    key("rest_timer_seconds")
                                        .value(item.restSeconds(workout.defaultRestSeconds))
                                    key("volume_doubling_enabled").value(false)
                                    key("superset_id").value(null)
                                }
                            }
                        }
                    }
            }
        if (externalId != null) {
            request("POST", "/v2/workout", body, bearer = bearer).requireSuccess()
            settings.markExported(workout, externalId)
            return "Exported to Hevy"
        }
        val response =
            request(
                    if (remoteId == null) "POST" else "PUT",
                    if (remoteId == null) "/v1/workouts" else "/v1/workouts/$remoteId",
                    body,
                    key = key,
                )
                .requireSuccess()
        if (remoteId == null) {
            val result = response.json()
            val created =
                result.optJSONArray("workout")?.optJSONObject(0)
                    ?: result.optJSONObject("workout")
                    ?: result
            settings.markExported(workout, created.getString("id"))
        }
        return if (remoteId == null) "Exported to Hevy" else "Updated on Hevy"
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

    private fun appendPrivateTemplates(token: String, templates: MutableList<HevyTemplate>) {
        val custom =
            JSONArray(
                request("GET", "/custom_exercise_templates", bearer = token).requireSuccess().body
            )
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

    private fun loadPublicTemplates(key: String): MutableList<HevyTemplate> {
        val templates = mutableListOf<HevyTemplate>()
        var page = 1
        var pageCount: Int
        do {
            val result =
                request("GET", "/v1/exercise_templates?page=$page&pageSize=100", key = key)
                    .requireSuccess()
                    .json()
            val entries = result.getJSONArray("exercise_templates")
            for (index in 0 until entries.length()) {
                val item = entries.getJSONObject(index)
                templates.add(
                    HevyTemplate(
                        item.getString("id"),
                        item.getString("title"),
                        item.getString("type"),
                        item.optBoolean("is_custom"),
                    )
                )
            }
            pageCount = result.getInt("page_count")
            page++
        } while (page <= pageCount)
        return templates
    }

    private fun resolveTemplate(
        exercise: Exercise,
        sets: List<LoggedSet>,
        templates: MutableList<HevyTemplate>,
        key: String?,
        bearer: String?,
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
            fun JSONStringer.templateFields() {
                key("title").value(name)
                key("exercise_type").value(type)
                key("muscle_group").value("other")
                key("equipment_category").value("other")
                key("other_muscles").array().endArray()
            }
            if (key == null) key("exercise").objectValue { templateFields() } else templateFields()
        }
        val response =
            request(
                    "POST",
                    if (key == null) "/custom_exercise_template" else "/v1/exercise_templates",
                    body,
                    key = key,
                    bearer = bearer,
                )
                .requireSuccess()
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

    private fun request(
        method: String,
        path: String,
        body: String? = null,
        key: String? = null,
        bearer: String? = null,
    ): HevyResponse {
        return session.request(method, path, body, key, bearer != null)
    }

    private fun requestRaw(
        method: String,
        path: String,
        body: String? = null,
        key: String? = null,
        bearer: String? = null,
        refresh: Boolean = false,
    ): HevyResponse {
        val connection = URL("https://api.hevyapp.com$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.setRequestProperty("Accept", "application/json")
            if (key != null) connection.setRequestProperty("api-key", key)
            if (bearer != null) {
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
    externalId: String?,
    exercises: JSONStringer.() -> Unit,
): String = jsonObject {
    val end = checkNotNull(workout.completedAt)
    if (externalId != null) key("share_to_strava").value(false)
    key("workout").objectValue {
        if (externalId != null) key("workout_id").value(externalId)
        key("title").value(workout.name)
        if (externalId != null) {
            key("description").value("")
            key("start_time").value(workout.startedAt / 1000)
            key("end_time").value(end / 1000)
        } else {
            key("start_time").value(Instant.ofEpochMilli(workout.startedAt).toString())
            key("end_time").value(Instant.ofEpochMilli(end).toString())
        }
        key("exercises").arrayValue(exercises)
        if (externalId != null) {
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
}

internal fun JSONStringer.hevySets(
    exercise: Exercise,
    sets: List<LoggedSet>,
    template: HevyTemplate,
    privateApi: Boolean,
) = arrayValue {
    sets.forEachIndexed { index, set ->
        objectValue {
            val weight = HevyExerciseMapping.weight(exercise, template, set)
            key("type").value(set.type.name.lowercase())
            if (privateApi) {
                key("index").value(index)
                key("weight_kg").value(weight)
                key("reps").value(set.reps.takeUnless { exercise.type.tracksDuration })
                key("duration_seconds")
                    .value(set.holdSeconds.takeIf { exercise.type.tracksDuration })
                key("distance_meters").value(null)
                key("rpe").value(null)
                key("custom_metric").value(null)
                key("completed_at").value(Instant.ofEpochMilli(set.completedAt).toString())
            } else {
                if (exercise.type.tracksDuration) key("duration_seconds").value(set.holdSeconds)
                else key("reps").value(set.reps)
                weight?.let { key("weight_kg").value(it) }
            }
        }
    }
}
