package lofit

import android.Manifest
import android.os.SystemClock
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.card.MaterialCardView
import org.hamcrest.Matcher
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CardioTimerFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun setup() {
        context.clearRepositoryTestData()
        listOf(
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
            )
            .forEach {
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, it)
            }
    }

    @After
    fun cleanup() {
        instrumentation.runOnMainSync { WorkoutVoiceService.stop() }
    }

    private fun seed(firstSeconds: Int = 1, restSeconds: Int = 0) {
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            data.mcpEnabled = false
            val run =
                Exercise(
                    catalogId("cardio-run"),
                    "Run",
                    ExerciseType.TIMED,
                    false,
                    "",
                    "",
                    cardio = true,
                )
            val cycle = run.copy(id = catalogId("cardio-cycle"), name = "Cycle")
            data.exercises.addAll(listOf(run, cycle))
            data.activeWorkout =
                WorkoutSession(
                    name = "Cardio sequence",
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = run.id,
                                restSecondsOverride = restSeconds,
                                plannedSets = mutableListOf(PlannedSet(holdSeconds = firstSeconds)),
                            ),
                            WorkoutExercise(
                                exerciseId = cycle.id,
                                plannedSets = mutableListOf(PlannedSet(holdSeconds = 60)),
                            ),
                        ),
                )
            save()
        }
    }

    private fun control(exercise: String, description: String): Matcher<View> =
        allOf(
            withContentDescription(description),
            isDescendantOfA(
                allOf(
                    isAssignableFrom(MaterialCardView::class.java),
                    hasDescendant(withText(exercise)),
                )
            ),
        )

    private fun startRun() {
        onView(control("Run", "Start set 1 hold")).perform(scrollTo(), tap())
    }

    private fun awaitCycleStarted() {
        onView(isRoot())
            .perform(waitUntilMatches(hasDescendant(control("Cycle", "Stop set 1 hold"))))
        onView(control("Run", "Set 1 done")).check(matches(isChecked()))
        onView(control("Cycle", "Set 1 done")).check(matches(not(isChecked())))
        onView(control("Cycle", "Set 1 Active time")).check(matches(not(isEnabled())))
        assertRestTimer(active = false)
    }

    @Test
    fun nextCardioStartsAutomaticallyWithoutVoiceAndCanBeStopped() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            startRun()
            awaitCycleStarted()
            onView(control("Cycle", "Stop set 1 hold")).perform(scrollTo(), tap())
            onView(control("Cycle", "Start set 1 hold")).check(matches(isDisplayed()))
            val items = LofitRepository(context).data.activeWorkout!!.exercises
            assertEquals(1, items[0].sets.single().holdSeconds)
            assertTrue(items[1].plannedSets.single().actualHoldSeconds!! >= 1)
            assertTrue(items[1].sets.isEmpty())
        }
    }

    @Test
    fun setDurationRepeatsCardioInOrderAndSavesPartialLastSet() {
        seed(firstSeconds = 40)
        LofitRepository(context).apply {
            data.activeWorkout!!.exercises.first().plannedSets.add(PlannedSet(holdSeconds = 25))
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withContentDescription("Workout options")).perform(tap())
            onView(withText("Set duration")).perform(tapAndAwaitDismissal())
            onView(withHint("Minutes")).perform(replaceText("3"))
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            scenario.recreate()
            onView(withContentDescription("Workout totals"))
                .check(matches(withText("0/5 sets · 0 kg volume · 0 records")))
            val items = LofitRepository(context).data.activeWorkout!!.exercises
            assertEquals(
                listOf("cardio-run", "cardio-cycle", "cardio-run").map(::catalogId),
                items.map { it.exerciseId },
            )
            assertEquals(
                listOf(listOf(40, 25), listOf(60), listOf(40, 15)),
                items.map { row -> row.plannedSets.map { it.holdSeconds } },
            )
        }
    }

    @Test
    fun mixedWorkoutHidesSetDuration() {
        seed()
        LofitRepository(context).apply {
            data.exercises.first { it.id == catalogId("cardio-cycle") }.cardio = false
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withContentDescription("Workout options")).perform(tap())
            onView(withText("Auto-start cardio")).check(matches(isDisplayed()))
            onView(withText("Set duration")).check(doesNotExist())
        }
    }

    @Test
    fun workoutMenuDisablesAutoStartAndKeepsChoiceAfterRecreation() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withContentDescription("Workout options")).perform(tap())
            onView(withText("Auto-start cardio")).perform(tapAndAwaitDismissal())
            assertFalse(LofitRepository(context).data.activeWorkout!!.autoStartCardio)
            scenario.recreate()
            startRun()
            onView(control("Run", "Set 1 done")).perform(waitUntilMatches(isChecked()))
            onView(control("Cycle", "Start set 1 hold")).check(matches(isEnabled()))
            assertNull(
                LofitRepository(context)
                    .data
                    .activeWorkout!!
                    .exercises[1]
                    .plannedSets
                    .single()
                    .actualHoldSeconds
            )
            onView(withContentDescription("Workout options")).perform(scrollTo(), tap())
            onView(withText("Auto-start cardio")).perform(tapAndAwaitDismissal())
            assertTrue(LofitRepository(context).data.activeWorkout!!.autoStartCardio)
            startRun()
            awaitCycleStarted()
        }
    }

    @Test
    fun restDelaysNextSetWithinSameCardioExercise() {
        seed(restSeconds = 2)
        LofitRepository(context).apply {
            data.activeWorkout!!.exercises.first().plannedSets.add(PlannedSet(holdSeconds = 60))
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            startRun()
            onView(control("Run", "Set 1 done")).perform(waitUntilMatches(isChecked()))
            assertRestTimer(active = true)
            onView(control("Run", "Set 2 Active time"))
                .check(matches(allOf(isEnabled(), withText("00"))))
            onView(isRoot())
                .perform(waitUntilMatches(hasDescendant(control("Run", "Stop set 2 hold"))))
            onView(control("Run", "Set 2 Active time")).check(matches(not(isEnabled())))
            onView(control("Cycle", "Start set 1 hold")).check(matches(isEnabled()))
            assertRestTimer(active = false)
            onView(control("Run", "Stop set 2 hold")).perform(scrollTo(), tap())
            onView(control("Run", "Start set 2 hold")).check(matches(isDisplayed()))
        }
    }

    @Test
    fun skippingRestStartsNextCardio() {
        seed(restSeconds = 30)
        ActivityScenario.launch(MainActivity::class.java).use {
            startRun()
            onView(control("Run", "Set 1 done")).perform(waitUntilMatches(isChecked()))
            assertRestTimer(active = true)
            onView(control("Cycle", "Start set 1 hold")).perform(scrollTo())
            onView(control("Cycle", "Set 1 Active time"))
                .check(matches(allOf(isEnabled(), withText("00"))))
            onView(
                    allOf(
                        withText("Skip"),
                        isDescendantOfA(withContentDescription("Rest timer overlay")),
                    )
                )
                .perform(tap())
            awaitCycleStarted()
        }
    }

    @Test
    fun manualStopAndDoneKeepNextCardioTimerStopped() {
        seed(firstSeconds = 60)
        ActivityScenario.launch(MainActivity::class.java).use {
            startRun()
            onView(control("Run", "Stop set 1 hold")).perform(tap())
            onView(control("Cycle", "Start set 1 hold")).check(matches(isEnabled()))
            startRun()
            onView(control("Run", "Set 1 done")).perform(tap())
            onView(control("Cycle", "Start set 1 hold")).perform(scrollTo())
            onView(control("Cycle", "Set 1 Active time"))
                .check(matches(allOf(isEnabled(), withText("00"))))
        }
    }

    @Test
    fun backgroundTimerStartsNextCardioAndRebindsWhenResumed() {
        assertBackgroundCardioStarts(restSeconds = 0)
    }

    @Test
    fun backgroundRestStartsNextCardioAndRebindsWhenResumed() {
        assertBackgroundCardioStarts(restSeconds = 2)
    }

    private fun assertBackgroundCardioStarts(restSeconds: Int) {
        seed(firstSeconds = 3, restSeconds = restSeconds)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(isRoot())
                .perform(
                    waitUntil("workout service ready") {
                        WorkoutVoiceService.current != null
                    }
                )
            startRun()
            scenario.moveToState(Lifecycle.State.CREATED)
            val deadline = SystemClock.uptimeMillis() + 8000
            var started = false
            var sawRest = false
            while (!started) {
                instrumentation.runOnMainSync {
                    val runtime = WorkoutVoiceService.current!!.runtime
                    assertFalse(runtime.foreground)
                    val next = runtime.repository.data.activeWorkout!!.exercises[1]
                    if (runtime.session.restEndsAt > SystemClock.elapsedRealtime()) {
                        sawRest = true
                        assertNull(runtime.session.activeHoldPlannedSetId)
                        assertNull(next.plannedSets.single().actualHoldSeconds)
                    }
                    started = runtime.session.activeHoldWorkoutExerciseId == next.id
                }
                check(SystemClock.uptimeMillis() < deadline) { "Next cardio did not start" }
                if (!started) SystemClock.sleep(16)
            }
            if (restSeconds > 0) assertTrue("Rest must run before the next cardio", sawRest)
            scenario.moveToState(Lifecycle.State.RESUMED)
            awaitCycleStarted()
            scenario.recreate()
            awaitCycleStarted()
            assertEquals(
                3,
                LofitRepository(context)
                    .data
                    .activeWorkout!!
                    .exercises[0]
                    .sets
                    .single()
                    .holdSeconds,
            )
        }
    }
}
