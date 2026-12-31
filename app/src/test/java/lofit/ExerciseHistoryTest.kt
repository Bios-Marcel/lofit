package lofit

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class ExerciseHistoryTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2026, 4, 3)

    private fun start(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()

    @Test
    fun presetsIncludeTodayAndExactlyTheRequestedCalendarDays() {
        assertEquals(
            listOf(28L, 56L, 84L),
            ExerciseHistorySpan.entries.map {
                val dates = it.dates(today)
                assertEquals(today, dates.endInclusive)
                today.toEpochDay() - dates.start.toEpochDay() + 1
            },
        )
    }

    @Test
    fun historyKeepsOnlyLoggedSetsInRangeAcrossMidnightAndDaylightSaving() {
        val dates = ExerciseHistorySpan.FOUR_WEEKS.dates(today)
        val first = start(dates.start)
        val end = start(today.plusDays(1))
        fun item(id: Long, vararg times: Long) =
            WorkoutExercise(
                exerciseId = id,
                sets =
                    times
                        .map {
                            LoggedSet(
                                type = SetType.NORMAL,
                                weightKg = 10.0,
                                reps = 8,
                                completedAt = it,
                            )
                        }
                        .toMutableList(),
                plannedSets = mutableListOf(PlannedSet()),
            )
        val data =
            AppData(
                history =
                    mutableListOf(
                        WorkoutSession(
                            name = "First",
                            startedAt = first - 1,
                            completedAt = first + 2,
                            exercises =
                                mutableListOf(
                                    item(1, first + 1, first - 1, first),
                                    item(2, first),
                                    item(1),
                                ),
                        ),
                        WorkoutSession(
                            name = "Last",
                            startedAt = end - 2,
                            completedAt = end,
                            exercises =
                                mutableListOf(
                                    item(1, end - 1, end),
                                    item(1, end - 2).copy(tag = "Wide"),
                                ),
                        ),
                        WorkoutSession(
                            name = "Unfinished",
                            exercises = mutableListOf(item(1, first)),
                        ),
                    )
            )
        val entries = data.exerciseHistory(1, dates, zone)
        assertEquals(listOf("Last", "Last", "First"), entries.map { it.workout })
        assertEquals("Wide", entries[1].tag)
        assertEquals(
            listOf(end - 1, end - 2, first, first + 1),
            entries.flatMap { it.sets }.map { it.completedAt },
        )
        assertEquals(2, data.exerciseHistory(1, today..today, zone).size)
    }

    @Test
    fun timedSetsShowActualDurationSideAndType() {
        val exercise = Exercise(1, "Hold", ExerciseType.TIMED, true, "Core", "")
        val set =
            LoggedSet(type = SetType.WARMUP, weightKg = 0.0, holdSeconds = 45, side = Side.LEFT)
        assertEquals("Warm-up · Left · 45s", exercise.describeHistorySet(set))
    }
}
