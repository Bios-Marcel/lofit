package lofit

import android.view.View
import android.view.ViewGroup
import android.widget.DatePicker
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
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
import org.hamcrest.Matchers.allOf
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BodyMeasurementFlowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var original: org.json.JSONObject? = null
    private var originalMeasurements = emptyList<BodyMeasurement>()

    @Before
    fun setup() {
        original = context.readRepositoryState()
        LofitRepository(context).apply {
            originalMeasurements = bodyMeasurements()
            data.onboardingComplete = true
            data.activeWorkout = null
            data.bodyMetricsEnabled = false
            data.mcpEnabled = false
            save()
        }
        BodyStore(context).use { it.writableDatabase.delete("body_measurements", null, null) }
    }

    @After
    fun restore() {
        BodyStore(context).use {
            it.writableDatabase.delete("body_measurements", null, null)
            it.saveMeasurements(originalMeasurements)
        }
        context.writeRepositoryState(original)
    }

    private fun descendants(view: View): List<View> =
        listOf(view) +
            if (view is ViewGroup)
                (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) }
            else emptyList()

    @Test
    fun menuToPairedEntryDatedGraphEditDeleteAndRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                descendants(activity.findViewById(android.R.id.content))
                    .filterIsInstance<DrawerLayout>()
                    .single()
                    .openDrawer(GravityCompat.START, false)
            }
            onView(allOf(withText(R.string.nav_body_measurements), isDisplayed())).perform(tap())
            onView(withText("Progress photos")).perform(tap())
            onView(withText("Add photo")).check(matches(isDisplayed()))
            pressBack()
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
            pressBack()
            onView(withContentDescription("Front body measurements")).check(matches(isDisplayed()))
        }
    }
}
