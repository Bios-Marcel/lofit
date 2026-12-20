package lofit

/** Set-based coverage shared by individual muscles and anatomy regions. */
class MuscleWorkload(exerciseSets: List<Pair<Exercise, Double>>) {
    companion object {
        private val targetGroups =
            linkedMapOf(
                "Legs" to
                    setOf(
                        "Abductors",
                        "Adductors",
                        "Calves",
                        "Feet",
                        "Gastrocnemius",
                        "Glutes",
                        "Hamstrings",
                        "Hip flexors",
                        "Posterior chain",
                        "Quadriceps",
                        "Soleus",
                        "Tibialis anterior",
                    ),
                "Arms" to
                    setOf("Biceps", "Brachialis", "Brachioradialis", "Forearms", "Grip", "Triceps"),
                "Shoulders" to
                    setOf(
                        "Front deltoids",
                        "Lateral deltoids",
                        "Rear deltoids",
                        "Rotator cuff",
                        "Shoulders",
                    ),
                "Back" to
                    setOf(
                        "Back",
                        "Erector spinae",
                        "Lats",
                        "Lower back",
                        "Middle back",
                        "Rhomboids",
                        "Traps",
                        "Upper back",
                    ),
                "Chest" to setOf("Chest", "Upper chest", "Serratus anterior"),
            )
        private val coreGroups = setOf("Abdominals", "Core", "Obliques")
    }

    private val work =
        exerciseSets
            .filter { it.second > 0 }
            .map { (exercise, sets) -> MuscleTargets(exercise) to sets }

    fun regionSetCredits(): Map<String, Double> =
        (targetGroups + ("Core" to coreGroups)).mapValues { (_, groups) ->
            work.sumOf { (targets, sets) -> sets * targets.creditFor(groups) }
        }

    fun regionPercentages(): Map<String, Int> = percentages(regionSetCredits())

    /** Relative shares across the five target regions, excluding core and neck. */
    fun targetPercentages(): Map<String, Int> =
        percentages(regionSetCredits().filterKeys { it in targetGroups })

    private fun percentages(credits: Map<String, Double>): Map<String, Int> {
        val total = credits.values.sum()
        if (total == 0.0) return credits.mapValues { 0 }
        val exact = credits.mapValues { it.value / total * 100 }
        val rounded = exact.mapValues { it.value.toInt() }.toMutableMap()
        // Largest remainders keep displayed shares at exactly 100%.
        exact.keys
            .sortedByDescending { exact.getValue(it) - rounded.getValue(it) }
            .take(100 - rounded.values.sum())
            .forEach { rounded[it] = rounded.getValue(it) + 1 }
        return rounded
    }

    fun saturationFor(groups: Set<String>): Float {
        val canonicalGroups = groups.mapNotNull(MuscleGroups::canonical).toSet()
        var primarySets = 0.0
        var secondarySets = 0.0
        work.forEach { (targets, sets) ->
            if (targets.primary.any(canonicalGroups::contains))
                primarySets += sets * targets.primaryCredit
            else if (targets.secondary.any(canonicalGroups::contains))
                secondarySets += sets * MuscleTargets.SECONDARY_CREDIT
        }
        return (primarySets / 8 + (secondarySets / 8).coerceAtMost(0.25))
            .coerceAtMost(1.0)
            .toFloat()
    }
}
