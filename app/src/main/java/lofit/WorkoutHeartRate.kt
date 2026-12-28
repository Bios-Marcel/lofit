package lofit

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.TreeMap
import kotlin.math.roundToInt

internal const val HEART_RATE_NEARBY_WINDOW_MILLIS = 120_000L

private const val MAX_SAMPLE_DURATION_MILLIS = 60_000L
internal const val MIN_ZONE_MILLIS = 10 * 60_000L

internal fun WorkoutSession.heartRateMaximum(data: AppData): Int? {
    val day = Instant.ofEpochMilli(startedAt).atZone(ZoneId.systemDefault()).toLocalDate()
    return heartRateMaximum(day, data.birthDate, data.biologicalGender)
}

internal fun heartRateMaximum(
    day: LocalDate,
    birthDate: LocalDate?,
    gender: BiologicalGender = BiologicalGender.MALE,
): Int? {
    if (birthDate == null || birthDate > day) return null
    val age = ChronoUnit.YEARS.between(birthDate, day).toInt()
    val maximum =
        when (gender) {
            // LEGACY: Keep the original estimate for male profiles.
            BiologicalGender.MALE -> 220 - age
            // Gulati et al., Circulation 2010.
            BiologicalGender.FEMALE -> (206 - 0.88 * age).roundToInt()
        }
    return maximum.takeIf { it > 0 }
}

// Zones begin at 50%, 60%, 70%, 80% and 90% of maximum heart rate.
internal fun heartRateZone(bpm: Int, maximum: Int): Int = (bpm * 10 / maximum - 4).coerceIn(0, 5)

internal fun heartRateZoneRange(zone: Int, maximum: Int): IntRange {
    // Round each lower bound up to the first whole BPM in that zone.
    fun start(number: Int) = (maximum * (number + 4) + 9) / 10
    val low = if (zone == 0) 0 else start(zone)
    val high = if (zone == 5) maximum else start(zone + 1) - 1
    return low..high
}

internal fun heartRateZoneLabel(zone: Int, maximum: Int): String {
    val range = heartRateZoneRange(zone, maximum)
    return when (zone) {
        0 -> "Below Zone 1 · <${range.last + 1} bpm"
        5 -> "Zone 5 · ${range.first}+ bpm"
        else -> "Zone $zone · ${range.first}–${range.last} bpm"
    }
}

internal fun WorkoutSession.heartRateZones(
    day: LocalDate,
    birthDate: LocalDate?,
    gender: BiologicalGender = BiologicalGender.MALE,
): List<Int> {
    val totals = measuredZoneMillis(day, birthDate, gender) ?: return emptyList()
    return (1..5).filter { totals[it] >= MIN_ZONE_MILLIS }
}

internal fun WorkoutSession.measuredZoneMillis(
    day: LocalDate,
    birthDate: LocalDate?,
    gender: BiologicalGender,
): LongArray? {
    if (heartRateMillisByBpm.isEmpty()) return null
    val maximum = heartRateMaximum(day, birthDate, gender) ?: return null
    val totals = LongArray(6)
    for ((bpm, millis) in heartRateMillisByBpm) {
        totals[heartRateZone(bpm, maximum)] += millis
    }
    return totals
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
    private val repeatMissingSeconds: Boolean = false,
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

    // Bluetooth batches store only BPM changes. Round to the nearest second so a late
    // packet (e.g. 1,005 ms apart) doesn't introduce an extra reading.
    private fun sampleCount(duration: Long): Long =
        if (repeatMissingSeconds) maxOf(1L, (duration + 500) / 1000) else 1L

    private inline fun forEachReading(index: Int, visit: (Long, Int) -> Unit) {
        val entries = readings[index].entries.iterator()
        if (!entries.hasNext()) return
        var current = entries.next()
        while (true) {
            val next = if (entries.hasNext()) entries.next() else null
            val end = next?.key ?: intervals[index].endedAt!!
            for (second in 0L until sampleCount(end - current.key)) {
                visit(current.key + second * 1000, current.value)
            }
            current = next ?: break
        }
    }

    fun workoutReadings(): List<HeartRateReading> = buildList {
        for (index in intervals.indices) {
            forEachReading(index) { time, bpm -> add(HeartRateReading(time, bpm)) }
        }
    }

    fun graphPoints(): List<HeartRatePoint> = buildList {
        var elapsed = 0L
        for ((index, interval) in intervals.withIndex()) {
            var previous: Long? = null
            forEachReading(index) { time, bpm ->
                val startsSegment = previous?.let { time - it > MAX_SAMPLE_DURATION_MILLIS } ?: true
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
            // Count inferred readings without allocating a row per second on workout finish.
            for ((time, bpm) in readings[index].descendingMap()) {
                if (firstTime == null || time < firstTime) firstTime = time
                val span = next - time
                val samples = sampleCount(span)
                val lastTime = time + (samples - 1) * 1000
                if (last == null || lastTime > last.time) last = HeartRateReading(lastTime, bpm)
                totalBpm += bpm * samples
                count += samples
                val duration =
                    if (repeatMissingSeconds) span else minOf(span, MAX_SAMPLE_DURATION_MILLIS)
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
