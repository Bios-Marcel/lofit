package lofit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyBelow
import androidx.test.espresso.assertion.PositionAssertions.isLeftAlignedWith
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InsightsFlowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private var originalMeals = emptyList<CookedMeal>()
    private val seededMealIds = List(3) { newId() }

    @Before
    fun setup() {
        context.clearRepositoryTestData()
        val repository = LofitRepository(context)
        repository.data.onboardingComplete = true
        repository.data.bodyMetricsEnabled = false
        val curl =
            Exercise(
                catalogId("insights-curl"),
                "Curl",
                ExerciseType.REPETITIONS,
                false,
                "Biceps",
                "",
                custom = true,
            )
        val press =
            Exercise(
                catalogId("insights-press"),
                "Press",
                ExerciseType.REPETITIONS,
                false,
                "Chest",
                "",
                custom = true,
            )
        val run =
            Exercise(
                catalogId("insights-run"),
                "Run",
                ExerciseType.TIMED,
                false,
                "",
                "",
                custom = true,
                cardio = true,
            )
        repository.data.birthDate = today.minusYears(30)
        repository.data.exercises.addAll(listOf(curl, press, run))
        seedWorkout(repository, daysAgo = 39, hour = 12, weight = 75.0, exercise = curl)
        seedWorkout(
            repository,
            daysAgo = 11,
            hour = 10,
            weight = 73.4,
            exercise = press,
            run = run,
            bpm = 120,
        )
        seedWorkout(repository, daysAgo = 11, hour = 14, weight = 73.2, exercise = press, run = run)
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
    fun settingsCanHideAllCardsAndRestoreCardsInFixedOrder() {
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_settings)
            for (card in InsightCard.entries) {
                onView(withContentDescription(card.label))
                    .check(matches(isChecked()))
                    .perform(scrollTo(), tap())
            }
            openInsights()
            onView(withText("Choose cards in Settings → Insight cards."))
                .check(matches(isDisplayed()))
            onView(withContentDescription("4 weeks")).check(doesNotExist())
            for (card in InsightCard.entries) onView(withText(card.label)).check(doesNotExist())

            openTestScreen(R.string.nav_settings)
            for (label in listOf("Nutrition", "Training")) {
                onView(withContentDescription(label))
                    .check(matches(isNotChecked()))
                    .perform(scrollTo(), tap())
            }
            openInsights()
            scenario.recreate()
            onView(withText("Nutrition")).check(isCompletelyBelow(withText("Training")))
            onView(withText("Strength rhythm")).check(doesNotExist())
            onView(withContentDescription("Custom")).perform(scrollTo(), tap())
            onView(withText("Strength rhythm")).check(doesNotExist())
            onView(withText("Nutrition")).check(isCompletelyBelow(withText("Training")))
        }
    }

    @Test
    fun healthShowsFiveBandsAndUpdatesWithTheSelectedDates() {
        val repository = LofitRepository(context)
        repository.data.heightCm = 180.0
        repository.save()
        fun readings(daysAgo: Long, systolic: Int) {
            val time = today.minusDays(daysAgo).atStartOfDay(zone).toInstant().toEpochMilli()
            repository.saveHealthMeasurements(
                listOf(
                    HealthMeasurement(HealthMetric.RESTING_HEART_RATE, 60, time),
                    HealthMeasurement(HealthMetric.SYSTOLIC, systolic, time),
                    HealthMeasurement(HealthMetric.DIASTOLIC, 65, time),
                    HealthMeasurement(HealthMetric.WEIGHT, 7000, time, impedanceOhms = 500),
                )
            )
        }
        readings(11, 115)
        readings(10, 185)
        withMainActivity {
            openInsights()
            onView(withText("At death's door")).perform(scrollTo()).check(matches(isDisplayed()))
            checkMetric("Blood pressure", "1/5")
            checkMetric("Resting heart rate", "5/5")
            checkMetric("Body fat", "5/5")
            onView(withContentDescription("Health trend")).perform(scrollTo()).check { chart, _ ->
                val bitmap = Bitmap.createBitmap(chart.width, chart.height, Bitmap.Config.ARGB_8888)
                chart.draw(Canvas(bitmap))
                // Ignore antialiased edges and glyphs on the date axis.
                val bands =
                    (0 until chart.height)
                        .map { bitmap.getPixel(chart.width - 2, it) }
                        .filter { Color.alpha(it) > 0 }
                        .groupingBy { it }
                        .eachCount()
                        .filterValues { it > chart.height / 10 }
                        .keys
                assertEquals(5, bands.size)
                assertTrue(Color.blue(bands.first()) > Color.red(bands.first()))
                assertTrue(Color.red(bands.last()) > Color.blue(bands.last()))
                val cream = context.getColor(R.color.cream)
                fun hasLine(y: Int) =
                    (chart.width / 2 until chart.width).any {
                        bitmap.getPixel(it, y) == cream
                    }
                assertTrue(hasLine(chart.height / 6))
                assertTrue(hasLine(chart.height / 2))
                assertTrue(hasLine(chart.height * 3 / 4))
                assertTrue(chart.stateDescription.toString().contains("Excellent"))
                assertTrue(chart.stateDescription.toString().contains("At death's door"))
            }
            onView(withText("Scoring")).perform(scrollTo(), tap())
            onView(withText("Health scoring")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("Close")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            onView(withContentDescription("7 days")).perform(scrollTo(), tap())
            onView(withText("Insufficient data")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withContentDescription("Custom")).perform(scrollTo(), tap())
            onView(withContentDescription("Start date")).perform(scrollTo(), tap())
            selectDate(today.minusDays(11))
            onView(withContentDescription("End date")).perform(scrollTo(), tap())
            selectDate(today.minusDays(11))
            onView(withText("Excellent")).perform(scrollTo()).check(matches(isDisplayed()))
            checkMetric("Blood pressure", "5/5")
        }
    }

    @Test
    fun drawerInsightsShowsLiveDataAndUpdatesAllSectionsAcrossRanges() {
        withMainActivity { scenario ->
            onView(withContentDescription("Workout calendar")).check(matches(isDisplayed()))
            onView(withText("Strength rhythm")).check(doesNotExist())
            onView(withText(R.string.start_workout))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            openInsights()
            onView(withContentDescription("Workout calendar")).check(doesNotExist())
            onView(withText(R.string.start_workout)).check(doesNotExist())
            onView(homeTile(R.string.nav_routines)).check(doesNotExist())

            onView(withContentDescription("4 weeks")).check(matches(isSelected()))
            val populatedHeights = cardHeights()
            checkTraining("2", "1")
            checkMetric("Improving", "0")
            checkMetric("Stalled", "0")
            onView(withText("1 unchanged · Stalled after 4 sessions"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            checkMetric("Declining", "0")
            onView(withContentDescription("Strength progress details")).perform(scrollTo(), tap())
            onView(withText("Unchanged")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("Press")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("10 kg × 8 reps → 10 kg × 8 reps"))
                .inRoot(isDialog())
                .check(matches(isDisplayed()))
            onView(withText("Close")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            onView(withContentDescription("Workout activity"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            onView(withContentDescription("Chest, 100% of credited sets"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            checkMetric("Zone 2", "3")
            checkMetric("Zone 4", "3")
            onView(withText("Strength rhythm")).check(isCompletelyBelow(withText("Cardio")))
            onView(withText("Nutrition")).check(isCompletelyBelow(withText("Strength rhythm")))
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
            week.perform(tap())
            week.check { view, _ ->
                assertEquals(selectorY, IntArray(2).also(view::getLocationOnScreen)[1])
            }
            assertEquals(populatedHeights, cardHeights())
            checkTraining("0", "0")
            checkMetric("Stalled", "0")
            onView(withContentDescription("Strength progress details"))
                .check(matches(isNotEnabled()))
            onView(withContentDescription("Workout activity"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            for (region in listOf("Legs", "Arms", "Shoulders", "Back", "Chest", "Core")) {
                onView(withContentDescription("$region, 0% of credited sets"))
                    .perform(scrollTo())
                    .check(matches(isDisplayed()))
            }
            for (zone in listOf(2, 4)) checkMetric("Zone $zone", "0")
            for (zone in listOf(1, 3, 5)) onView(withText("Zone $zone")).check(doesNotExist())
            for (label in
                listOf("Calories", "Protein", "Carbs", "Fat", "Sugar", "Fiber", "Latest weight")) {
                checkMetric(label, "—")
            }
            onView(withText("0 of 7 days")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withContentDescription("Body weight trend"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))

            onView(withContentDescription("12 weeks")).perform(scrollTo(), tap())
            assertEquals(populatedHeights, cardHeights())
            checkTraining("3", "2")
            onView(withContentDescription("Chest, 67% of credited sets"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            checkMetric("Zone 2", "1")
            checkMetric("Zone 4", "1")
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

    @Test
    fun stalledExerciseShowsSessionCountAndDaysBetweenWorkouts() {
        val repository = LofitRepository(context)
        val press = repository.data.exercises.single { it.id == catalogId("insights-press") }
        seedWorkout(repository, daysAgo = 18, hour = 12, weight = 74.0, exercise = press)
        seedWorkout(repository, daysAgo = 4, hour = 12, weight = 73.0, exercise = press)
        repository.save()

        withMainActivity {
            openInsights()
            checkMetric("Stalled", "1")
            onView(withContentDescription("Strength progress details")).perform(scrollTo(), tap())
            onView(allOf(withText("4 sessions · 14 days"), hasSibling(withText("Press"))))
                .inRoot(isDialog())
                .check(matches(isDisplayed()))
            onView(withText("Close")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
        }
    }

    @Test
    fun customDatesApplyToEveryCardAndSurviveRecreationAndPresetSwitches() {
        fun pick(label: String, daysAgo: Long) {
            onView(withContentDescription(label)).perform(scrollTo(), tap())
            selectDate(today.minusDays(daysAgo))
        }
        fun select(label: String) = onView(withContentDescription(label)).perform(scrollTo(), tap())

        withMainActivity { scenario ->
            openInsights()
            select("Custom")
            pick("Start date", 12)
            pick("End date", 11)
            checkTraining("2", "1")
            checkMetric("Stalled", "0")
            onView(withContentDescription("Chest, 100% of credited sets"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            checkMetric("Zone 2", "42")
            checkMetric("Zone 4", "42")
            onView(withText("1 of 2 days")).perform(scrollTo()).check(matches(isDisplayed()))
            checkMetric("Latest weight", formatBodyWeight(73.2))
            checkMetric("Strength days", "1")

            scenario.recreate()
            onView(withContentDescription("Custom")).check(matches(isSelected()))
            onView(withText("1 of 2 days")).perform(scrollTo()).check(matches(isDisplayed()))
            select("7 days")
            onView(withContentDescription("Start date")).check(doesNotExist())
            checkTraining("0", "0")
            select("Custom")
            checkTraining("2", "1")
            select("End date")
            onView(withText(android.R.string.cancel))
                .inRoot(isDialog())
                .perform(tapAndAwaitDismissal())
            onView(withText("1 of 2 days")).perform(scrollTo()).check(matches(isDisplayed()))

            // Moving the end before the start makes both endpoints the chosen day.
            pick("End date", 40)
            checkTraining("0", "0")
            checkMetric("Stalled", "0")
            onView(withText("1 of 1 day")).perform(scrollTo()).check(matches(isDisplayed()))
            checkMetric("Calories", NumberFormat.getIntegerInstance().format(1000))
            checkMetric("Latest weight", "—")
            checkMetric("Strength days", "0")
            pick("Start date", 39)
            checkTraining("1", "1")
            onView(withText("0 of 1 day")).perform(scrollTo()).check(matches(isDisplayed()))
            checkMetric("Latest weight", formatBodyWeight(75.0))
        }
    }

    @Test
    fun cardioGoalsCompareWeeklyMinutesAcrossRangesAndCanBeClearedIndividually() {
        fun edit() = onView(withContentDescription("Edit cardio goals")).perform(scrollTo(), tap())
        fun field(zone: Int) =
            onView(allOf(withHint("No goal"), hasSibling(withText("Zone $zone"))))
                .inRoot(isDialog())

        withMainActivity { scenario ->
            openInsights()
            checkMetric("Zone 2", "150")
            checkMetric("Zone 4", "75")
            edit()
            val save = onView(withText("Save")).inRoot(isDialog())
            field(2).check(matches(withText("150"))).perform(replaceText("6"))
            field(4).check(matches(withText("75"))).perform(replaceText("0"))
            save.perform(tap())
            field(4).check(matches(hasErrorText("Enter a positive whole number")))
            field(4).perform(replaceText("2"))
            save.perform(tapAndAwaitDismissal())
            assertEquals(mapOf(2 to 6, 4 to 2), LofitRepository(context).data.weeklyCardioGoals)
            onView(withContentDescription("Zone 2, 3 min per week, goal 6 min"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            onView(isAssignableFrom(CardioZoneChart::class.java)).check { chart, _ ->
                val bitmap = Bitmap.createBitmap(chart.width, chart.height, Bitmap.Config.ARGB_8888)
                chart.draw(Canvas(bitmap))
                fun hasBar(column: Int, height: Double, color: Int): Boolean {
                    val y = (chart.height * (1 - height)).toInt()
                    val x = chart.width * column / 2 until chart.width * (column + 1) / 2
                    return x.any { bitmap.getPixel(it, y) == context.getColor(color) }
                }
                // Three minutes reaches halfway up the six-minute goal's scale.
                assertTrue(hasBar(0, 0.4, R.color.coral))
                assertTrue(!hasBar(0, 0.6, R.color.coral))
                assertTrue(hasBar(0, 0.9, R.color.sage))
                assertTrue(hasBar(1, 0.4, R.color.coral))
                assertTrue(!hasBar(1, 0.4, R.color.sage))
                assertTrue(hasBar(1, 0.2, R.color.sage))
            }
            onView(withContentDescription("12 weeks")).perform(scrollTo(), tap())
            scenario.recreate()
            onView(withContentDescription("Zone 2, 1 min per week, goal 6 min"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            edit()
            field(2).check(matches(withText("6"))).perform(replaceText(""))
            field(4).check(matches(withText("2")))
            save.perform(tapAndAwaitDismissal())
            assertEquals(mapOf(4 to 2), LofitRepository(context).data.weeklyCardioGoals)
            onView(withText("Zone 2")).check(doesNotExist())
            checkMetric("Zone 4", "1")
            edit()
            field(4).perform(replaceText(""))
            save.perform(tapAndAwaitDismissal())
            scenario.recreate()
            onView(isAssignableFrom(CardioZoneChart::class.java)).check(doesNotExist())
            onView(withText("■ Average")).check(doesNotExist())
            edit()
            field(3).perform(replaceText("20"))
            save.perform(tapAndAwaitDismissal())
            checkMetric("Zone 3", "20")
            onView(withText("Zone 2")).check(doesNotExist())
            onView(withText("Zone 4")).check(doesNotExist())
        }
    }

    private fun cardHeights(): Map<String, Int> =
        listOf("Training", "Muscle balance", "Cardio", "Nutrition", "Weight trend").associateWith {
            title ->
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
        run: Exercise? = null,
        bpm: Int? = null,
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
        if (run != null) {
            val set = PlannedSet(targetZone = 4, actualHoldSeconds = 720)
            val end = start + 720_000
            workout.intervals[0] = WorkoutInterval(start, end)
            workout.exercises.add(
                WorkoutExercise(
                    exerciseId = run.id,
                    plannedSets = mutableListOf(set),
                    sets = mutableListOf(loggedSetFrom(set, run, end)),
                )
            )
            if (bpm != null) workout.heartRateMillisByBpm = mapOf(bpm to 720_000L)
        }
        repository.data.history.add(workout)
        repository.saveBodyWeight(workout, weight)
    }

    private fun meal(id: Long, daysAgo: Long, calories: Double): CookedMeal =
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
