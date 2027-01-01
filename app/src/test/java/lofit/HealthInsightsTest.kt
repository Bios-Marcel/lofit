package lofit

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class HealthInsightsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val end = LocalDate.of(2026, 3, 31)
    private val period = InsightsPeriod(InsightsRange.WEEK, end, zone)
    private val data = AppData(birthDate = end.minusYears(30), heightCm = 180.0)

    private fun time(ago: Long) = end.minusDays(ago).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun pulse(ago: Long, bpm: Int) =
        HealthMeasurement(HealthMetric.RESTING_HEART_RATE, bpm, time(ago))

    private fun pressure(ago: Long, upper: Int, lower: Int) =
        listOf(HealthMeasurement(HealthMetric.SYSTOLIC, upper, time(ago), diastolic = lower))

    private val weight = HealthMeasurement(HealthMetric.WEIGHT, 7000, time(0), impedanceOhms = 500)
    private val normal = pressure(0, 115, 65) + pulse(0, 60) + weight

    @Test
    fun fullSetUsesScaleEstimateAndEitherPressureNumberCanCapTheScore() {
        val best = period.health(data, normal).single()
        assertEquals(HealthLevel.EXCELLENT, best.level)
        assertEquals(
            data.weightEstimates(70.0, 500, end)!!.composition!!.fatPercent.toDouble(),
            best.fat!!,
            .001,
        )
        for (pair in listOf(pressure(0, 135, 65), pressure(0, 115, 85))) {
            val result = period.health(data, pair + pulse(0, 60) + weight).single()
            assertEquals(HealthLevel.POOR, result.level)
        }
        for (pair in listOf(pressure(0, 180, 90), pressure(0, 130, 120))) {
            val result = period.health(data, normal + normal + normal + pair).single()
            assertTrue(result.systolic!! < 135 && result.diastolic!! < 85)
            assertEquals(HealthLevel.WORST, result.level)
            assertTrue(result.severePressure)
        }
    }

    @Test
    fun missingImpedanceProfileOrPairedPressureLeavesAGap() {
        assertTrue(period.health(data, emptyList()).isEmpty())
        assertNull(
            period
                .health(data, normal.dropLast(1) + weight.copy(impedanceOhms = null))
                .single()
                .score
        )
        assertNull(period.health(data.copy(heightCm = null), normal).single().score)
        assertNull(period.health(data.copy(birthDate = null), normal).single().score)
        assertNull(period.health(data, normal.drop(1)).single().score)
        val singles =
            listOf(
                normal.first().copy(diastolic = null),
                HealthMeasurement(HealthMetric.DIASTOLIC, 70, time(0)),
            )
        assertNull(period.health(data, normal.drop(1) + singles).single().score)
        val mixed =
            period.health(data, normal + singles + singles.last().copy(value = 120)).single()
        assertEquals(115.0, mixed.systolic!!, .001)
        assertEquals(65.0, mixed.diastolic!!, .001)
        assertTrue(mixed.severePressure)
        assertNull(period.health(data, pressure(0, 70, 90) + pulse(0, 60) + weight).single().score)
    }

    @Test
    fun rollingWeekWeightsDaysEquallyAndCustomRangeRetainsContextThroughDst() {
        val readings =
            normal +
                pulse(6, 70) +
                pulse(6, 90) +
                pulse(7, 45) +
                pressure(7, 200, 125) +
                pulse(-1, 150)
        val history = period.health(data, readings.reversed())
        assertEquals(listOf(period.start, end), history.map { it.date })
        assertNull(history.first().score)
        assertFalse(history.last().severePressure)
        assertEquals(70.0, history.last().pulse!!, .001)
        assertEquals(history.last(), InsightsPeriod(end, end, zone).health(data, readings).single())
    }

    @Test
    fun bodyFatFallsBackToTheLatestValidReadingEvenBeforeTheBaseline() {
        val last = weight.copy(measuredAt = time(90) + 3600000)
        val readings =
            pressure(0, 115, 65) +
                pulse(0, 60) +
                last +
                weight.copy(measuredAt = time(90), value = 8000) +
                weight.copy(measuredAt = time(1), impedanceOhms = null) +
                weight.copy(measuredAt = time(-1), value = 9000)
        val snapshot = period.health(data, readings).single()
        val date = end.minusDays(90)
        assertEquals(date, snapshot.fatFallbackDate)
        assertEquals(
            data.weightEstimates(70.0, 500, date)!!.composition!!.fatPercent.toDouble(),
            snapshot.fat!!,
            .001,
        )
        assertNotNull(snapshot.level)
        assertNull(period.health(data.copy(heightCm = null), readings).single().fat)
    }

    @Test
    fun bodyFatFallbackUsesTheLastReadingBeforeEachPointRegardlessOfChartRange() {
        val readings =
            normal +
                pulse(1, 60) +
                pressure(1, 115, 65) +
                weight.copy(measuredAt = time(13), value = 8000) +
                weight.copy(measuredAt = time(13) + 3600000, value = 7500) +
                weight.copy(measuredAt = time(40))
        val yesterday = period.health(data, readings).first()
        val date = end.minusDays(13)
        assertEquals(date, yesterday.fatFallbackDate)
        assertEquals(
            data.weightEstimates(75.0, 500, date)!!.composition!!.fatPercent.toDouble(),
            yesterday.fat!!,
            .001,
        )
        val month = InsightsPeriod(InsightsRange.FOUR_WEEKS, end, zone)
        assertEquals(
            yesterday,
            month.health(data, readings.reversed()).first { it.date == yesterday.date },
        )
    }

    @Test
    fun bodyFatUsesOnlyPastReadingsAndResumesWeeklyAverages() {
        val earlier = weight.copy(measuredAt = time(6), value = 8000)
        val history =
            period.health(
                data,
                normal + earlier + weight.copy(measuredAt = time(7), value = 9000),
            )
        val first = data.weightEstimates(80.0, 500, end.minusDays(6))!!.composition!!.fatPercent
        val last = data.weightEstimates(70.0, 500, end)!!.composition!!.fatPercent
        assertEquals((first.toDouble() + last) / 2, history.last().fat!!, .001)
        assertNull(history.last().fatFallbackDate)
        val gap = period.health(data, normal + pulse(5, 65)).first()
        assertNull(gap.fat)
        assertNull(gap.fatFallbackDate)
    }

    @Test
    fun personalBaselineRequiresSevenPriorDaysAndAllowsTrainedLowRates() {
        val previous = (7L..13L).map { pulse(it, 45) }
        assertEquals(5, period.health(data, normal + previous.drop(1)).single().pulseScore)
        assertEquals(4, period.health(data, normal + previous).single().pulseScore)
        assertEquals(5, period.health(data, previous + pulse(0, 47)).single().pulseScore)
        assertEquals(1, pulseScore(35.0, 45.0))
        assertEquals(1, pulseScore(105.0, null))
    }

    @Test
    fun bodyFatUsesAgeAndSexOnTheDayAndDoesNotRewardExtremes() {
        val male = BiologicalGender.MALE
        val female = BiologicalGender.FEMALE
        assertEquals(4, fatScore(21.0, 39, male))
        assertEquals(5, fatScore(21.0, 40, male))
        assertEquals(5, fatScore(30.0, 39, female))
        assertEquals(2, fatScore(30.0, 39, male))
        assertEquals(4, fatScore(35.0, 59, female))
        assertEquals(5, fatScore(35.0, 60, female))
        assertEquals(2, fatScore(10.0, 35, female))
        assertNull(fatScore(25.0, 19, female))
        assertNull(fatScore(25.0, 80, male))
        val birthday = data.copy(birthDate = end.minusYears(20))
        assertNull(
            period.health(birthday, normal.map { it.copy(measuredAt = time(1)) }).single().level
        )
        assertNotNull(period.health(birthday, normal).single().level)
    }
}
