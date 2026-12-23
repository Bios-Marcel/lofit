package lofit

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HevyExerciseMappingTest {
    private fun exercise(
        id: String,
        name: String,
        type: ExerciseType = ExerciseType.REPETITIONS,
        weighted: Boolean = true,
    ) = Exercise(catalogId(id), name, type, false, "Other", "", weighted = weighted)

    private fun set(weight: Double = 0.0) =
        LoggedSet(type = SetType.NORMAL, weightKg = weight, reps = 8)

    private fun bundledTemplates(): List<HevyTemplate> {
        val text = File("src/main/assets/hevy_exercise_templates.json").readText()
        return Regex("""\{\s*"id": "([^"]+)",\s*"title": "([^"]+)",\s*"type": "([^"]+)"""")
            .findAll(text)
            .map { match ->
                HevyTemplate(
                    match.groupValues[1],
                    match.groupValues[2],
                    match.groupValues[3],
                )
            }
            .toList()
    }

    @Test
    fun staticMatchesExistInBundledCatalogAndKeepTheirMetrics() {
        val templates = bundledTemplates()
        assertTrue(templates.isNotEmpty())
        val exercises = ExerciseCatalog.exercises().associateBy { it.id }
        HevyExerciseMapping.defaultTemplateIds.forEach { (exerciseId, templateId) ->
            val exercise = requireNotNull(exercises[exerciseId])
            assertEquals(
                exerciseId.toString(),
                templateId,
                HevyExerciseMapping.find(
                        exercise,
                        listOf(
                            set(
                                if (
                                    exercise.weighted &&
                                        exercise.id !in ExerciseCatalog.bodyweightLoadIds
                                )
                                    10.0
                                else 0.0
                            )
                        ),
                        templates,
                    )
                    ?.id,
            )
        }
    }

    @Test
    fun singleLegCalfRaiseUsesBodyweightAndDumbbellTemplates() {
        val calfRaise =
            ExerciseCatalog.exercises().single { it.id == catalogId("single-leg-calf-raise") }
        val sets = listOf(set(), set(12.5))
        val templates = bundledTemplates()
        val matches =
            HevyExerciseMapping.setGroups(calfRaise, sets).map {
                requireNotNull(HevyExerciseMapping.find(calfRaise, it, templates))
            }
        assertEquals(listOf("238BA231", "5DA40761"), matches.map { it.id })
        assertNull(HevyExerciseMapping.weight(calfRaise, matches[0], sets[0]))
        assertEquals(12.5, HevyExerciseMapping.weight(calfRaise, matches[1], sets[1])!!, 0.0)
        assertNull(HevyExerciseMapping.find(calfRaise, listOf(set(-12.5)), templates))
    }

    @Test
    fun retiredChainExerciseKeepsItsTemplateForSavedWorkouts() {
        val bench =
            exercise("bench-press-with-chains", "Bench Press with Chains").copy(retired = true)
        val template = HevyTemplate("79D0BB3A", "Bench Press (Barbell)", "weight_reps")

        assertFalse(ExerciseCatalog.exercises().any { it.id == bench.id })
        assertEquals(template, HevyExerciseMapping.find(bench, listOf(set(60.0)), listOf(template)))
    }

    @Test
    fun staticMatchesChooseMovementAndEquipmentOverSimilarNames() {
        val templates =
            listOf(
                HevyTemplate("AC5A4C58", "Hack Squat", "weight_reps"),
                HevyTemplate("D04AC939", "Squat (Barbell)", "weight_reps"),
                HevyTemplate("C7973E0E", "Leg Press (Machine)", "weight_reps"),
            )
        val exercises = ExerciseCatalog.exercises().associateBy { it.id }
        assertEquals(
            "D04AC939",
            HevyExerciseMapping.find(
                    exercises.getValue(catalogId("barbell-squat")),
                    listOf(set(60.0)),
                    templates,
                )
                ?.id,
        )
        assertEquals(
            "C7973E0E",
            HevyExerciseMapping.find(
                    exercises.getValue(catalogId("leg-press")),
                    listOf(set(60.0)),
                    templates,
                )
                ?.id,
        )
    }

    @Test
    fun knownAliasMapsToCompatibleDefaultOnly() {
        val bench = exercise("bench-press", "Bench press")
        val templates =
            listOf(
                HevyTemplate("wrong", "Bench Press (Barbell)", "duration"),
                HevyTemplate("right", "Bench Press (Barbell)", "weight_reps"),
            )
        assertEquals("right", HevyExerciseMapping.find(bench, listOf(set(60.0)), templates)?.id)
    }

    @Test
    fun equipmentNamesMatchHevySuffixes() {
        val row = exercise("row", "Dumbbell Row")
        assertEquals(
            "row-id",
            HevyExerciseMapping.find(
                    row,
                    listOf(set(20.0)),
                    listOf(HevyTemplate("row-id", "Row (Dumbbell)", "weight_reps")),
                )
                ?.id,
        )
    }

    @Test
    fun newDefaultExercisesMapToHevyTemplates() {
        val templates =
            listOf(
                HevyTemplate("incline", "Incline Bench Press (Dumbbell)", "weight_reps"),
                HevyTemplate("cable", "Triceps Extension (Cable)", "weight_reps"),
            )
        val exercises = ExerciseCatalog.exercises()
        assertEquals(
            "incline",
            HevyExerciseMapping.find(
                    exercises.single { it.id == catalogId("incline-dumbbell-bench-press") },
                    listOf(set(20.0)),
                    templates,
                )
                ?.id,
        )
        assertEquals(
            "cable",
            HevyExerciseMapping.find(
                    exercises.single { it.id == catalogId("cable-tricep-extension") },
                    listOf(set(20.0)),
                    templates,
                )
                ?.id,
        )
    }

    @Test
    fun repsOnlyTemplateCannotLoseAddedWeight() {
        val pushUp = exercise("push-up", "Push-up")
        val templates = listOf(HevyTemplate("push", "Push Up", "reps_only"))
        assertEquals("push", HevyExerciseMapping.find(pushUp, listOf(set()), templates)?.id)
        assertNull(HevyExerciseMapping.find(pushUp, listOf(set(10.0)), templates))
    }

    @Test
    fun mixedLoadSetsKeepOrderAndUseSeparateHevyTemplates() {
        val pullUp = ExerciseCatalog.exercises().single { it.id == catalogId("pull-up") }
        val plain = HevyTemplate("1B2B1E7C", "Pull Up", "reps_only")
        val weighted = HevyTemplate("729237D1", "Pull Up (Weighted)", "bodyweight_reps")
        val assisted = HevyTemplate("2C37EC5E", "Pull Up (Assisted)", "bodyweight_assisted_reps")
        val templates = listOf(plain, weighted, assisted)
        val sets = listOf(set(), set(20.0), set(10.0), set(-15.5), set())
        val groups = HevyExerciseMapping.setGroups(pullUp, sets)

        assertEquals(sets, groups.flatten())
        assertEquals(
            listOf(plain, weighted, assisted, plain),
            groups.map { HevyExerciseMapping.find(pullUp, it, templates) },
        )
        assertNull(HevyExerciseMapping.weight(pullUp, plain, sets.first()))
        assertEquals(20.0, HevyExerciseMapping.weight(pullUp, weighted, sets[1])!!, 0.0)
        assertEquals(15.5, HevyExerciseMapping.weight(pullUp, assisted, sets[3])!!, 0.0)
        assertNull(HevyExerciseMapping.find(pullUp, groups[2], listOf(plain, weighted)))
    }

    @Test
    fun weightedPullUpAliasMatchesOlderTemplateLists() {
        val pullUp = ExerciseCatalog.exercises().single { it.id == catalogId("pull-up") }
        val template = HevyTemplate("older-id", "Pull Up (weighted)", "bodyweight_reps")
        assertEquals(
            template,
            HevyExerciseMapping.find(pullUp, listOf(set(20.0)), listOf(template)),
        )
    }

    @Test
    fun zeroLoadExercisesCanUseHevyUnweightedDefaults() {
        val crunch = exercise("crunch", "Crunch")
        val timed = exercise("plank", "Plank", ExerciseType.TIMED)
        assertEquals(
            "crunch-id",
            HevyExerciseMapping.find(
                    crunch,
                    listOf(set()),
                    listOf(HevyTemplate("crunch-id", "Crunch", "reps_only")),
                )
                ?.id,
        )
        assertNull(
            HevyExerciseMapping.find(
                crunch,
                listOf(set(10.0)),
                listOf(HevyTemplate("crunch-id", "Crunch", "reps_only")),
            )
        )
        assertEquals(
            "plank-id",
            HevyExerciseMapping.find(
                    timed,
                    listOf(set()),
                    listOf(HevyTemplate("plank-id", "Plank", "duration")),
                )
                ?.id,
        )
    }

    @Test
    fun unknownExerciseUsesMetricSpecificPlaceholder() {
        assertEquals(
            "Placeholder Timed",
            HevyExerciseMapping.placeholder(
                HevyExerciseMapping.type(exercise("hold", "Hold", ExerciseType.TIMED, false))
            ),
        )
        assertEquals(
            "Placeholder Weighted Timed",
            HevyExerciseMapping.placeholder(
                HevyExerciseMapping.type(exercise("hold", "Hold", ExerciseType.TIMED, true))
            ),
        )
        assertEquals(
            "Placeholder Weighted",
            HevyExerciseMapping.placeholder(HevyExerciseMapping.type(exercise("lift", "Lift"))),
        )
        assertEquals(
            "Placeholder Reps",
            HevyExerciseMapping.placeholder(
                HevyExerciseMapping.type(exercise("reps", "Reps", weighted = false))
            ),
        )
    }
}
