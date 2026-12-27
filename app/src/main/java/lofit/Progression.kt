package lofit

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class ProgressionRule(
    val step: Int,
    val minimum: Int = 0,
    val maximum: Int = 0,
    val weightStep: Double = 0.0,
    val gradual: Boolean = false,
)

enum class ProgressionKind(val label: String, val defaults: ProgressionRule) {
    REPS("Reps", ProgressionRule(1)),
    WEIGHTED_REPS("Weighted reps", ProgressionRule(1, 8, 12, 2.5)),
    TIMED("Timed", ProgressionRule(5)),
    WEIGHTED_TIMED("Weighted timed", ProgressionRule(5, 20, 40, 2.5));

    val weighted
        get() = defaults.weightStep > 0

    val unit
        get() = if (this == REPS || this == WEIGHTED_REPS) "reps" else "seconds"

    fun valid(rule: ProgressionRule) =
        rule.step > 0 &&
            (!weighted ||
                (rule.minimum > 0 &&
                    rule.maximum >= rule.minimum &&
                    rule.weightStep.isFinite() &&
                    rule.weightStep > 0))

    companion object {
        fun forExercise(exercise: Exercise) =
            when {
                exercise.type.tracksDuration -> if (exercise.weighted) WEIGHTED_TIMED else TIMED
                exercise.weighted -> WEIGHTED_REPS
                else -> REPS
            }
    }
}

internal fun progressionSummary(kind: ProgressionKind, rule: ProgressionRule): String {
    val range = if (kind.weighted) "${rule.minimum}–${rule.maximum} ${kind.unit} · " else ""
    val weight = if (kind.weighted) " · +${formatWeight(rule.weightStep)} kg" else ""
    val unit = if (kind.unit == "seconds") "s" else if (rule.step == 1) " rep" else " reps"
    val mode = if (rule.gradual) "\nOne set at a time" else ""
    return "$range+${rule.step}$unit$weight$mode"
}

data class ProgressionKey(val exerciseId: Long, val tag: String?)

data class ProgressionOverride(
    val kind: ProgressionKind,
    val rule: ProgressionRule,
    val sessions: Int,
)

data class ProgressionSettings(
    val enabled: Boolean = false,
    val sessions: Int = 2,
    val rules: Map<ProgressionKind, ProgressionRule> = emptyMap(),
    val overrides: Map<ProgressionKey, ProgressionOverride> = emptyMap(),
) {
    fun rule(kind: ProgressionKind) = rules[kind] ?: kind.defaults

    fun overrideFor(key: ProgressionKey, kind: ProgressionKind) =
        overrides[key]?.takeIf { it.kind == kind }
}

internal fun AppData.routineExerciseFor(item: WorkoutExercise): RoutineExercise? {
    val rowId = item.sourceRoutineExerciseId ?: return null
    val routineId = activeWorkout?.sourceRoutine?.id ?: return null
    val routine = routines.firstOrNull { it.id == routineId } ?: return null
    return routine.exercises.firstOrNull {
        it.id == rowId && it.exerciseId == item.exerciseId && it.tag == item.tag
    }
}

internal data class SetTarget(val amount: Int, val weightKg: Double)

internal sealed interface ProgressionAdvice {
    data class Increase(val targets: List<SetTarget>) : ProgressionAdvice

    data class Deload(val reason: String) : ProgressionAdvice
}

private data class Performance(
    val targets: List<SetTarget>,
    val metGoals: Boolean,
) {
    val total = targets.sumOf { it.amount.toLong() }
    val weights = targets.map { it.weightKg }

    // Treat a trade between weight and reps or time as a new baseline, not a decline.
    fun declinedFrom(previous: Performance) =
        total <= previous.total &&
            weights.indices.all { weights[it] <= previous.weights[it] } &&
            (total < previous.total || weights != previous.weights)
}

/** Match the last logged occurrence in each workout, just like lastKnownSets. */
internal class ExerciseProgression(
    data: AppData,
    private val exercise: Exercise,
    item: WorkoutExercise,
    now: Long,
) {
    private val timed = exercise.type.tracksDuration
    private val kind = ProgressionKind.forExercise(exercise)
    private val custom =
        data.routineExerciseFor(item)?.progressionOverride?.takeIf { it.kind == kind }
            ?: data.progression.overrideFor(ProgressionKey(item.exerciseId, item.tag), kind)
    private val rule = custom?.rule ?: data.progression.rule(kind)
    private val sessions = custom?.sessions ?: data.progression.sessions
    private val stallWindow = maxOf(4L, sessions + 2L)
    private val layout = item.workingSets().map { it.type to it.side }
    private val recent = buildList {
        val zone = ZoneId.systemDefault()
        fun date(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
        var next = date(now)
        val matching =
            data.history
                .asReversed()
                .mapNotNull { workout ->
                    val end = workout.completedAt ?: return@mapNotNull null
                    if (end > now) return@mapNotNull null
                    val previous =
                        workout.lastLoggedExercise(item.exerciseId, item.tag)
                            ?: return@mapNotNull null
                    end to previous
                }
                .sortedByDescending { it.first }
        for ((end, previous) in matching) {
            val day = date(end)
            if (ChronoUnit.DAYS.between(day, next) > 14) break
            add(performance(previous) ?: break)
            if (size.toLong() >= stallWindow) break
            next = day
        }
    }

    fun matches(item: WorkoutExercise) = item.workingSets().map { it.type to it.side } == layout

    private fun performance(item: WorkoutExercise): Performance? {
        val plans = item.workingSets()
        val order = plans.mapIndexed { index, set -> set.id to index }.toMap()
        val logged =
            item.sets
                .filter { it.type != SetType.WARMUP }
                .sortedBy { order[it.plannedSetId] ?: Int.MAX_VALUE }
        if (logged.isEmpty() || logged.map { it.type to it.side } != layout) return null
        if (plans.isNotEmpty() && plans.size != logged.size) return null
        val targets = logged.map {
            SetTarget(
                if (timed) it.holdSeconds else it.reps,
                if (exercise.weighted) it.weightKg else 0.0,
            )
        }
        val met =
            targets.indices.all { i ->
                val plan = plans.getOrNull(i)
                val goal = if (timed) plan?.holdSeconds else plan?.reps
                targets[i].amount > 0 && targets[i].amount >= (goal ?: 0)
            }
        return Performance(targets, met)
    }

    val last
        get() = recent.firstOrNull()?.targets

    val advice = evaluate(recent)

    fun nextAfter(item: WorkoutExercise): ProgressionAdvice? {
        val current = performance(item) ?: return null
        return evaluate(listOf(current) + recent)
    }

    private fun evaluate(history: List<Performance>): ProgressionAdvice? {
        val latest = history.firstOrNull() ?: return null
        val declined = history.size >= 2 && latest.declinedFrom(history[1])
        if (declined && history.size >= 3 && history[1].declinedFrom(history[2])) {
            return ProgressionAdvice.Deload("Two declines in a row")
        }
        val sameLoad = history.takeWhile { it.weights == latest.weights }
        if (sameLoad.size >= stallWindow) {
            val window = sameLoad.take(stallWindow.toInt())
            if (window.all { it.total <= window.last().total }) {
                return ProgressionAdvice.Deload("No improvement in $stallWindow sessions")
            }
        }
        if (
            declined ||
                sameLoad.size < sessions ||
                sameLoad.take(sessions).any { !it.metGoals || it.total != latest.total }
        )
            return null

        return increase(latest.targets)
    }

    private fun increase(targets: List<SetTarget>): ProgressionAdvice.Increase? {
        val bySide = layout.indices.groupBy { layout[it].second }.values
        val limits =
            IntArray(targets.size) { if (exercise.weighted) rule.maximum else Int.MAX_VALUE }
        val increased = targets.toMutableList()
        if (exercise.weighted) {
            // Derive the next set from logged loads. During a gradual increase, rows already
            // one step heavier only need to meet the reset goal until the others catch up.
            val toRaise =
                if (rule.gradual) {
                    bySide.map { indices ->
                        val next = indices.minBy { targets[it].weightKg }
                        val heavier = nextWeight(targets[next].weightKg)
                        for (index in indices) {
                            if (targets[index].weightKg == heavier) limits[index] = rule.minimum
                        }
                        next
                    }
                } else targets.indices.toList()
            if (targets.indices.all { targets[it].amount >= limits[it] }) {
                for (index in toRaise) {
                    val current = targets[index].weightKg
                    val weight = nextWeight(current)
                    if (!weight.isFinite() || weight <= current) return null
                    increased[index] = SetTarget(rule.minimum, weight)
                }
                return ProgressionAdvice.Increase(increased)
            }
        }
        // Add one step to the shortest eligible set on each side, breaking ties in set order.
        for (indices in bySide) {
            val index =
                indices
                    .filter { targets[it].amount < limits[it] }
                    .minByOrNull { targets[it].amount } ?: continue
            val target = targets[index]
            increased[index] =
                target.copy(
                    amount =
                        minOf(target.amount.toLong() + rule.step, limits[index].toLong()).toInt()
                )
        }
        return if (increased == targets) null else ProgressionAdvice.Increase(increased)
    }

    private fun nextWeight(weight: Double) =
        (weight.toBigDecimal() + rule.weightStep.toBigDecimal()).toDouble()
}

internal fun WorkoutExercise.workingSets() = plannedSets.filter { it.type != SetType.WARMUP }
