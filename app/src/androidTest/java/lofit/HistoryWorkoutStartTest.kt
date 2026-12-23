package lofit

import android.net.wifi.WifiManager
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.ListView
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.GeneralClickAction
import androidx.test.espresso.action.Press
import androidx.test.espresso.action.Tap
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.card.MaterialCardView
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryWorkoutStartTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun prepare() {
        instrumentation.grantWorkoutStartPermissions()
        context.clearRepositoryTestData()
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            data.history.add(
                WorkoutSession(
                    name = "Push day",
                    startedAt = 100,
                    completedAt = 200,
                    defaultRestSeconds = 90,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                restSecondsOverride = 75,
                                sets =
                                    mutableListOf(
                                        LoggedSet(type = SetType.NORMAL, weightKg = 67.5, reps = 6)
                                    ),
                            ),
                            WorkoutExercise(
                                exerciseId = catalogId("plank"),
                                plannedSets = mutableListOf(PlannedSet(holdSeconds = 45)),
                            ),
                        ),
                )
            )
            saveHistory()
            save()
        }
    }

    private fun openHistory(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { activity ->
            val root = activity.findViewById<ViewGroup>(android.R.id.content)
            (root.getChildAt(0) as DrawerLayout).openDrawer(GravityCompat.START, false)
        }
        onView(allOf(withText(R.string.nav_history), isClickable())).perform(click())
    }

    private fun benchField(description: String) =
        allOf(
            withContentDescription(description),
            isDescendantOfA(
                allOf(
                    isAssignableFrom(MaterialCardView::class.java),
                    hasDescendant(withText("Bench press")),
                )
            ),
        )

    private fun startFreshWorkout(fromDetails: Boolean) {
        val historyBefore = context.readRepositoryHistory().toString()
        val source = LofitRepository(context).data.history.single()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openHistory(scenario)
            if (fromDetails)
                onView(withContentDescription("View Push day")).perform(scrollTo(), click())
            onView(withContentDescription("Options for Push day")).perform(scrollTo(), click())
            onView(withText("Heart rate data")).check(doesNotExist())
            var deriveBottom = 0
            onView(withText("Derive Routine")).check { view, _ ->
                deriveBottom = IntArray(2).also(view::getLocationOnScreen)[1] + view.height
            }
            onView(withText("Start new workout"))
                .check { view, _ ->
                    assertTrue(IntArray(2).also(view::getLocationOnScreen)[1] >= deriveBottom)
                }
                .perform(click())

            onView(withContentDescription("Workout timer")).check(matches(isDisplayed()))
            onView(benchField("Set 1 done")).check(matches(not(isChecked())))
            onView(benchField("Set 1 weight")).check(matches(withText("67.5")))
            var saved = LofitRepository(context).data
            val fresh = saved.activeWorkout!!
            assertNotEquals(source.id, fresh.id)
            assertEquals("Push day", fresh.name)
            assertTrue(fresh.startedAt > source.completedAt!!)
            assertNull(fresh.completedAt)
            assertNull(fresh.sourceRoutine)
            assertEquals(0, fresh.setCount())
            assertEquals(90, fresh.defaultRestSeconds)
            assertEquals(
                listOf(catalogId("bench-press"), catalogId("plank")),
                fresh.exercises.map { it.exerciseId },
            )
            assertEquals(75, fresh.exercises.first().restSecondsOverride)
            assertEquals(45, fresh.exercises.last().plannedSets.single().holdSeconds)
            assertTrue(saved.routines.isEmpty())

            onView(benchField("Set 1 weight")).perform(replaceText("70"))
            scenario.recreate()
            onView(benchField("Set 1 weight")).check(matches(withText("70")))
            onView(benchField("Set 1 done")).check(matches(not(isChecked())))
            saved = LofitRepository(context).data
            assertEquals(fresh.id, saved.activeWorkout!!.id)
            assertTrue(saved.routines.isEmpty())
            assertEquals(listOf(source.id), saved.history.map { it.id })
            assertEquals(historyBefore, context.readRepositoryHistory().toString())
        }
    }

    @Test fun historyMenuStartsFreshWorkout() = startFreshWorkout(fromDetails = false)

    @Test fun historyDetailMenuStartsFreshWorkout() = startFreshWorkout(fromDetails = true)

    @Test
    fun demoWorkoutsReplayTimestampedReadingsAndUseTheRegularZoneCalculation() {
        val date = LocalDate.now().minusDays(1)
        val birthDate = date.minusYears(40)
        val plans = listOf(listOf(2), listOf(4), listOf(2, 4))
        LofitRepository(context).apply {
            data.debugMode = true
            data.birthDate = birthDate
            plans.forEachIndexed { index, zones ->
                data.history.add(
                    zoneDemoWorkout(date.minusDays((2 - index).toLong()), birthDate, zones)
                )
            }
            saveWorkoutChange()
        }
        val saved = LofitRepository(context).data.history.drop(1)
        assertEquals(plans.size, saved.size)
        saved.zip(plans).forEachIndexed { index, (workout, zones) ->
            val day = date.minusDays((2 - index).toLong())
            val samples = demoHeartRateSamples(workout)!!
            val readings = samples.workoutReadings()
            assertEquals(zones.size * 180, readings.size)
            assertEquals(workout.startedAt, readings.first().time)
            assertEquals(workout.completedAt!!, readings.last().time + 5000L)
            assertTrue(readings.zipWithNext().all { (a, b) -> b.time - a.time == 5000L })
            assertEquals(workout.averageHeartRateBpm, samples.summary().average)
            assertEquals(workout.heartRateMillisByBpm, samples.summary().millisByBpm)
            assertTrue(workout.heartRateZones(day, null).isEmpty())
            assertEquals(zones, workout.heartRateZones(day, birthDate))
            val maximum = heartRateMaximum(day, birthDate)!!
            val totals =
                workout.heartRateMillisByBpm.entries.groupBy { heartRateZone(it.key, maximum) }
            zones.forEach {
                assertEquals(900_000L, totals.getValue(it).sumOf { entry -> entry.value })
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openHistory(scenario)
            onView(withContentDescription("Options for Demo · Zone 2 + 4"))
                .perform(scrollTo(), click())
            onView(withText("Heart rate data")).perform(click())
            onView(isAssignableFrom(ListView::class.java)).check { view, _ ->
                val list = view as ListView
                assertEquals(360, list.count)
                assertEquals("18:00:00 · 113 bpm · Zone 2", list.getItemAtPosition(0))
                assertEquals("18:15:00 · 149 bpm · Zone 4", list.getItemAtPosition(180))
            }
        }
    }

    @Test
    fun savedMonitorGraphExpandsAndCollapsesInHistoryAndDetails() {
        LofitRepository(context).apply {
            val workout = data.history.single()
            workout.intervals[0] = WorkoutInterval(100, 30100)
            saveHeartRates(
                workout.id,
                listOf(
                    HeartRateReading(99, 80),
                    HeartRateReading(100, 100),
                    HeartRateReading(1550, 120),
                    HeartRateReading(28123, 140),
                    HeartRateReading(30100, 200),
                ),
            )
            finishSensorHeartRate(workout)
            saveHistory()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openHistory(scenario)
            val graph = withContentDescription("Heart rate graph")
            val header = onView(withText("♥ 121 bpm · average"))
            fun checkToggle() {
                onView(graph).check(doesNotExist())
                header.perform(scrollTo(), click())
                onView(isRoot()).perform(waitUntilMatches(hasDescendant(graph)))
                onView(graph).check(matches(isDisplayed())).check { view, _ ->
                    assertEquals("Minimum 100 bpm, maximum 140 bpm", view.stateDescription)
                }
                header.perform(click())
                onView(graph).check(matches(not(isDisplayed())))
                header.perform(click())
                onView(graph).check(matches(isDisplayed()))
            }
            checkToggle()
            onView(withContentDescription("View Push day")).perform(scrollTo(), click())
            checkToggle()
        }
    }

    @Test
    fun debugHistoryShowsSavedHeartRatesWithoutHealthConnect() {
        LofitRepository(context).apply {
            data.debugMode = true
            data.history.single().apply {
                averageHeartRateBpm = 150.0
                heartRateMillisByBpm = mapOf(170 to 900_000L, 130 to 900_000L)
            }
            saveWorkoutChange()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openHistory(scenario)
            onView(withText("♥ 150 bpm · average")).check(matches(not(isClickable())))
            onView(withContentDescription("View Push day")).perform(scrollTo(), click())
            onView(withContentDescription("Options for Push day")).perform(scrollTo(), click())
            onView(withText("Heart rate data")).perform(click())
            onView(withText("Saved average · 150 bpm")).check(matches(isDisplayed()))
            onView(withText("15:00 · 130 bpm")).check(matches(isDisplayed()))
            onView(withText("15:00 · 170 bpm")).check(matches(isDisplayed()))
            onView(withText("Close")).perform(click())
            onView(withText("Push day")).check(matches(isDisplayed()))
        }
    }

    @Test
    fun debugHistoryShowsEmptyHeartRateListWhenNoDataIsAvailable() {
        LofitRepository(context).apply {
            data.debugMode = true
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openHistory(scenario)
            onView(withContentDescription("Options for Push day")).perform(scrollTo(), click())
            onView(withText("Heart rate data")).perform(click())
            onView(withText("No saved heart rate data")).check(matches(isDisplayed()))
        }
    }

    private fun checkClearPlace(
        wifi: String?,
        location: WorkoutLocation?,
        fromDetails: Boolean = false,
    ) {
        LofitRepository(context).apply {
            data.debugMode = true
            data.history.single().apply {
                startWifiName = wifi
                startLocation = location
            }
            saveHistory()
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openHistory(scenario)
            if (fromDetails)
                onView(withContentDescription("View Push day")).perform(scrollTo(), click())
            val options = onView(withContentDescription("Options for Push day"))
            options.perform(scrollTo(), click())
            val clearLabel = if (location == null) "Clear Wi-Fi" else "Clear Wi-Fi and location"
            onView(withText(clearLabel)).perform(click())
            val saved = LofitRepository(context).data.history.single()
            assertNull(saved.startWifiName)
            assertNull(saved.startLocation)
            options.perform(scrollTo(), click())
            onView(withText("Set current Wi-Fi")).check(matches(isDisplayed()))
        }
    }

    @Test fun debugHistoryClearsWifiOnly() = checkClearPlace("Gym", null)

    @Test
    fun debugHistoryClearsLocationOnly() =
        checkClearPlace(null, WorkoutLocation(1.0, 2.0), fromDetails = true)

    @Test
    fun debugHistoryClearsWifiAndLocation() = checkClearPlace("Gym", WorkoutLocation(1.0, 2.0))

    @Suppress("DEPRECATION")
    private fun connectedWifiName(): String {
        val ssid = context.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
        assumeTrue(
            "Requires a connected Wi-Fi network",
            !ssid.isNullOrEmpty() && ssid != WifiManager.UNKNOWN_SSID,
        )
        return ssid!!.removeSurrounding("\"")
    }

    private fun tapMuscle(side: MuscleMapSide, x: Float, y: Float) =
        GeneralClickAction(
            Tap.SINGLE,
            { view ->
                val viewport = MuscleMapView.anatomy(context, side, BiologicalGender.MALE).viewport
                val scale = min(view.width / viewport.width(), view.height / viewport.height())
                val location = IntArray(2).also(view::getLocationOnScreen)
                floatArrayOf(
                    location[0] +
                        (view.width - viewport.width() * scale) / 2f +
                        (x - viewport.left) * scale,
                    location[1] +
                        (view.height - viewport.height() * scale) / 2f +
                        (y - viewport.top) * scale,
                )
            },
            Press.FINGER,
            InputDevice.SOURCE_TOUCHSCREEN,
            MotionEvent.BUTTON_PRIMARY,
        )

    private fun checkWorkoutGrid(widthDp: Int, twoColumns: Boolean) {
        val preview = onView(isAssignableFrom(GridLayout::class.java))
        preview.check { view, error ->
            error?.let { throw it }
            view.layoutParams =
                view.layoutParams.apply {
                    width = (widthDp * view.resources.displayMetrics.density).roundToInt()
                }
        }
        preview.check { view, error ->
            error?.let { throw it }
            val grid = view as GridLayout
            val first = grid.getChildAt(0)
            val second = grid.getChildAt(1)
            if (twoColumns) {
                assertEquals(first.top, second.top)
                assertTrue(abs(first.width - second.width) <= 1)
                assertTrue(first.right < second.left)
            } else {
                assertEquals(first.left, second.left)
                assertEquals(grid.width, first.width)
                assertTrue(first.bottom <= second.top)
            }
        }
    }

    @Test
    fun defaultWorkoutSkipsWifiAndLocationWithPermissionGranted() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withContentDescription("${context.getString(R.string.start_workout)} options"))
                .check(doesNotExist())
            onView(withText(R.string.start_workout)).perform(scrollTo(), click())
            val active = LofitRepository(context).data.activeWorkout!!
            assertNull(active.startWifiName)
            assertNull(active.startLocation)
        }
    }

    @Test
    fun startingWorkoutSavesWifiWhenSuggestionsEnabled() {
        val wifiName = connectedWifiName()
        LofitRepository(context).apply {
            data.suggestedWorkoutsEnabled = true
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withText(R.string.start_workout)).perform(scrollTo(), click())
            assertEquals(wifiName, LofitRepository(context).data.activeWorkout!!.startWifiName)
        }
    }

    @Test
    fun debugHistoryWifiOffersExercisesAfterMuscleSelection() {
        LofitRepository(context).apply {
            data.debugMode = true
            data.biologicalGender = BiologicalGender.MALE
            val exercises = data.history.single().exercises
            val sets = exercises.first().sets
            sets[0] = sets.single().copy(completedAt = System.currentTimeMillis() - 7L * 86400000)
            exercises
                .last()
                .sets
                .add(LoggedSet(type = SetType.NORMAL, weightKg = 0.0, holdSeconds = 45))
            exercises.add(
                WorkoutExercise(
                    exerciseId = catalogId("leg-raise"),
                    sets =
                        mutableListOf(LoggedSet(type = SetType.NORMAL, weightKg = 0.0, reps = 8)),
                )
            )
            saveHistory()
            save()
        }
        val wifiName = connectedWifiName()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openHistory(scenario)
            onView(withContentDescription("Options for Push day")).perform(scrollTo(), click())
            onView(withText("Set current Wi-Fi")).perform(click())
            val saved = LofitRepository(context).data.history.single()
            assertEquals(wifiName, saved.startWifiName)
            assertNull(saved.startLocation)
        }
        LofitRepository(context).apply {
            data.suggestedWorkoutsEnabled = true
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            onView(withContentDescription("${context.getString(R.string.start_workout)} options"))
                .perform(scrollTo(), click())
            onView(withText("Suggest workout")).perform(click())
            onView(withText("Bench press")).check(doesNotExist())
            checkWorkoutGrid(280, twoColumns = false)
            checkWorkoutGrid(312, twoColumns = true)
            val frontMap = onView(withContentDescription("Front muscle map"))
            val backMap = onView(withContentDescription("Back muscle map"))
            onView(withText("Front")).check(matches(isChecked()))
            backMap.check(doesNotExist())
            frontMap.check { view, error ->
                error?.let { throw it }
                assertTrue(view.height / view.resources.displayMetrics.density >= 450f)
            }
            frontMap.perform(
                tapMuscle(MuscleMapSide.FRONT, 205f, 442f)
            ) // No biceps exercise found.
            onView(withText("Chest")).check(matches(isChecked()))
            frontMap.perform(tapMuscle(MuscleMapSide.FRONT, 310f, 375f))
            onView(withText("Chest")).check(matches(not(isChecked())))
            onView(withText("Show exercises")).check(matches(not(isEnabled())))
            frontMap.perform(tapMuscle(MuscleMapSide.FRONT, 331f, 516f))
            onView(withText("Abdominals")).check(matches(isChecked()))
            onView(withText("Core")).check(matches(not(isChecked())))
            frontMap.perform(tapMuscle(MuscleMapSide.FRONT, 331f, 516f))
            onView(withText("Abdominals")).check(matches(not(isChecked())))
            onView(withText("Back")).perform(click()).check(matches(isChecked()))
            frontMap.check(doesNotExist())
            backMap.perform(tapMuscle(MuscleMapSide.BACK, 1062f, 575f))
            onView(withText("Core")).check(matches(isChecked()))
            onView(withText("Show exercises")).perform(click())
            scenario.recreate()
            onView(withText("Plank")).check(matches(isDisplayed()))
            onView(withText("Bench press")).check(doesNotExist())
            assertNull(LofitRepository(context).data.activeWorkout)
            pressBack()
            onView(withText("Back")).check(matches(isChecked()))
            backMap.check(matches(isDisplayed()))
            onView(withText("Core")).check(matches(isChecked()))
            onView(withText("Chest")).check(matches(not(isChecked()))).perform(scrollTo(), click())
            onView(withText("Show exercises")).perform(click())
            checkWorkoutGrid(332, twoColumns = true)
            checkWorkoutGrid(300, twoColumns = false)
            onView(withText("Start workout")).perform(click())
            onView(withContentDescription("Workout timer")).check(matches(isDisplayed()))
            val active = LofitRepository(context).data.activeWorkout!!
            assertEquals(wifiName, active.startWifiName)
            assertEquals(
                listOf(catalogId("bench-press"), catalogId("plank")),
                active.exercises.map { it.exerciseId },
            )
        }
    }

    @Test
    fun startingFromHistoryKeepsAnExistingActiveWorkout() {
        val active = WorkoutSession(name = "In progress")
        LofitRepository(context).apply {
            data.activeWorkout = active
            save()
        }
        val historyBefore = context.readRepositoryHistory().toString()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openHistory(scenario)
            onView(withContentDescription("Options for Push day")).perform(scrollTo(), click())
            onView(withText("Start new workout")).perform(click())

            onView(withContentDescription("Workout timer")).check(matches(isDisplayed()))
            val saved = LofitRepository(context).data
            assertEquals(active, saved.activeWorkout)
            assertTrue(saved.routines.isEmpty())
            assertEquals(historyBefore, context.readRepositoryHistory().toString())
        }
    }
}
