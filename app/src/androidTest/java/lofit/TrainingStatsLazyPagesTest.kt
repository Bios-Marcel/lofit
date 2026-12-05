package lofit

import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.*
import androidx.test.espresso.assertion.ViewAssertions.*
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrainingStatsLazyPagesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun prepareData() {
        context.clearRepositoryTestData()
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            val cardio =
                Exercise(
                    "custom-run",
                    "Run",
                    ExerciseType.TIMED,
                    false,
                    "Legs",
                    "",
                    custom = true,
                    cardio = true,
                )
            data.exercises.add(cardio)
            val now = System.currentTimeMillis()
            data.history.add(
                WorkoutSession(
                    name = cardio.name,
                    startedAt = now,
                    completedAt = now,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = cardio.id,
                                sets =
                                    mutableListOf(
                                        LoggedSet(
                                            type = SetType.NORMAL,
                                            weightKg = 0.0,
                                            holdSeconds = 60,
                                        )
                                    ),
                            )
                        ),
                )
            )
            save()
            saveHistory()
        }
    }

    @Test
    fun hiddenStatsAppearOnlyWhenSelectedAndRetainTheirControls() {
        val week =
            LocalDate.now()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withText("Cardio rhythm")).check(doesNotExist())
            onView(withText("Strength rhythm")).check(doesNotExist())
            onView(withText("Muscle balance")).check(doesNotExist())
            onView(withContentDescription("Cardio rhythm, page 2 of 4"))
                .perform(scrollTo(), click())
            onView(withText("Cardio rhythm")).check(matches(isDisplayed()))
            onView(withContentDescription("Week of $week, 1 cardio day"))
                .check(matches(isDisplayed()))
            onView(withText("Strength rhythm")).check(doesNotExist())
            onView(withContentDescription("Strength rhythm, page 3 of 4")).perform(click())
            onView(withText("Strength rhythm")).check(matches(isDisplayed()))
            onView(withContentDescription("Week of $week, 0 strength days"))
                .check(matches(isDisplayed()))
            onView(withText("Muscle balance")).check(doesNotExist())
            onView(withContentDescription("Muscle balance, page 4 of 4"))
                .perform(scrollTo(), click())
            onView(withText("Muscle balance")).check(matches(isDisplayed()))
            onView(withText("7d")).perform(click()).check(matches(isSelected()))
            onView(withContentDescription("Strength rhythm, page 3 of 4")).perform(click())
            onView(withContentDescription("Muscle balance, page 4 of 4")).perform(click())
            onView(withText("7d")).check(matches(isSelected()))
        }
    }

    @Test
    fun swipingLoadsTheRevealedPage() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withContentDescription("Calendar and training stats"))
                .perform(scrollTo(), swipeLeft())
            onView(withText("Cardio rhythm")).check(matches(isDisplayed()))
            onView(withContentDescription("Calendar and training stats")).perform(swipeLeft())
            onView(withText("Strength rhythm")).check(matches(isDisplayed()))
            onView(withText("Muscle balance")).check(doesNotExist())
        }
    }
}
