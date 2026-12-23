package lofit

import android.app.Activity
import android.widget.ArrayAdapter
import androidx.appcompat.app.AlertDialog
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

internal fun Activity.showHeartRateData(
    workout: WorkoutSession,
    data: AppData,
    reader: HealthConnectHeartRateReader,
    sensorSamples: List<HeartRateReading>? = null,
) {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(workout.startedAt).atZone(zone).toLocalDate()
    val maximum = heartRateMaximum(day, data.birthDate, data.biologicalGender)
    fun rate(bpm: Int): String {
        val number = maximum?.let { heartRateZone(bpm, it) } ?: 0
        return if (number > 0) "$bpm bpm · Zone $number" else "$bpm bpm"
    }

    fun savedRows() = buildList {
        workout.averageHeartRateBpm?.let { add("Saved average · ${it.roundToInt()} bpm") }
        workout.heartRateMillisByBpm.toSortedMap().forEach { (bpm, millis) ->
            add("${formatWorkoutTime(millis / 1000)} · ${rate(bpm)}")
        }
    }
    val localSamples = sensorSamples ?: demoHeartRateSamples(workout)?.workoutReadings()
    val canRead =
        workout.demoLabel?.startsWith("demo-") != true &&
            data.bodyMetricsEnabled == true &&
            reader.canReadHeartRate
    val initial =
        when {
            localSamples != null -> emptyList()
            canRead -> listOf("Reading Health Connect…")
            else -> savedRows().ifEmpty { listOf("No saved heart rate data") }
        }

    fun adapter(rows: List<String>) =
        object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, rows) {
            override fun areAllItemsEnabled() = false

            override fun isEnabled(position: Int) = false
        }

    val dialog =
        AlertDialog.Builder(this)
            .setTitle("Heart rate data")
            .setAdapter(adapter(initial), null)
            .setPositiveButton("Close", null)
            .show()

    fun showReadings(samples: List<HeartRateReading>) {
        val time = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(zone)
        // Format only visible rows, even for workouts sampled every second.
        val readings =
            object : AbstractList<String>() {
                override val size = samples.size

                override fun get(index: Int): String {
                    val sample = samples[index]
                    return "${time.format(Instant.ofEpochMilli(sample.time))} · ${rate(sample.bpm)}"
                }
            }
        dialog.listView.adapter = adapter(readings)
    }

    if (localSamples != null) showReadings(localSamples)
    else if (canRead)
        reader.readWorkoutSamples(workout) { result ->
            if (
                !dialog.isShowing ||
                    isDestroyed ||
                    isFinishing ||
                    !data.debugMode ||
                    data.bodyMetricsEnabled != true
            )
                return@readWorkoutSamples
            val samples = result.getOrNull()
            if (samples.isNullOrEmpty()) {
                val status =
                    if (result.isFailure) "Health Connect unavailable"
                    else "No Health Connect readings during workout"
                dialog.listView.adapter = adapter(listOf(status) + savedRows())
            } else showReadings(samples)
        }
}
