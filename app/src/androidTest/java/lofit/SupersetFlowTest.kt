package lofit

import android.Manifest
import android.view.Gravity
import android.widget.Button
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.*
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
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
                            RoutineExercise(exerciseId = "bench-press"),
                            RoutineExercise(
                                exerciseId = "pull-up",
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
        onView(withContentDescription("Options for Bench press")).perform(scrollTo(), click())
        onView(withText("Superset with…")).perform(click())
    }

    private fun create() {
        onView(allOf(withText("Create superset"), isAssignableFrom(Button::class.java)))
            .perform(scrollTo(), click())
    }

    private fun done(name: String, round: Int) {
        onView(withContentDescription("$name set $round done")).perform(scrollTo(), click())
    }

    @Test
    fun pairsExistingExercisesAndRestsOnlyAfterBoth() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openPicker()
            onView(withText("Pull-up")).perform(click())
            onView(withText("+15 s")).perform(scrollTo(), click())
            create()
            val items = LofitRepository(context).data.activeWorkout!!.exercises
            assertEquals(2, items.size)
            assertEquals(105, items.first().superset!!.restSeconds)
            assertEquals(items.first().superset, items.last().superset)
            assertEquals(listOf(6, 6, 6), items.last().plannedSets.map { it.reps })
            done("Bench press", 1)
            onView(withContentDescription("Rest timer overlay")).check(matches(not(isDisplayed())))
            scenario.recreate()
            done("Pull-up", 1)
            onView(withContentDescription("Rest timer overlay")).check(matches(isDisplayed()))
            onView(withContentDescription("Round 2")).check(matches(isSelected()))
            onView(withText("Skip")).perform(click())
            done("Bench press", 2)
            assertEquals(3, LofitRepository(context).data.activeWorkout!!.setCount())
        }
    }

    @Test
    fun libraryAddsOnlyOnConfirmAndKeepsOtherExercises() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            openPicker()
            onView(withText("Library")).perform(click())
            onView(withContentDescription("Search superset exercises"))
                .perform(replaceText("Goblet"))
            onView(withText("Goblet squat")).perform(click())
            assertEquals(2, LofitRepository(context).data.activeWorkout!!.exercises.size)
            onView(withContentDescription("Swap exercises")).perform(scrollTo(), click())
            create()
            val items = LofitRepository(context).data.activeWorkout!!.exercises
            assertEquals(
                listOf("goblet-squat", "bench-press", "pull-up"),
                items.map { it.exerciseId },
            )
            assertNull(items.last().superset)
        }
    }

    @Test
    fun addRoundSwapAndUnlinkPreservesLoggedSets() {
        seed(paired = true)
        ActivityScenario.launch(MainActivity::class.java).use {
            done("Bench press", 1)
            onView(withText("Add round")).perform(scrollTo(), click())
            onView(withContentDescription("Round 4")).check(matches(isSelected()))
            onView(withContentDescription("Round 1")).perform(scrollTo(), click())
            onView(withContentDescription("Bench press set 1 done")).check(matches(isChecked()))
            onView(withContentDescription("Superset options")).perform(scrollTo(), click())
            onView(withText("Swap order")).perform(click())
            onView(withContentDescription("Superset options")).perform(scrollTo(), click())
            onView(withText("Unlink exercises")).perform(click())
            val items = LofitRepository(context).data.activeWorkout!!.exercises
            assertEquals("pull-up", items.first().exerciseId)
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
                    exerciseId = "plank",
                    plannedSets = MutableList(3) { PlannedSet(holdSeconds = 1) },
                )
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            done("Bench press", 1)
            onView(withContentDescription("Start set 1 hold")).perform(scrollTo(), click())
            onView(isRoot())
                .perform(
                    waitUntilMatches(
                        hasDescendant(allOf(withContentDescription("Round 2"), isSelected()))
                    )
                )
            onView(withContentDescription("Rest timer overlay")).check(matches(isDisplayed()))
            assertEquals(2, LofitRepository(context).data.activeWorkout!!.setCount())
        }
    }

    @Test
    fun closingReviewKeepsTwoIndependentExercises() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            openPicker()
            onView(withText("Pull-up")).perform(click())
            onView(withContentDescription("Swap exercises")).perform(scrollTo(), click())
            onView(withContentDescription("Close superset")).perform(scrollTo(), click())
            onView(withContentDescription("Options for Bench press")).check(matches(isDisplayed()))
            val items = LofitRepository(context).data.activeWorkout!!.exercises
            assertEquals(listOf("bench-press", "pull-up"), items.map { it.exerciseId })
            assertEquals(listOf(3, 1), items.map { it.plannedSets.size })
            assertTrue(items.all { it.superset == null })
        }
    }

    @Test
    fun routineSupersetSurvivesSavingAndStarting() {
        seed(routine = true)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                (it.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0)
                        as DrawerLayout)
                    .openDrawer(Gravity.START, false)
            }
            onView(allOf(withText(R.string.nav_routines), isAssignableFrom(Button::class.java)))
                .perform(click())
            onView(withText("Edit")).perform(scrollTo(), click())
            openPicker()
            onView(withText("Pull-up")).perform(click())
            create()
            onView(withText("Save routine")).perform(scrollTo(), click())
            onView(withText("Start")).perform(scrollTo(), click())
            onView(withContentDescription("Round 1")).check(matches(isSelected()))
            val saved = LofitRepository(context).data
            assertNotNull(saved.routines.single().exercises.first().superset)
            assertEquals(2, saved.activeWorkout!!.exercises.exerciseBlocks().single().size)
        }
    }
}
