package lofit

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.*
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyAbove
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.card.MaterialCardView
import org.hamcrest.Matchers.allOf
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExerciseRecencyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun resetData() {
        instrumentation.grantWorkoutStartPermissions()
        context.clearRepositoryTestData()
    }

    private fun seedHistory(workout: Boolean = false, routine: Boolean = false) {
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            if (workout) data.activeWorkout = WorkoutSession(name = "Open workout")
            if (routine) data.routines.add(Routine(name = "Recent routine"))
            data.exercises.add(
                Exercise(
                    catalogId("recent-custom"),
                    "Recent curl",
                    ExerciseType.REPETITIONS,
                    false,
                    "Biceps",
                    "",
                    custom = true,
                )
            )
            data.history.add(
                WorkoutSession(
                    name = "Past",
                    completedAt = 30,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                sets =
                                    mutableListOf(
                                        LoggedSet(
                                            type = SetType.NORMAL,
                                            weightKg = 20.0,
                                            reps = 8,
                                            completedAt = 20,
                                        )
                                    ),
                            ),
                            WorkoutExercise(
                                exerciseId = catalogId("recent-custom"),
                                sets =
                                    mutableListOf(
                                        LoggedSet(
                                            type = SetType.NORMAL,
                                            weightKg = 10.0,
                                            reps = 8,
                                            completedAt = 10,
                                        )
                                    ),
                            ),
                        ),
                )
            )
            saveHistory()
            save()
        }
    }

    private fun pickerNames(scenario: ActivityScenario<MainActivity>): List<String> {
        val names = mutableListOf<Pair<Int, String>>()
        scenario.onActivity { activity ->
            fun visit(view: View) {
                if (view is Button && view.text == "Add") {
                    val top = IntArray(2).also { view.getLocationOnScreen(it) }[1]
                    names.add(top to view.contentDescription.toString().removePrefix("Add "))
                }
                if (view is ViewGroup)
                    for (index in 0 until view.childCount) visit(view.getChildAt(index))
            }
            visit(activity.findViewById(android.R.id.content))
        }
        return names.sortedByDescending { it.first }.map { it.second }
    }

    @Test
    fun selectorsKeepHistoryOrderUntilLoggedWorkoutFinishes() {
        seedHistory(workout = true, routine = true)
        withMainActivity { scenario ->
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            assertEquals(listOf("Bench press", "Recent curl"), pickerNames(scenario).take(2))
            onView(isAssignableFrom(RecyclerView::class.java)).check { view, _ ->
                val list = view as RecyclerView
                assertEquals(40, list.adapter!!.itemCount)
                assertTrue(list.childCount in 1 until 40)
            }

            onView(withContentDescription("Search exercises")).perform(replaceText("Recent curl"))
            onView(withContentDescription("Add Recent curl")).perform(scrollTo(), tap())
            scenario.recreate()
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            assertEquals(listOf("Bench press", "Recent curl"), pickerNames(scenario).take(2))
            onView(withContentDescription("Search exercises")).perform(replaceText("Chest"))
            assertEquals("Bench press", pickerNames(scenario).first())
            assertFalse(pickerNames(scenario).contains("Recent curl"))
            onView(withContentDescription("Search exercises"))
                .perform(replaceText("no-such-exercise"))
            onView(withText("No matching exercises.")).check(matches(isDisplayed()))
            onView(withContentDescription("Search exercises")).perform(replaceText(""))
            assertEquals("Bench press", pickerNames(scenario).first())
            pressBack()

            openTestScreen(R.string.nav_routines)
            onView(withText("Edit")).perform(scrollTo(), setupButtonClick)
            onView(withText("Add Exercise")).perform(scrollTo(), tap())
            assertEquals(listOf("Bench press", "Recent curl"), pickerNames(scenario).take(2))
            onView(withContentDescription("Add Bench press")).perform(scrollTo(), tap())
            onView(withText("Save routine")).perform(scrollTo(), tap())
            scenario.recreate()
            assertEquals(
                listOf("bench-press", "recent-custom").map(::catalogId),
                LofitRepository(context).data.exercisesByRecency().take(2).map { it.id },
            )

            openTestScreen(R.string.nav_workout)
            onView(withText(R.string.resume_active_workout)).perform(scrollTo(), tap())
            onView(withText("Add set")).perform(scrollTo(), tap())
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
            scenario.recreate()
            assertTrue(LofitRepository(context).data.exerciseLastSelectedAt.isEmpty())
            onView(withText("Finish workout")).perform(scrollTo(), tap())
            onView(withText("Finish and save")).perform(tap())
            val data = LofitRepository(context).data
            val completedAt = data.history.single { it.name == "Open workout" }.completedAt!!
            assertEquals(completedAt, data.exerciseLastSelectedAt[catalogId("recent-custom")])
            assertEquals(catalogId("recent-custom"), data.exercisesByRecency().first().id)
        }
    }

    @Test
    fun workoutMultiSelectSurvivesSearchAndAddsOnlyCheckedExercises() {
        seedHistory(workout = true)
        withMainActivity {
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            onView(withContentDescription("Add selected exercises"))
                .check(matches(org.hamcrest.Matchers.not(isEnabled())))
            onView(withContentDescription("Search exercises")).perform(replaceText("Bench press"))
            onView(withContentDescription("Add Bench press")).check(matches(withText("Add")))
            onView(withContentDescription("Select Bench press")).perform(scrollTo(), tap())
            onView(withContentDescription("Add selected exercises")).check(matches(isEnabled()))
            onView(withContentDescription("Select Bench press")).perform(scrollTo(), tap())
            onView(withContentDescription("Add selected exercises"))
                .check(matches(org.hamcrest.Matchers.not(isEnabled())))
            onView(withContentDescription("Select Bench press")).perform(scrollTo(), tap())
            assertTrue(LofitRepository(context).data.activeWorkout!!.exercises.isEmpty())

            onView(withContentDescription("Search exercises")).perform(replaceText("Recent curl"))
            onView(withContentDescription("Select Recent curl")).perform(scrollTo(), tap())
            onView(withContentDescription("Search exercises")).perform(replaceText("Bench press"))
            onView(withContentDescription("Select Bench press")).check(matches(isChecked()))
            onView(withContentDescription("Select Bench press")).perform(scrollTo(), tap())
            onView(withContentDescription("Add selected exercises"))
                .check(matches(withText("Add selected (1)")))
            onView(withContentDescription("Select Bench press")).perform(scrollTo(), tap())
            onView(withContentDescription("Search exercises"))
                .perform(replaceText("no-such-exercise"))
            onView(withContentDescription("Add selected exercises")).perform(tap())

            assertEquals(
                listOf("recent-custom", "bench-press").map(::catalogId),
                LofitRepository(context).data.activeWorkout!!.exercises.map { exercise ->
                    exercise.exerciseId
                },
            )
            assertTrue(LofitRepository(context).data.exerciseLastSelectedAt.isEmpty())
            onView(withContentDescription("Search exercises"))
                .check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist())
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            onView(withContentDescription("Add selected exercises"))
                .check(matches(org.hamcrest.Matchers.not(isEnabled())))
            pressBack()
        }
    }

    @Test
    fun pickerFooterStaysVisibleWhileScrollingAndTyping() {
        seedHistory(workout = true)
        withMainActivity { scenario ->
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            onView(withContentDescription("Select Bench press")).perform(scrollTo(), tap())
            onView(allOf(withText("Add exercise"), isDisplayed())).check(doesNotExist())
            val search = withContentDescription("Search exercises")
            val hint = withContentDescription("Exercise results")
            val add = withContentDescription("Add selected exercises")
            onView(isAssignableFrom(RecyclerView::class.java)).check(isCompletelyAbove(hint))
            onView(hint).check(isCompletelyAbove(search))
            onView(search).check(isCompletelyAbove(add))
            fun footerPositions() =
                listOf(hint, search, add).map { matcher ->
                    var top = 0
                    onView(matcher).check(matches(isCompletelyDisplayed())).check { view, _ ->
                        top = IntArray(2).also { view.getLocationOnScreen(it) }[1]
                    }
                    top
                }
            onView(add).check { view, _ ->
                val card =
                    generateSequence(view.parent) { it.parent }
                        .filterIsInstance<MaterialCardView>()
                        .first()
                val parent = card.parent as ViewGroup
                assertTrue(card.left > 0)
                assertEquals(card.left, parent.width - card.right)
                assertEquals(card.left, parent.height - card.bottom)
                val body = view.parent as ViewGroup
                assertEquals(view.left, body.height - view.bottom)
            }
            val before = footerPositions()
            onView(isAssignableFrom(RecyclerView::class.java))
                .perform(
                    object : androidx.test.espresso.ViewAction {
                        override fun getDescription() = "scroll up to the last exercise"

                        override fun getConstraints() = isAssignableFrom(RecyclerView::class.java)

                        override fun perform(
                            uiController: androidx.test.espresso.UiController,
                            view: View,
                        ) {
                            val scroll = view as RecyclerView
                            val layout = scroll.layoutManager as LinearLayoutManager
                            val last = scroll.adapter!!.itemCount - 1
                            scroll.scrollToPosition(last)
                            awaitCondition(uiController, "last exercise visible") {
                                layout.findLastCompletelyVisibleItemPosition() == last
                            }
                            assertTrue(layout.findFirstVisibleItemPosition() > 0)
                        }
                    }
                )
            assertEquals(before, footerPositions())
            onView(withContentDescription("Search exercises")).perform(replaceText("Bench press"))
            onView(withContentDescription("Select Bench press")).check(matches(isChecked()))

            onView(withContentDescription("Search exercises"))
                .perform(systemTap(), replaceText("Recent curl"))
            val deadline = android.os.SystemClock.uptimeMillis() + 5_000
            var keyboardVisible = false
            while (!keyboardVisible && android.os.SystemClock.uptimeMillis() < deadline) {
                scenario.onActivity { activity ->
                    keyboardVisible =
                        ViewCompat.getRootWindowInsets(activity.window.decorView)
                            ?.isVisible(WindowInsetsCompat.Type.ime()) == true
                }
                if (!keyboardVisible) android.os.SystemClock.sleep(50)
            }
            assertTrue("Search keyboard opens", keyboardVisible)
            onView(withContentDescription("Select Recent curl"))
                .check(matches(org.hamcrest.Matchers.not(isChecked())))
            onView(isAssignableFrom(RecyclerView::class.java)).check { view, _ ->
                val list = view as RecyclerView
                assertEquals(1, list.adapter!!.itemCount)
                val row = list.getChildAt(0)
                val margin = (row.layoutParams as RecyclerView.LayoutParams).bottomMargin
                assertEquals(list.height, row.bottom + margin)
            }
            onView(withContentDescription("Add selected exercises"))
                .check(matches(isCompletelyDisplayed()))
            scenario.onActivity { activity ->
                val decor = activity.window.decorView
                val keyboard =
                    ViewCompat.getRootWindowInsets(decor)!!.getInsets(WindowInsetsCompat.Type.ime())
                        .bottom
                val buttons = arrayListOf<View>()
                decor.findViewsWithText(
                    buttons,
                    "Add selected exercises",
                    View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION,
                )
                val button = buttons.single()
                val location = IntArray(2).also { button.getLocationOnScreen(it) }
                assertTrue(
                    "Button stays above keyboard",
                    location[1] + button.height <= decor.height - keyboard,
                )
            }
            onView(withContentDescription("Add selected exercises")).perform(systemTap())
            assertEquals(
                listOf("bench-press").map(::catalogId),
                LofitRepository(context).data.activeWorkout!!.exercises.map { exercise ->
                    exercise.exerciseId
                },
            )
        }
    }

    @Test
    fun singleAddIgnoresCheckedExercisesAndBackCancelsSelection() {
        seedHistory(workout = true)
        withMainActivity {
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            onView(withContentDescription("Search exercises")).perform(replaceText("Bench press"))
            onView(withContentDescription("Select Bench press")).perform(scrollTo(), tap())
            pressBackTo(withText("Add exercise"))
            assertTrue(LofitRepository(context).data.activeWorkout!!.exercises.isEmpty())
            assertTrue(LofitRepository(context).data.exerciseLastSelectedAt.isEmpty())

            onView(withText("Add exercise")).perform(scrollTo(), tap())
            onView(withContentDescription("Add selected exercises"))
                .check(matches(org.hamcrest.Matchers.not(isEnabled())))
            onView(withContentDescription("Search exercises")).perform(replaceText("Bench press"))
            onView(withContentDescription("Select Bench press")).perform(scrollTo(), tap())
            onView(withContentDescription("Search exercises")).perform(replaceText("Recent curl"))
            onView(withContentDescription("Add Recent curl")).perform(scrollTo(), tap())
            assertEquals(
                listOf("recent-custom").map(::catalogId),
                LofitRepository(context).data.activeWorkout!!.exercises.map { exercise ->
                    exercise.exerciseId
                },
            )
        }
    }

    @Test
    fun routineMultiSelectUsesHistoryAndFallsBackToDefaultSets() {
        seedHistory(routine = true)
        withMainActivity {
            openTestScreen(R.string.nav_routines)
            onView(withText("Edit")).perform(scrollTo(), setupButtonClick)
            onView(withText("Add Exercise")).perform(scrollTo(), tap())
            onView(withContentDescription("Search exercises")).perform(replaceText("Bench press"))
            onView(withContentDescription("Select Bench press")).perform(scrollTo(), tap())
            onView(withContentDescription("Search exercises")).perform(replaceText("Plank"))
            onView(withContentDescription("Select Plank")).perform(scrollTo(), tap())
            onView(withContentDescription("Add selected exercises")).perform(tap())
            onView(withText("Save routine")).perform(scrollTo(), tap())

            val exercises = LofitRepository(context).data.routines.single().exercises
            assertEquals(
                listOf("bench-press", "plank").map(::catalogId),
                exercises.map { exercise -> exercise.exerciseId },
            )
            val (benchPress, plank) = exercises
            val benchSet = benchPress.plannedSets.single()
            assertEquals(20.0, benchSet.weightKg, 0.0)
            assertEquals(8, benchSet.reps)
            assertEquals(listOf(45, 45, 45), plank.plannedSets.map { it.holdSeconds })
        }
    }

    @Test
    fun oldDataUsesHistoryAndResetClearsSelectionRecency() {
        seedHistory()
        val oldState =
            JSONObject(context.readRepositoryStateText()).apply {
                remove("exerciseLastSelectedAt")
            }
        context.writeRepositoryState(oldState)
        val loaded = LofitRepository(context)
        assertTrue(loaded.data.exerciseLastSelectedAt.isEmpty())
        assertEquals(
            listOf("bench-press", "recent-custom").map(::catalogId),
            loaded.data.exercisesByRecency().take(2).map { it.id },
        )
        loaded.data.exerciseLastSelectedAt[catalogId("recent-custom")] = 100
        loaded.save()
        assertEquals(
            100L,
            LofitRepository(context).data.exerciseLastSelectedAt[catalogId("recent-custom")],
        )
        loaded.reset()
        assertTrue(LofitRepository(context).data.exerciseLastSelectedAt.isEmpty())
    }
}
