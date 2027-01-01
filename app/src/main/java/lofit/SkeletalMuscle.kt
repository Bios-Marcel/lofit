package lofit

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import lofit.BodyPart.CALF
import lofit.BodyPart.HIPS
import lofit.BodyPart.THIGH
import lofit.BodyPart.UPPER_ARM
import lofit.BodyPart.WAIST

internal class TapeReading(val day: LocalDate, readings: Collection<BodyMeasurement>) {
    // Broad unit and entry checks for the adult equations only. Check both sides
    // before averaging so one bad entry cannot be hidden by the other side.
    val invalid = readings.firstOrNull {
        when (it.bodyPart) {
            HIPS,
            WAIST -> it.centimeters !in 30.0..300.0
            else -> it.centimeters !in 5.0..150.0
        }
    }
    val centimeters = if (invalid == null) readings.map { it.centimeters }.average() else null
}

private val muscleSites = setOf(WAIST, HIPS, UPPER_ARM, CALF, THIGH)

internal class CircumferenceHistory(measurements: List<BodyMeasurement>, zone: ZoneId) {
    // Use the last entry per side on a local day. Average paired readings only when
    // both sides were taken that day, so a newer measurement never inherits an old side.
    private val byPart =
        measurements
            .filter { it.bodyPart in muscleSites }
            .groupBy { it.bodyPart }
            .mapValues { (_, entries) ->
                entries
                    .groupBy { Instant.ofEpochMilli(it.measuredAt).atZone(zone).toLocalDate() }
                    .mapValuesTo(TreeMap<LocalDate, TapeReading>()) { (day, rows) ->
                        val latest = rows.sortedBy { it.measuredAt }.associateBy { it.side }
                        TapeReading(day, latest.values)
                    }
            }

    fun latest(part: BodyPart, day: LocalDate): TapeReading? = byPart[part]?.floorEntry(day)?.value
}

internal val MUSCLE_AGE_RANGE = 18..83

// Al-Gindan et al., Am J Clin Nutr 2014, Table 3. Only PE1m and PE1w were selected
// for separate validation. Never mix models in a trend or substitute impedance for tape.
// https://doi.org/10.3945/ajcn.113.070466
internal enum class MuscleModel(override val label: String, override val description: String) :
    GraphSpan {
    STANDARD("Standard", "Standard muscle estimate"),
    ARM("With arm", "Muscle estimate with upper arm"),
    ARM_CALF("Arm + calf", "Muscle estimate with upper arm and calf"),
    LEG("With thigh", "Muscle estimate with thigh");

    fun parts(male: Boolean): List<BodyPart> =
        when (this) {
            STANDARD -> if (male) listOf(WAIST, HIPS) else listOf(HIPS)
            ARM -> listOf(WAIST, HIPS, UPPER_ARM)
            ARM_CALF -> listOf(HIPS, UPPER_ARM, CALF)
            LEG -> listOf(HIPS, THIGH)
        }

    fun estimate(
        kg: Double,
        years: Int,
        male: Boolean,
        heightCm: Double?,
        tape: CircumferenceHistory,
        day: LocalDate,
    ): Double? {
        if (years !in MUSCLE_AGE_RANGE || this !in options(male)) return null
        fun cm(part: BodyPart) = tape.latest(part, day)?.centimeters
        val hip = cm(HIPS) ?: return null
        val estimate =
            when (this) {
                STANDARD ->
                    if (male) {
                        val waist = cm(WAIST) ?: return null
                        39.5 + 0.665 * kg - 0.185 * waist - 0.418 * hip - 0.0805 * years
                    } else {
                        val height = heightCm ?: return null
                        2.89 + 0.255 * kg - 0.175 * hip - 0.0384 * years + 0.118 * height
                    }
                ARM -> {
                    val waist = cm(WAIST) ?: return null
                    val arm = cm(UPPER_ARM) ?: return null
                    val height = heightCm ?: return null
                    38.4 + 0.581 * kg -
                        0.194 * waist -
                        0.387 * hip -
                        0.0738 * years -
                        0.0222 * height + 0.279 * arm
                }
                ARM_CALF -> {
                    val arm = cm(UPPER_ARM) ?: return null
                    val calf = cm(CALF) ?: return null
                    val height = heightCm ?: return null
                    5.4 + 0.355 * kg - 0.406 * hip - 0.108 * years +
                        0.0998 * height +
                        0.410 * arm +
                        0.299 * calf
                }
                LEG -> {
                    val thigh = cm(THIGH) ?: return null
                    val height = heightCm ?: return null
                    -1.51 + 0.219 * kg - 0.217 * hip - 0.0252 * years +
                        0.136 * height +
                        0.133 * thigh
                }
            }
        // Suppress near-total body weight predictions from inconsistent inputs.
        // This is a display safeguard, not a population reference range.
        return estimate.takeIf { it > 0 && it < kg * 0.75 }
    }

    companion object {
        private val men = listOf(STANDARD, ARM, ARM_CALF)
        private val women = listOf(STANDARD, LEG)

        fun options(male: Boolean) = if (male) men else women
    }
}
