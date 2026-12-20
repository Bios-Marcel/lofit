package lofit

object MuscleGroups {
    private val aliases =
        mapOf(
            "front delts" to "Front deltoids",
            "rear delts" to "Rear deltoids",
        )

    val all =
        listOf(
            "Abdominals",
            "Abductors",
            "Adductors",
            "Back",
            "Biceps",
            "Brachialis",
            "Brachioradialis",
            "Calves",
            "Chest",
            "Core",
            "Erector spinae",
            "Feet",
            "Forearms",
            "Front deltoids",
            "Gastrocnemius",
            "Glutes",
            "Grip",
            "Hamstrings",
            "Hip flexors",
            "Lateral deltoids",
            "Lats",
            "Lower back",
            "Middle back",
            "Neck",
            "Obliques",
            "Posterior chain",
            "Quadriceps",
            "Rear deltoids",
            "Rhomboids",
            "Rotator cuff",
            "Serratus anterior",
            "Shoulders",
            "Soleus",
            "Tibialis anterior",
            "Traps",
            "Triceps",
            "Upper back",
            "Upper chest",
        )

    fun canonical(value: String): String? {
        val normalized = value.trim()
        return all.firstOrNull { it.equals(normalized, ignoreCase = true) }
            ?: aliases[normalized.lowercase()]
    }

    fun canonicalPrimary(value: String, cardio: Boolean): String? =
        if (cardio && value.isBlank()) "" else canonicalList(value)?.takeIf { it.isNotBlank() }

    internal fun knownGroups(value: String): Set<String> =
        value.split(',').mapNotNull(::canonical).toSet()

    // LEGACY: Imported exercises can use names outside the current catalog.
    internal fun names(value: String): Set<String> =
        value
            .split(',')
            .map(String::trim)
            .filter { it.isNotBlank() && it != "—" }
            .map { canonical(it) ?: it }
            .toSet()

    fun canonicalList(value: String): String? {
        if (value.isBlank() || value.trim() == "—") return ""
        val groups =
            value
                .split(',')
                .map(String::trim)
                .filter(String::isNotBlank)
                .map { canonical(it) ?: return null }
                .distinct()
        return groups.joinToString(", ")
    }
}

internal class MuscleTargets(exercise: Exercise) {
    val primary = MuscleGroups.knownGroups(exercise.primaryMuscle)
    val secondary = MuscleGroups.knownGroups(exercise.secondaryMuscles) - primary
    val primaryCredit = if (primary.size > 1) 0.75 else 1.0

    // A set counts once per region, even when several of its muscles match.
    fun creditFor(groups: Set<String>): Double =
        when {
            primary.any(groups::contains) -> primaryCredit
            secondary.any(groups::contains) -> SECONDARY_CREDIT
            else -> 0.0
        }

    companion object {
        const val SECONDARY_CREDIT = 0.25
    }
}
