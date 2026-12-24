package lofit

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Rect
import android.view.View
import android.widget.ScrollView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkoutSetScrollTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun setup() {
        context.clearRepositoryTestData()
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.POST_NOTIFICATIONS,
        )
    }

    @After
    fun stopWorkout() {
        context.clearRepositoryTestData()
    }

    private fun seed(
        timed: Boolean = false,
        rest: Int = 0,
        count: Int = 20,
        cardio: Boolean = false,
        voice: Boolean = false,
    ) {
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            val exercise =
                data.exercises.first { it.id == catalogId(if (timed) "plank" else "bench-press") }
            val movement =
                if (cardio) {
                    exercise
                        .copy(id = catalogId("scroll-cardio"), custom = true, cardio = true)
                        .also {
                            data.exercises.add(it)
                        }
                } else exercise
            val sets = MutableList(count) { PlannedSet(holdSeconds = 1) }
            if (cardio) {
                sets[9].holdSeconds = 3
                sets[10].holdSeconds = 60
            }
            data.activeWorkout =
                WorkoutSession(
                    voiceCommandsEnabled = voice,
                    name = "Scroll workout",
                    defaultRestSeconds = rest,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = movement.id,
                                plannedSets = sets,
                                sets =
                                    sets
                                        .take(9)
                                        .map { loggedSetFrom(it, movement) }
                                        .toMutableList(),
                            )
                        ),
                )
            save()
        }
    }

    private fun scroll(view: View): ScrollView {
        var parent = view.parent
        while (parent !is ScrollView) parent = parent.parent
        return parent
    }

    /** Put row 10 near the bottom, with the specified fraction of row 11 visible. */
    private fun position(followingRowsVisible: Float = 0.5f) =
        object : ViewAction {
            override fun getConstraints() = isAssignableFrom(View::class.java)

            override fun getDescription() = "position completed row at viewport bottom"

            override fun perform(uiController: UiController, view: View) {
                val scroll = scroll(view)
                val bounds = Rect()
                view.getDrawingRect(bounds)
                scroll.offsetDescendantRectToMyCoords(view, bounds)
                scroll.scrollTo(
                    0,
                    bounds.bottom - scroll.height + (view.height * followingRowsVisible).toInt(),
                )
                uiController.loopMainThreadUntilIdle()
            }
        }

    private fun row(index: Int) = onView(withContentDescription("Set $index row"))

    private fun done(index: Int) = onView(withContentDescription("Set $index done"))

    private fun assertNextVisible() {
        row(11).perform(waitUntilMatches(isCompletelyDisplayed()))
        row(11).check(matches(isCompletelyDisplayed()))
    }

    private fun assertAutoStartedSetVisible() {
        onView(isRoot())
            .perform(waitUntilMatches(hasDescendant(withContentDescription("Stop set 11 hold"))))
        assertNextVisible()
    }

    private fun assertFinishCancellationRestoresScroll(cancel: () -> Unit) {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            val finish = onView(withText("Finish workout"))
            var before = 0
            finish.perform(scrollTo(), waitForStableLayout()).check { view, _ ->
                before = scroll(view).scrollY
                assertTrue("Workout must be scrolled", before > 0)
            }
            finish.perform(click())
            onView(withText("Finish workout?")).check(matches(isDisplayed()))
            cancel()
            finish.perform(waitForStableLayout()).check { view, _ ->
                assertEquals(before, scroll(view).scrollY)
            }
            finish.check(matches(isCompletelyDisplayed()))
        }
    }

    @Test
    fun finishWorkout_cancelRestoresScroll() {
        assertFinishCancellationRestoresScroll { onView(withText("Cancel")).perform(click()) }
    }

    @Test
    fun finishWorkout_backRestoresScroll() {
        assertFinishCancellationRestoresScroll { pressBack() }
    }

    @Test
    fun notificationReopensBackgroundWorkoutAtItsScrollPosition() {
        seed()
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            ) as MainActivity
        try {
            var before = 0
            row(10).perform(position(), waitForStableLayout()).check { view, _ ->
                before = scroll(view).scrollY
                assertTrue(before > 0)
            }
            val notification =
                context
                    .getSystemService(NotificationManager::class.java)
                    .activeNotifications
                    .single { it.id == 1 }
                    .notification
            val stopped = CountDownLatch(1)
            val reopened = CountDownLatch(1)
            instrumentation.runOnMainSync {
                val launchIntent = activity.intent
                activity.lifecycle.addObserver(
                    object : DefaultLifecycleObserver {
                        override fun onStop(owner: LifecycleOwner) {
                            stopped.countDown()
                        }

                        override fun onResume(owner: LifecycleOwner) {
                            if (activity.intent !== launchIntent) {
                                owner.lifecycle.removeObserver(this)
                                reopened.countDown()
                            }
                        }
                    }
                )
                assertTrue(activity.moveTaskToBack(true))
            }
            assertTrue("Workout did not move to the background", stopped.await(5, TimeUnit.SECONDS))

            notification.contentIntent.send()

            assertTrue(
                "Notification did not reopen the workout",
                reopened.await(5, TimeUnit.SECONDS),
            )
            row(10).perform(waitForStableLayout()).check { view, _ ->
                assertEquals(before, scroll(view).scrollY)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun recreatedWorkoutRestoresItsScrollPosition() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var before = 0
            row(10).perform(position(), waitForStableLayout()).check { view, _ ->
                before = scroll(view).scrollY
                assertTrue(before > 0)
            }

            scenario.recreate()

            row(10).perform(waitForStableLayout()).check { view, _ ->
                assertEquals(before, scroll(view).scrollY)
            }
        }
    }

    @Test
    fun manualCompletion_revealsPartlyVisibleNextRow() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            row(10).perform(position())
            row(11).check(matches(not(isCompletelyDisplayed())))
            done(10).perform(click())
            assertNextVisible()
        }
    }

    @Test
    fun manualCompletion_accountsForRestBar() {
        seed(rest = 60)
        ActivityScenario.launch(MainActivity::class.java).use {
            row(10).perform(position(1f))
            row(11).check(matches(isCompletelyDisplayed()))
            done(10).perform(click())
            assertRestTimer(active = true)
            assertNextVisible()
        }
    }

    @Test
    fun completion_keepsScrollWhenNextRowFullyVisible() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            row(10).perform(position(2f))
            var before = 0
            row(10).check { view, _ -> before = scroll(view).scrollY }
            done(10).perform(click())
            row(10).perform(waitForStableLayout()).check { view, _ ->
                assertEquals(before, scroll(view).scrollY)
            }
            assertNextVisible()
        }
    }

    @Test
    fun unchecking_doesNotScroll() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            row(9).perform(position())
            var before = 0
            row(9).check { view, _ -> before = scroll(view).scrollY }
            done(9).perform(click())
            row(9).perform(waitForStableLayout()).check { view, _ ->
                assertEquals(before, scroll(view).scrollY)
            }
        }
    }

    @Test
    fun lastSet_doesNotScroll() {
        seed(count = 10)
        ActivityScenario.launch(MainActivity::class.java).use {
            row(10).perform(position(0f))
            var before = 0
            row(10).check { view, _ -> before = scroll(view).scrollY }
            done(10).perform(click())
            row(10).perform(waitForStableLayout()).check { view, _ ->
                assertEquals(before, scroll(view).scrollY)
            }
        }
    }

    @Test
    fun voiceCompletion_revealsHiddenNextRow() {
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.RECORD_AUDIO,
        )
        seed(voice = true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            row(10).perform(position(0f), waitForStableLayout())
            scenario.onActivity {
                it.onWorkoutVoiceCommand(VoiceCommand.DONE, it.visibleWorkoutVoiceTarget()!!)
            }
            done(10).check(matches(isChecked()))
            assertNextVisible()
        }
    }

    @Test
    fun completion_revealsFirstRowOfNextExercise() {
        seed(count = 10)
        val next =
            WorkoutExercise(
                exerciseId = catalogId("plank"),
                plannedSets = MutableList(3) { PlannedSet() },
            )
        LofitRepository(context).apply {
            data.activeWorkout!!.exercises.add(next)
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            row(10).perform(position(0f))
            done(10).perform(click())
            onView(
                    allOf(
                        withContentDescription("Set 1 row"),
                        isDescendantOfA(withTagValue(equalTo(next.id))),
                    )
                )
                .perform(waitUntilMatches(isCompletelyDisplayed()))
                .check(matches(isCompletelyDisplayed()))
        }
    }

    @Test
    fun notificationCompletion_revealsNextRowAfterRender() {
        seed(rest = 60)
        ActivityScenario.launch(MainActivity::class.java).use {
            row(10).perform(position(), waitForStableLayout())
            context
                .getSystemService(NotificationManager::class.java)
                .activeNotifications
                .single { it.id == 1 }
                .notification
                .actions
                .single { it.title.toString() == "Complete Set" }
                .actionIntent
                .send()
            // Completion rebuilds the view tree; wait on the next row in the new tree.
            instrumentation.waitForIdleSync()
            done(10).check(matches(isChecked()))
            assertNextVisible()
        }
    }

    @Test
    fun timerCompletion_revealsNextRow() {
        seed(timed = true, rest = 60)
        ActivityScenario.launch(MainActivity::class.java).use {
            row(10).perform(position())
            onView(withContentDescription("Start set 10 hold")).perform(click())
            done(10).perform(waitUntilMatches(isChecked()))
            assertNextVisible()
        }
    }

    @Test
    fun immediateAutoStart_scrollsDownToRunningSet() {
        seed(timed = true, cardio = true)
        ActivityScenario.launch(MainActivity::class.java).use {
            row(10).perform(position(0f))
            row(11).check(matches(not(isCompletelyDisplayed())))
            onView(withContentDescription("Start set 10 hold")).perform(click())
            assertAutoStartedSetVisible()
        }
    }

    @Test
    fun immediateAutoStart_scrollsUpToRunningSet() {
        seed(timed = true, count = 40, cardio = true)
        ActivityScenario.launch(MainActivity::class.java).use {
            row(10).perform(position(0f))
            onView(withContentDescription("Start set 10 hold")).perform(click())
            row(35).perform(position(0f))
            row(11).check(matches(not(isDisplayed())))

            assertAutoStartedSetVisible()
        }
    }
}
