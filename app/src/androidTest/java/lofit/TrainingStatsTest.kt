package lofit

import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.scrollTo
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
class TrainingStatsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun prepareData() {
        context.clearRepositoryTestData()
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            val cardio =
                Exercise(
                    catalogId("custom-run"),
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
    fun insightsShowsCardioZonesAndStrengthRhythmWithoutPaging() {
        val week =
            LocalDate.now()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
        ActivityScenario.launch(MainActivity::class.java).use {
            openInsights()
            onView(withText("Cardio rhythm")).check(doesNotExist())
            onView(withContentDescription("Training trends")).check(doesNotExist())
            onView(withText("Cardio")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withText("Zone 1")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withText("Strength rhythm")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withContentDescription("Week of $week, 0 strength days"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            onView(withText("Muscle balance")).perform(scrollTo()).check(matches(isDisplayed()))
        }
    }
}
