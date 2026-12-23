package lofit

import org.junit.Assert.assertEquals
import org.junit.Test

class MuscleWorkloadTest {
    private fun exercise(primary: String = "Chest", secondary: String = "Triceps") =
        Exercise(
            id = catalogId("test"),
            name = "Test",
            type = ExerciseType.REPETITIONS,
            asymmetric = false,
            primaryMuscle = primary,
            secondaryMuscles = secondary,
        )

    @Test
    fun primarySetsIncreaseInEightStepsAndCapAtFullSaturation() {
        (0..12).forEach { sets ->
            val workload = MuscleWorkload(listOf(exercise() to sets.toDouble()))
            assertEquals((sets / 8f).coerceAtMost(1f), workload.saturationFor(setOf("Chest")), 0f)
        }
    }

    @Test
    fun secondarySetsContributeOneQuarterAndNeverExceedQuarterSaturation() {
        (0..32).forEach { sets ->
            val workload = MuscleWorkload(listOf(exercise() to sets.toDouble()))
            assertEquals(
                (sets / 32f).coerceAtMost(0.25f),
                workload.saturationFor(setOf("Triceps")),
                0f,
            )
        }
    }

    @Test
    fun saturationDependsOnTotalSetsAcrossExercises() {
        val single = MuscleWorkload(listOf(exercise() to 8.0))
        val split = MuscleWorkload(List(4) { exercise() to 2.0 })
        listOf("Chest", "Triceps").forEach { group ->
            assertEquals(single.saturationFor(setOf(group)), split.saturationFor(setOf(group)), 0f)
        }
        assertEquals(
            0.25f,
            MuscleWorkload(List(32) { exercise() to 1.0 }).saturationFor(setOf("Triceps")),
            0f,
        )
        assertEquals(
            0f,
            MuscleWorkload(List(20) { exercise() to 0.0 }).saturationFor(setOf("Chest")),
            0f,
        )
    }

    @Test
    fun mixedWorkAddsPrimarySetsAndCappedSecondaryContribution() {
        val workload =
            MuscleWorkload(
                listOf(
                    exercise(primary = "Triceps", secondary = "") to 2.0,
                    exercise() to 100.0,
                )
            )
        assertEquals(0.5f, workload.saturationFor(setOf("Triceps")), 0f)
        assertEquals(
            1f,
            MuscleWorkload(
                    listOf(
                        exercise(primary = "Triceps") to 8.0,
                        exercise() to 100.0,
                    )
                )
                .saturationFor(setOf("Triceps")),
            0f,
        )
    }

    @Test
    fun sharedRegionsCombineWorkWithoutCountingSameSetTwice() {
        val shoulders = setOf("Shoulders", "Front deltoids", "Lateral deltoids")
        val workload =
            MuscleWorkload(
                listOf(
                    exercise(
                        primary = "Shoulders",
                        secondary = "Front deltoids, Lateral deltoids",
                    ) to 2.0,
                    exercise(primary = "Front deltoids", secondary = "Shoulders") to 2.0,
                    exercise(secondary = "Shoulders, Front deltoids, Lateral deltoids") to 4.0,
                )
            )
        assertEquals(0.625f, workload.saturationFor(shoulders), 0f)
    }

    @Test
    fun normalizesAliasesAndIgnoresUnknownAndUnusedGroups() {
        val workload =
            MuscleWorkload(
                listOf(
                    exercise(
                        primary = " front delts ",
                        secondary = "REAR DELTS, rear delts, —, unknown",
                    ) to 4.0
                )
            )
        assertEquals(0.5f, workload.saturationFor(setOf("Front deltoids")), 0f)
        assertEquals(0.125f, workload.saturationFor(setOf("rear delts")), 0f)
        assertEquals(0f, workload.saturationFor(setOf("Biceps")), 0f)
        assertEquals(0f, workload.saturationFor(setOf("unknown")), 0f)
        assertEquals(0f, workload.saturationFor(emptySet()), 0f)
    }

    @Test
    fun targetSharesWeightSetsAndDeduplicateSecondaryRegions() {
        val workload =
            MuscleWorkload(
                listOf(
                    exercise(primary = "Chest", secondary = "Triceps, Biceps, Front delts") to 8.0,
                    exercise(primary = "Quadriceps", secondary = "Glutes, Hamstrings") to 4.0,
                    exercise(primary = "Lats", secondary = "") to 4.0,
                    exercise(primary = "Biceps", secondary = "") to 0.0,
                )
            )
        assertEquals(
            linkedMapOf("Legs" to 20, "Arms" to 10, "Shoulders" to 10, "Back" to 20, "Chest" to 40),
            workload.targetPercentages(),
        )
    }

    @Test
    fun targetSharesDoNotCapAtEightSetsAndRoundToOneHundred() {
        val workload =
            MuscleWorkload(
                listOf(
                    exercise(primary = "Chest", secondary = "") to 16.0,
                    exercise(primary = "Quadriceps", secondary = "") to 8.0,
                    exercise(primary = "Lats", secondary = "") to 8.0,
                )
            )
        assertEquals(listOf(25, 0, 0, 25, 50), workload.targetPercentages().values.toList())
        val thirds =
            MuscleWorkload(
                    listOf(
                        exercise(primary = "Chest", secondary = "") to 1.0,
                        exercise(primary = "Quadriceps", secondary = "") to 1.0,
                        exercise(primary = "Lats", secondary = "") to 1.0,
                    )
                )
                .targetPercentages()
        assertEquals(100, thirds.values.sum())
        assertEquals(listOf(34, 0, 0, 33, 33), thirds.values.toList())
    }

    @Test
    fun emptyOrUnmappedTargetingHasZeroShares() {
        listOf(
                emptyList(),
                listOf(exercise(primary = "Core", secondary = "Neck") to 8.0),
                listOf(exercise() to -1.0),
            )
            .forEach { exercises ->
                assertEquals(
                    listOf(0, 0, 0, 0, 0),
                    MuscleWorkload(exercises).targetPercentages().values.toList(),
                )
            }
    }

    @Test
    fun cossackCreditsBothPrimariesAndCountsLegsOnce() {
        val cossack = DefaultData.exercises().single { it.id == catalogId("cossack-squat") }
        val workload = MuscleWorkload(listOf(cossack to 4.0))
        assertEquals(setOf("Quadriceps", "Adductors"), MuscleTargets(cossack).primary)
        assertEquals(
            setOf("Glutes", "Hamstrings"),
            MuscleGroups.knownGroups(cossack.secondaryMuscles),
        )
        for (muscle in listOf("Quadriceps", "Adductors")) {
            assertEquals(0.375f, workload.saturationFor(setOf(muscle)), 0f)
        }
        assertEquals(0.125f, workload.saturationFor(setOf("Glutes")), 0f)
        assertEquals(3.0, workload.regionSetCredits().getValue("Legs"), 0.0)
    }

    @Test
    fun catalogUsesSharedCreditOnlyForTheReviewedBenchVariation() {
        val catalog = DefaultData.exercises().associateBy { it.id }
        fun credit(id: String, muscle: String) =
            MuscleWorkload(listOf(catalog.getValue(catalogId(id)) to 8.0))
                .saturationFor(setOf(muscle))

        for (id in listOf("bench-press", "barbell-bench-press-medium-grip")) {
            assertEquals(1f, credit(id, "Chest"), 0f)
            assertEquals(0.25f, credit(id, "Triceps"), 0f)
        }
        assertEquals(0.25f, credit("bench-press", "Front deltoids"), 0f)
        assertEquals(0.75f, credit("close-grip-barbell-bench-press", "Chest"), 0f)
        assertEquals(0.75f, credit("close-grip-barbell-bench-press", "Triceps"), 0f)
    }

    @Test
    fun multiplePrimariesGetThreeQuartersEachAcrossRegionsAndSharedPaths() {
        val press = exercise("Chest, Front delts, Lateral deltoids", "Triceps, Chest")
        val workload = MuscleWorkload(listOf(press to 4.0))
        assertEquals(0.375f, workload.saturationFor(setOf("Chest")), 0f)
        assertEquals(
            0.375f,
            workload.saturationFor(setOf("Front deltoids", "Lateral deltoids")),
            0f,
        )
        assertEquals(0.125f, workload.saturationFor(setOf("Triceps")), 0f)
        assertEquals(43, workload.targetPercentages().getValue("Chest"))
        assertEquals(43, workload.regionPercentages().getValue("Shoulders"))
        assertEquals(14, workload.regionPercentages().getValue("Arms"))
        val duplicate = exercise("Front delts, front deltoids", "Front deltoids")
        assertEquals(
            0.5f,
            MuscleWorkload(listOf(duplicate to 4.0)).saturationFor(setOf("Front delts")),
            0f,
        )
    }
}
