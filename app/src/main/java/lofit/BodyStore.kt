package lofit

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase

// Include standalone Health weigh-ins in Insights and latest weight without copying into workouts.
private const val ALL_WEIGHTS =
    """
    SELECT id, time, kilograms FROM body_weights
    UNION ALL
    SELECT id, measured_at AS time, value / 100.0 AS kilograms
    FROM health_measurements WHERE metric = 'WEIGHT'
"""

internal class BodyStore(context: Context) : LofitDatabase(context) {
    fun latestWeight(): BodyWeightMeasurement? =
        readableDatabase
            .rawQuery(
                "SELECT time, kilograms FROM ($ALL_WEIGHTS) ORDER BY time DESC, id DESC LIMIT 1",
                null,
            )
            .use {
                if (it.moveToFirst()) BodyWeightMeasurement(it.getLong(0), it.getDouble(1))
                else null
            }

    fun saveWeight(workoutId: Long, reading: BodyWeightMeasurement) {
        writableDatabase.writeData { saveBodyWeight(workoutId, reading) }
    }

    fun weightsBetween(start: Long, endExclusive: Long): List<BodyWeightMeasurement> =
        readableDatabase
            .rawQuery(
                "SELECT time, kilograms FROM ($ALL_WEIGHTS) WHERE time >= ? AND time < ? ORDER BY time, id",
                arrayOf(start.toString(), endExclusive.toString()),
            )
            .use { rows ->
                buildList {
                    while (rows.moveToNext()) add(
                        BodyWeightMeasurement(rows.getLong(0), rows.getDouble(1))
                    )
                }
            }

    fun healthMeasurements(): List<HealthMeasurement> =
        readableDatabase
            .rawQuery(
                "SELECT id, measured_at, metric, value, impedance_ohms, diastolic FROM health_measurements ORDER BY measured_at DESC, id DESC",
                null,
            )
            .use { rows ->
                buildList {
                    while (rows.moveToNext()) {
                        add(
                            HealthMeasurement(
                                id = rows.getLong(0),
                                measuredAt = rows.getLong(1),
                                metric = HealthMetric.valueOf(rows.getString(2)),
                                value = rows.getInt(3),
                                impedanceOhms = if (rows.isNull(4)) null else rows.getInt(4),
                                diastolic = if (rows.isNull(5)) null else rows.getInt(5),
                            )
                        )
                    }
                }
            }

    fun saveHealthMeasurements(readings: List<HealthMeasurement>) {
        require(readings.all { it.complete }) {
            "Enter both blood pressure values with systolic higher than diastolic"
        }
        writableDatabase.writeData {
            for (reading in readings) saveHealthMeasurement(reading)
        }
    }

    fun deleteHealthMeasurement(id: Long) {
        writableDatabase.delete("health_measurements", "id = ?", arrayOf(id.toString()))
    }

    fun measurements(): List<BodyMeasurement> =
        readableDatabase
            .rawQuery(
                "SELECT id, body_part, side, centimeters, measured_at FROM body_measurements ORDER BY rowid",
                null,
            )
            .use { rows ->
                buildList {
                    while (rows.moveToNext()) {
                        add(
                            BodyMeasurement(
                                id = rows.getLong(0),
                                bodyPart = BodyPart.valueOf(rows.getString(1)),
                                side = Side.valueOf(rows.getString(2)),
                                centimeters = rows.getDouble(3),
                                measuredAt = rows.getLong(4),
                            )
                        )
                    }
                }
            }

    fun saveMeasurements(measurements: List<BodyMeasurement>) {
        writableDatabase.writeData {
            for (measurement in measurements) {
                insertOrThrow("body_measurements", null, measurement.values())
            }
        }
    }

    fun updateMeasurement(measurement: BodyMeasurement) {
        writableDatabase.updateById("body_measurements", measurement.id, measurement.values())
    }

    fun deleteMeasurement(id: Long) {
        writableDatabase.execSQL("DELETE FROM body_measurements WHERE id = ?", arrayOf(id))
    }
}

internal fun SQLiteDatabase.saveHealthMeasurement(reading: HealthMeasurement) {
    val values =
        ContentValues().apply {
            put("id", reading.id)
            put("measured_at", reading.measuredAt)
            put("metric", reading.metric.name)
            put("value", reading.value)
            put("impedance_ohms", reading.impedanceOhms)
            put("diastolic", reading.diastolic)
        }
    replaceOrThrow("health_measurements", null, values)
}

internal fun SQLiteDatabase.clearBodyData() {
    delete("body_weights", null, null)
    delete("body_measurements", null, null)
    delete("health_measurements", null, null)
}

internal fun SQLiteDatabase.saveBodyWeight(workoutId: Long, reading: BodyWeightMeasurement) {
    val rowId =
        insertWithOnConflict(
            "body_weights",
            null,
            reading.values().apply { put("workout_id", workoutId) },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    check(rowId != -1L) { "Could not save body weight" }
}

internal fun SQLiteDatabase.importBodyData(
    workouts: List<WorkoutSession>,
    cached: BodyWeightMeasurement?,
    measurements: List<BodyMeasurement>,
) {
    for (workout in workouts) {
        val weight = workout.bodyWeightKg?.takeIf { it.isFinite() && it > 0 } ?: continue
        insertWithOnConflict(
            "body_weights",
            null,
            BodyWeightMeasurement(workout.startedAt, weight).values().apply {
                put("workout_id", workout.id)
            },
            SQLiteDatabase.CONFLICT_IGNORE,
        )
    }
    // LEGACY: The cache may outlive its workout or predate an adjustment to its start.
    if (cached != null) {
        execSQL(
            """
            INSERT INTO body_weights (time, kilograms)
            SELECT ?, ?
            WHERE NOT EXISTS (SELECT 1 FROM body_weights WHERE time = ? AND kilograms = ?)
            """
                .trimIndent(),
            arrayOf<Any>(cached.time, cached.kilograms, cached.time, cached.kilograms),
        )
    }
    for (measurement in measurements) {
        insertWithOnConflict(
            "body_measurements",
            null,
            measurement.values(),
            SQLiteDatabase.CONFLICT_IGNORE,
        )
    }
}

private fun BodyWeightMeasurement.values() =
    ContentValues().apply {
        put("time", time)
        put("kilograms", kilograms)
    }

private fun BodyMeasurement.values() =
    ContentValues().apply {
        put("id", id)
        put("body_part", bodyPart.name)
        put("side", side.name)
        put("centimeters", centimeters)
        put("measured_at", measuredAt)
    }
