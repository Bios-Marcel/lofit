package lofit

import android.Manifest
import android.widget.Button
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.*
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.startsWith
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SupersetFlowTest {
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

    @After fun cleanup() = instrumentation.runOnMainSync { WorkoutVoiceService.stop() }

    private fun seed(routine: Boolean = false, paired: Boolean = false) {
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            val plan =
                Routine(
                    name = "Upper body",
                    exercises =
                        mutableListOf(
                            RoutineExercise(exerciseId = catalogId("bench-press")),
                            RoutineExercise(
                                exerciseId = catalogId("pull-up"),
                                plannedSets = mutableListOf(PlannedSet(reps = 6)),
                            ),
                        ),
                )
            if (paired)
                plan.exercises.pairExercises(
                    plan.exercises.first(),
                    plan.exercises.last(),
                    false,
                    60,
                    data.exercises.associateBy { it.id }::getValue,
                )
            if (routine) data.routines.add(plan)
            else data.activeWorkout = data.workoutFromRoutine(plan)
            save()
        }
    }

    private fun openPicker() {
        openOptionsForSetup("Bench press")
        selectMenuItem("Superset with…")
    }

    private fun create() {
        onView(allOf(withText("Create superset"), isAssignableFrom(Button::class.java)))
            .perform(scrollTo(), tap())
    }

    private fun done(name: String, round: Int) {
        onView(withContentDescription("$name set $round done")).perform(scrollTo(), tap())
    }

    @Test
    fun workoutOpensDetailsForEitherSupersetExercise() {
        seed(paired = true)
        withMainActivity {
            for (name in listOf("Bench press", "Pull-up")) {
                onView(withText(name)).perform(scrollTo(), tap())
                onView(withText(startsWith("Primary: "))).check(matches(isDisplayed()))
                onView(withText(name)).check(matches(isDisplayed()))
                pressBackTo(withContentDescription("Round 1"))
            }
        }
    }

    @Test
    fun pairsExistingExercisesAndRestsOnlyAfterBoth() {
        seed()
        withMainActivity { scenario ->
            openPicker()
            onView(withText("Pull-up")).inRoot(isDialog()).perform(tap())
            onView(withText("+15 s")).perform(scrollTo(), tap())
            create()
            val items = LofitRepository(context).data.activeWorkout!!.exercises
            assertEquals(2, items.size)
            assertEquals(105, items.first().superset!!.restSeconds)
            assertEquals(items.first().superset, items.last().superset)
            assertEquals(listOf(6, 6, 6), items.last().plannedSets.map { it.reps })
            done("Bench press", 1)
            assertRestTimer(active = false)
            scenario.recreate()
            done("Pull-up", 1)
            assertRestTimer(active = true)
            onView(withContentDescription("Round 2")).check(matches(isSelected()))
            onView(withText("Skip")).perform(tap())
            done("Bench press", 2)
            assertEquals(3, LofitRepository(context).data.activeWorkout!!.setCount())
        }
    }

    @Test
    fun libraryAddsOnlyOnConfirmAndKeepsOtherExercises() {
        seed()
        withMainActivity {
            openPicker()
            onView(withText("Library")).inRoot(isDialog()).perform(tap())
            onView(withContentDescription("Search superset exercises"))
                .perform(replaceText("Goblet"))
            onView(withText("Goblet squat")).perform(tap())
            assertEquals(2, LofitRepository(context).data.activeWorkout!!.exercises.size)
            onView(withContentDescription("Swap exercises")).perform(scrollTo(), tap())
            create()
            val items = LofitRepository(context).data.activeWorkout!!.exercises
            assertEquals(
                listOf("goblet-squat", "bench-press", "pull-up").map(::catalogId),
                items.map { it.exerciseId },
            )
            assertNull(items.last().superset)
        }
    }

    @Test
    fun addRoundSwapAndUnlinkPreservesLoggedSets() {
        seed(paired = true)
        withMainActivity {
            done("Bench press", 1)
            onView(withText("Add round")).perform(scrollTo(), tap())
            onView(withContentDescription("Round 4")).check(matches(isSelected()))
            onView(withContentDescription("Round 1")).perform(scrollTo(), tap())
            onView(withContentDescription("Bench press set 1 done")).check(matches(isChecked()))
            onView(withContentDescription("Superset options")).perform(scrollTo(), tap())
            selectMenuItem("Swap order")
            onView(withContentDescription("Superset options")).perform(scrollTo(), tap())
            selectMenuItem("Unlink exercises")
            val items = LofitRepository(context).data.activeWorkout!!.exercises
            assertEquals(catalogId("pull-up"), items.first().exerciseId)
            assertTrue(items.all { it.superset == null && it.plannedSets.size == 4 })
            assertEquals(1, items.last().sets.size)
        }
    }

    @Test
    fun timedPartnerAdvancesToNextRoundAndStartsRest() {
        seed(paired = true)
        LofitRepository(context).apply {
            val items = data.activeWorkout!!.exercises
            items[1] =
                items[1].copy(
                    exerciseId = catalogId("plank"),
                    plannedSets = MutableList(3) { PlannedSet(holdSeconds = 1) },
                )
            save()
        }
        withMainActivity {
            done("Bench press", 1)
            onView(withContentDescription("Start set 1 hold")).perform(scrollTo(), tap())
            onView(isRoot())
                .perform(
                    waitUntilMatches(
                        hasDescendant(allOf(withContentDescription("Round 2"), isSelected()))
                    )
                )
            assertRestTimer(active = true)
            assertEquals(2, LofitRepository(context).data.activeWorkout!!.setCount())
        }
    }

    @Test
    fun closingReviewKeepsTwoIndependentExercises() {
        seed()
        withMainActivity {
            openPicker()
            onView(withText("Pull-up")).inRoot(isDialog()).perform(tap())
            onView(withContentDescription("Swap exercises")).perform(scrollTo(), tap())
            onView(withContentDescription("Close superset")).perform(scrollTo(), tap())
            onView(withContentDescription("Options for Bench press")).check(matches(isDisplayed()))
            val items = LofitRepository(context).data.activeWorkout!!.exercises
            assertEquals(
                listOf(catalogId("bench-press"), catalogId("pull-up")),
                items.map { it.exerciseId },
            )
            assertEquals(listOf(3, 1), items.map { it.plannedSets.size })
            assertTrue(items.all { it.superset == null })
        }
    }

    @Test
    fun routineSupersetSurvivesSavingAndStarting() {
        seed(routine = true)
        withMainActivity {
            openTestScreen(R.string.nav_routines)
            onView(withText("Edit")).perform(scrollTo(), setupButtonClick)
            openPicker()
            onView(withText("Pull-up")).inRoot(isDialog()).perform(tap())
            create()
            onView(withText("Save routine")).perform(scrollTo(), tap())
            onView(withText("Start")).perform(scrollTo(), tap())
            onView(withContentDescription("Round 1")).check(matches(isSelected()))
            val saved = LofitRepository(context).data
            assertNotNull(saved.routines.single().exercises.first().superset)
            assertEquals(2, saved.activeWorkout!!.exercises.exerciseBlocks().single().size)
        }
    }
}
