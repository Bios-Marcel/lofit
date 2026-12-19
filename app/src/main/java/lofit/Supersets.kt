package lofit

import java.util.UUID
import org.json.JSONObject

/** The group ID belongs to the prescription, not to the catalog movement or a logged set. */
data class Superset(val id: String = UUID.randomUUID().toString(), val restSeconds: Int)

interface ExercisePlan {
    val id: String
    val exerciseId: String
    val tag: String?
    val plannedSets: MutableList<PlannedSet>
    var superset: Superset?
}

internal fun JSONObject.putSuperset(value: Superset?) {
    if (value != null) {
        put("supersetId", value.id)
        put("roundRest", value.restSeconds)
    }
}

internal fun JSONObject.readSuperset(): Superset? {
    // LEGACY: Exercises without a group use their original individual rest settings.
    if (isNull("supersetId")) return null
    val id = getString("supersetId")
    require(id.isNotBlank() && id.length <= 128)
    return Superset(id, getInt("roundRest").also { require(it in 0..3600) })
}

/** Only complete pairs form a block. Partial imports and removed partners remain editable. */
internal fun <T : ExercisePlan> List<T>.exerciseBlocks(): List<List<T>> {
    val groups = filter { it.superset != null }.groupBy { it.superset }
    return mapNotNull { item ->
        val pair = groups[item.superset]
        when {
            pair?.size != 2 -> listOf(item)
            pair.first() === item -> pair
            else -> null
        }
    }
}

internal fun <T : ExercisePlan> MutableList<T>.moveBlock(from: Int, to: Int) {
    val blocks = exerciseBlocks().toMutableList()
    if (from !in blocks.indices || to !in blocks.indices || from == to) return
    blocks.add(to, blocks.removeAt(from))
    clear()
    blocks.forEach { addAll(it) }
}

internal fun ExercisePlan.extendRounds(count: Int, exercise: Exercise) {
    while (plannedSets.size < count) {
        val next = nextPlannedSets(plannedSets, exercise)
        plannedSets.addAll(next.take(count - plannedSets.size))
    }
}

internal fun <T : ExercisePlan> MutableList<T>.pairExercises(
    anchor: T,
    partner: T,
    swap: Boolean,
    restSeconds: Int,
    exercise: (String) -> Exercise,
) {
    require(anchor !== partner && contains(anchor))
    val count = maxOf(1, anchor.plannedSets.size, partner.plannedSets.size)
    val group = Superset(restSeconds = restSeconds)
    remove(partner)
    add(indexOf(anchor) + if (swap) 0 else 1, partner)
    for (item in listOf(anchor, partner)) {
        item.extendRounds(count, exercise(item.exerciseId))
        item.superset = group
    }
}

internal val List<ExercisePlan>.roundCount: Int
    get() = maxOf { it.plannedSets.size }

internal fun List<WorkoutExercise>.setsInOrder(): List<Pair<WorkoutExercise, PlannedSet>> =
    buildList {
        for (round in 0 until roundCount) {
            for (item in this@setsInOrder) {
                item.plannedSets.getOrNull(round)?.let { add(item to it) }
            }
        }
    }

internal fun WorkoutExercise.logged(set: PlannedSet) = sets.any { it.plannedSetId == set.id }

internal fun List<ExercisePlan>.roundComplete(index: Int) = all { item ->
    val set = item.plannedSets.getOrNull(index)
    set == null || (item is WorkoutExercise && item.logged(set))
}

internal fun List<ExercisePlan>.nextRound(): Int? =
    (0 until roundCount).firstOrNull { !roundComplete(it) }

internal fun List<WorkoutExercise>.nextPending(
    selections: Map<String, Int> = emptyMap()
): Pair<WorkoutExercise, PlannedSet>? {
    val index =
        selections[first().id]?.takeIf { size == 2 && !roundComplete(it) }
            ?: nextRound()
            ?: return null
    return firstNotNullOfOrNull { item ->
        item.plannedSets.getOrNull(index)?.takeUnless(item::logged)?.let { item to it }
    }
}

internal fun WorkoutSession.blockFor(item: WorkoutExercise): List<WorkoutExercise> =
    if (item.superset == null) listOf(item)
    else exercises.filter { it.superset == item.superset }.takeIf { it.size == 2 } ?: listOf(item)

internal fun WorkoutSession.restAfter(
    item: WorkoutExercise,
    set: PlannedSet,
    exercise: Exercise,
): Int {
    val block = blockFor(item)
    if (block.size == 1) return item.restSecondsAfterSet(defaultRestSeconds, exercise)
    val round = item.plannedSets.indexOf(set)
    if (round < 0 || !block.roundComplete(round) || block.nextRound() == null) return 0
    return requireNotNull(item.superset).restSeconds
}
