package lofit

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class ExerciseType(val label: String) {
    REPETITIONS("Repetitions"),
    TIMED("Timed");

    val tracksDuration: Boolean
        get() = this == TIMED
}

enum class SetType(val label: String, internal val statisticsWeight: Double) {
    WARMUP("Warm-up", 0.2),
    NORMAL("Normal", 1.0),
    FAILURE("Failure", 1.0),
}

enum class Side(val label: String, val marker: String) {
    BOTH("Both", "B"),
    LEFT("Left", "L"),
    RIGHT("Right", "R"),
}

data class Exercise(
    val id: Long,
    var name: String,
    var type: ExerciseType,
    var asymmetric: Boolean,
    // Both muscle lists are comma-separated. Keep the existing primaryMuscle field in saved plans.
    var primaryMuscle: String,
    var secondaryMuscles: String,
    var minimumHoldSeconds: Int = 30,
    val custom: Boolean = false,
    val imageResource: Int? = null,
    val imageName: String? = null,
    var weighted: Boolean = type == ExerciseType.REPETITIONS,
    var imageFile: String? = null,
    var liveMeasurement: Boolean = false,
    internal val retired: Boolean = false,
    var cardio: Boolean = false,
) {
    init {
        require(!liveMeasurement || (type.tracksDuration && weighted)) {
            "Live measurement requires a timed weighted exercise"
        }
    }

    val supportsLiveMeasurement: Boolean
        get() = liveMeasurement && type.tracksDuration && weighted

    internal fun restSetInterval(pauseEverySecondSet: Boolean): Int =
        if (asymmetric && pauseEverySecondSet) 2 else 1
}

data class LoggedSet(
    val id: Long = newId(),
    var type: SetType,
    var weightKg: Double,
    var reps: Int = 0,
    var holdSeconds: Int = 0,
    var side: Side = Side.BOTH,
    val completedAt: Long = System.currentTimeMillis(),
    var plannedSetId: Long? = null,
) {
    init {
        require(weightKg.isFinite()) { "Weight must be finite" }
        require(reps >= 0) { "Repetitions cannot be negative" }
        require(holdSeconds >= 0) { "Hold duration cannot be negative" }
    }

    // LEGACY: Exercise records and trends use the full volume of the logged set.
    fun volume(asymmetric: Boolean = false, timed: Boolean = false): Double =
        (weightKg.coerceAtLeast(0.0).toBigDecimal() *
                // LEGACY: Repetition sets keep using weight multiplied by their rep count.
                (if (timed) 1 else reps).toBigDecimal() *
                (if (asymmetric && side == Side.BOTH) 2 else 1).toBigDecimal())
            .toDouble()
}

data class PlannedSet(
    val id: Long = newId(),
    var type: SetType = SetType.NORMAL,
    var weightKg: Double = 0.0,
    var reps: Int = 8,
    var holdSeconds: Int = 30,
    var actualHoldSeconds: Int? = null,
    var side: Side = Side.BOTH,
    var previousHoldSeconds: Int? = null,
    var targetZone: Int? = null,
) {
    init {
        require(weightKg.isFinite()) { "Weight must be finite" }
        require(reps >= 0) { "Repetitions cannot be negative" }
        require(holdSeconds >= 0) { "Hold duration cannot be negative" }
        require(actualHoldSeconds == null || actualHoldSeconds!! >= 0) {
            "Active hold duration cannot be negative"
        }
        require(targetZone == null || targetZone in 1..5) { "Target zone must be 1–5" }
        require(previousHoldSeconds == null || previousHoldSeconds!! >= 0) {
            "Previous hold duration cannot be negative"
        }
    }

    internal val activeHoldSeconds: Int
        get() = actualHoldSeconds ?: previousHoldSeconds ?: 0
}

data class WorkoutExercise(
    override val id: Long = newId(),
    override val exerciseId: Long,
    var restSecondsOverride: Int? = null,
    val sets: MutableList<LoggedSet> = mutableListOf(),
    override val plannedSets: MutableList<PlannedSet> = mutableListOf(),
    var sourceRoutineExerciseId: Long? = null,
    var note: String = "",
    var previousNote: String = "",
    var manualMeasurement: Boolean = false,
    var pauseEverySecondSet: Boolean = false,
    override var tag: String? = null,
    var noteCarriedForward: Boolean = false,
    override var superset: Superset? = null,
) : ExercisePlan {
    fun restSeconds(defaultRestSeconds: Int): Int = restSecondsOverride ?: defaultRestSeconds

    fun restSecondsAfterSet(defaultRestSeconds: Int, exercise: Exercise): Int {
        if (sets.size % exercise.restSetInterval(pauseEverySecondSet) != 0) return 0
        // LEGACY: Exercises without paired rest keep resting after each completed set.
        return restSeconds(defaultRestSeconds)
    }

    val effectiveNote: String
        get() = note.ifBlank { previousNote }
}

data class WorkoutInterval(
    val startedAt: Long = System.currentTimeMillis(),
    val endedAt: Long? = null,
) {
    fun durationMillis(now: Long): Long = ((endedAt ?: now) - startedAt).coerceAtLeast(0)
}

data class WorkoutLocation(val latitude: Double, val longitude: Double)

data class WorkoutSession(
    val id: Long = newId(),
    var name: String,
    val intervals: MutableList<WorkoutInterval>,
    var defaultRestSeconds: Int = 120,
    val exercises: MutableList<WorkoutExercise> = mutableListOf(),
    var bodyWeightKg: Double? = null,
    val sourceRoutine: Routine? = null,
    var averageHeartRateBpm: Double? = null,
    var autoStartCardio: Boolean = true,
    var voiceCommandsEnabled: Boolean = false,
    var note: String = "",
    var startLocation: WorkoutLocation? = null,
    var startWifiName: String? = null,
    var firstSetLoggedTime: Long? = null,
    var firstSetHoldSeconds: Int = 0,
    var lastSetLoggedTime: Long? = null,
    var heartRateMillisByBpm: Map<Int, Long> = emptyMap(),
    var heartRateProgress: HeartRateProgress? = null,
    var hasSensorHeartRate: Boolean = false,
    // LEGACY: Older debug builds identified demo workouts by a name prefix.
    val demoLabel: String? = null,
) {
    constructor(
        id: Long = newId(),
        name: String,
        startedAt: Long = System.currentTimeMillis(),
        completedAt: Long? = null,
        defaultRestSeconds: Int = 120,
        exercises: MutableList<WorkoutExercise> = mutableListOf(),
        bodyWeightKg: Double? = null,
        sourceRoutine: Routine? = null,
        averageHeartRateBpm: Double? = null,
        autoStartCardio: Boolean = true,
        voiceCommandsEnabled: Boolean = false,
        note: String = "",
        demoLabel: String? = null,
    ) : this(
        id,
        name,
        mutableListOf(WorkoutInterval(startedAt, completedAt)),
        defaultRestSeconds,
        exercises,
        bodyWeightKg,
        sourceRoutine,
        averageHeartRateBpm,
        autoStartCardio,
        voiceCommandsEnabled,
        note,
        demoLabel = demoLabel,
    )

    init {
        require(intervals.isNotEmpty()) { "Workout needs a start time" }
        require(intervals.dropLast(1).all { it.endedAt != null }) {
            "Only the last interval can be active"
        }
    }

    val startedAt: Long
        get() = intervals.first().startedAt

    val completedAt: Long?
        get() = intervals.last().endedAt

    fun durationMillis(now: Long = System.currentTimeMillis()): Long = intervals.sumOf {
        it.durationMillis(now)
    }

    internal fun addLoggedSet(item: WorkoutExercise, set: LoggedSet) {
        item.sets.add(set)
        if (completedAt != null) return
        if (firstSetLoggedTime == null) {
            firstSetLoggedTime = set.completedAt
            firstSetHoldSeconds = set.holdSeconds
        }
        lastSetLoggedTime = set.completedAt
    }

    fun finish(completedAt: Long = System.currentTimeMillis()) {
        if (this.completedAt != null) return
        exercises.forEach { item ->
            if (item.note.isBlank() && item.previousNote.isNotBlank()) {
                item.noteCarriedForward = true
            }
            item.note = item.effectiveNote
            item.previousNote = ""
        }
        val lastIndex = intervals.lastIndex
        val interval = intervals.last()
        val lastSetTime = lastSetLoggedTime
        if (
            lastIndex > 0 && lastSetTime != null && lastSetTime == intervals[lastIndex - 1].endedAt
        ) {
            // Nothing was logged after resuming, so there is no new training interval.
            intervals.removeAt(lastIndex)
            return
        }
        val firstSetTime = firstSetLoggedTime
        val start =
            if (lastIndex == 0 && firstSetTime != null) {
                // LEGACY: Keep the two-minute estimate for sets without a recorded duration.
                val seconds = firstSetHoldSeconds.takeIf { it > 0 } ?: 120
                maxOf(interval.startedAt, firstSetTime - seconds * 1_000L)
            } else interval.startedAt
        // LEGACY: Workouts without a logged time for this interval still end when finished.
        intervals[lastIndex] = WorkoutInterval(start, lastSetTime ?: completedAt)
    }

    fun moveExercise(from: Int, to: Int) {
        if (from !in exercises.indices || to !in exercises.indices || from == to) return
        exercises.add(to, exercises.removeAt(from))
    }

    fun totalVolume(exerciseCatalog: List<Exercise>): Double {
        val exercisesById = exerciseCatalog.associateBy { it.id }
        return exercises
            .sumOf { item ->
                val exercise = exercisesById[item.exerciseId]
                item.sets.sumOf {
                    it.volume(
                            asymmetric = exercise?.asymmetric == true,
                            timed = exercise?.type?.tracksDuration == true,
                        )
                        .toBigDecimal()
                        .multiply(it.type.statisticsWeight.toBigDecimal())
                }
            }
            .toDouble()
    }

    fun setCount(): Int = exercises.sumOf { it.sets.size }

    fun wasCompletedToday(now: Long = System.currentTimeMillis()): Boolean {
        val finishedAt = completedAt ?: return false
        val zone = ZoneId.systemDefault()
        return Instant.ofEpochMilli(finishedAt).atZone(zone).toLocalDate() ==
            Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    }

    fun freshWorkout(
        setsFor: (WorkoutExercise) -> MutableList<PlannedSet> = WorkoutExercise::freshPlannedSets
    ): WorkoutSession =
        WorkoutSession(
            name = name,
            defaultRestSeconds = defaultRestSeconds,
            autoStartCardio = autoStartCardio,
            exercises =
                exercises
                    .map { item ->
                        WorkoutExercise(
                            exerciseId = item.exerciseId,
                            restSecondsOverride = item.restSecondsOverride,
                            plannedSets = setsFor(item),
                            previousNote = item.effectiveNote,
                            manualMeasurement = item.manualMeasurement,
                            superset = item.superset,
                            pauseEverySecondSet = item.pauseEverySecondSet,
                            tag = item.tag,
                        )
                    }
                    .toMutableList(),
        )

    fun toRoutine(
        setsFor: (WorkoutExercise) -> MutableList<PlannedSet> = WorkoutExercise::freshPlannedSets
    ): Routine =
        Routine(
            name = name,
            defaultRestSeconds = defaultRestSeconds,
            autoStartCardio = autoStartCardio,
            exercises =
                exercises
                    .map { item ->
                        RoutineExercise(
                            exerciseId = item.exerciseId,
                            restSecondsOverride = item.restSecondsOverride,
                            plannedSets =
                                setsFor(item)
                                    .map { it.copy(previousHoldSeconds = null) }
                                    .toMutableList(),
                            note = item.effectiveNote,
                            manualMeasurement = item.manualMeasurement,
                            superset = item.superset,
                            pauseEverySecondSet = item.pauseEverySecondSet,
                            tag = item.tag,
                        )
                    }
                    .toMutableList(),
        )
}

internal fun WorkoutExercise.freshPlannedSets(
    tracksDuration: Boolean? = null
): MutableList<PlannedSet> {
    if (sets.isEmpty()) return plannedSets.map { it.freshCopy() }.toMutableList()
    val plannedSetOrder = plannedSets.mapIndexed { index, set -> set.id to index }.toMap()
    return sets
        .sortedBy { plannedSetOrder[it.plannedSetId] ?: Int.MAX_VALUE }
        .map { set ->
            val timed = tracksDuration ?: (set.reps == 0)
            val goal = plannedSetOrder[set.plannedSetId]?.let(plannedSets::get)
            PlannedSet(
                type = set.type,
                weightKg = set.weightKg,
                reps = set.reps,
                // LEGACY: Use the logged duration when history has no linked goal.
                holdSeconds = if (timed && goal != null) goal.holdSeconds else set.holdSeconds,
                side = set.side,
                previousHoldSeconds = set.holdSeconds.takeIf { timed },
                targetZone = goal?.targetZone,
            )
        }
        .toMutableList()
}

data class Routine(
    val id: Long = newId(),
    var name: String,
    var defaultRestSeconds: Int = 120,
    val exercises: MutableList<RoutineExercise> = mutableListOf(),
    var autoStartCardio: Boolean = true,
)

data class RoutineExercise(
    override val id: Long = newId(),
    override val exerciseId: Long,
    var restSecondsOverride: Int? = null,
    override val plannedSets: MutableList<PlannedSet> = MutableList(3) { PlannedSet() },
    var note: String = "",
    var manualMeasurement: Boolean = false,
    var pauseEverySecondSet: Boolean = false,
    override var tag: String? = null,
    override var superset: Superset? = null,
    var progressionOverride: ProgressionOverride? = null,
) : ExercisePlan

data class ExerciseRecord(
    val exercise: Exercise,
    val set: LoggedSet,
    val volumeSet: LoggedSet?,
    val bodyweightRepsSet: LoggedSet? = null,
) {
    val recordedAt: Long
        get() =
            maxOf(
                set.completedAt,
                volumeSet?.completedAt ?: set.completedAt,
                bodyweightRepsSet?.completedAt ?: set.completedAt,
            )

    internal fun setFor(metric: TrendMetric): LoggedSet? =
        when (metric) {
            TrendMetric.VOLUME -> volumeSet
            TrendMetric.REPS -> if (exercise.weighted) bodyweightRepsSet else set
            else -> set
        }
}

enum class BiologicalGender(val label: String) {
    MALE("Male"),
    FEMALE("Female"),
}

enum class LockScreenSleep(val label: String) {
    NEVER("Never"),
    AUTO("Auto"),
}

enum class LockScreenDimming(val label: String) {
    ALWAYS("Always"),
    NEVER("Never"),
    AUTO("Auto"),
}

enum class HomeTile(val label: Int, val icon: Int, val accent: Int) {
    ROUTINES(R.string.nav_routines, R.drawable.ic_routines, R.color.coral),
    MEAL_TRACKING(R.string.nav_meal_tracking, R.drawable.ic_meal_tracking, R.color.sage),
    RECORDS(R.string.nav_records, R.drawable.ic_crown, R.color.record_yellow),
    INSIGHTS(R.string.nav_insights, R.drawable.ic_insights, R.color.insights_blue),
    HISTORY(R.string.nav_history, R.drawable.ic_history, R.color.history_lavender),
    BODY_MEASUREMENTS(
        R.string.nav_body_measurements,
        R.drawable.ic_measurements,
        R.color.target_green,
    );

    companion object {
        const val LIMIT = 4
        val defaults = listOf(ROUTINES, MEAL_TRACKING, INSIGHTS, HISTORY)
    }
}

enum class InsightCard(val label: String) {
    TRAINING("Training"),
    STRENGTH_PROGRESS("Strength progress"),
    MUSCLE_BALANCE("Muscle balance"),
    CARDIO("Cardio"),
    STRENGTH_RHYTHM("Strength rhythm"),
    NUTRITION("Nutrition"),
    WEIGHT_TREND("Weight trend"),
    HEALTH("Health"),
}

internal fun WorkoutSession.lastLoggedExercise(exerciseId: Long, tag: String?) =
    exercises.lastOrNull {
        it.exerciseId == exerciseId && it.tag == tag && it.sets.isNotEmpty()
    }

data class AppData(
    val exercises: MutableList<Exercise> = DefaultData.exercises().toMutableList(),
    val routines: MutableList<Routine> = mutableListOf(),
    val history: MutableList<WorkoutSession> = mutableListOf(),
    var activeWorkout: WorkoutSession? = null,
    var vibrationCuesEnabled: Boolean = true,
    var soundCuesEnabled: Boolean = true,
    var bodyMetricsEnabled: Boolean? = null,
    var biologicalGender: BiologicalGender = BiologicalGender.MALE,
    var onboardingComplete: Boolean = false,
    val exerciseRecords: MutableMap<Long, MutableList<ExerciseRecord>> = mutableMapOf(),
    val exerciseLastSelectedAt: MutableMap<Long, Long> = mutableMapOf(),
    var mcpEnabled: Boolean = false,
    var mcpNetworks: Map<McpNetwork, McpTransport> =
        McpNetwork.entries.associateWith { McpTransport.HTTPS },
    var mcpAuth: Boolean = true,
    var mcpPort: Int = BuildConfig.MCP_PORT,
    var mcpPermissions: Set<String> = McpTool.permissions,
    var craneScale: CraneScaleDevice? = null,
    var bodyScale: PairedBodyScale? = null,
    var debugMode: Boolean = false,
    var suggestedWorkoutLookback: String = DEFAULT_SUGGESTED_WORKOUT_LOOKBACK,
    var suggestedWorkoutSets: Int = DEFAULT_SUGGESTED_WORKOUT_SETS,
    var suggestedWorkoutsEnabled: Boolean = false,
    var lockScreenControlsEnabled: Boolean = true,
    var lockScreenSwipeEnabled: Boolean = true,
    var lockScreenSleep: LockScreenSleep = LockScreenSleep.AUTO,
    var lockScreenDimming: LockScreenDimming = LockScreenDimming.AUTO,
    var progression: ProgressionSettings = ProgressionSettings(enabled = true),
    var birthDate: LocalDate? = null,
    var heightCm: Double? = null,
    var maximumHeartRateBpm: Int? = null,
    var heartRateSensor: HeartRateSensor? = null,
    var weeklyCardioGoals: Map<Int, Int> = DefaultData.weeklyCardioGoals(),
    var mediaControlsEnabled: Boolean = false,
    var mediaButtons: Map<WorkoutControl, MediaButton> = emptyMap(),
    var homeTiles: List<HomeTile> = HomeTile.defaults,
    var hiddenInsightCards: Set<InsightCard> = emptySet(),
) {
    fun mapMediaButton(control: WorkoutControl, button: MediaButton?): Set<WorkoutControl> {
        val conflicts =
            mediaButtons
                .filter { (other, key) ->
                    key == button && other != control && !control.canShareMediaButtonWith(other)
                }
                .keys
        mediaButtons =
            if (button == null) mediaButtons - control
            else mediaButtons - conflicts + (control to button)
        return conflicts
    }

    internal fun mediaControl(button: MediaButton, resting: Boolean): WorkoutControl? {
        val contextual = if (resting) WorkoutControl.SKIP else WorkoutControl.COMPLETE
        return when (button) {
            mediaButtons[contextual] -> contextual
            mediaButtons[WorkoutControl.ADD] -> WorkoutControl.ADD
            mediaButtons[WorkoutControl.SUBTRACT] -> WorkoutControl.SUBTRACT
            else -> null
        }
    }

    fun resumeWorkout(
        workoutId: Long,
        resumedAt: Long = System.currentTimeMillis(),
    ): WorkoutSession? {
        if (activeWorkout != null) return null
        val historyIndex = history.indexOfFirst { it.id == workoutId }
        if (historyIndex < 0) return null
        if (!history[historyIndex].wasCompletedToday(resumedAt)) return null
        val finishedWorkout = history.removeAt(historyIndex)
        return finishedWorkout
            .copy(
                intervals =
                    (finishedWorkout.intervals + WorkoutInterval(startedAt = resumedAt))
                        .toMutableList(),
                sourceRoutine = finishedWorkout.captureRoutineBaseline(),
                averageHeartRateBpm = null,
                heartRateMillisByBpm = emptyMap(),
                heartRateProgress = null,
            )
            .also { activeWorkout = it }
    }

    fun lastKnownSets(
        exerciseId: Long,
        tag: String? = null,
        includePreviousHold: Boolean = true,
    ): MutableList<PlannedSet>? =
        latestHistoryExercise(exerciseId, tag)?.second?.historySetDefaults()?.also { sets ->
            if (!includePreviousHold) sets.forEach { it.previousHoldSeconds = null }
        }

    internal fun latestHistorySets(item: WorkoutExercise): MutableList<PlannedSet> =
        lastKnownSets(item.exerciseId, item.tag) ?: item.historySetDefaults()

    private fun WorkoutExercise.historySetDefaults(): MutableList<PlannedSet> =
        freshPlannedSets(exercises.firstOrNull { it.id == exerciseId }?.type?.tracksDuration)

    private fun latestHistoryExercise(
        exerciseId: Long,
        tag: String?,
    ): Pair<WorkoutSession, WorkoutExercise>? =
        history
            .asReversed()
            .asSequence()
            .mapNotNull { workout ->
                workout.lastLoggedExercise(exerciseId, tag)?.let { workout to it }
            }
            .maxByOrNull { (workout, _) -> workout.completedAt ?: workout.startedAt }

    fun lastKnownExercise(
        exerciseId: Long,
        tag: String? = null,
        copyRest: Boolean = false,
    ): WorkoutExercise? {
        val (workout, item) = latestHistoryExercise(exerciseId, tag) ?: return null
        return WorkoutExercise(
            exerciseId = exerciseId,
            tag = tag,
            previousNote = item.effectiveNote,
            pauseEverySecondSet = item.pauseEverySecondSet,
            restSecondsOverride =
                if (copyRest) item.restSeconds(workout.defaultRestSeconds) else null,
            plannedSets = item.historySetDefaults(),
        )
    }

    // Append snapshots only when a workout is saved; never rebuild records from history.
    fun recordWorkout(workout: WorkoutSession) {
        val exercisesById = exercises.associateBy { it.id }
        workout.exercises
            .groupBy { it.exerciseId }
            .forEach { (exerciseId, items) ->
                val exercise = exercisesById[exerciseId] ?: return@forEach
                exerciseRecords.appendExerciseRecords(exercise, items.flatMap { it.sets })
            }
    }

    fun oneRepMaxes(): List<ExerciseRecord> =
        exerciseRecords.values
            .mapNotNull { it.lastOrNull() }
            .filterNot { it.exercise.cardio }
            .sortedWith(
                compareByDescending(ExerciseRecord::recordedAt).thenBy {
                    it.exercise.name.lowercase()
                }
            )

    fun recordSetIds(workout: WorkoutSession): Set<Long> {
        // LEGACY: Set crowns stay deduplicated when one set earns multiple record types.
        return workoutRecords(workout).mapTo(mutableSetOf()) { it.setId }
    }
}

internal fun MutableMap<Long, MutableList<ExerciseRecord>>.appendExerciseRecords(
    exercise: Exercise,
    sets: List<LoggedSet>,
) {
    val metrics = exercise.recordMetrics()
    sets
        .filter { it.isRecordEligible(exercise) }
        .sortedBy { it.completedAt }
        .forEach { set ->
            val previous = this[exercise.id]?.lastOrNull()
            fun best(metric: TrendMetric): LoggedSet? {
                val baseline = previous?.setFor(metric)
                if (!metric.accepts(set, exercise)) return baseline
                val order =
                    compareBy<LoggedSet> { metric.value(it, exercise.asymmetric) }
                        .thenBy { it.completedAt }
                return baseline?.takeUnless { order.compare(set, it) > 0 } ?: set
            }
            val record =
                ExerciseRecord(
                    exercise,
                    best(metrics.first())!!.copy(),
                    if (TrendMetric.VOLUME in metrics) best(TrendMetric.VOLUME)?.copy() else null,
                    if (exercise.weighted && TrendMetric.REPS in metrics)
                        best(TrendMetric.REPS)?.copy()
                    else null,
                )
            if (record != previous) getOrPut(exercise.id) { mutableListOf() }.add(record)
        }
}

object DefaultData {
    private val catalog by lazy { ExerciseCatalog.exercises().associateBy { it.id } }
    internal val exerciseIds: Set<Long>
        get() = catalog.keys

    internal fun exercise(id: Long): Exercise? = catalog[id]?.copy()

    fun exercises(): List<Exercise> = catalog.values.map { it.copy() }

    fun weeklyCardioGoals(): Map<Int, Int> = mapOf(2 to 150, 4 to 75)
}
