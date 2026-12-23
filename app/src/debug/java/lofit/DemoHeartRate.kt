package lofit

import android.health.connect.datatypes.HeartRateRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

private const val BLOCK_MILLIS = 15 * 60_000L
private const val SAMPLE_MILLIS = 5_000L
private const val BAND_WIDTH = 9

internal fun zoneDemoWorkout(
    date: LocalDate,
    birthDate: LocalDate?,
    zones: List<Int>,
    gender: BiologicalGender = BiologicalGender.MALE,
): WorkoutSession {
    val start = date.atTime(18, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    // Model a 30-year-old athlete when no birth date has been entered.
    val maximum = heartRateMaximum(date, birthDate, gender) ?: 190
    val bands = zones.map { zone ->
        val center = (maximum * (zone + 4.5) / 10).roundToInt()
        List(BAND_WIDTH) { center + it - BAND_WIDTH / 2 }
    }
    val key = "demo-zones-${zones.joinToString("-")}"
    val workout =
        WorkoutSession(
            demoLabel = key,
            name = "Demo · Zone ${zones.joinToString(" + ")}",
            startedAt = start,
            completedAt = start + BLOCK_MILLIS * zones.size,
        )
    val summary = simulateReadings(workout, bands).summary()
    workout.averageHeartRateBpm = summary.average
    workout.heartRateMillisByBpm = summary.millisByBpm
    return workout
}

// Replay the same deterministic sweeps from the original rates even after a profile edit.
internal fun demoHeartRateSamples(workout: WorkoutSession): WorkoutHeartRateSamples? {
    if (workout.demoLabel?.startsWith("demo-zones-") != true) return null
    val rates = workout.heartRateMillisByBpm.keys.sorted()
    if (rates.isEmpty() || rates.size % BAND_WIDTH != 0) return null
    return simulateReadings(workout, rates.chunked(BAND_WIDTH))
}

private fun simulateReadings(
    workout: WorkoutSession,
    bands: List<List<Int>>,
): WorkoutHeartRateSamples {
    val samples = WorkoutHeartRateSamples(workout.intervals)
    bands.forEachIndexed { index, rates ->
        val blockStart = workout.startedAt + index * BLOCK_MILLIS
        val sweep = rates + rates.asReversed()
        repeat((BLOCK_MILLIS / SAMPLE_MILLIS).toInt()) { step ->
            val time = Instant.ofEpochMilli(blockStart + step * SAMPLE_MILLIS)
            val bpm = sweep[step % sweep.size]
            samples.add(HeartRateRecord.HeartRateSample(bpm.toLong(), time))
        }
    }
    return samples
}
