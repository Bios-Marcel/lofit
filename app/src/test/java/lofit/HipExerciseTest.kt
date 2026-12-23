package lofit

import org.junit.Assert.*
import org.junit.Test

class HipExerciseTest {
    private val catalog = ExerciseCatalog.exercises().associateBy { it.id }

    @Test
    fun hipExercisesTrackThePlannedMovementAndLoad() {
        fun check(
            id: String,
            muscle: String,
            timed: Boolean = false,
            weighted: Boolean = true,
            asymmetric: Boolean = true,
        ) {
            val exercise = catalog.getValue(catalogId(id))
            assertTrue(id, muscle in MuscleTargets(exercise).primary)
            assertEquals(id, timed, exercise.type.tracksDuration)
            assertEquals(id, asymmetric, exercise.asymmetric)
            assertEquals(id, weighted, exercise.weighted)
            assertEquals(id, weighted, catalogId(id) in ExerciseCatalog.bodyweightLoadIds)
            val unloaded =
                LoggedSet(
                    type = SetType.NORMAL,
                    weightKg = 0.0,
                    reps = if (timed) 0 else 8,
                    holdSeconds = if (timed) 20 else 0,
                )
            assertTrue(id, unloaded.isRecordEligible(exercise))
        }

        for (support in listOf("knee", "foot", "elevated")) {
            check("star-side-plank-$support", "Abductors", timed = true)
            check("star-hip-dip-$support", "Abductors")
        }
        for (support in listOf("knee", "ankle")) {
            check("copenhagen-$support", "Adductors", timed = true)
            check("copenhagen-adduction-$support", "Adductors")
        }
        check("side-lying-leg-raise", "Abductors")
        check("side-plank-leg-raise", "Abductors")
        check("kneeling-side-leg-lift", "Abductors")
        check("standing-hip-abduction", "Abductors")
        check("clamshell", "Abductors")
        check("hip-hike", "Abductors")
        check("lateral-step-down", "Abductors")
        check("standing-wall-press", "Abductors", timed = true, weighted = false)
        check("fire-hydrant", "Abductors", weighted = false)
        check("side-lying-inner-thigh-lift", "Adductors")
        check("lateral-lunge", "Adductors")
        check("sliding-lateral-lunge", "Adductors")
        check("adductor-squeeze", "Adductors", timed = true, weighted = false, asymmetric = false)
        check("adductor-bridge", "Adductors", weighted = false, asymmetric = false)
    }

    @Test
    fun searchesDistinguishHoldsRepetitionsAndOptionalLoads() {
        val exercises = catalog.values.toList()
        val terms = exercises.associate { it.id to exerciseSearchTerms(it) }
        fun ids(query: String) =
            exercises.searchExercises(query, terms, emptyMap()).map { it.id }.toSet()
        assertEquals(setOf(catalogId("copenhagen-knee")), ids("short lever copenhagen timed"))
        assertEquals(
            setOf(catalogId("copenhagen-adduction-ankle")),
            ids("long lever copenhagen repetitions"),
        )
        assertEquals(setOf(catalogId("star-hip-dip-elevated")), ids("star hip raises elevated"))
        assertEquals(
            setOf(catalogId("adductor-bridge"), catalogId("adductor-squeeze")),
            ids("bodyweight adductor squeeze"),
        )
        assertTrue(ids("weighted adductor squeeze").isEmpty())
        assertTrue(ids("weighted fire hydrant").isEmpty())
        assertEquals(ids("weighted copenhagen"), ids("bodyweight copenhagen"))
    }
}
