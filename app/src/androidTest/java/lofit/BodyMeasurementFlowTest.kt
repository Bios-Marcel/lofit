package lofit

import android.view.View
import android.view.WindowManager
import android.widget.DatePicker
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.*
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyRightOf
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.ZoneId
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

    private fun chooseDay(day: LocalDate) {
        onView(withContentDescription("Measurement date")).perform(scrollTo(), tap())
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
            val pair = readings()
            assertEquals(2, pair.size)
            val start = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            assertTrue(pair.all { it.measuredAt == start })
            val systolic = pair.single { it.metric == HealthMetric.SYSTOLIC }
            val diastolic = pair.single { it.metric == HealthMetric.DIASTOLIC }
            assertEquals(120, systolic.value)
            assertEquals(80, diastolic.value)
            onView(pressureGraph).perform(scrollTo()).check { view, _ ->
                assertTrue(view.stateDescription.toString().contains("120 mmHg"))
                assertTrue(view.stateDescription.toString().contains("80 mmHg"))
                assertFalse(view.stateDescription.toString().contains(":"))
            }
            enter("Systolic", "119")
            save()
            assertEquals(119, readings().first().value)
            pressBackTo(pressure)
            onView(pulse).perform(scrollTo(), tap())
            onView(pressureGraph).check(doesNotExist())
            onView(withText("Pair monitor")).check(matches(isDisplayed()))
            onView(withContentDescription("Measurement time")).check(doesNotExist())
            enter("Resting heart rate", "0")
            save()
            assertEquals(3, readings().size)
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
            onView(withContentDescription("Edit measurement ${systolic.id}"))
                .perform(scrollTo(), tap())
            onView(withContentDescription("Measurement time"))
                .inRoot(isDialog())
                .check(doesNotExist())
            onView(withContentDescription("Systolic"))
                .inRoot(isDialog())
                .perform(replaceText("121"))
            closeSoftKeyboard()
            onView(withText("Save")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertTrue(systolic.copy(value = 121) in readings())
            onView(withContentDescription("Delete measurement ${diastolic.id}"))
                .perform(scrollTo(), tap())
            onView(withText("Delete")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertEquals(setOf(121, 119, 63), readings().map { it.value }.toSet())
            enter("Diastolic", "75")
            save()
            assertEquals(75, readings().first().value)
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
