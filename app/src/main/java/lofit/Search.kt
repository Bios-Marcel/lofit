package lofit

private val searchWhitespace = Regex("\\s+")

fun matchesSearchQuery(query: String, vararg values: String): Boolean {
    return SearchQuery(query).matches(*values)
}

internal class SearchQuery(query: String) {
    private val words = query.trim().split(searchWhitespace).filter(String::isNotEmpty)

    fun matches(vararg values: String): Boolean = words.all { word ->
        values.any { it.contains(word, ignoreCase = true) }
    }

    // LEGACY: Each word can match a different field, including muscles and tracking terms.
    fun matches(exercise: Exercise, searchTerms: String): Boolean =
        matches(exercise.name, exercise.primaryMuscle, exercise.secondaryMuscles, searchTerms)
}

// The best match goes next to the search field. Ties keep the source priority
// (recent meals or alphabetical items) when read from the bottom up.
internal fun <T> List<T>.foodSearchResults(query: String, nameOf: (T) -> String): List<T> {
    val phrase = query.trim()
    if (phrase.isEmpty()) return asReversed()
    val search = SearchQuery(phrase)
    return filter { search.matches(nameOf(it)) }
        .sortedBy {
            val name = nameOf(it)
            when {
                name.equals(phrase, ignoreCase = true) -> 0
                name.startsWith(phrase, ignoreCase = true) -> 1
                name.contains(phrase, ignoreCase = true) -> 2
                else -> 3
            }
        }
        .asReversed()
}

private fun <T> List<T>.rankByRecency(
    phrase: String,
    lastUsedAt: Map<Long, Long>,
    idOf: (T) -> Long,
    nameOf: (T) -> String,
): List<T> =
    sortedWith(
        compareByDescending<T> { lastUsedAt[idOf(it)] ?: Long.MIN_VALUE }
            .thenByDescending { nameOf(it).contains(phrase, ignoreCase = true) }
    )

internal data class RoutineSearch(val query: String = "", val recentOnly: Boolean = true) {
    fun results(routines: List<Routine>, lastUsedAt: Map<Long, Long>): Results {
        val phrase = query.trim()
        val search = SearchQuery(phrase)
        fun matches(recent: Boolean) = routines.filter {
            (!recent || it.id in lastUsedAt) && search.matches(it.name)
        }

        val filtered = matches(recentOnly)
        val expanded =
            recentOnly && filtered.isEmpty() && (phrase.isNotEmpty() || routines.isNotEmpty())
        val rows = if (expanded) matches(false) else filtered
        return Results(rows.rankByRecency(phrase, lastUsedAt, Routine::id, Routine::name), expanded)
    }

    data class Results(val routines: List<Routine>, val expanded: Boolean)
}

internal fun List<Exercise>.searchExercises(
    query: String,
    searchTerms: Map<Long, String>,
    lastUsedAt: Map<Long, Long>,
): List<Exercise> {
    val phrase = query.trim()
    if (phrase.isEmpty()) return this
    val searchQuery = SearchQuery(phrase)
    return filter { exercise -> searchQuery.matches(exercise, searchTerms.getValue(exercise.id)) }
        .rankByRecency(phrase, lastUsedAt, Exercise::id, Exercise::name)
}

private val oneArm = Regex("""\b(one|single)[ -]arm\b""", RegexOption.IGNORE_CASE)

private val exerciseAliases =
    mapOf(
            "dumbbell-romanian-deadlift" to "RDL",
            "bent-over-two-arm-long-bar-row" to "Landmine row",
            "leverage-iso-row" to "Chest-supported machine row",
            "barbell-romanian-deadlift" to "RDL",
            "hip-banded-romanian-deadlift" to "Barbell RDL",
            "seated-leg-curl" to "Machine",
            "trap-bar-deadlift" to "Hex bar",
            "sumo-deadlift" to "Barbell",
            "hip-thrust-machine" to "Glute drive",
            "pendulum-squat" to "Machine",
            "belt-squat" to "Machine",
            "tibialis-raise" to "Shin raise",
            "tibialis-anterior-curls" to "Tibbar shin raise dorsiflexion",
            "landmine-press" to "Barbell",
            "band-pull-apart" to "Pullapart",
            "muscle-up" to "Muscleup",
            "dumbbell-skull-crusher" to "Skullcrusher lying triceps extension",
            "cable-y-raise" to "Y-raise",
            "rowing-machine" to "Rower ergometer",
            "stairmaster" to "Stair climber machine stepmill",
            "sled-push" to "Prowler",
            "two-handed-kettlebell-swing" to "Two-hand KB",
            "ski-erg" to "Ski ergometer",
            "face-pull" to "Cable rope",
            "one-arm-lat-pulldown" to "Cable",
            "close-grip-front-lat-pulldown" to "Cable",
            "full-range-of-motion-lat-pulldown" to "Cable",
            "kneeling-single-arm-high-pulley-row" to "Cable",
            "pallof-press" to "Cable",
            "pallof-press-with-rotation" to "Cable",
            "pull-through" to "Cable",
            "reverse-grip-triceps-pushdown" to "Cable",
            "cable-tricep-extension" to "Straight bar pushdown pressdown",
            "cable-one-arm-tricep-extension" to "Pushdown pressdown",
            "cable-rope-triceps-pushdown" to "Pressdown",
            "cable-crossover" to "Chest fly",
            "low-cable-crossover" to "Chest fly low-to-high",
            "one-arm-cable-fly" to "Crossover",
            "one-arm-cable-rear-delt-fly" to "Reverse fly",
            "one-arm-cable-row" to "Seated",
            "seated-cable-row" to "V-grip",
            "straight-arm-cable-pulldown" to "Pullover",
            "one-arm-straight-arm-cable-pulldown" to "Pullover",
            "one-arm-bayesian-cable-curl" to "Behind the back",
        )
        .mapKeys { catalogId(it.key) }

internal fun exerciseSearchTerms(exercise: Exercise): String =
    listOf(
            exercise.type.label,
            exerciseAliases[exercise.id],
            "One-arm single-arm".takeIf { oneArm.containsMatchIn(exercise.name) },
            "Pushups".takeIf { exercise.name.contains("push-up", ignoreCase = true) },
            "Scapular".takeIf { exercise.id == catalogId("serratus-push-up") },
            "Seated leg outer thigh".takeIf { exercise.id == catalogId("hip-abduction-machine") },
            "Seated leg inner thigh".takeIf { exercise.id == catalogId("hip-adduction-machine") },
            "Side lunge"
                .takeIf {
                    exercise.id == catalogId("lateral-lunge") ||
                        exercise.id == catalogId("sliding-lateral-lunge")
                },
            "Short lever"
                .takeIf {
                    exercise.id == catalogId("copenhagen-knee") ||
                        exercise.id == catalogId("copenhagen-adduction-knee")
                },
            "Long lever"
                .takeIf {
                    exercise.id == catalogId("copenhagen-ankle") ||
                        exercise.id == catalogId("copenhagen-adduction-ankle")
                },
            "Star hip raises"
                .takeIf {
                    exercise.id in
                        listOf(
                            catalogId("star-hip-dip-knee"),
                            catalogId("star-hip-dip-foot"),
                            catalogId("star-hip-dip-elevated"),
                        )
                },
            "Bodyweight"
                .takeIf { !exercise.weighted || exercise.id in ExerciseCatalog.bodyweightLoadIds },
            "Cardio".takeIf { exercise.cardio },
            "Weighted".takeIf { exercise.weighted },
            "Live measurement".takeIf { exercise.supportsLiveMeasurement },
        )
        .filterNotNull()
        .joinToString(" ")

internal fun exerciseTrackingLabel(exercise: Exercise): String =
    "${exercise.type.label} · ${if (exercise.weighted) "Weighted" else "Bodyweight"}" +
        if (exercise.supportsLiveMeasurement) " · Live measurement" else ""
