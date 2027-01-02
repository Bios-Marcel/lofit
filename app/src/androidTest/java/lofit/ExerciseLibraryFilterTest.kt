package lofit

import android.Manifest
import android.widget.EditText
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.*
import androidx.test.espresso.assertion.ViewAssertions.*
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.ZoneId
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExerciseLibraryFilterTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun resetData() {
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        context.clearRepositoryTestData()
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            listOf("Recent curl", "Unused curl").forEach { name ->
                data.exercises.add(
                    Exercise(
                        catalogId(name),
                        name,
                        ExerciseType.REPETITIONS,
                        false,
                        "Biceps",
                        "",
                        custom = true,
                    )
                )
            }
            data.exerciseLastSelectedAt[catalogId("Recent curl")] = 30
            data.history.add(
                WorkoutSession(
                    name = "Past",
                    completedAt = 20,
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
                            )
                        ),
                )
            )
            saveHistory()
            save()
        }
    }

    private fun search(query: String) {
        onView(withHint("Search name or muscle")).perform(scrollTo(), replaceText(query))
    }

    private fun exerciseName(name: String) =
        onView(allOf(withText(name), not(isAssignableFrom(EditText::class.java))))

    private fun expandedNote() = onView(withText("No matches in Recent. Searching all exercises."))

    @Test
    fun libraryShowsLoggedSetsWithPresetsAndInclusiveCustomDates() {
        val today = LocalDate.now()
        LofitRepository(context).apply {
            for (days in listOf(0L, 35L, 70L)) {
                val time =
                    today
                        .minusDays(days)
                        .atStartOfDay(ZoneId.systemDefault())
                        .toInstant()
                        .toEpochMilli()
                val item =
                    WorkoutExercise(
                        exerciseId = catalogId("Recent curl"),
                        sets =
                            mutableListOf(
                                LoggedSet(
                                    type = SetType.NORMAL,
                                    weightKg = 15.0,
                                    reps = 9,
                                    completedAt = time,
                                )
                            ),
                    )
                data.history.add(
                    WorkoutSession(
                        name = "Session $days",
                        startedAt = time,
                        completedAt = time,
                        exercises = mutableListOf(item),
                    )
                )
            }
            saveHistory()
        }
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_exercises)
            onView(withText("Custom")).perform(scrollTo(), tap())
            search("Recent curl")
            onView(withContentDescription("View Recent curl set history"))
                .perform(scrollTo(), tap())
            onView(withText("4 weeks")).check(matches(isSelected()))
            onView(withText("Session 0")).check(matches(isDisplayed()))
            onView(withText("1.  15 kg × 9 reps")).check(matches(isDisplayed()))
            onView(withText("Session 35")).check(doesNotExist())
            onView(withText("8 weeks")).perform(tap())
            onView(withText("Session 35")).check(matches(isDisplayed()))
            onView(withText("Session 70")).check(doesNotExist())
            onView(withText("12 weeks")).perform(tap())
            onView(withText("Session 70")).check(matches(isDisplayed()))
            onView(withContentDescription("From date")).perform(tap())
            selectDate(today.minusDays(35))
            onView(withText("Session 70")).check(doesNotExist())
            onView(withContentDescription("To date")).perform(tap())
            selectDate(today.minusDays(35))
            scenario.recreate()
            onView(withText("Session 0")).check(doesNotExist())
            onView(withText("Session 35")).check(matches(isDisplayed()))
            onView(withText("12 weeks")).check(matches(not(isSelected())))
            pressBack()
            onView(withText("Custom")).check(matches(isChecked()))
            onView(withHint("Search name or muscle")).check(matches(withText("Recent curl")))
            search("Unused curl")
            onView(withContentDescription("View Unused curl set history"))
                .perform(scrollTo(), tap())
            onView(withText("4 weeks")).check(matches(isSelected()))
            onView(withText("No sets in this date range.")).check(matches(isDisplayed()))
        }
    }

    @Test
    fun recentIsDefaultAndFiltersKeepSearchQuery() {
        withMainActivity {
            openTestScreen(R.string.nav_exercises)
            onView(withText("Recent")).check(matches(isChecked()))
            exerciseName("Unused curl").check(doesNotExist())
            exerciseName("Plank").check(doesNotExist())
            var recentTop = 0
            exerciseName("Recent curl").check { view, _ ->
                recentTop = IntArray(2).also { view.getLocationOnScreen(it) }[1]
            }
            exerciseName("Bench press").check { view, _ ->
                val benchTop = IntArray(2).also { view.getLocationOnScreen(it) }[1]
                assertTrue(recentTop < benchTop)
            }

            onView(withText("Custom")).perform(scrollTo(), tap())
            exerciseName("Bench press").check(doesNotExist())
            exerciseName("Recent curl").check(matches(isDisplayed()))
            exerciseName("Unused curl").check(matches(isDisplayed()))
            search("Unused curl")
            exerciseName("Recent curl").check(doesNotExist())
            exerciseName("Unused curl").check(matches(isDisplayed()))
            onView(withText("Recent")).perform(scrollTo(), tap())
            onView(withText("Recent")).check(matches(isChecked()))
            expandedNote().check(matches(isDisplayed()))
            exerciseName("Unused curl").check(matches(isDisplayed()))
            onView(withText("All")).perform(scrollTo(), tap())
            expandedNote().check(matches(not(isDisplayed())))
            onView(withHint("Search name or muscle")).check(matches(withText("Unused curl")))
            exerciseName("Unused curl").check(matches(isDisplayed()))
            search("Bench press")
            exerciseName("Bench press").check(matches(isDisplayed()))
            onView(withText("Custom")).perform(scrollTo(), tap())
            onView(withText("No matching exercises.")).check(matches(isDisplayed()))
        }
    }

    @Test
    fun recentSearchExpandsOnlyWhileThereAreNoRecentMatches() {
        withMainActivity {
            openTestScreen(R.string.nav_exercises)
            search("Plank")
            onView(withText("Recent")).check(matches(isChecked()))
            expandedNote().check(matches(isDisplayed()))
            exerciseName("Plank").perform(scrollTo()).check(matches(isDisplayed()))

            search("curl")
            expandedNote().check(matches(not(isDisplayed())))
            exerciseName("Recent curl").check(matches(isDisplayed()))
            exerciseName("Unused curl").check(doesNotExist())

            search("nonexistent exercise")
            expandedNote().check(matches(isDisplayed()))
            onView(withText("No matching exercises.")).check(matches(isDisplayed()))
            search("")
            expandedNote().check(matches(not(isDisplayed())))
            exerciseName("Bench press").check(matches(isDisplayed()))
        }
    }

    @Test
    fun cardioLabelReplacesPrimaryMuscleAndCanBeSearchedWithOrWithoutAMuscle() {
        LofitRepository(context).apply {
            listOf("Cycle" to "Chest", "Walk" to "").forEach { (name, primary) ->
                data.exercises.add(
                    Exercise(
                        catalogId(name),
                        name,
                        ExerciseType.TIMED,
                        false,
                        primary,
                        "",
                        custom = true,
                        cardio = true,
                    )
                )
            }
            save()
        }
        withMainActivity {
            openTestScreen(R.string.nav_exercises)
            onView(withText("Custom")).perform(scrollTo(), tap())
            listOf("Cycle", "Walk").forEach { name ->
                search("cardio $name")
                exerciseName(name).check(matches(isDisplayed()))
                onView(withText("Cardio")).check(matches(isDisplayed()))
                onView(withText("Chest")).check(doesNotExist())
            }
            search("Recent curl")
            onView(withText("Biceps")).check(matches(isDisplayed()))
            onView(withText("Cardio")).check(doesNotExist())
        }
    }

    @Test
    fun emptyRecentStillAllowsBrowsingAllAndCustomExercises() {
        LofitRepository(context).apply {
            data.exerciseLastSelectedAt.clear()
            data.history.clear()
            saveHistory()
            save()
        }
        withMainActivity {
            openTestScreen(R.string.nav_exercises)
            onView(withText("Recent")).check(matches(isChecked()))
            onView(withText("No matching exercises.")).check(matches(isDisplayed()))
            expandedNote().check(matches(not(isDisplayed())))
            search("Bench press")
            expandedNote().check(matches(isDisplayed()))
            exerciseName("Bench press").check(matches(isDisplayed()))
            onView(withText("All")).perform(scrollTo(), tap())
            exerciseName("Bench press").check(matches(isDisplayed()))
            search("")
            onView(withText("Custom")).perform(scrollTo(), tap())
            exerciseName("Recent curl").check(matches(isDisplayed()))
            exerciseName("Unused curl").check(matches(isDisplayed()))
        }
    }
}
