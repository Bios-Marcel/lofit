package lofit

import android.view.View
import android.view.WindowManager
import android.widget.DatePicker
import android.widget.Spinner
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.Espresso.onData
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.*
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyRightOf
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.RootMatchers.isPlatformPopup
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.ZoneId
import org.hamcrest.Matchers.equalTo
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BodyMeasurementFlowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var original: org.json.JSONObject? = null
    private var originalHealth = emptyList<HealthMeasurement>()
    private var originalMeasurements = emptyList<BodyMeasurement>()

    @Before
    fun setup() {
        original = context.readRepositoryState()
        LofitRepository(context).apply {
            originalMeasurements = bodyMeasurements()
            originalHealth = healthMeasurements()
            data.heartRateSensor = null
            data.bodyScale = null
            data.onboardingComplete = true
            data.activeWorkout = null
            data.bodyMetricsEnabled = false
            data.mcpEnabled = false
            save()
        }
        BodyStore(context).use {
            it.writableDatabase.delete("body_measurements", null, null)
            it.writableDatabase.delete("health_measurements", null, null)
        }
    }

    @After
    fun restore() {
        BodyStore(context).use {
            it.writableDatabase.delete("body_measurements", null, null)
            it.saveMeasurements(originalMeasurements)
            it.writableDatabase.delete("health_measurements", null, null)
            it.saveHealthMeasurements(originalHealth)
        }
        context.writeRepositoryState(original)
    }

    private fun chooseDay(day: LocalDate, button: String = "Measurement date") {
        onView(withContentDescription(button)).perform(scrollTo(), tap())
        onView(isAssignableFrom(DatePicker::class.java))
            .inRoot(isDialog())
            .perform(
                object : ViewAction {
                    override fun getConstraints() = isAssignableFrom(DatePicker::class.java)

                    override fun getDescription() = "Choose an earlier measurement date"

                    override fun perform(uiController: UiController, view: View) {
                        (view as DatePicker).updateDate(
                            day.year,
                            day.monthValue - 1,
                            day.dayOfMonth,
                        )
                    }
                }
            )
        onView(withText("OK")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
    }

    @Test
    fun weightSupportsManualEntryHistoryAndEditingWithoutBluetooth() {
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_settings)
            onView(withText("Pair body scale")).perform(scrollTo()).check(matches(isDisplayed()))
            openTestScreen(R.string.nav_body_measurements)
            onView(withText("Health")).perform(tap())
            val tracker = withContentDescription("Track Weight")
            onView(tracker).perform(scrollTo(), tap())
            val input = withContentDescription("Weight")
            onView(input).perform(replaceText(formatBodyWeight(71.25)))
            scenario.recreate()
            onView(input).check(matches(withText(formatBodyWeight(71.25))))
            onView(withText("Save measurement")).perform(scrollTo(), tap())
            val reading = LofitRepository(context).healthMeasurements().single()
            assertEquals(HealthMetric.WEIGHT, reading.metric)
            assertEquals(7125, reading.value)
            onView(withContentDescription("Edit measurement ${reading.id}"))
                .perform(scrollTo(), tap())
            onView(input).inRoot(isDialog()).perform(replaceText(formatBodyWeight(72.05)))
            closeSoftKeyboard()
            onView(withText("Save")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            pressBackTo(tracker)
            onView(withContentDescription("Weight measurements graph in kg")).check { view, _ ->
                assertTrue(
                    view.stateDescription.toString().contains("${formatBodyWeight(72.05)} kg")
                )
            }
            onView(tracker).perform(scrollTo(), tap())
            onView(withContentDescription("Delete measurement ${reading.id}"))
                .perform(scrollTo(), tap())
            onView(withText("Delete")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertTrue(LofitRepository(context).healthMeasurements().isEmpty())
        }
    }

    private class BodyScanner : ScaleScanner<BodyScaleReading> {
        var running = false
        var address: String? = null
        lateinit var emit: (ScaleDevice, BodyScaleReading) -> Unit
        lateinit var fail: (String) -> Unit

        override fun start(
            address: String?,
            onReading: (ScaleDevice, BodyScaleReading) -> Unit,
            onError: (String) -> Unit,
        ) {
            running = true
            this.address = address
            emit = onReading
            fail = onError
        }

        override fun stop() {
            running = false
        }
    }

    @Test
    fun changingScaleModelSwitchesScannersAndDropsEarlierResults() {
        val first = BodyScanner()
        val second = BodyScanner()
        val device = ScaleDevice("AA:BB:CC:DD:EE:01", "Test")
        var selected: ScaleDevice? = null
        withMainActivity { scenario ->
            scenario.onActivity { activity ->
                val ui = LofitViews(activity, ExercisePictures(activity)) { BiologicalGender.MALE }
                showScalePicker(
                    activity,
                    ui,
                    "Select scale",
                    listOf(
                        ScaleOption("First", first) { fail("Wrong scanner") },
                        ScaleOption("Second", second) { selected = it },
                    ),
                )
                first.emit(device, BodyScaleReading(0.0, false))
            }
            val result = withText("${device.name}\n${device.address}")
            onView(result).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(isAssignableFrom(Spinner::class.java)).inRoot(isDialog()).perform(click())
            onData(equalTo("Second")).inRoot(isPlatformPopup()).perform(click())
            scenario.onActivity {
                assertFalse(first.running)
                assertTrue(second.running)
                first.emit(device, BodyScaleReading(0.0, false))
            }
            onView(result).inRoot(isDialog()).check(doesNotExist())
            scenario.onActivity { second.emit(device, BodyScaleReading(0.0, false)) }
            onView(result).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertEquals(device, selected)
            assertFalse(second.running)
        }
    }

    @Test
    fun bodyScalePairsFiltersAndOnlyFillsStableReadings() {
        val scanner = BodyScanner()
        val model = BodyScaleModel.XMTZC05HM
        val device = ScaleDevice("AA:BB:CC:DD:EE:01", "MIBFS")
        val other = device.copy(address = "AA:BB:CC:DD:EE:02")
        val repo =
            LofitRepository(context).apply {
                data.birthDate = LocalDate.now().minusYears(35)
                data.heightCm = 180.0
                data.biologicalGender = BiologicalGender.MALE
            }
        withMainActivity { scenario ->
            lateinit var screens: BodyScaleScreens
            lateinit var health: HealthMeasurementsTab
            scenario.onActivity { activity ->
                val ui = LofitViews(activity, ExercisePictures(activity)) { BiologicalGender.MALE }
                screens =
                    BodyScaleScreens(activity, ui, repo, { it() }, {}, mapOf(model to scanner))
                val monitor = HeartRateSettings(activity, ui, { it() }, { null }, {})
                health = HealthMeasurementsTab(activity, ui, repo, monitor, screens, {}, {})
                activity.setContentView(screens.settingsCard())
            }
            onView(withText(model.label)).check(doesNotExist())
            onView(withText("Pair body scale")).perform(tap())
            onView(withText("Scale model")).inRoot(isDialog()).check(matches(isDisplayed()))
            val picker = onView(isAssignableFrom(Spinner::class.java)).inRoot(isDialog())
            picker.check { view, _ -> assertEquals(1, (view as Spinner).count) }
            picker.perform(click())
            onData(equalTo("Mi Body Composition Scale 2"))
                .inRoot(isPlatformPopup())
                .perform(click())
            picker.check(matches(withSpinnerText(model.label)))
            scenario.onActivity {
                assertTrue(scanner.running)
                assertNull(scanner.address)
                repeat(2) { scanner.emit(device, BodyScaleReading(0.0, false)) }
            }
            onView(withText("${device.name}\n${device.address}"))
                .inRoot(isDialog())
                .perform(tapAndAwaitDismissal())
            assertEquals(PairedBodyScale(model, device), LofitRepository(context).data.bodyScale)
            scenario.onActivity { activity ->
                assertFalse(scanner.running)
                activity.setContentView(health.detail(HealthTracker.WEIGHT))
                assertEquals(device.address, scanner.address)
                scanner.emit(device, BodyScaleReading(69.95, false))
                scanner.emit(other, BodyScaleReading(99.0, true))
            }
            val field = onView(withContentDescription("Weight"))
            field.check(matches(withText("")))
            onView(withContentDescription("Live body weight"))
                .check(matches(withText("${formatBodyWeight(69.95)} kg")))
            scenario.onActivity {
                scanner.emit(device, BodyScaleReading(70.05, true))
            }
            onView(withText("Stable · waiting for impedance…")).check(matches(isDisplayed()))
            scenario.onActivity {
                scanner.emit(device, BodyScaleReading(70.05, true, 500))
                scanner.emit(device, BodyScaleReading(70.05, true))
                scanner.emit(device, BodyScaleReading(0.0, false))
            }
            field.check(matches(withText(formatBodyWeight(70.05))))
            onView(withText("Impedance · 500 Ω")).check(matches(isDisplayed()))
            onView(withContentDescription("Show Body fat trend"))
                .perform(scrollTo())
                .check(matches(hasDescendant(withText("%.1f%%".format(16.2)))))
            assertTrue(repo.healthMeasurements().isEmpty())
            onView(withText("Save measurement")).perform(scrollTo(), tap())
            assertEquals(7005, repo.healthMeasurements().single().value)
            assertEquals(500, repo.healthMeasurements().single().impedanceOhms)
            scenario.onActivity {
                scanner.emit(device, BodyScaleReading(70.05, true))
            }
            onView(withText("Impedance · 500 Ω")).check(doesNotExist())
            scenario.onActivity {
                scanner.fail("Scan failed")
            }
            val old = scanner.emit
            onView(withText("Scan failed")).check(matches(isDisplayed()))
            onView(withText("Retry")).perform(tap())
            field.perform(replaceText("71"))
            scenario.onActivity {
                assertTrue(scanner.running)
                scanner.emit(device, BodyScaleReading(71.05, true, 490))
                old(device, BodyScaleReading(88.0, true))
            }
            field.check(matches(withText("71")))
            onView(withText("Impedance · 490 Ω")).check(doesNotExist())
            onView(withContentDescription("Live body weight"))
                .check(matches(withText("${formatBodyWeight(71.05)} kg")))
            scenario.onActivity { activity ->
                activity.setContentView(screens.settingsCard())
                assertFalse(scanner.running)
            }
            onView(withText(model.label)).check(matches(isDisplayed()))
            onView(withText(device.address)).check(matches(isDisplayed()))
            onView(withText("Forget body scale")).perform(tap())
            assertNull(LofitRepository(context).data.bodyScale)
            assertEquals(7005, repo.healthMeasurements().single().value)
        }
    }

    @Test
    fun weightTrendSelectsOneStatisticAndFiltersDatesWithoutLosingDraft() {
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val readings =
            listOf(42L, 24L, 18L, 10L, 6L, 4L, 2L, 1L, 0L).mapIndexed { index, days ->
                HealthMeasurement(
                    HealthMetric.WEIGHT,
                    7500 - index * 36,
                    today.minusDays(days).atStartOfDay(zone).toInstant().toEpochMilli(),
                    impedanceOhms =
                        if (days == 1L) null
                        else listOf(495, 540, 512, 470, 499, 480, 530, 500, 485)[index],
                )
            }
        LofitRepository(context).apply {
            data.heightCm = 180.0
            data.birthDate = today.minusYears(35)
            data.biologicalGender = BiologicalGender.MALE
            save()
            saveHealthMeasurements(readings)
        }
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_body_measurements)
            onView(withText("Health")).perform(tap())
            onView(withContentDescription("Track Weight")).perform(scrollTo(), tap())
            val selector = withContentDescription("Graph statistic")
            val fat = withContentDescription("Body fat measurements graph in %")
            fun assertCount(expected: Int) =
                onView(fat).check { view, _ ->
                    assertEquals(expected, view.stateDescription.toString().split("; ").size)
                }
            onView(withContentDescription("7 days")).check(doesNotExist())
            onView(withContentDescription("30 days")).check(matches(isSelected()))
            onView(withContentDescription("Weight")).perform(replaceText("76"))
            onView(selector).perform(scrollTo(), tap())
            onView(withText("Body fat")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertCount(7)
            val selected = withContentDescription("Selected Body fat value")
            var latest = ""
            onView(selected).check { view, _ -> latest = view.stateDescription.toString() }
            onView(fat).perform(scrollTo(), tap())
            onView(selected).check { view, _ ->
                assertNotEquals(latest, view.stateDescription.toString())
            }
            onView(withContentDescription("90 days")).perform(scrollTo(), tap())
            assertCount(8)
            onView(withContentDescription("Weight")).check(matches(withText("76")))
            onView(withContentDescription("Custom range")).perform(scrollTo(), tap())
            chooseDay(today.minusDays(18), "Start date")
            chooseDay(today.minusDays(10), "End date")
            assertCount(2)
            scenario.recreate()
            assertCount(2)
            onView(withContentDescription("Custom range")).check(matches(isSelected()))
            chooseDay(today.minusDays(8), "Start date")
            onView(fat).check(doesNotExist())
            onView(withText("No body fat readings in this range."))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            onView(withContentDescription("All time")).perform(scrollTo(), tap())
            assertCount(8)
            onView(withText("Impedance · 485 Ω")).perform(scrollTo(), tap())
            onView(withContentDescription("Impedance measurements graph in Ω")).check { view, _ ->
                assertTrue(view.stateDescription.toString().contains("485 Ω"))
            }
        }
    }

    @Test
    fun invalidGlutesExplainMissingMuscleWithoutAlteringMeasurements() {
        val today = LocalDate.now()
        val time = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val weight = HealthMeasurement(HealthMetric.WEIGHT, 6690, time, impedanceOhms = 470)
        val entries =
            listOf(
                BodyMeasurement(bodyPart = BodyPart.WAIST, centimeters = 80.4, measuredAt = time),
                BodyMeasurement(bodyPart = BodyPart.HIPS, centimeters = 1.0, measuredAt = time),
            )
        LofitRepository(context).apply {
            data.heightCm = 172.0
            data.birthDate = today.minusYears(28)
            data.biologicalGender = BiologicalGender.MALE
            save()
            saveHealthMeasurements(listOf(weight))
            saveBodyMeasurements(entries)
        }
        withMainActivity {
            openTestScreen(R.string.nav_body_measurements)
            onView(withText("Health")).perform(tap())
            onView(withContentDescription("Track Weight")).perform(scrollTo(), tap())
            onView(withContentDescription("Show Skeletal muscle trend")).check(doesNotExist())
            onView(withSubstring("Check 1 cm"))
                .perform(scrollTo())
                .check(matches(withSubstring("Circumference → Glutes")))
            onView(withContentDescription("Graph statistic")).perform(scrollTo(), tap())
            onView(withText("Skeletal muscle")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            onView(withContentDescription("Skeletal muscle measurements graph in kg"))
                .check(doesNotExist())
            onView(withSubstring("Check 1 cm")).perform(scrollTo()).check(matches(isDisplayed()))
            assertEquals(entries, LofitRepository(context).bodyMeasurements())
            assertEquals(weight, LofitRepository(context).healthMeasurements().single())
        }
    }

    @Test
    fun skeletalMuscleGraphComparesModelsWithoutMixingThemOrChangingTheWeighIn() {
        val today = LocalDate.now()
        val time = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val weight = HealthMeasurement(HealthMetric.WEIGHT, 8000, time)
        LofitRepository(context).apply {
            data.heightCm = 180.0
            data.birthDate = today.minusYears(35)
            data.biologicalGender = BiologicalGender.MALE
            save()
            saveHealthMeasurements(listOf(weight))
            saveBodyMeasurements(
                listOf(
                    BodyMeasurement(
                        bodyPart = BodyPart.WAIST,
                        centimeters = 90.0,
                        measuredAt = time,
                    ),
                    BodyMeasurement(
                        bodyPart = BodyPart.HIPS,
                        centimeters = 100.0,
                        measuredAt = time,
                    ),
                    BodyMeasurement(
                        bodyPart = BodyPart.UPPER_ARM,
                        side = Side.LEFT,
                        centimeters = 33.0,
                        measuredAt = time,
                    ),
                    BodyMeasurement(
                        bodyPart = BodyPart.CALF,
                        side = Side.RIGHT,
                        centimeters = 38.0,
                        measuredAt = time,
                    ),
                )
            )
        }
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_body_measurements)
            onView(withText("Health")).perform(tap())
            onView(withContentDescription("Track Weight")).perform(scrollTo(), tap())
            val tile = withContentDescription("Show Skeletal muscle trend")
            onView(tile)
                .perform(scrollTo())
                .check(matches(hasDescendant(withText("%.1f kg".format(31.4)))))
            onView(tile).perform(tap())
            val value = withContentDescription("Selected Skeletal muscle value")
            onView(value)
                .perform(waitForStableLayout())
                .check(matches(withText("%.1f kg".format(31.4))))
            onView(withContentDescription("Muscle estimate with upper arm"))
                .perform(scrollTo(), tap())
            onView(value).check(matches(withText("%.1f kg".format(31.3))))
            val limbs = withContentDescription("Muscle estimate with upper arm and calf")
            onView(limbs).perform(scrollTo(), tap())
            scenario.recreate()
            onView(limbs).check(matches(isSelected()))
            onView(value).check(matches(withText("%.1f kg".format(32.3))))
            onView(tile).perform(scrollTo(), tap())
            onView(value).check(matches(withText("%.1f kg".format(31.4))))
            assertEquals(weight, LofitRepository(context).healthMeasurements().single())
        }
    }

    @Test
    fun changingHeightRecalculatesPastCompositionWithoutRewritingReadings() {
        val day = LocalDate.now().minusDays(1)
        val time = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val reading = HealthMeasurement(HealthMetric.WEIGHT, 7005, time, impedanceOhms = 500)
        LofitRepository(context).apply {
            data.heightCm = 180.0
            data.biologicalGender = BiologicalGender.MALE
            data.birthDate = day.minusYears(35)
            save()
            saveHealthMeasurements(listOf(reading))
        }
        withMainActivity {
            fun checkFat(percent: Double) {
                openTestScreen(R.string.nav_body_measurements)
                onView(withText("Health")).perform(tap())
                onView(withContentDescription("Track Weight")).perform(scrollTo(), tap())
                onView(withContentDescription("Show Body fat trend"))
                    .perform(scrollTo())
                    .check(matches(hasDescendant(withText("%.1f%%".format(percent)))))
            }
            checkFat(16.2)
            onView(withContentDescription("Show Body fat trend")).perform(tap())
            onView(withContentDescription("Body fat measurements graph in %"))
                .perform(waitForStableLayout())
                .check(matches(isDisplayed()))
            openTestScreen(R.string.nav_settings)
            onView(withContentDescription("Height")).perform(scrollTo(), replaceText("170"))
            checkFat(20.7)
            assertEquals(reading, LofitRepository(context).healthMeasurements().single())
        }
    }

    @Test
    fun deletingFromHistoryKeepsScrollInEveryHealthTracker() {
        val today = LocalDate.now()
        val history =
            HealthTracker.entries.associateWith { tracker ->
                List(14) { daysAgo ->
                    val time =
                        today
                            .minusDays(daysAgo.toLong())
                            .atStartOfDay(ZoneId.systemDefault())
                            .toInstant()
                            .toEpochMilli()
                    when (tracker) {
                        HealthTracker.BLOOD_PRESSURE ->
                            HealthMeasurement(HealthMetric.SYSTOLIC, 120, time, diastolic = 80)
                        HealthTracker.RESTING_HEART_RATE ->
                            HealthMeasurement(HealthMetric.RESTING_HEART_RATE, 65, time)
                        HealthTracker.WEIGHT -> HealthMeasurement(HealthMetric.WEIGHT, 7250, time)
                    }
                }
            }
        LofitRepository(context).saveHealthMeasurements(history.values.flatten())
        withMainActivity {
            openTestScreen(R.string.nav_body_measurements)
            onView(withText("Health")).perform(tap())
            for ((tracker, readings) in history) {
                onView(withContentDescription("Track ${tracker.label}")).perform(scrollTo(), tap())
                val delete = withContentDescription("Delete measurement ${readings[9].id}")
                onView(delete).perform(scrollTo(), waitForStableLayout())
                var before = 0
                onView(displayedScrollView()).check { view, _ -> before = view.scrollY }
                assertTrue(tracker.label, before > 0)
                onView(delete).perform(tap())
                onView(withText("Delete")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
                onView(delete).check(doesNotExist())
                onView(displayedScrollView()).perform(waitForStableLayout()).check { view, _ ->
                    assertEquals(tracker.label, before, view.scrollY)
                }
                pressBackTo(withContentDescription("Track Blood pressure"))
            }
        }
    }

    @Test
    fun healthTrackersKeepSeparateDatedGraphsAndHistory() {
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_body_measurements)
            onView(withText("Health")).perform(tap())
            val pressure = withContentDescription("Track Blood pressure")
            val pulse = withContentDescription("Track Resting heart rate")
            val pressureGraph = withContentDescription("Blood pressure measurements graph in mmHg")
            val pulseGraph = withContentDescription("Resting heart rate measurements graph in bpm")
            fun enter(label: String, value: String) {
                onView(withContentDescription(label)).perform(scrollTo(), replaceText(value))
            }
            fun save() =
                onView(withText("Save measurement"))
                    .perform(scrollTo(), waitForStableLayout(), tap())
            fun readings() = LofitRepository(context).healthMeasurements()
            onView(pressure).perform(tap())
            onView(withText("Pair monitor")).check(doesNotExist())
            onView(withContentDescription("Measurement time")).check(doesNotExist())
            save()
            enter("Systolic", "120")
            enter("Diastolic", "125")
            save()
            assertTrue(readings().isEmpty())
            enter("Diastolic", "80")
            val day = LocalDate.now().minusDays(30)
            chooseDay(day)
            scenario.recreate()
            onView(withContentDescription("Systolic")).check(matches(withText("120")))
            save()
            val pair = readings().single()
            val start = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            assertEquals(start, pair.measuredAt)
            assertEquals(120, pair.value)
            assertEquals(80, pair.diastolic)
            onView(withText("120/80 mmHg")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(pressureGraph).perform(scrollTo()).check { view, _ ->
                assertTrue(view.stateDescription.toString().endsWith("120/80 mmHg"))
                assertFalse(view.stateDescription.toString().contains(":"))
            }
            enter("Systolic", "119")
            save()
            assertEquals(listOf(pair), readings())
            enter("Diastolic", "75")
            chooseDay(day)
            save()
            val second = readings().first()
            assertEquals("119/75 mmHg", second.summary)
            pressBackTo(pressure)
            onView(pressure).check(matches(hasDescendant(withText("119/75 mmHg"))))
            onView(pulse).perform(scrollTo(), tap())
            onView(pressureGraph).check(doesNotExist())
            onView(withText("Pair monitor")).check(matches(isDisplayed()))
            onView(withContentDescription("Measurement time")).check(doesNotExist())
            enter("Resting heart rate", "0")
            save()
            assertEquals(2, readings().size)
            enter("Resting heart rate", "63")
            chooseDay(day)
            save()
            assertEquals(
                start,
                readings().single { it.metric == HealthMetric.RESTING_HEART_RATE }.measuredAt,
            )
            scenario.recreate()
            onView(pulseGraph).perform(scrollTo()).check { view, _ ->
                assertTrue(view.stateDescription.toString().contains("63 bpm"))
                assertFalse(view.stateDescription.toString().contains("mmHg"))
                assertFalse(view.stateDescription.toString().contains(":"))
            }
            pressBackTo(pressure)
            onView(pressureGraph).check(matches(isDisplayed()))
            onView(pulseGraph).perform(scrollTo()).check(matches(isDisplayed()))
            onView(pressure).perform(scrollTo(), tap())
            onView(withContentDescription("Edit measurement ${pair.id}")).perform(scrollTo(), tap())
            onView(withContentDescription("Measurement time"))
                .inRoot(isDialog())
                .check(doesNotExist())
            val upper = onView(withContentDescription("Systolic")).inRoot(isDialog())
            val lower = onView(withContentDescription("Diastolic")).inRoot(isDialog())
            upper.check(matches(withText("120"))).perform(replaceText("121"))
            lower.check(matches(withText("80"))).perform(replaceText(""))
            onView(withText("Save")).inRoot(isDialog()).perform(tap())
            assertTrue(pair in readings())
            lower.perform(replaceText("121"))
            onView(withText("Save")).inRoot(isDialog()).perform(tap())
            assertTrue(pair in readings())
            lower.perform(replaceText("81"))
            closeSoftKeyboard()
            onView(withText("Save")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertTrue(pair.copy(value = 121, diastolic = 81) in readings())
            assertTrue(second in readings())
            onView(withContentDescription("Delete measurement ${pair.id}"))
                .perform(scrollTo(), tap())
            onView(withText("Delete")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertEquals(2, readings().size)
            assertTrue(second in readings())
            enter("Diastolic", "75")
            save()
            assertEquals(2, readings().size)
        }
    }

    @Test
    fun monitorOnlyAcceptsCurrentReadingsAndClosesAfterUse() {
        val sensor = HeartRateSensor("00:11:22:33:44:55", "Chest strap", false)
        val monitor =
            object : HeartRateConnection {
                lateinit var emit: (Int?) -> Unit
                var closed = false

                override fun connect(
                    sensor: HeartRateSensor,
                    onReady: (HeartRateSensor) -> Unit,
                    onReading: (Int?) -> Unit,
                    onFailure: () -> Unit,
                ) {
                    emit = onReading
                    onReady(sensor)
                }

                override fun close() {
                    closed = true
                }
            }
        LofitRepository(context).apply {
            data.heartRateSensor = sensor
            save()
        }
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_body_measurements)
            onView(withText("Health")).perform(tap())
            onView(withContentDescription("Track Resting heart rate")).perform(tap())
            onView(withText("Measure")).check(matches(isDisplayed()))
            var accepted: Int? = null
            scenario.onActivity { activity ->
                val ui = LofitViews(activity, ExercisePictures(activity)) { BiologicalGender.MALE }
                showRestingHeartRate(activity, ui, sensor, monitor, null) { accepted = it }
                monitor.emit(74)
                monitor.emit(null)
            }
            onView(withText("Use reading"))
                .inRoot(isDialog())
                .check(matches(org.hamcrest.Matchers.not(isEnabled())))
            scenario.onActivity { monitor.emit(62) }
            onView(withText("62 bpm")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("Use reading")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertEquals(62, accepted)
            assertTrue(monitor.closed)
        }
    }

    @Test
    fun menuToPairedEntryDatedGraphEditDeleteAndRecreation() {
        withMainActivity { scenario ->
            onView(isAssignableFrom(DrawerLayout::class.java)).perform(openDrawer())
            drawerItem(R.string.nav_body_measurements).perform(scrollTo(), tap())
            fun secureWindow() {
                onView(withText("Add photo")).check(matches(isDisplayed()))
                scenario.onActivity {
                    assertTrue(
                        it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
                    )
                }
            }
            onView(withContentDescription("Front body measurements")).check(matches(isDisplayed()))
            onView(withText("Photos"))
                .check(isCompletelyRightOf(withText("Circumference")))
                .perform(tap())
            secureWindow()
            onView(withText("Circumference")).perform(tap())
            onView(withContentDescription("Front body measurements")).check(matches(isDisplayed()))
            scenario.onActivity {
                assertEquals(
                    0,
                    it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE,
                )
            }
            onView(withText("Photos")).perform(tap())
            secureWindow()
            onView(withText("Circumference")).perform(tap())
            onView(withContentDescription("Front body measurements")).check(matches(isDisplayed()))
            listOf(
                    "Head",
                    "Under chest / bust",
                    "Abdomen",
                    "Wrist",
                    "Hand",
                    "Knee",
                    "Ankle",
                    "Foot",
                )
                .forEach {
                    onView(withContentDescription("Track $it")).check(doesNotExist())
                }
            onView(withContentDescription("Track Upper arm")).perform(scrollTo(), tap())
            onView(withText("Save measurement")).perform(scrollTo(), tap())
            assertTrue(LofitRepository(context).bodyMeasurements().isEmpty())
            onView(withContentDescription("Left Upper arm in centimeters"))
                .perform(scrollTo(), replaceText("32,5"))
            onView(withContentDescription("Right Upper arm in centimeters"))
                .perform(scrollTo(), replaceText("33.5"))
            scenario.recreate()
            onView(withContentDescription("Left Upper arm in centimeters"))
                .check(matches(withText("32,5")))
            onView(withContentDescription("Right Upper arm in centimeters"))
                .check(matches(withText("33.5")))
            val day = LocalDate.now().minusDays(30)
            chooseDay(day)
            onView(withText("Save measurement")).perform(scrollTo(), waitForStableLayout(), tap())
            val saved = LofitRepository(context).bodyMeasurements()
            assertEquals(listOf(32.5, 33.5), saved.map { it.centimeters })
            assertEquals(listOf(Side.LEFT, Side.RIGHT), saved.map { it.side })
            assertTrue(
                saved.all {
                    it.measuredAt ==
                        day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                }
            )
            onView(withContentDescription("Upper arm measurements graph in centimeters"))
                .perform(scrollTo())
                .check { view, _ ->
                    assertEquals(saved, (view as BodyMeasurementGraphView).measurements)
                }
            scenario.recreate()
            onView(withText("Upper arm")).check(matches(isDisplayed()))
            onView(withContentDescription("Edit measurement ${saved.first().id}"))
                .perform(scrollTo(), tap())
            onView(withContentDescription("Edit circumference in centimeters"))
                .inRoot(isDialog())
                .perform(replaceText("31"))
            closeSoftKeyboard()
            onView(withContentDescription("Edit measurement date")).perform(tap())
            val today = LocalDate.now()
            val todayButton = withText(R.string.today)
            val cancelButton = withText(android.R.string.cancel)
            onView(cancelButton).inRoot(isDialog()).check(isCompletelyRightOf(todayButton))
            onView(withText(android.R.string.ok)).check(isCompletelyRightOf(cancelButton))
            onView(todayButton).perform(tapAndAwaitDismissal())
            onView(withText("Save"))
                .inRoot(isDialog())
                .perform(waitForStableLayout(), tapAndAwaitDismissal())
            val edited = LofitRepository(context).bodyMeasurements().first()
            assertEquals(31.0, edited.centimeters, 0.0)
            assertEquals(
                today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                edited.measuredAt,
            )
            onView(withContentDescription("Delete measurement ${saved.last().id}"))
                .perform(scrollTo(), tap())
            onView(withText("Delete")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertEquals(Side.LEFT, LofitRepository(context).bodyMeasurements().single().side)
            pressBackTo(withContentDescription("Front body measurements"))
        }
    }
}
