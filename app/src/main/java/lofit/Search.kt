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
    // LEGACY: Each word can match a different field, including muscles and tracking terms.
    return filter { exercise ->
            searchQuery.matches(
                exercise.name,
                exercise.primaryMuscle,
                exercise.secondaryMuscles,
                searchTerms.getValue(exercise.id),
            )
        }
        .rankByRecency(phrase, lastUsedAt, Exercise::id, Exercise::name)
}

internal fun exerciseSearchTerms(exercise: Exercise): String =
    listOf(
            exercise.type.label,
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
