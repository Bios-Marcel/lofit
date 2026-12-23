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

data class HeartRateProgress(
    val lastTime: Long,
    val lastBpm: Int,
    val count: Long,
    val totalBpm: Long,
) {
    val average: Double
        get() = totalBpm.toDouble() / count
}

internal data class HeartRateSummary(
    val average: Double?,
    val millisByBpm: Map<Int, Long>,
    val firstTime: Long?,
    val progress: HeartRateProgress?,
)

internal fun WorkoutSession.appendHeartRates(summary: HeartRateSummary): Boolean {
    val incoming = summary.progress
    if (incoming == null) {
        // Nearby estimates never advance the sample timestamp or replace a measurement.
        if (averageHeartRateBpm != null || summary.average == null) return false
        averageHeartRateBpm = summary.average
        return true
    }

    val previous = heartRateProgress
    if (previous == null) {
        // LEGACY: Rebuild summaries without timestamps from available workout samples.
        // Keep saved durations if Health Connect only has partial history left.
        if (summary.millisByBpm.values.sum() < heartRateMillisByBpm.values.sum()) return false
        heartRateMillisByBpm = summary.millisByBpm
        heartRateProgress = incoming
    } else {
        val firstTime = requireNotNull(summary.firstTime)
        if (firstTime <= previous.lastTime) return false
        val totals = heartRateMillisByBpm.toMutableMap()
        // The last reading was provisionally held until the interval ended or a minute passed.
        val end = intervals.first { previous.lastTime in it.startedAt until it.endedAt!! }.endedAt!!
        val heldUntil = minOf(end, previous.lastTime + MAX_SAMPLE_DURATION_MILLIS)
        if (firstTime < heldUntil) {
            totals[previous.lastBpm] = totals.getValue(previous.lastBpm) - (heldUntil - firstTime)
        }
        for ((bpm, millis) in summary.millisByBpm) {
            totals[bpm] = totals.getOrDefault(bpm, 0L) + millis
        }
        heartRateMillisByBpm = totals
        heartRateProgress =
            incoming.copy(
                count = previous.count + incoming.count,
                totalBpm = previous.totalBpm + incoming.totalBpm,
            )
    }
    averageHeartRateBpm = heartRateProgress!!.average
    return true
}

internal data class HeartRateReading(val time: Long, val bpm: Int)

internal data class HeartRatePoint(
    val elapsedMillis: Long,
    val bpm: Int,
    val startsSegment: Boolean,
)

internal class WorkoutHeartRateSamples(
    intervals: List<WorkoutInterval>,
    private val maxSampleDuration: Long = MAX_SAMPLE_DURATION_MILLIS,
) {
    private val intervals = intervals.filter { it.endedAt != null && it.startedAt < it.endedAt }
    private val start = this.intervals.minOfOrNull { it.startedAt }
    private val end = this.intervals.maxOfOrNull { it.endedAt!! }
    private val readings = this.intervals.map { TreeMap<Long, Int>() }
    val hasSamples: Boolean
        get() = readings.any { it.isNotEmpty() }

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

    fun graphPoints(): List<HeartRatePoint> = buildList {
        var elapsed = 0L
        for ((index, interval) in intervals.withIndex()) {
            var previous: Long? = null
            for ((time, bpm) in readings[index]) {
                val startsSegment = previous == null || time - previous > maxSampleDuration
                add(HeartRatePoint(elapsed + (time - interval.startedAt), bpm, startsSegment))
                previous = time
            }
            elapsed += interval.endedAt!! - interval.startedAt
        }
    }

    fun summary(): HeartRateSummary {
        val totals = mutableMapOf<Int, Long>()
        var firstTime: Long? = null
        var last: HeartRateReading? = null
        var totalBpm = 0L
        var count = 0L
        for ((index, interval) in intervals.withIndex()) {
            var next = interval.endedAt!!
            // Hold each reading until the next sample or interval end, limiting sensor gaps.
            for ((time, bpm) in readings[index].descendingMap()) {
                if (firstTime == null || time < firstTime) firstTime = time
                if (last == null || time > last.time) last = HeartRateReading(time, bpm)
                totalBpm += bpm
                count++
                val duration = minOf(next - time, maxSampleDuration)
                totals[bpm] = totals.getOrDefault(bpm, 0L) + duration
                next = time
            }
        }
        val progress = last?.let { HeartRateProgress(it.time, it.bpm, count, totalBpm) }
        return HeartRateSummary(progress?.average ?: nearbyAverage(), totals, firstTime, progress)
    }

    private fun nearbyAverage(): Double? {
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
