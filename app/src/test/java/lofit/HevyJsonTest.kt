package lofit

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HevyJsonTest {
    private val session =
        WorkoutSession(name = "Press \"A\"\n🏋", startedAt = 1000, completedAt = 2000)

    private fun payload(externalId: String?, movement: Exercise, set: LoggedSet): JSONObject {
        val template = HevyTemplate("template", movement.name, HevyExerciseMapping.type(movement))
        val json =
            hevyWorkoutJson(session, externalId) {
                objectValue {
                    key("sets")
                        .hevySets(movement, listOf(set), template, privateApi = externalId != null)
                }
            }
        return JSONObject(json)
    }

    private fun JSONObject.firstSet() =
        getJSONArray("exercises").getJSONObject(0).getJSONArray("sets").getJSONObject(0)

    @Test
    fun privateWorkoutUsesEpochSecondsAndExplicitNulls() {
        val movement = Exercise(1, "Plank", ExerciseType.TIMED, false, "Core", "", weighted = false)
        val root =
            payload(
                "local-id",
                movement,
                LoggedSet(type = SetType.NORMAL, weightKg = 0.0, holdSeconds = 30),
            )
        assertFalse(root.getBoolean("share_to_strava"))
        val workout = root.getJSONObject("workout")
        assertEquals("local-id", workout.getString("workout_id"))
        assertEquals(session.name, workout.getString("title"))
        assertEquals(1, workout.getInt("start_time"))
        assertEquals(2, workout.getInt("end_time"))
        assertEquals(
            0,
            workout.getJSONObject("biometrics").getJSONArray("heart_rate_samples").length(),
        )
        val set = workout.firstSet()
        assertSame(JSONObject.NULL, set.get("weight_kg"))
        assertSame(JSONObject.NULL, set.get("reps"))
        assertEquals(30, set.getInt("duration_seconds"))
    }

    @Test
    fun publicWorkoutUsesIsoTimesAndOmitsUnusedFields() {
        val movement = Exercise(1, "Bench", ExerciseType.REPETITIONS, false, "Chest", "")
        val root =
            payload(null, movement, LoggedSet(type = SetType.NORMAL, weightKg = 42.5, reps = 8))
        assertFalse(root.has("share_to_strava"))
        val workout = root.getJSONObject("workout")
        assertFalse(workout.has("workout_id"))
        assertEquals("1970-01-01T00:00:01Z", workout.getString("start_time"))
        assertEquals("1970-01-01T00:00:02Z", workout.getString("end_time"))
        val set = workout.firstSet()
        assertEquals(42.5, set.getDouble("weight_kg"), 0.0)
        assertEquals(8, set.getInt("reps"))
        assertFalse(set.has("duration_seconds"))
        assertFalse(set.has("index"))
    }
}
