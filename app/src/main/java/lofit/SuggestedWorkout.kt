package lofit

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.*

internal const val DEFAULT_SUGGESTED_WORKOUT_LOOKBACK = "4w"
internal const val DEFAULT_SUGGESTED_WORKOUT_SETS = 30
internal val suggestedWorkoutLookbackPattern = Regex("""\d+[dwm]""")

private fun lookbackStart(lookback: String, now: Long): Long {
    val amount = lookback.dropLast(1).toLongOrNull() ?: return Long.MIN_VALUE
    val unit =
        when (lookback.last()) {
            'd' -> ChronoUnit.DAYS
            'w' -> ChronoUnit.WEEKS
            'm' -> ChronoUnit.MONTHS
            else -> error("Invalid lookback unit")
        }
    // A valid duration can reach further back than a timestamp can represent.
    return runCatching {
            Instant.ofEpochMilli(now)
                .atZone(ZoneId.systemDefault())
                .minus(amount, unit)
                .toInstant()
                .toEpochMilli()
        }
        .getOrDefault(Long.MIN_VALUE)
}

private fun WorkoutLocation.within100Meters(other: WorkoutLocation): Boolean {
    val halfLat = Math.toRadians(other.latitude - latitude) / 2
    val halfLon = Math.toRadians(other.longitude - longitude) / 2
    val a =
        sin(halfLat).pow(2) +
            cos(Math.toRadians(latitude)) *
                cos(Math.toRadians(other.latitude)) *
                sin(halfLon).pow(2)
    return 2 * 6371000 * asin(sqrt(a.coerceIn(0.0, 1.0))) <= 100
}

internal class SuggestedWorkout(
    private val ranked: List<Candidate>,
    private val setLimit: Int,
    val wifiName: String?,
    val location: WorkoutLocation?,
    val suggestedAt: Long,
) {
    data class Candidate(
        val primary: String,
        val primaries: Set<String>,
        val muscles: Set<String>,
        val source: WorkoutExercise,
        val tracksDuration: Boolean,
        val recovered: Boolean,
    )

    val availableMuscles = ranked.map { it.primary }.distinct().sorted()
    val maxSelectedMuscles = minOf(setLimit, availableMuscles.size)
    val suggestedMuscles = buildSet {
        var remaining = setLimit
        for (next in ranked.filter { it.recovered }.workoutOrder(allowOverlap = false)) {
            if (remaining <= 0 || size == maxSelectedMuscles) break
            add(next.primary)
            addAll(next.primaries.filterNot(::contains).take(maxSelectedMuscles - size))
            remaining -= next.source.sets.size
        }
    }

    fun exercisesFor(selectedMuscles: Set<String>): MutableList<WorkoutExercise> {
        require(selectedMuscles.size <= maxSelectedMuscles)
        val selected = ranked.filter { it.primary in selectedMuscles }
        val recoveredMuscles = selected.filter { it.recovered }.map { it.primary }.toSet()
        val ordered =
            selected
                .filter { it.recovered || it.primary !in recoveredMuscles }
                .workoutOrder(allowOverlap = true)
                .toList()
        var remaining = setLimit
        return ordered
            .mapIndexed { index, next ->
                val source = next.source
                // Reserve one set for each remaining movement.
                val sets =
                    source
                        .freshPlannedSets(next.tracksDuration)
                        .take(remaining - (ordered.lastIndex - index))
                remaining -= sets.size
                WorkoutExercise(
                    exerciseId = source.exerciseId,
                    tag = source.tag,
                    plannedSets = sets.toMutableList(),
                    restSecondsOverride = source.restSecondsOverride,
                    previousNote = source.effectiveNote,
                    manualMeasurement = source.manualMeasurement,
                    pauseEverySecondSet = source.pauseEverySecondSet,
                )
            }
            .toMutableList()
    }

    private fun List<Candidate>.workoutOrder(allowOverlap: Boolean) = sequence {
        val remaining = toMutableList()
        var previous = emptySet<String>()
        while (remaining.isNotEmpty()) {
            val next =
                remaining.firstOrNull { it.muscles.none(previous::contains) }
                    ?: if (allowOverlap) remaining.first() else break
            yield(next)
            // One movement can cover several requested primary muscles.
            remaining.removeAll { it.primary in next.primaries }
            previous = next.muscles
        }
    }
}

internal fun AppData.suggestWorkout(
    wifiName: String?,
    location: WorkoutLocation? = null,
    now: Long = System.currentTimeMillis(),
): SuggestedWorkout? {
    if (wifiName == null && location == null) return null
    val catalog = exercises.associateBy { it.id }
    val recent = lookbackStart(suggestedWorkoutLookback, now)..now
    if (recent.first == now) return null
    val windowMillis = now.toDouble() - recent.first
    val recoveryWindow = (now - 2L * 86400000)..now
    val recovering = mutableSetOf<String>()
    val credits = mutableMapOf<String, Double>()
    val nearby = linkedMapOf<Exercise, WorkoutExercise>()
    val targets = mutableMapOf<String, MuscleTargets>()
    for (session in history.sortedByDescending { it.startedAt }) {
        val local =
            if (location != null) session.startLocation?.within100Meters(location) == true
            else session.startWifiName == wifiName
        for (entry in session.exercises) {
            val exercise = catalog[entry.exerciseId] ?: continue
            if (exercise.cardio) continue
            val muscles = targets.getOrPut(exercise.id) { MuscleTargets(exercise) }
            if (entry.sets.any { it.completedAt in recoveryWindow })
                recovering.addAll(muscles.primary)
            val recentSets = entry.sets.filter { it.completedAt in recent }
            if (recentSets.isEmpty()) continue
            if (local && !exercise.retired && muscles.primary.isNotEmpty())
                nearby.putIfAbsent(exercise, entry)
            // Training credit fades linearly to zero at the lookback cutoff.
            val weightedSets = recentSets.sumOf { set ->
                (set.completedAt.toDouble() - recent.first) / windowMillis
            }
            for (group in muscles.primary) {
                credits[group] =
                    credits.getOrDefault(group, 0.0) + muscles.primaryCredit * weightedSets
            }
            for (group in muscles.secondary) {
                credits[group] =
                    credits.getOrDefault(group, 0.0) + MuscleTargets.SECONDARY_CREDIT * weightedSets
            }
        }
    }
    val ranked =
        nearby
            .flatMap { (exercise, source) ->
                val muscles = targets.getValue(exercise.id)
                val groups = muscles.primary + muscles.secondary
                muscles.primary.map { primary ->
                    SuggestedWorkout.Candidate(
                        primary = primary,
                        primaries = muscles.primary,
                        muscles = groups,
                        source = source,
                        tracksDuration = exercise.type.tracksDuration,
                        recovered = groups.none(recovering::contains),
                    )
                }
            }
            .sortedBy { credits[it.primary] ?: 0.0 }
    if (ranked.isEmpty()) return null
    return SuggestedWorkout(ranked, suggestedWorkoutSets, wifiName, location, now)
}
