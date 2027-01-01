package lofit

import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal val HEIGHT_CM_RANGE = 30.0..300.0
internal val IMPEDANCE_OHMS_RANGE = 1..2999

internal fun parseHeightCm(text: String): Double? =
    parseBodyMeasurement(text)?.takeIf { it in HEIGHT_CM_RANGE }

internal data class WeightEstimates(
    val basalCalories: Float,
    val visceralFatRating: Float?,
    val composition: BodyComposition?,
    val skeletalMuscleKg: Double? = null,
)

internal data class BodyComposition(
    val leanKg: Float,
    val fatPercent: Float,
    val waterPercent: Float,
    val proteinPercent: Float,
    val boneKg: Float,
)

internal fun AppData.weightEstimates(
    kilograms: Double,
    impedanceOhms: Int?,
    measuredOn: LocalDate,
    circumferences: CircumferenceHistory? = null,
    muscleModel: MuscleModel = MuscleModel.STANDARD,
): WeightEstimates? {
    val birth = birthDate ?: return null
    if (birth > measuredOn || kilograms <= 0 || !kilograms.isFinite()) return null
    val years = ChronoUnit.YEARS.between(birth, measuredOn).toInt()
    val male = biologicalGender == BiologicalGender.MALE
    val kg = kilograms.toFloat()
    val bmr = basalEnergy(kg, years, male)
    val height = heightCm?.takeIf { it in HEIGHT_CM_RANGE }
    val cm = height?.toFloat()
    return WeightEstimates(
        basalCalories = bmr,
        visceralFatRating = cm?.let { visceralRating(kg, it, years, male) },
        composition =
            if (cm != null && impedanceOhms != null && impedanceOhms in IMPEDANCE_OHMS_RANGE)
                scaleComposition(kg, cm, years, male, impedanceOhms)
            else null,
        skeletalMuscleKg =
            circumferences?.let {
                muscleModel.estimate(kilograms, years, male, height, it, measuredOn)
            },
    )
}

// Independent implementation of the equations used by openScale (olie.xdev) and
// bodymiscale (dckiller51 and contributors). Keep intermediate precision until display.
// https://github.com/oliexdev/openScale/blob/master/android_app/app/src/main/java/com/health/openscale/core/bluetooth/libs/BodyMiScaleLib.kt
private fun scaleComposition(
    kg: Float,
    cm: Float,
    years: Int,
    male: Boolean,
    impedanceOhms: Int,
): BodyComposition {
    val regression =
        (cm * 9.058f / 100f) * (cm / 100f) + kg * .32f + 12.226f -
            impedanceOhms * .0068f -
            years * .0542f
    val lean = minOf(kg * .98f, if (male) regression else regression * .84f)
    val fat = ((kg - lean) / kg * 100f).coerceIn(if (male) 5f else 10f, 75f)
    val boneBase = lean * .05158f - if (male) .18016894f else .245691014f
    val adjusted = boneBase + if (boneBase > 2.2f) .1f else -.1f
    val bone = if (adjusted > (if (male) 5.2f else 5.1f)) 8f else maxOf(.5f, adjusted)
    return BodyComposition(
        leanKg = lean,
        fatPercent = fat,
        waterPercent = ((100f - fat) * .73f).coerceIn(35f, 73f),
        proteinPercent = (lean * .195f / kg * 100f).coerceIn(5f, 32f),
        boneKg = bone,
    )
}

// Schofield equations, kcal per day.
private fun basalEnergy(kg: Float, years: Int, male: Boolean): Float =
    when (years) {
        in 0..2 -> if (male) 59.512f * kg - 30.4f else 58.317f * kg - 31.1f
        in 3..9 -> if (male) 22.706f * kg + 504.3f else 20.315f * kg + 485.9f
        in 10..17 -> if (male) 17.686f * kg + 658.2f else 13.384f * kg + 692.6f
        in 18..29 -> if (male) 15.057f * kg + 692.2f else 14.818f * kg + 486.6f
        in 30..59 -> if (male) 11.472f * kg + 873.1f else 8.126f * kg + 845.6f
        else -> if (male) 11.711f * kg + 587.7f else 9.082f * kg + 658.5f
    }.coerceIn(500f, 5000f)

private fun visceralRating(kg: Float, cm: Float, years: Int, male: Boolean): Float {
    val ageTerm = years * if (male) .15f else .07f
    val rating =
        when {
            male && cm < kg * 1.6f + 63f ->
                ageTerm + (305f * kg / (cm * .0826f * cm - .4f * cm + 48f) - 2.9f)
            male -> ageTerm + (kg * (.765f - .0015f * cm) - .143f * cm) - 5f
            kg <= cm * .5f - 13f -> ageTerm + (kg * (.691f - .0024f * cm) - .027f * cm) - 10.5f
            else -> ageTerm + (500f * kg / (cm * 1.45f + cm * .1158f * cm - 120f) - 6f)
        }
    return rating.coerceIn(1f, 50f)
}
