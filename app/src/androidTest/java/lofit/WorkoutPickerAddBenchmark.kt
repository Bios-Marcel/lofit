package lofit

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.core.view.descendants
import androidx.core.view.doOnPreDraw
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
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

/** Run with --class lofit.WorkoutPickerAddBenchmark and look for pickerAdd in shard-*.log. */
@RunWith(AndroidJUnit4::class)
class WorkoutPickerAddBenchmark {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun addKeepsWorkoutRows() {
        val benchmark = InstrumentationRegistry.getArguments().getString("class") == javaClass.name
        if (benchmark) measure(0, true)
        measure(8, benchmark)
    }

    private fun measure(exercises: Int, benchmark: Boolean) {
        val opening = mutableListOf<Timing>()
        val adding = mutableListOf<Timing>()
        val warmups = if (benchmark) 2 else 0
        val samples = if (benchmark) 11 else 1
        repeat(warmups + samples) { index ->
            // Reset the workout each time so later samples never have more rows.
            seedPickerWorkout(exercises)
            withMainActivity { scenario ->
                val open = onView(withText("Add exercise"))
                val search = onView(withHint("Search name or muscle"))
                open.perform(scrollTo(), waitForStableLayout())
                if (benchmark) {
                    val first = scenario.timeClick("Add exercise")
                    search.check(matches(isDisplayed()))
                    val second = scenario.timeClick("Add")
                    if (index >= warmups) {
                        opening.add(first)
                        adding.add(second)
                    }
                } else {
                    fun firstRow(root: View) =
                        (root as ViewGroup).descendants.first {
                            it.contentDescription == "Set 1 row"
                        }
                    lateinit var original: View
                    onView(isRoot()).check { view, _ -> original = firstRow(view) }
                    open.perform(tap())
                    onView(withContentDescription("Add Barbell Squat")).perform(scrollTo(), tap())
                    onView(isRoot()).check { view, _ -> assertSame(original, firstRow(view)) }
                }
                search.check(doesNotExist())
                open.check(matches(isDisplayed()))
                val workout = LofitRepository(instrumentation.targetContext).data.activeWorkout!!
                assertEquals(exercises + 1, workout.exercises.size)
                assertEquals(catalogId("barbell-squat"), workout.exercises.last().exerciseId)
            }
        }
        if (!benchmark) return
        fun report(name: String, timings: List<Timing>) {
            fun medianMs(get: (Timing) -> Long) = timings.map(get).sorted()[samples / 2] / 1e6
            val result =
                "$name sets=${exercises * 4} samples=$samples medianMs dispatch=${medianMs(Timing::dispatch)} frame=${medianMs(Timing::frame)}"
            instrumentation.sendStatus(2, Bundle().apply { putString("pickerAdd", result) })
        }
        report("open", opening)
        report("add", adding)
    }

    private data class Timing(val dispatch: Long, val frame: Long)

    private fun ActivityScenario<MainActivity>.timeClick(label: String): Timing {
        val committed = CountDownLatch(1)
        lateinit var timing: Timing
        onActivity { activity ->
            val root = activity.window.decorView as ViewGroup
            val button =
                root.descendants.filterIsInstance<Button>().first {
                    it.text.toString() == label && isDisplayed().matches(it)
                }
            val start = System.nanoTime()
            check(button.performClick())
            val dispatch = System.nanoTime() - start
            root.doOnPreDraw {
                root.viewTreeObserver.registerFrameCommitCallback {
                    timing = Timing(dispatch, System.nanoTime() - start)
                    committed.countDown()
                }
            }
        }
        assertTrue("No frame after $label", committed.await(5, TimeUnit.SECONDS))
        return timing
    }
}
