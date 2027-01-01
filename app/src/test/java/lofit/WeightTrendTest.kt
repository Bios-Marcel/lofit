package lofit

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class WeightTrendTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val day = LocalDate.of(2026, 3, 29)
    private val data =
        AppData(
            exercises = mutableListOf(),
            heightCm = 180.0,
            birthDate = day.minusYears(35),
        )
    private val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
    private val reading = HealthMeasurement(HealthMetric.WEIGHT, 8000, start, impedanceOhms = 500)
    private val waist =
        BodyMeasurement(bodyPart = BodyPart.WAIST, centimeters = 90.0, measuredAt = start - 1)
    private val hips =
        BodyMeasurement(bodyPart = BodyPart.HIPS, centimeters = 100.0, measuredAt = start)
    private val tape = CircumferenceHistory(listOf(waist, hips), zone)

    @Test
    fun customRangeIncludesTheWholeLocalDayAcrossClockChange() {
        val period =
            WeightTrendSelection()
                .apply {
                    range = WeightRange.CUSTOM
                    custom = day..day
                }
                .period(day, zone)!!
        val end = start + 23 * 3600000L
        val samples = listOf(end, start, end - 1, start - 1).map { reading.copy(measuredAt = it) }
        val points = WeightStatistic.FAT.points(samples, data, period, zone, tape)
        assertEquals(listOf(start, end - 1), points.map { it.measuredAt })
        assertEquals(22.65385, points.first().value, .0001)
    }

    @Test
    fun eachSeriesUsesOnlyItsInputsAndRecalculatesAfterProfileChanges() {
        val samples =
            listOf(
                reading,
                reading.copy(impedanceOhms = null),
                HealthMeasurement(HealthMetric.RESTING_HEART_RATE, 60, start),
            )
        fun values(stat: WeightStatistic) =
            stat.points(samples, data, null, zone, tape).map { it.value }
        assertEquals(listOf(80.0, 80.0), values(WeightStatistic.WEIGHT))
        assertEquals(listOf(500.0), values(WeightStatistic.IMPEDANCE))
        for (stat in WeightStatistic.entries) {
            val both =
                stat in
                    listOf(
                        WeightStatistic.WEIGHT,
                        WeightStatistic.BMR,
                        WeightStatistic.VISCERAL,
                        WeightStatistic.MUSCLE,
                    )
            assertEquals(stat.label, if (both) 2 else 1, values(stat).size)
        }
        val earlier = values(WeightStatistic.FAT)
        data.heightCm = 170.0
        assertNotEquals(earlier, values(WeightStatistic.FAT))
        data.birthDate = null
        assertTrue(values(WeightStatistic.FAT).isEmpty())
        assertTrue(values(WeightStatistic.MUSCLE).isEmpty())
        assertEquals(listOf(500.0), values(WeightStatistic.IMPEDANCE))
    }

    @Test
    fun limbTrendNeverFillsGapsWithStandardEstimatesOrOldOppositeSide() {
        val tomorrow = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val arm =
            BodyMeasurement(
                bodyPart = BodyPart.UPPER_ARM,
                side = Side.LEFT,
                centimeters = 32.0,
                measuredAt = tomorrow,
            )
        val right =
            arm.copy(side = Side.RIGHT, centimeters = 34.0, measuredAt = tomorrow + 86400000L)
        val measurements = CircumferenceHistory(listOf(waist, hips, arm, right), zone)
        val samples =
            listOf(
                reading,
                reading.copy(measuredAt = tomorrow),
                reading.copy(measuredAt = right.measuredAt),
            )
        val points =
            WeightStatistic.MUSCLE.points(samples, data, null, zone, measurements, MuscleModel.ARM)
        assertEquals(listOf(tomorrow, right.measuredAt), points.map { it.measuredAt })
        assertEquals(2 * .279, points.last().value - points.first().value, .00001)
    }

    @Test
    fun invalidGlutesInterruptEstimatesUntilNextValidEntry() {
        val tomorrow = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val history =
            listOf(
                reading.copy(measuredAt = start - 1),
                reading,
                reading.copy(measuredAt = tomorrow),
            )
        val measurements =
            CircumferenceHistory(
                listOf(
                    waist,
                    hips.copy(measuredAt = start - 1),
                    hips.copy(centimeters = 1.0),
                    hips.copy(measuredAt = tomorrow),
                ),
                zone,
            )
        val points = WeightStatistic.MUSCLE.points(history, data, null, zone, measurements)
        assertEquals(listOf(start - 1, tomorrow), points.map { it.measuredAt })
    }

    @Test
    fun muscleUsesLatestWaistAndGlutesIndependentlyThroughEachLocalDay() {
        val tomorrow = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val history =
            listOf(
                reading.copy(measuredAt = start - 1),
                reading,
                reading.copy(measuredAt = tomorrow),
            )
        val tape =
            CircumferenceHistory(
                listOf(
                    waist.copy(centimeters = 88.0, measuredAt = tomorrow),
                    hips.copy(measuredAt = tomorrow - 1),
                    waist,
                    hips.copy(centimeters = 97.0),
                ),
                zone,
            )
        val points = WeightStatistic.MUSCLE.points(history, data, null, zone, tape)
        assertEquals(listOf(start, tomorrow), points.map { it.measuredAt })
        assertEquals(31.4325, points.first().value, .00001)
        assertEquals(31.8025, points.last().value, .00001)
    }
}
