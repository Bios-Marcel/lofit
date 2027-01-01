package lofit

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class BodyCompositionTest {
    private val date = LocalDate.of(2026, 6, 1)
    private val waist =
        BodyMeasurement(bodyPart = BodyPart.WAIST, centimeters = 90.0, measuredAt = 0)
    private val hips =
        BodyMeasurement(bodyPart = BodyPart.HIPS, centimeters = 100.0, measuredAt = 0)

    private fun history(vararg parts: BodyMeasurement) =
        CircumferenceHistory(parts.toList(), ZoneOffset.UTC)

    private fun profile(male: Boolean, years: Long, cm: Double) =
        AppData(
            exercises = mutableListOf(),
            biologicalGender = if (male) BiologicalGender.MALE else BiologicalGender.FEMALE,
            birthDate = date.minusYears(years),
            heightCm = cm,
        )

    @Test
    fun maleEstimatesUseUnroundedLeanMass() {
        val result = profile(true, 35, 180.0).weightEstimates(80.0, 500, date)!!
        assertEquals(1790.86f, result.basalCalories, .001f)
        assertEquals(11.54977f, result.visceralFatRating!!, .0001f)
        with(result.composition!!) {
            assertEquals(61.87692f, leanKg, .0001f)
            assertEquals(22.65385f, fatPercent, .0001f)
            assertEquals(56.46269f, waterPercent, .0001f)
            assertEquals(15.0825f, proteinPercent, .0001f)
            assertEquals(3.11144f, boneKg, .0001f)
        }
        assertNull(result.skeletalMuscleKg)
    }

    @Test
    fun femaleCorrectionFeedsAllDependentMetrics() {
        val result = profile(false, 28, 165.0).weightEstimates(60.0, 600, date)!!
        assertEquals(1375.68f, result.basalCalories, .001f)
        assertEquals(4.705f, result.visceralFatRating!!, .0001f)
        with(result.composition!!) {
            assertEquals(42.4106f, leanKg, .0001f)
            assertEquals(29.31567f, fatPercent, .0001f)
            assertEquals(51.59956f, waterPercent, .0001f)
            assertEquals(13.78344f, proteinPercent, .0001f)
            assertEquals(1.84185f, boneKg, .0001f)
        }
        assertNull(result.skeletalMuscleKg)
    }

    @Test
    fun skeletalMuscleUsesAlGindanTableThreeEvenWithoutImpedance() {
        val tape = history(waist, hips)
        val man = profile(true, 35, 180.0)
        for (ohms in listOf(null, 500, 700)) {
            val result = man.weightEstimates(80.0, ohms, date, tape)!!
            assertEquals(31.4325, result.skeletalMuscleKg!!, .00001)
        }
        man.heightCm = null
        assertEquals(
            31.4325,
            man.weightEstimates(80.0, null, date, tape)!!.skeletalMuscleKg!!,
            .00001,
        )
        assertNull(man.weightEstimates(80.0, 500, date, history(hips))!!.skeletalMuscleKg)
        assertNull(man.weightEstimates(80.0, 500, date, history(waist))!!.skeletalMuscleKg)

        val woman = profile(false, 28, 165.0)
        val hipOnly = history(hips.copy(centimeters = 95.0))
        assertEquals(
            19.9598,
            woman.weightEstimates(60.0, null, date, hipOnly)!!.skeletalMuscleKg!!,
            .00001,
        )
        woman.heightCm = null
        assertNull(woman.weightEstimates(60.0, 600, date, hipOnly)!!.skeletalMuscleKg)
    }

    @Test
    fun muscleEstimateSkipsUnsupportedAgesAndImpossibleResults() {
        val tape = history(waist, hips)
        val adult = profile(true, 18, 180.0)
        assertNotNull(adult.weightEstimates(80.0, 500, date, tape)!!.skeletalMuscleKg)
        assertNull(adult.weightEstimates(80.0, 500, date.minusDays(1), tape)!!.skeletalMuscleKg)
        assertNull(adult.weightEstimates(80.0, 500, date.plusYears(66), tape)!!.skeletalMuscleKg)
        assertNull(adult.weightEstimates(20.0, 500, date, tape)!!.skeletalMuscleKg)
    }

    @Test
    fun invalidCircumferencesAndNearTotalMusclePredictionsAreOmitted() {
        val data = profile(true, 28, 172.0)
        val tape = history(waist.copy(centimeters = 80.4), hips.copy(centimeters = 1.0))
        val estimates = data.weightEstimates(66.9, 470, date, tape)!!
        assertNull(estimates.skeletalMuscleKg)
        assertNotNull(estimates.composition)
        assertNull(
            profile(false, 28, 172.0).weightEstimates(66.9, null, date, tape)!!.skeletalMuscleKg
        )
        val inconsistent = history(waist, hips.copy(centimeters = 32.0))
        assertNull(data.weightEstimates(66.9, null, date, inconsistent)!!.skeletalMuscleKg)

        val arm =
            BodyMeasurement(
                bodyPart = BodyPart.UPPER_ARM,
                side = Side.LEFT,
                centimeters = 32.0,
                measuredAt = 0,
            )
        val badSide = arm.copy(side = Side.RIGHT, centimeters = 1.0)
        val paired = history(waist, hips, arm, badSide)
        assertNull(
            data.weightEstimates(66.9, null, date, paired, MuscleModel.ARM)!!.skeletalMuscleKg
        )
        assertNotNull(data.weightEstimates(66.9, null, date, paired)!!.skeletalMuscleKg)
    }

    @Test
    fun limbModelsUseOnlyMatchingMeasurementsAndAverageSameDaySides() {
        val left =
            BodyMeasurement(
                bodyPart = BodyPart.UPPER_ARM,
                side = Side.LEFT,
                centimeters = 32.0,
                measuredAt = 0,
            )
        val right = left.copy(side = Side.RIGHT, centimeters = 34.0)
        val calf = left.copy(bodyPart = BodyPart.CALF, centimeters = 38.0)
        val thigh = left.copy(bodyPart = BodyPart.THIGH, centimeters = 52.0)
        val tape = history(waist, hips, left, right, calf, thigh)
        val man = profile(true, 35, 180.0)
        fun estimate(model: MuscleModel, inputs: CircumferenceHistory = tape) =
            man.weightEstimates(80.0, 500, date, inputs, model)!!.skeletalMuscleKg
        assertEquals(31.348, estimate(MuscleModel.ARM)!!, .00001)
        assertEquals(32.276, estimate(MuscleModel.ARM_CALF)!!, .00001)
        assertNull(estimate(MuscleModel.LEG))
        assertNull(estimate(MuscleModel.ARM_CALF, history(waist, hips, left)))
        assertNull(estimate(MuscleModel.ARM, history(hips, left, calf)))
        val woman = profile(false, 28, 165.0)
        val legs = history(hips.copy(centimeters = 95.0), thigh)
        assertEquals(
            19.6654,
            woman.weightEstimates(60.0, null, date, legs, MuscleModel.LEG)!!.skeletalMuscleKg!!,
            .00001,
        )
        assertNull(
            woman.weightEstimates(60.0, null, date, tape, MuscleModel.ARM)!!.skeletalMuscleKg
        )
    }

    @Test
    fun usesAgeAtWeighInAndOnlyAvailableInputs() {
        val data = profile(true, 30, 180.0)
        val birthday = data.weightEstimates(70.0, null, date)!!
        assertNull(birthday.composition)
        assertEquals(8.41f, birthday.visceralFatRating!!, .0001f)
        assertEquals(1676.14f, birthday.basalCalories, .001f)
        assertEquals(
            1746.19f,
            data.weightEstimates(70.0, null, date.minusDays(1))!!.basalCalories,
            .001f,
        )
        assertEquals(
            10.50187f,
            profile(false, 50, 160.0).weightEstimates(80.0, 550, date)!!.visceralFatRating!!,
            .0001f,
        )
        data.heightCm = null
        assertEquals(
            WeightEstimates(birthday.basalCalories, null, null),
            data.weightEstimates(70.0, 500, date),
        )
        assertNull(data.weightEstimates(70.0, 500, date.minusYears(31)))
        data.birthDate = null
        assertNull(data.weightEstimates(70.0, 500, date))
        assertEquals(178.5, parseHeightCm("178,5"))
        assertNull(parseHeightCm("0"))
    }

    @Test
    fun leanAndFatLimitsAreAppliedBeforeDependentEstimates() {
        val result = profile(true, 30, 190.0).weightEstimates(45.0, 500, date)!!.composition!!
        assertEquals(44.1f, result.leanKg, .0001f)
        assertEquals(5f, result.fatPercent, 0f)
        assertEquals(69.35f, result.waterPercent, .0001f)
    }
}
