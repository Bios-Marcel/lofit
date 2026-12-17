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

internal fun List<Exercise>.searchExercises(
    query: String,
    searchTerms: Map<String, String>,
    lastUsedAt: Map<String, Long>,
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
        .sortedWith(
            compareByDescending<Exercise> { lastUsedAt[it.id] ?: Long.MIN_VALUE }
                .thenByDescending { it.name.contains(phrase, ignoreCase = true) }
        )
}

internal fun exerciseSearchTerms(exercise: Exercise): String =
    listOf(
            exercise.type.label,
            "Pushups".takeIf { exercise.name.contains("push-up", ignoreCase = true) },
            "Scapular".takeIf { exercise.id == "serratus-push-up" },
            "Cardio".takeIf { exercise.cardio },
            "Weighted".takeIf { exercise.weighted },
            "Live measurement".takeIf { exercise.supportsLiveMeasurement },
        )
        .filterNotNull()
        .joinToString(" ")

internal fun exerciseTrackingLabel(exercise: Exercise): String =
    "${exercise.type.label} · ${if (exercise.weighted) "Weighted" else "Bodyweight"}" +
        if (exercise.supportsLiveMeasurement) " · Live measurement" else ""
