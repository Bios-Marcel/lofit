package lofit

import android.content.Context
import android.content.pm.PackageManager
import android.health.connect.HealthConnectException
import android.health.connect.HealthConnectManager
import android.health.connect.HealthPermissions
import android.health.connect.ReadRecordsRequestUsingFilters
import android.health.connect.ReadRecordsResponse
import android.health.connect.TimeInstantRangeFilter
import android.health.connect.datatypes.HeartRateRecord
import android.os.OutcomeReceiver
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors

class HealthConnectHeartRateReader(private val context: Context) {
    private companion object {
        val executor = Executors.newSingleThreadExecutor()
    }

    val canReadHeartRate: Boolean
        get() =
            context.checkSelfPermission(HealthPermissions.READ_HEART_RATE) ==
                PackageManager.PERMISSION_GRANTED

    internal fun readWorkouts(
        workouts: Map<Long, List<WorkoutInterval>>,
        afterTime: Long? = null,
        callback: (Result<Map<Long, HeartRateSummary>>) -> Unit,
    ) = read(workouts, afterTime, WorkoutHeartRateSamples::summary, callback)

    internal fun readWorkoutSamples(
        workout: WorkoutSession,
        callback: (Result<List<HeartRateReading>>) -> Unit,
    ) {
        val intervals = mapOf(workout.id to workout.intervals.toList())
        read(intervals, null, WorkoutHeartRateSamples::workoutReadings) { result ->
            callback(result.map { it[workout.id].orEmpty() })
        }
    }

    internal fun readWorkoutGraph(
        workout: WorkoutSession,
        callback: (Result<List<HeartRatePoint>>) -> Unit,
    ) {
        val intervals = mapOf(workout.id to workout.intervals.toList())
        read(intervals, null, WorkoutHeartRateSamples::graphPoints) { result ->
            callback(result.map { it[workout.id].orEmpty() })
        }
    }

    private fun <T> read(
        workouts: Map<Long, List<WorkoutInterval>>,
        afterTime: Long?,
        transform: (WorkoutHeartRateSamples) -> T,
        callback: (Result<Map<Long, T>>) -> Unit,
    ) {
        val manager = context.getSystemService(HealthConnectManager::class.java)
        if (manager == null || !canReadHeartRate) {
            callback(
                Result.failure(
                    IllegalStateException("Health Connect heart rate access unavailable")
                )
            )
            return
        }
        val earliest = context.healthReadStart()
        val ranges = workouts.mapValues { (_, intervals) ->
            intervals.mapNotNull { interval ->
                val end = interval.endedAt ?: return@mapNotNull null
                val start = maxOf(interval.startedAt, earliest.toEpochMilli())
                if (start < end) WorkoutInterval(start, end) else null
            }
        }
        val intervals = ranges.values.flatten()
        if (intervals.isEmpty()) {
            callback(Result.success(emptyMap()))
            return
        }
        val samples =
            ranges.filterValues { it.isNotEmpty() }.mapValues { WorkoutHeartRateSamples(it.value) }
        // Series are filtered by start time. Include batches beginning the previous day,
        // then apply the exact cutoff to each sample, including within a spanning batch.
        val firstSample = afterTime?.let { Instant.ofEpochMilli(it).plusMillis(1) } ?: earliest
        val sampleStart = maxOf(earliest, firstSample)
        val lookback =
            maxOf(sampleStart, Instant.ofEpochMilli(intervals.minOf { it.startedAt }))
                .minus(1, ChronoUnit.DAYS)
        val recordStart = maxOf(earliest, sampleStart.minus(1, ChronoUnit.DAYS))
        val end =
            Instant.ofEpochMilli(
                intervals.maxOf { it.endedAt!! } + HEART_RATE_NEARBY_WINDOW_MILLIS + 1
            )

        fun finish(result: Result<Map<Long, T>>) {
            context.mainExecutor.execute { callback(result) }
        }
        fun readPage(token: Long? = null) {
            try {
                // Health Connect filters series by start time. A much older batch may contain
                // workout samples. Share one pass across all workouts in a history refresh.
                val request =
                    ReadRecordsRequestUsingFilters.Builder(HeartRateRecord::class.java)
                        .setTimeRangeFilter(
                            TimeInstantRangeFilter.Builder()
                                .setStartTime(recordStart)
                                .setEndTime(end)
                                .build()
                        )
                        .setPageSize(1000)
                        .apply {
                            if (token == null) setAscending(false) else setPageToken(token)
                        }
                        .build()
                manager.readRecords(
                    request,
                    executor,
                    object :
                        OutcomeReceiver<
                            ReadRecordsResponse<HeartRateRecord>,
                            HealthConnectException,
                        > {
                        override fun onResult(result: ReadRecordsResponse<HeartRateRecord>) {
                            result.records.forEach { record ->
                                val from = record.startTime.toEpochMilli()
                                val to = record.endTime.toEpochMilli()
                                samples.values.forEach { workout ->
                                    if (workout.overlaps(from, to)) {
                                        record.samples.forEach { sample ->
                                            if (!sample.time.isBefore(sampleStart)) {
                                                workout.add(sample)
                                            }
                                        }
                                    }
                                }
                            }
                            // Once each workout has readings, allow an extra day for batches
                            // spanning midnight without scanning years of unrelated data.
                            val covered =
                                result.records.any { it.startTime < lookback } &&
                                    samples.values.all { it.hasSamples }
                            if (result.nextPageToken == -1L || covered)
                                finish(Result.success(samples.mapValues { transform(it.value) }))
                            else readPage(result.nextPageToken)
                        }

                        override fun onError(error: HealthConnectException) {
                            finish(Result.failure(error))
                        }
                    },
                )
            } catch (error: RuntimeException) {
                finish(Result.failure(error))
            }
        }
        readPage()
    }
}

internal fun WorkoutHeartRateSamples.add(sample: HeartRateRecord.HeartRateSample) =
    add(sample.time.toEpochMilli(), sample.beatsPerMinute.toDouble())
