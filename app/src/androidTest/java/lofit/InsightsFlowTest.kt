package lofit

import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyBelow
import androidx.test.espresso.assertion.PositionAssertions.isLeftAlignedWith
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.card.MaterialCardView
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZoneId
import org.hamcrest.Matchers.allOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InsightsFlowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private var originalMeals = emptyList<CookedMeal>()
    private val seededMealIds = listOf("insights-meal-a", "insights-meal-b", "insights-meal-c")

    @Before
    fun setup() {
        context.clearRepositoryTestData()
        val repository = LofitRepository(context)
        repository.data.onboardingComplete = true
        repository.data.bodyMetricsEnabled = false
        val curl =
            Exercise(
                "insights-curl",
                "Curl",
                ExerciseType.REPETITIONS,
                false,
                "Biceps",
                "",
                custom = true,
            )
        val press =
            Exercise(
                "insights-press",
                "Press",
                ExerciseType.REPETITIONS,
                false,
                "Chest",
                "",
                custom = true,
            )
        repository.data.exercises.addAll(listOf(curl, press))
        seedWorkout(repository, daysAgo = 39, hour = 12, weight = 75.0, exercise = curl)
        seedWorkout(repository, daysAgo = 11, hour = 10, weight = 73.4, exercise = press)
        seedWorkout(repository, daysAgo = 11, hour = 14, weight = 73.2, exercise = press)
        repository.save()

        FoodStore(context).use { store ->
            originalMeals = store.mealsBetween(today.minusDays(83), today)
            originalMeals.forEach { store.deleteMeal(it.id) }
            store.log(meal(seededMealIds[0], daysAgo = 12, calories = 800.0))
            store.log(meal(seededMealIds[1], daysAgo = 12, calories = 1200.0))
            store.log(meal(seededMealIds[2], daysAgo = 40, calories = 1000.0))
        }
    }

    @After
    fun cleanup() {
        FoodStore(context).use { store ->
            seededMealIds.forEach(store::deleteMeal)
            originalMeals.asReversed().forEach(store::log)
        }
        context.clearRepositoryTestData()
    }

    @Test
    fun drawerInsightsShowsLiveDataAndUpdatesAllSectionsAcrossRanges() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withContentDescription("Workout calendar")).check(matches(isDisplayed()))
            onView(withContentDescription("Training trends")).check(doesNotExist())
            onView(withText(R.string.start_workout))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            onView(withText("Workout Together")).perform(scrollTo()).check(matches(isDisplayed()))
            openInsights()
            onView(withContentDescription("Workout calendar")).check(doesNotExist())
            onView(withText(R.string.start_workout)).check(doesNotExist())
            onView(withText("Workout Together")).check(doesNotExist())
            onView(withText(R.string.home_show_routines)).check(doesNotExist())

            onView(withContentDescription("4 weeks")).check(matches(isSelected()))
            val populatedHeights = cardHeights()
            checkTraining("2", "1")
            onView(withContentDescription("Workout activity"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            onView(withContentDescription("Chest, 100% of credited sets"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            checkMetric("Calories", NumberFormat.getIntegerInstance().format(2000))
            checkMetric("Sugar", "24")
            onView(withText("Sugar"))
                .check(isCompletelyBelow(withText("Carbs")))
                .check(isLeftAlignedWith(withText("Carbs")))
            checkMetric("Fiber", "16")
            onView(withText("1 of 28 days")).perform(scrollTo()).check(matches(isDisplayed()))
            checkMetric("Latest weight", formatBodyWeight(73.2))
            onView(withContentDescription("Body weight trend"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))

            val week = onView(withContentDescription("7 days")).perform(scrollTo())
            var selectorY = 0
            week.check { view, _ -> selectorY = IntArray(2).also(view::getLocationOnScreen)[1] }
            week.perform(click())
            week.check { view, _ ->
                assertEquals(selectorY, IntArray(2).also(view::getLocationOnScreen)[1])
            }
            assertEquals(populatedHeights, cardHeights())
            checkTraining("0", "0")
            onView(withContentDescription("Workout activity"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            for (region in listOf("Legs", "Arms", "Shoulders", "Back", "Chest", "Core")) {
                onView(withContentDescription("$region, 0% of credited sets"))
                    .perform(scrollTo())
                    .check(matches(isDisplayed()))
            }
            for (label in
                listOf("Calories", "Protein", "Carbs", "Fat", "Sugar", "Fiber", "Latest weight")) {
                checkMetric(label, "—")
            }
            onView(withText("0 of 7 days")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withContentDescription("Body weight trend"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))

            onView(withContentDescription("12 weeks")).perform(scrollTo(), click())
            assertEquals(populatedHeights, cardHeights())
            checkTraining("3", "2")
            onView(withContentDescription("Chest, 67% of credited sets"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            checkMetric("Calories", NumberFormat.getIntegerInstance().format(1500))
            checkMetric("Sugar", "18")
            checkMetric("Fiber", "12")
            onView(withText("2 of 84 days")).perform(scrollTo()).check(matches(isDisplayed()))
            checkMetric("Latest weight", formatBodyWeight(73.2))
            onView(withText("−${formatBodyWeight(1.8)} kg in this range"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))

            scenario.recreate()
            onView(withContentDescription("12 weeks")).check(matches(isSelected()))
            checkTraining("3", "2")
        }
    }

    private fun cardHeights(): Map<String, Int> =
        listOf("Training", "Muscle balance", "Nutrition", "Weight trend").associateWith { title ->
            var height = 0
            onView(
                    allOf(
                        isAssignableFrom(MaterialCardView::class.java),
                        hasDescendant(withText(title)),
                    )
                )
                .check { card, _ -> height = card.height }
            height
        }

    private fun checkTraining(workouts: String, activeDays: String) {
        checkMetric("Workouts", workouts)
        checkMetric("Active days", activeDays)
    }

    private fun checkMetric(label: String, value: String) {
        onView(allOf(withText(value), hasSibling(withText(label))))
            .perform(scrollTo())
            .check(matches(isDisplayed()))
    }

    private fun seedWorkout(
        repository: LofitRepository,
        daysAgo: Long,
        hour: Int,
        weight: Double,
        exercise: Exercise,
    ) {
        val start = today.minusDays(daysAgo).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        val workout =
            WorkoutSession(name = "Strength", startedAt = start, completedAt = start + 60_000)
        workout.exercises.add(
            WorkoutExercise(
                exerciseId = exercise.id,
                sets =
                    mutableListOf(
                        LoggedSet(
                            type = SetType.NORMAL,
                            weightKg = 10.0,
                            reps = 8,
                            completedAt = start,
                        )
                    ),
            )
        )
        repository.data.history.add(workout)
        repository.saveBodyWeight(workout, weight)
    }

    private fun meal(id: String, daysAgo: Long, calories: Double): CookedMeal =
        CookedMeal(
            id,
            "Lunch",
            today.minusDays(daysAgo),
            listOf(
                CookedItem(
                    "Lunch",
                    FoodMetric.inputs.associateWith { 0.0 } +
                        mapOf(
                            FoodMetric.CALORIES to calories,
                            FoodMetric.CARBS to 50.0,
                            FoodMetric.SUGAR to 12.0,
                            FoodMetric.FIBER to 8.0,
                        ),
                )
            ),
        )
}
