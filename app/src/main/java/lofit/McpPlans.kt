package lofit

import org.json.JSONObject

internal fun AppData.routineFromMcp(args: JSONObject, existing: Routine?): Routine {
    if (existing == null) args.only("name", "defaultRestSeconds", "autoStartCardio", "exercises")
    else args.only("routineId", "name", "defaultRestSeconds", "autoStartCardio", "exercises")
    val routine =
        Routine(
            id = existing?.id ?: newId(),
            exercises = existing?.exercises ?: mutableListOf(),
            name = args.title(existing?.name),
            defaultRestSeconds =
                args.integer("defaultRestSeconds", existing?.defaultRestSeconds ?: 120),
            autoStartCardio = args.boolean("autoStartCardio", existing?.autoStartCardio ?: true),
        )
    if (existing != null && !args.has("exercises")) return routine
    val rows = args.array("exercises", 1, 200)
    val remaining = existing?.exercises.orEmpty().associateBy { it.id }.toMutableMap()
    return routine.copy(
        exercises =
            MutableList(rows.length()) { index ->
                val row = rows.row(index)
                val old = row.existing(remaining, "routine exercise")
                val exercise = movement(row, old)
                (old ?: RoutineExercise(exerciseId = exercise.id, plannedSets = mutableListOf()))
                    .copy(
                        restSecondsOverride = row.rest(old?.restSecondsOverride),
                        note = row.note(old?.note),
                        plannedSets = row.plans(old, exercise),
                        manualMeasurement =
                            row.boolean("manualMeasurement", old?.manualMeasurement ?: false),
                        pauseEverySecondSet =
                            row.boolean("pauseEverySecondSet", old?.pauseEverySecondSet ?: false),
                        tag = row.tag(old?.tag),
                    )
            }
    )
}

internal fun AppData.workoutFromMcp(args: JSONObject, existing: WorkoutSession): WorkoutSession {
    args.only("workoutId", "name", "note", "defaultRestSeconds", "autoStartCardio", "exercises")
    val workout =
        existing.copy(
            name = args.title(existing.name),
            note = args.note(existing.note),
            defaultRestSeconds = args.integer("defaultRestSeconds", existing.defaultRestSeconds),
            autoStartCardio = args.boolean("autoStartCardio", existing.autoStartCardio),
        )
    if (!args.has("exercises")) return workout
    val rows = args.array("exercises", 0, 200)
    val remaining = existing.exercises.associateBy { it.id }.toMutableMap()
    val exercises =
        MutableList(rows.length()) { index ->
            val row = rows.row(index)
            val old = row.existing(remaining, "workout exercise")
            val exercise = movement(row, old)
            val item =
                (old ?: WorkoutExercise(exerciseId = exercise.id)).copy(
                    restSecondsOverride = row.rest(old?.restSecondsOverride),
                    note = row.note(old?.note),
                    manualMeasurement =
                        row.boolean("manualMeasurement", old?.manualMeasurement ?: false),
                    pauseEverySecondSet =
                        row.boolean("pauseEverySecondSet", old?.pauseEverySecondSet ?: false),
                    tag = row.tag(old?.tag),
                    sets = old?.sets.orEmpty().map { it.copy() }.toMutableList(),
                    plannedSets = row.plans(old, exercise, active = true),
                )
            if (row.has("plannedSets")) {
                val updates = row.getJSONArray("plannedSets")
                val plannedIds = item.plannedSets.map { it.id }.toSet()
                require(
                    item.sets.all { it.plannedSetId == null || it.plannedSetId in plannedIds }
                ) {
                    "Keep logged planned set IDs. Use done=false to undo first."
                }
                item.plannedSets.forEachIndexed { i, set ->
                    val update = updates.row(i)
                    val logged = item.sets.find { it.plannedSetId == set.id }
                    val done = update.boolean("done", logged != null)
                    when {
                        !done -> if (logged != null) item.sets.remove(logged)
                        logged == null -> workout.addLoggedSet(item, loggedSetFrom(set, exercise))
                        old?.plannedSets?.find { it.id == set.id } != set ->
                            syncLoggedSet(logged, set, exercise)
                    }
                }
            }
            item
        }
    require(remaining.values.none { it.sets.isNotEmpty() }) {
        "Keep exercise row IDs with logged sets. Use done=false to undo first."
    }
    return workout.copy(exercises = exercises)
}

private fun <T : Any> JSONObject.existing(remaining: MutableMap<Long, T>, label: String): T? {
    if (!has("id")) return null
    val id = id("id")
    return requireNotNull(remaining.remove(id)) { "Unknown or repeated $label id: $id" }
}

private fun AppData.movement(row: JSONObject, old: ExercisePlan?): Exercise {
    row.only(
        "id",
        "exerciseId",
        "restSecondsOverride",
        "note",
        "plannedSets",
        "tag",
        "manualMeasurement",
        "pauseEverySecondSet",
    )
    val id = if (old == null || row.has("exerciseId")) row.exerciseKey() else old.exerciseId
    require(old == null || old.exerciseId == id) { "Use a new row to change exerciseId" }
    return requireNotNull(exercises.find { it.id == id && (old != null || !it.retired) }) {
        "Unknown exerciseId: $id. Read get_exercises first."
    }
}

private fun JSONObject.note(old: String?) =
    if (has("note")) string("note", 10_000) else old.orEmpty()

private fun JSONObject.tag(old: String?): String? =
    when {
        !has("tag") -> old
        isNull("tag") -> null
        else -> string("tag", 200).trim().ifEmpty { null }
    }

private fun JSONObject.rest(old: Int?): Int? =
    when {
        !has("restSecondsOverride") -> old
        isNull("restSecondsOverride") -> null
        else -> integer("restSecondsOverride", 0)
    }

private fun JSONObject.plans(
    old: ExercisePlan?,
    exercise: Exercise,
    active: Boolean = false,
): MutableList<PlannedSet> {
    if (!has("plannedSets"))
        return old?.plannedSets
            ?: MutableList(3) { PlannedSet(holdSeconds = exercise.minimumHoldSeconds) }
    val rows = array("plannedSets", 1, 100)
    val remaining = old?.plannedSets.orEmpty().associateBy { it.id }.toMutableMap()
    return MutableList(rows.length()) { index ->
        val row = rows.row(index)
        if (active)
            row.only(
                "id",
                "type",
                "weightKg",
                "reps",
                "holdSeconds",
                "side",
                "targetZone",
                "actualHoldSeconds",
                "done",
            )
        else row.only("id", "type", "weightKg", "reps", "holdSeconds", "side", "targetZone")
        val set =
            row.existing(remaining, "planned set")
                ?: PlannedSet(holdSeconds = exercise.minimumHoldSeconds)
        set.copy(
            type = row.enum("type", set.type),
            weightKg = if (row.has("weightKg")) row.number("weightKg") else set.weightKg,
            reps = row.integer("reps", set.reps),
            holdSeconds = row.integer("holdSeconds", set.holdSeconds),
            actualHoldSeconds =
                if (row.has("actualHoldSeconds")) row.integer("actualHoldSeconds", 0)
                else set.actualHoldSeconds,
            side = row.enum("side", set.side),
            targetZone =
                when {
                    !row.has("targetZone") -> set.targetZone
                    row.isNull("targetZone") -> null
                    else -> {
                        require(exercise.cardio) { "Only cardio sets have target zones" }
                        row.integer("targetZone", 0, 1, 5)
                    }
                },
        )
    }
}
