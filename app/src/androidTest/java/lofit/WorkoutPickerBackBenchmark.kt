package lofit

import android.os.Bundle
import android.view.View
import android.widget.ScrollView
import androidx.core.view.doOnPreDraw
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withHint
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Run with --class lofit.WorkoutPickerBackBenchmark and look for pickerBack in shard-*.log. */
@RunWith(AndroidJUnit4::class)
class WorkoutPickerBackBenchmark {
    @Test
    fun backReturnsToWorkout() {
        val benchmark = InstrumentationRegistry.getArguments().getString("class") == javaClass.name
        if (benchmark) runPicker(0, true)
        runPicker(8, benchmark)
    }

    private fun runPicker(exercises: Int, benchmark: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        seedPickerWorkout(exercises)
        withMainActivity { scenario ->
            val add = onView(withText("Add exercise"))
            val search = onView(withHint("Search name or muscle"))
            if (!benchmark) {
                fun workout(view: View) =
                    generateSequence(view.parent) { it.parent }
                        .filterIsInstance<ScrollView>()
                        .first()
                lateinit var page: ScrollView
                var before = 0
                add.perform(scrollTo(), waitForStableLayout()).check { view, _ ->
                    page = workout(view)
                    before = page.scrollY
                    assertTrue(before > 0)
                }
                add.perform(tap())
                search.check(matches(isDisplayed()))
                pressBackTo(withText("Add exercise"))
                add.check { view, _ ->
                    assertSame(page, workout(view))
                    assertEquals(before, page.scrollY)
                }
                return@withMainActivity
            }

            val dispatch = mutableListOf<Long>()
            val frame = mutableListOf<Long>()
            val samples = 11
            val warmups = 2
            repeat(warmups + samples) { index ->
                add.perform(scrollTo(), tap())
                search.check(matches(isDisplayed()))
                val committed = CountDownLatch(1)
                scenario.onActivity { activity ->
                    val root = activity.window.decorView
                    // Exclude system input delivery and Espresso's post-action idle wait.
                    val start = System.nanoTime()
                    activity.onBackPressedDispatcher.onBackPressed()
                    val end = System.nanoTime()
                    if (index >= warmups) dispatch.add(end - start)
                    root.doOnPreDraw {
                        root.viewTreeObserver.registerFrameCommitCallback {
                            if (index >= warmups) frame.add(System.nanoTime() - start)
                            committed.countDown()
                        }
                    }
                }
                assertTrue("No workout frame committed", committed.await(5, TimeUnit.SECONDS))
                search.check(doesNotExist())
                add.check(matches(isDisplayed()))
            }
            fun medianMs(times: List<Long>) = times.sorted()[samples / 2] / 1e6
            val report =
                "sets=${exercises * 4} samples=$samples medianMs dispatch=${medianMs(dispatch)} frame=${medianMs(frame)}"
            instrumentation.sendStatus(2, Bundle().apply { putString("pickerBack", report) })
        }
    }
}

internal fun seedPickerWorkout(exercises: Int) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    instrumentation.grantWorkoutStartPermissions()
    val context = instrumentation.targetContext
    context.clearRepositoryTestData()
    LofitRepository(context).apply {
        data.onboardingComplete = true
        data.bodyMetricsEnabled = false
        data.activeWorkout =
            WorkoutSession(
                name = "Open workout",
                exercises =
                    MutableList(exercises) {
                        WorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            plannedSets = MutableList(4) { PlannedSet(weightKg = 40.0, reps = 8) },
                        )
                    },
            )
        save()
    }
}
