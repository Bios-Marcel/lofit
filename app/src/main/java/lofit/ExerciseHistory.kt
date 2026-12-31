package lofit

import java.time.LocalDate
import java.time.ZoneId

internal enum class ExerciseHistorySpan(val weeks: Long) : GraphSpan {
    FOUR_WEEKS(4),
    EIGHT_WEEKS(8),
    TWELVE_WEEKS(12);

    override val label = "$weeks weeks"
    override val description = label

    fun dates(today: LocalDate = LocalDate.now()) = today.minusWeeks(weeks).plusDays(1)..today
}

internal data class ExerciseHistoryEntry(
    val date: LocalDate,
    val lastSetAt: Long,
    val workout: String,
    val tag: String?,
    val sets: List<LoggedSet>,
)

internal fun AppData.exerciseHistory(
    exerciseId: Long,
    dates: ClosedRange<LocalDate>,
    zone: ZoneId = ZoneId.systemDefault(),
): List<ExerciseHistoryEntry> {
    val period = InsightsPeriod(dates.start, dates.endInclusive, zone)
    return buildList {
        for (workout in history) {
            val finished = workout.completedAt ?: continue
            for (item in workout.exercises) {
                if (item.exerciseId != exerciseId) continue
                // LEGACY: Older sets without a timestamp use the workout finish time.
                fun time(set: LoggedSet) = set.completedAt.takeUnless { it == 0L } ?: finished
                val byDay =
                    item.sets
                        .filter { time(it) in period.startTime until period.endExclusive }
                        .groupBy { period.day(time(it)) }
                for ((date, sets) in byDay) {
                    val ordered = sets.sortedBy(::time)
                    add(
                        ExerciseHistoryEntry(
                            date,
                            time(ordered.last()),
                            workout.name,
                            item.tag,
                            ordered,
                        )
                    )
                }
            }
        }
    }
        .sortedByDescending { it.lastSetAt }
}

internal fun Exercise.describeHistorySet(set: LoggedSet): String = buildString {
    if (set.type != SetType.NORMAL) append("${set.type.label} · ")
    if (asymmetric || set.side != Side.BOTH) append("${set.side.label} · ")
    if (weighted || set.weightKg != 0.0) append("${formatWeight(set.weightKg)} kg × ")
    if (set.holdSeconds > 0 || (type.tracksDuration && set.reps == 0))
        append(formatExerciseTime(set.holdSeconds, showSecondsUnit = true))
    else append(if (set.reps == 1) "1 rep" else "${set.reps} reps")
}
