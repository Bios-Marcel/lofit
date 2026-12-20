package lofit

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.TreeMap
import kotlin.math.roundToInt

internal const val HEART_RATE_NEARBY_WINDOW_MILLIS = 120_000L

private const val MAX_SAMPLE_DURATION_MILLIS = 60_000L
internal const val MIN_ZONE_MILLIS = 5 * 60_000L

internal fun heartRateMaximum(day: LocalDate, birthDate: LocalDate?): Int? =
    birthDate
        ?.takeIf { it <= day }
        ?.let { 220 - ChronoUnit.YEARS.between(it, day).toInt() }
        ?.takeIf { it > 0 }

// Zones begin at 50%, 60%, 70%, 80% and 90% of maximum heart rate.
internal fun heartRateZone(bpm: Int, maximum: Int): Int = (bpm * 10 / maximum - 4).coerceIn(0, 5)

internal fun WorkoutSession.heartRateZones(day: LocalDate, birthDate: LocalDate?): List<Int> {
    if (heartRateMillisByBpm.isEmpty()) return emptyList()
    val maximum = heartRateMaximum(day, birthDate) ?: return emptyList()
    val totals = LongArray(6)
    for ((bpm, millis) in heartRateMillisByBpm) {
        totals[heartRateZone(bpm, maximum)] += millis
    }
    return (1..5).filter { totals[it] >= MIN_ZONE_MILLIS }
}

internal data class HeartRateSummary(val average: Double?, val millisByBpm: Map<Int, Long>)

internal data class HeartRateReading(val time: Long, val bpm: Int)

internal class WorkoutHeartRateSamples(intervals: List<WorkoutInterval>) {
    private val intervals = intervals.filter { it.endedAt != null && it.startedAt < it.endedAt }
    private val start = this.intervals.minOfOrNull { it.startedAt }
    private val end = this.intervals.maxOfOrNull { it.endedAt!! }
    private val readings = this.intervals.map { TreeMap<Long, Int>() }
    val hasSamples: Boolean
        get() = count > 0

    private var totalBpm = 0.0
    private var count = 0L

    private data class Sample(val time: Long, val bpm: Double)

    private var before: Sample? = null
    private var after: Sample? = null

    fun add(time: Long, bpm: Double) {
        if (!bpm.isFinite() || bpm <= 0.0) return
        val start = start ?: return
        val end = end ?: return
        val index = intervals.indexOfFirst { time >= it.startedAt && time < it.endedAt!! }
        when {
            index >= 0 -> {
                readings[index][time] = bpm.roundToInt()
                totalBpm += bpm
                count++
            }
            time < start && time >= start - HEART_RATE_NEARBY_WINDOW_MILLIS -> {
                if (before == null || time > before!!.time) before = Sample(time, bpm)
            }
            time >= end && time <= end + HEART_RATE_NEARBY_WINDOW_MILLIS -> {
                if (after == null || time < after!!.time) after = Sample(time, bpm)
            }
        }
    }

    fun overlaps(from: Long, to: Long): Boolean =
        start != null &&
            end != null &&
            to >= start - HEART_RATE_NEARBY_WINDOW_MILLIS &&
            from <= end + HEART_RATE_NEARBY_WINDOW_MILLIS

    fun workoutReadings(): List<HeartRateReading> = readings.flatMap { interval ->
        interval.map { (time, bpm) -> HeartRateReading(time, bpm) }
    }

    fun summary(): HeartRateSummary {
        val totals = mutableMapOf<Int, Long>()
        intervals.forEachIndexed { index, interval ->
            var next = interval.endedAt!!
            // Hold each reading until the next sample or interval end, limiting sensor gaps.
            for ((time, bpm) in readings[index].descendingMap()) {
                val duration = minOf(next - time, MAX_SAMPLE_DURATION_MILLIS)
                totals[bpm] = totals.getOrDefault(bpm, 0L) + duration
                next = time
            }
        }
        return HeartRateSummary(average(), totals)
    }

    private fun average(): Double? {
        if (count > 0) return totalBpm / count
        val before = before ?: return after?.bpm
        val after = after ?: return before.bpm
        val sampleSpan = (after.time - before.time).toDouble()
        val activeDuration = intervals.sumOf { (it.endedAt!! - it.startedAt).toDouble() }
        return intervals.sumOf { interval ->
            val duration = (interval.endedAt!! - interval.startedAt).toDouble()
            val midpoint = (interval.startedAt - before.time).toDouble() + duration / 2
            val bpm = before.bpm + (after.bpm - before.bpm) * midpoint / sampleSpan
            bpm * duration
        } / activeDuration
    }
}
