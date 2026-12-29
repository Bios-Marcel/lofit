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

private fun WorkoutSession.rowIndex(args: JSONObject): Int {
    val rowId = args.id("workoutExerciseId")
    val index = exercises.indexOfFirst { it.id == rowId }
    require(index >= 0) { "Unknown workoutExerciseId: $rowId. Read get_active_workout first." }
    return index
}

internal fun WorkoutSession.deleteWorkoutExercise(args: JSONObject): WorkoutSession {
    args.only("workoutId", "workoutExerciseId")
    val rows = exercises.toMutableList()
    val removed = rows.removeAt(rowIndex(args))
    removed.superset?.let { group ->
        val partner = rows.indexOfFirst { it.superset == group }
        if (partner >= 0) rows[partner] = rows[partner].copy(superset = null)
    }
    return copy(exercises = rows)
}

private fun AppData.availableExercise(id: Long): Exercise =
    requireNotNull(exercises.find { it.id == id && !it.retired }) {
        "Unknown exerciseId: $id. Read get_exercises first."
    }

internal fun AppData.addWorkoutExercises(
    args: JSONObject,
    workout: WorkoutSession,
): WorkoutSession {
    args.only("workoutId", "exerciseId", "exerciseIds")
    require(args.has("exerciseId") != args.has("exerciseIds")) {
        "Supply either exerciseId or exerciseIds"
    }
    val ids =
        if (args.has("exerciseIds")) {
            val array = args.array("exerciseIds", 1, 200)
            List(array.length()) { requireId(array.opt(it), "exerciseIds[$it]") }
        } else listOf(args.id("exerciseId"))
    require(workout.exercises.size + ids.size <= 200) { "Workout cannot exceed 200 exercises" }
    val movements = ids.map(::availableExercise)
    val rows = workout.exercises.toMutableList()
    movements.mapTo(rows) { newWorkoutExercise(workout, it) }
    return workout.copy(exercises = rows)
}

internal fun AppData.replaceWorkoutExercise(
    args: JSONObject,
    workout: WorkoutSession,
): WorkoutSession {
    args.only("workoutId", "workoutExerciseId", "exerciseId")
    val movement = availableExercise(args.id("exerciseId"))
    val index = workout.rowIndex(args)
    val rows = workout.exercises.toMutableList()
    val row = rows.removeAt(index)
    require(row.exerciseId != movement.id) { "This row already uses exerciseId: ${movement.id}" }
    val original =
        requireNotNull(exercises.find { it.id == row.exerciseId }) {
            "Unknown original exerciseId: ${row.exerciseId}"
        }
    val replacements = replacementRows(row, original, movement)
    require(replacements.isNotEmpty()) { "No pending sets to move to an incompatible exercise" }
    rows.addAll(index, replacements)
    require(rows.size <= 200) { "Workout cannot exceed 200 exercises" }
    return workout.copy(exercises = rows)
}

internal fun AppData.editWorkoutExercise(
    args: JSONObject,
    existing: WorkoutSession,
): WorkoutSession {
    args.only(
        "workoutId",
        "workoutExerciseId",
        "restSecondsOverride",
        "note",
        "plannedSets",
        "tag",
        "manualMeasurement",
        "pauseEverySecondSet",
    )
    val index = existing.rowIndex(args)
    val old = existing.exercises[index]
    val exercise =
        requireNotNull(exercises.find { it.id == old.exerciseId }) {
            "Unknown exerciseId: ${old.exerciseId}"
        }
    val workout = existing.copy(exercises = existing.exercises.toMutableList())
    val item =
        old.copy(
            restSecondsOverride = args.rest(old.restSecondsOverride),
            manualMeasurement = args.boolean("manualMeasurement", old.manualMeasurement),
            pauseEverySecondSet = args.boolean("pauseEverySecondSet", old.pauseEverySecondSet),
            sets = old.sets.map { it.copy() }.toMutableList(),
            plannedSets =
                if (args.has("plannedSets")) args.plans(old, exercise, active = true)
                else old.plannedSets.map { it.copy() }.toMutableList(),
        )
    workout.exercises[index] = item
    val tag = args.tag(old.tag)
    if (tag != old.tag) changeWorkoutTag(item, tag, refreshSets = !args.has("plannedSets"))
    if (args.has("note")) {
        item.note = args.note(item.note)
        item.noteCarriedForward = false
    }
    if (!args.has("plannedSets")) return workout
    val updates = args.getJSONArray("plannedSets")
    val plannedIds = item.plannedSets.map { it.id }.toSet()
    require(item.sets.all { it.plannedSetId == null || it.plannedSetId in plannedIds }) {
        "Keep logged planned set IDs. Use done=false to undo first."
    }
    item.plannedSets.forEachIndexed { i, set ->
        val logged = item.sets.find { it.plannedSetId == set.id }
        val done = updates.row(i).boolean("done", logged != null)
        when {
            !done -> if (logged != null) item.sets.remove(logged)
            logged == null -> workout.addLoggedSet(item, loggedSetFrom(set, exercise))
            old.plannedSets.find { it.id == set.id } != set -> syncLoggedSet(logged, set, exercise)
        }
    }
    return workout
}

private fun <T : Any> JSONObject.existing(remaining: MutableMap<Long, T>, label: String): T? {
    if (!has("id")) return null
    val id = id("id")
    return requireNotNull(remaining.remove(id)) { "Unknown or repeated $label id: $id" }
}

private fun AppData.movement(row: JSONObject, old: RoutineExercise?): Exercise {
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
