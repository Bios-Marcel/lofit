package lofit

import org.junit.Assert.*
import org.junit.Test

class CableExerciseTest {
    private val catalog = ExerciseCatalog.exercises()
    private val terms = catalog.associate { it.id to exerciseSearchTerms(it) }

    private fun matches(query: String) = catalog.searchExercises(query, terms, emptyMap())

    @Test
    fun cableMovementsUseWeightedRepsAndTrackSidesWhenNeeded() {
        fun check(slug: String, asymmetric: Boolean) {
            val exercise = catalog.single { it.id == catalogId(slug) }
            assertEquals(slug, ExerciseType.REPETITIONS, exercise.type)
            assertTrue(slug, exercise.weighted)
            assertFalse(slug, exercise.id in ExerciseCatalog.bodyweightLoadIds)
            assertEquals(slug, asymmetric, exercise.asymmetric)
            assertTrue(slug, MuscleTargets(exercise).primary.isNotEmpty())
        }

        listOf(
                "seated-cable-row",
                "cable-lat-pulldown",
                "straight-arm-cable-pulldown",
                "cable-biceps-curl",
                "cable-rope-triceps-pushdown",
                "cable-lateral-raise",
            )
            .forEach { check(it, asymmetric = false) }

        listOf(
                "one-arm-cable-row",
                "one-arm-straight-arm-cable-pulldown",
                "one-arm-cable-biceps-curl",
                "one-arm-bayesian-cable-curl",
                "one-arm-cable-hammer-curl",
                "one-arm-cable-overhead-triceps-extension",
                "one-arm-cable-triceps-kickback",
                "one-arm-cable-lateral-raise",
                "one-arm-cable-front-raise",
                "one-arm-cable-rear-delt-fly",
                "one-arm-cable-shoulder-press",
                "one-arm-cable-chest-press",
                "one-arm-cable-fly",
                "cable-hip-abduction",
                "high-to-low-cable-woodchop",
                "low-to-high-cable-woodchop",
            )
            .forEach { check(it, asymmetric = true) }
    }

    @Test
    fun oneArmAndSingleArmFindTheSameCableExercises() {
        val oneArm = matches("one arm cable")
        for (alias in listOf("one-arm", "single arm", "single-arm")) {
            assertEquals(oneArm.toSet(), matches("cable $alias").toSet())
        }
        assertTrue(oneArm.all { it.asymmetric })
        assertTrue(oneArm.any { it.id == catalogId("one-arm-cable-row") })
        assertTrue(oneArm.any { it.id == catalogId("one-arm-lat-pulldown") })
        assertTrue(oneArm.any { it.id == catalogId("kneeling-single-arm-high-pulley-row") })
        assertEquals(
            catalogId("cable-one-arm-tricep-extension"),
            matches("single arm cable triceps pushdown").single().id,
        )
        assertEquals(
            catalogId("one-arm-cable-fly"),
            matches("one arm cable crossover").single().id,
        )
    }
}
