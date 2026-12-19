package lofit

internal data class VoiceTimerTarget(val exerciseId: String, val setId: String)

/** A running set takes priority; otherwise choose the first visible unfinished eligible set. */
internal fun voiceTimerTarget(
    workout: WorkoutSession?,
    exercises: List<Exercise>,
    visibleExerciseIds: Set<String>,
    scaleAvailable: Boolean,
    active: VoiceTimerTarget? = null,
    timersOnly: Boolean = true,
    selectedRounds: Map<String, Int> = emptyMap(),
): VoiceTimerTarget? {
    for (block in workout?.exercises.orEmpty().exerciseBlocks()) {
        val (item, set) =
            if (active == null) block.nextPending(selectedRounds) ?: continue
            else {
                val running = block.firstOrNull { it.id == active.exerciseId } ?: continue
                running to (running.plannedSets.firstOrNull { it.id == active.setId } ?: continue)
            }
        if (item.id !in visibleExerciseIds) continue
        val exercise = exercises.firstOrNull { it.id == item.exerciseId } ?: continue
        // LEGACY: “time” requires a manual timer; “done” also accepts repetition and live sets.
        if (timersOnly && !exercise.type.tracksDuration) continue
        if (
            timersOnly &&
                scaleAvailable &&
                exercise.supportsLiveMeasurement &&
                !item.manualMeasurement
        )
            continue
        return VoiceTimerTarget(item.id, set.id)
    }
    return null
}
