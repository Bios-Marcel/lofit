package lofit

import android.net.wifi.WifiManager
import android.view.InputDevice
import android.view.MotionEvent
import android.widget.GridLayout
import android.widget.ListView
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.GeneralClickAction
import androidx.test.espresso.action.Press
import androidx.test.espresso.action.Tap
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.action.ViewActions.swipeLeft
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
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
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_history)
            if (fromDetails)
                onView(withContentDescription("View Push day")).perform(scrollTo(), tap())
            onView(withContentDescription("Options for Push day")).perform(scrollTo(), tap())
            onMenuItem("Heart rate data").check(doesNotExist())
            var deriveBottom = 0
            onMenuItem("Derive Routine").check { view, _ ->
                deriveBottom = IntArray(2).also(view::getLocationOnScreen)[1] + view.height
            }
            onMenuItem("Start new workout")
                .check { view, _ ->
                    assertTrue(IntArray(2).also(view::getLocationOnScreen)[1] >= deriveBottom)
                }
                .perform(tapAndAwaitDismissal())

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
        withMainActivity {
            openTestScreen(R.string.nav_history)
            openOptionsForSetup("Demo · Zone 2 + 4")
            selectMenuItem("Heart rate data")
            onView(isAssignableFrom(ListView::class.java)).inRoot(isDialog()).check { view, _ ->
                val list = view as ListView
                assertEquals(360, list.count)
                assertEquals("18:00:00 · 113 bpm · Zone 2", list.getItemAtPosition(0))
                assertEquals("18:15:00 · 149 bpm · Zone 4", list.getItemAtPosition(180))
            }
        }
    }

    @Test
    fun savedMonitorGraphHasItsOwnPageInHistoryAndDetails() {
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
        withMainActivity {
            openTestScreen(R.string.nav_history)
            val graph = withContentDescription("Heart rate graph")
            val header = onView(withText("♥ 121 bpm"))
            fun checkPages() {
                onView(withText("Duration: 0:30")).check(matches(isDisplayed()))
                onView(withContentDescription("Front muscle map")).check(matches(isDisplayed()))
                onView(withContentDescription("Muscle visualization pages"))
                    .perform(scrollTo(), swipeLeft())
                onView(withContentDescription("Muscle targeting graph"))
                    .check(matches(isDisplayed()))
                onView(withContentDescription("Heart rate, page 3 of 3")).perform(scrollTo(), tap())
                onView(isRoot()).perform(waitUntilMatches(hasDescendant(graph)))
                onView(graph).perform(waitUntilMatches(isDisplayed())).check { view, _ ->
                    assertEquals("Minimum 100 bpm, maximum 140 bpm", view.stateDescription)
                }
                header.check(matches(isDisplayed()))
            }
            checkPages()
            onView(withContentDescription("View Push day")).perform(scrollTo(), tap())
            checkPages()
            onView(withContentDescription("Options for Push day")).perform(scrollTo(), tap())
            selectMenuItem("Edit")
            checkPages()
        }
    }

    @Test
    fun cardioShowsOnlyHeartRateAndMixedWorkoutsKeepAllThreePages() {
        LofitRepository(context).apply {
            val workout = data.history.single()
            val cardio =
                Exercise(
                    catalogId("run"),
                    "Run",
                    ExerciseType.TIMED,
                    false,
                    "",
                    "",
                    custom = true,
                    cardio = true,
                )
            data.exercises.add(cardio)
            workout.exercises.removeAt(0)
            workout.exercises.add(
                WorkoutExercise(
                    exerciseId = cardio.id,
                    sets =
                        mutableListOf(
                            LoggedSet(type = SetType.NORMAL, weightKg = 0.0, holdSeconds = 30)
                        ),
                )
            )
            workout.intervals[0] = WorkoutInterval(100, 30100)
            saveHeartRates(workout.id, listOf(HeartRateReading(100, 127)))
            finishSensorHeartRate(workout)
            saveWorkoutChange()
        }
        withMainActivity {
            openTestScreen(R.string.nav_history)
            fun checkCardio() {
                val graph = withContentDescription("Heart rate graph")
                onView(isRoot()).perform(waitUntilMatches(hasDescendant(graph)))
                onView(graph).check(matches(isDisplayed()))
                onView(withText("♥ 127 bpm")).check(matches(isDisplayed()))
                onView(withContentDescription("Muscle visualization pages")).check(doesNotExist())
            }
            checkCardio()
            onView(withContentDescription("View Push day")).perform(scrollTo(), tap())
            checkCardio()
            onView(withContentDescription("Options for Push day")).perform(scrollTo(), tap())
            selectMenuItem("Edit")
            checkCardio()
        }
        LofitRepository(context).apply {
            data.history
                .single()
                .exercises
                .first()
                .sets
                .add(LoggedSet(type = SetType.NORMAL, weightKg = 0.0, holdSeconds = 30))
            saveHistory()
        }
        withMainActivity {
            openTestScreen(R.string.nav_history)
            fun checkMixed() {
                onView(withContentDescription("Front muscle map")).check(matches(isDisplayed()))
                onView(withContentDescription("Heart rate, page 3 of 3")).perform(scrollTo(), tap())
                onView(withText("♥ 127 bpm")).perform(waitUntilMatches(isDisplayed()))
            }
            checkMixed()
            onView(withContentDescription("View Push day")).perform(scrollTo(), tap())
            checkMixed()
            onView(withContentDescription("Options for Push day")).perform(scrollTo(), tap())
            selectMenuItem("Edit")
            checkMixed()
        }
    }

    @Test
    fun debugHistoryShowsSavedHeartRatesWithoutHealthConnect() {
        LofitRepository(context).apply {
            data.debugMode = true
            data.history.single().apply {
                bodyWeightKg = 72.5
                averageHeartRateBpm = 150.0
                heartRateMillisByBpm = mapOf(170 to 900_000L, 130 to 900_000L)
            }
            saveWorkoutChange()
        }
        withMainActivity {
            openTestScreen(R.string.nav_history)
            onView(withText("♥ 150 bpm")).check(matches(not(isClickable())))
            onView(withContentDescription("Workout body weight")).check(doesNotExist())
            onView(withContentDescription("View Push day")).perform(scrollTo(), tap())
            onView(withText("Body weight: 72.50 kg")).check(matches(isDisplayed()))
            openOptionsForSetup("Push day")
            selectMenuItem("Heart rate data")
            onView(withText("Saved average · 150 bpm"))
                .inRoot(isDialog())
                .check(matches(isDisplayed()))
            onView(withText("15:00 · 130 bpm")).check(matches(isDisplayed()))
            onView(withText("15:00 · 170 bpm")).check(matches(isDisplayed()))
            onView(withText("Close")).perform(tap())
            onView(withText("Push day")).check(matches(isDisplayed()))
            onView(withContentDescription("Options for Push day")).perform(scrollTo(), tap())
            selectMenuItem("Edit")
            onView(withText("♥ 150 bpm"))
                .check(matches(isDisplayed()))
                .check(matches(not(isClickable())))
            onView(withContentDescription("Heart rate, page 3 of 3")).check(doesNotExist())
        }
    }

    @Test
    fun debugHistoryShowsEmptyHeartRateListWhenNoDataIsAvailable() {
        LofitRepository(context).apply {
            data.debugMode = true
            save()
        }
        withMainActivity {
            openTestScreen(R.string.nav_history)
            openOptionsForSetup("Push day")
            selectMenuItem("Heart rate data")
            onView(withText("No saved heart rate data"))
                .inRoot(isDialog())
                .check(matches(isDisplayed()))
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
        withMainActivity {
            openTestScreen(R.string.nav_history)
            if (fromDetails)
                onView(withContentDescription("View Push day")).perform(scrollTo(), tap())
            openOptionsForSetup("Push day")
            val clearLabel = if (location == null) "Clear Wi-Fi" else "Clear Wi-Fi and location"
            selectMenuItem(clearLabel)
            val saved = LofitRepository(context).data.history.single()
            assertNull(saved.startWifiName)
            assertNull(saved.startLocation)
            openOptionsForSetup("Push day")
            onMenuItem("Set current Wi-Fi").check(matches(isDisplayed()))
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
        withMainActivity {
            onView(withContentDescription("${context.getString(R.string.start_workout)} options"))
                .check(doesNotExist())
            onView(withText(R.string.start_workout)).perform(scrollTo(), tap())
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
        withMainActivity {
            onView(withText(R.string.start_workout)).perform(scrollTo(), tap())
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
        withMainActivity {
            openTestScreen(R.string.nav_history)
            openOptionsForSetup("Push day")
            selectMenuItem("Set current Wi-Fi")
            val saved = LofitRepository(context).data.history.single()
            assertEquals(wifiName, saved.startWifiName)
            assertNull(saved.startLocation)
        }
        LofitRepository(context).apply {
            data.suggestedWorkoutsEnabled = true
            save()
        }
        withMainActivity { scenario ->
            onView(withContentDescription("${context.getString(R.string.start_workout)} options"))
                .perform(scrollTo(), tap())
            selectMenuItem("Suggest workout")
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
            onView(withText("Back")).perform(tap()).check(matches(isChecked()))
            frontMap.check(doesNotExist())
            backMap.perform(tapMuscle(MuscleMapSide.BACK, 1062f, 575f))
            onView(withText("Core")).check(matches(isChecked()))
            onView(withText("Show exercises")).perform(tap())
            scenario.recreate()
            onView(withText("Plank")).check(matches(isDisplayed()))
            onView(withText("Bench press")).check(doesNotExist())
            assertNull(LofitRepository(context).data.activeWorkout)
            pressBack()
            onView(withText("Back")).check(matches(isChecked()))
            backMap.check(matches(isDisplayed()))
            onView(withText("Core")).check(matches(isChecked()))
            onView(withText("Chest")).check(matches(not(isChecked()))).perform(scrollTo(), tap())
            onView(withText("Show exercises")).perform(tap())
            checkWorkoutGrid(332, twoColumns = true)
            checkWorkoutGrid(300, twoColumns = false)
            onView(withText("Start workout")).perform(tap())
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
        withMainActivity {
            openTestScreen(R.string.nav_history)
            openOptionsForSetup("Push day")
            selectMenuItem("Start new workout")

            onView(withContentDescription("Workout timer")).check(matches(isDisplayed()))
            val saved = LofitRepository(context).data
            assertEquals(active, saved.activeWorkout)
            assertTrue(saved.routines.isEmpty())
            assertEquals(historyBefore, context.readRepositoryHistory().toString())
        }
    }
}
