package lofit

enum class WorkoutControl(val label: String, val requestCode: Int, val mediaLabel: String) {
    SKIP("Skip", 13, "Skip rest"),
    COMPLETE("Complete Set", 14, "Start timer / mark done"),
    ADD("+15s", 12, "Add rest"),
    SUBTRACT("−15s", 11, "Subtract rest");

    val action: String
        get() = "lofit.voice.$name"

    internal fun canShareMediaButtonWith(other: WorkoutControl): Boolean =
        (this == SKIP && other == COMPLETE) || (this == COMPLETE && other == SKIP)
}

/** Include action identity as well as visible text when deciding whether to publish again. */
internal data class WorkoutVoiceNotificationState(
    val title: String,
    val setLabel: String,
    val values: String?,
    val rest: String?,
    val hold: String?,
    val workoutId: Long?,
    val setId: Long?,
    val targetZone: Int?,
    val restEndsAt: Long?,
    val canComplete: Boolean,
    val voiceEnabled: Boolean,
    val lockScreenControlsEnabled: Boolean,
) {
    val setText: String
        get() = if (values == null) setLabel else "$setLabel · $values"

    val detail: String
        get() = buildList {
            if (voiceEnabled) add("Voice on")
            add(setText)
            if (rest != null) add("Rest $rest")
            if (hold != null && (voiceEnabled || rest == null)) add("Hold $hold")
        }
            .joinToString(" · ")

    val controls: List<WorkoutControl>
        get() =
            when {
                restEndsAt != null ->
                    listOf(WorkoutControl.SUBTRACT, WorkoutControl.ADD, WorkoutControl.SKIP)
                canComplete -> listOf(WorkoutControl.COMPLETE)
                else -> emptyList()
            }
}

internal fun WorkoutVoiceSession.notificationState(
    data: AppData,
    target: WorkoutVoiceTarget?,
    now: Long,
    voiceEnabled: Boolean = enabled,
): WorkoutVoiceNotificationState {
    val workout = data.activeWorkout
    val item =
        workout?.exercises?.firstOrNull { it.id == target?.done?.exerciseId }
            ?: workout?.exercises?.firstOrNull { it.plannedSets.isEmpty() }
            ?: workout?.exercises?.lastOrNull()
    val set = item?.plannedSets?.firstOrNull { it.id == target?.done?.setId }
    val exercise = data.exercises.firstOrNull { it.id == item?.exerciseId }
    val restDeadline = target?.restEndsAt?.takeIf { it > now }
    val rest = restDeadline?.let {
        val remaining = ((it - now + 999) / 1000).toInt()
        formatRestTime(remaining, showSecondsUnit = true)
    }
    val hold = activeHoldPlannedSetId?.let {
        formatExerciseTime(elapsedHoldSeconds(now), showSecondsUnit = true)
    }
    val setLabel =
        when {
            voiceEnabled && (set == null || exercise == null) -> "All sets done"
            item == null -> "Add an exercise to continue"
            item.plannedSets.isEmpty() -> "Add a set to continue"
            set == null || exercise == null -> "All ${workout?.setCount() ?: 0} sets done"
            else -> {
                val number = item.plannedSets.indexOf(set) + 1
                if (voiceEnabled) "Set $number" else "Set $number of ${item.plannedSets.size}"
            }
        }
    val values =
        if (set != null && exercise != null)
            set.notificationValues(exercise).joinToString(if (voiceEnabled) " · " else " × ")
        else null
    return WorkoutVoiceNotificationState(
        title = exercise?.name ?: workout?.name ?: "Workout",
        setLabel = setLabel,
        values = values,
        rest = rest,
        hold = hold,
        workoutId = workout?.id,
        setId = set?.id,
        targetZone = set?.targetZone?.takeIf { exercise?.cardio == true && rest == null },
        restEndsAt = restDeadline,
        canComplete = set != null && item.sets.none { it.plannedSetId == set.id },
        voiceEnabled = voiceEnabled,
        lockScreenControlsEnabled = data.lockScreenControlsEnabled,
    )
}

internal fun PlannedSet.notificationValues(exercise: Exercise): List<String> = buildList {
    if (
        exercise.weighted && (weightKg != 0.0 || exercise.id !in ExerciseCatalog.bodyweightLoadIds)
    ) {
        add("${formatWeight(weightKg)} kg")
    }
    add(
        if (exercise.type.tracksDuration) formatExerciseTime(holdSeconds, showSecondsUnit = true)
        else "$reps reps"
    )
}
