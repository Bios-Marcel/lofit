package lofit

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.DatePicker
import android.widget.EditText
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onData
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.Espresso.pressBackUnconditionally
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.pressImeActionButton
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.action.ViewActions.swipeLeft
import androidx.test.espresso.action.ViewActions.swipeRight
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyAbove
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyLeftOf
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.RootMatchers.isPlatformPopup
import androidx.test.espresso.matcher.ViewMatchers.Visibility
import androidx.test.espresso.matcher.ViewMatchers.hasDescendant
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isChecked
import androidx.test.espresso.matcher.ViewMatchers.isClickable
import androidx.test.espresso.matcher.ViewMatchers.isCompletelyDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.isSelected
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility
import androidx.test.espresso.matcher.ViewMatchers.withHint
import androidx.test.espresso.matcher.ViewMatchers.withParent
import androidx.test.espresso.matcher.ViewMatchers.withSpinnerText
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.espresso.util.TreeIterables
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matcher
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.startsWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkoutFlowTest {
    @Before
    fun clearStoredData() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.grantWorkoutStartPermissions()
        healthReadPermissions().forEach(instrumentation::ensurePermission)
        context.getSystemService(NotificationManager::class.java).cancelAll()
        context.clearRepositoryTestData()
        LofitRepository(context).apply {
            data.bodyMetricsEnabled = false
            data.onboardingComplete = true
            save()
        }
    }

    @Test
    fun exerciseInfoShowsLastLoggedExerciseAndPrimaryMuscleDates() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val benchTime = Instant.parse("2025-01-02T12:00:00Z").toEpochMilli()
        val chestTime = Instant.parse("2025-01-03T12:00:00Z").toEpochMilli()
        val secondaryTime = Instant.parse("2025-01-04T12:00:00Z").toEpochMilli()
        fun done(id: String, time: Long): WorkoutExercise {
            val plan = PlannedSet(weightKg = 20.0, reps = 8)
            return WorkoutExercise(
                exerciseId = catalogId(id),
                plannedSets = mutableListOf(plan),
                sets =
                    mutableListOf(
                        LoggedSet(
                            type = SetType.NORMAL,
                            weightKg = 20.0,
                            reps = 8,
                            completedAt = time,
                            plannedSetId = plan.id,
                        )
                    ),
            )
        }
        LofitRepository(context).apply {
            data.history.add(
                WorkoutSession(
                    name = "Recent workout",
                    startedAt = chestTime - 60_000,
                    completedAt = secondaryTime + 60_000,
                    exercises =
                        mutableListOf(
                            done("push-up", chestTime),
                            done("bench-dips", secondaryTime),
                            done("cossack-squat", chestTime),
                            done("barbell-squat", secondaryTime),
                            WorkoutExercise(exerciseId = catalogId("bench-press")),
                        ),
                )
            )
            data.history.add(
                WorkoutSession(
                    name = "Older workout",
                    startedAt = benchTime - 60_000,
                    completedAt = benchTime + 60_000,
                    exercises = mutableListOf(done("bench-press", benchTime)),
                )
            )
            saveHistory()
        }
        seedWorkout(
            done("bench-press", System.currentTimeMillis()),
            WorkoutExercise(exerciseId = catalogId("cossack-squat")),
        )

        withMainActivity {
            openOptionsForSetup("Bench press")
            selectMenuItem("Info")
            val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            val message =
                "Chest last trained as primary: ${format.format(Date(chestTime))}\n\n" +
                    "Exercise last done: ${format.format(Date(benchTime))}"
            onView(withText(message)).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("OK")).inRoot(isDialog()).perform(tap())
            onView(withContentDescription("Options for Bench press")).check(matches(isDisplayed()))
            openOptionsForSetup("Cossack squat")
            selectMenuItem("Info")
            val cossackInfo =
                "Quadriceps last trained as primary: ${format.format(Date(secondaryTime))}\n\n" +
                    "Adductors last trained as primary: ${format.format(Date(chestTime))}\n\n" +
                    "Exercise last done: ${format.format(Date(chestTime))}"
            onView(withText(cossackInfo)).inRoot(isDialog()).check(matches(isDisplayed()))
        }
    }

    @Test
    fun exerciseInfoShowsNeverWhenThereAreNoLoggedSets() {
        val exercise =
            Exercise(
                id = catalogId("side-steps"),
                name = "Side steps",
                type = ExerciseType.REPETITIONS,
                asymmetric = true,
                primaryMuscle = "",
                secondaryMuscles = "",
                custom = true,
                cardio = true,
            )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LofitRepository(context).apply {
            data.exercises.add(exercise)
            save()
        }
        seedWorkout(
            WorkoutExercise(exerciseId = catalogId("bench-press")),
            WorkoutExercise(exerciseId = exercise.id),
        )

        withMainActivity {
            openOptionsForSetup("Bench press")
            selectMenuItem("Info")
            onView(withText("Chest last trained as primary: Never\n\nExercise last done: Never"))
                .inRoot(isDialog())
                .check(matches(isDisplayed()))
            onView(withText("OK")).inRoot(isDialog()).perform(tap())

            openOptionsForSetup("Side steps")
            onMenuItem("Info")
                .check { view, error ->
                    if (error != null) throw error
                    val menu =
                        generateSequence(view.parent) { it.parent }
                            .filterIsInstance<ListView>()
                            .first()
                    assertEquals(menu.count - 1, menu.getPositionForView(view))
                }
                .perform(tapAndAwaitDismissal())
            onView(withText("Exercise last done: Never"))
                .inRoot(isDialog())
                .check(matches(isDisplayed()))
        }
    }

    @Test
    fun onboarding_heightSurvivesRecreationAndCanBeChangedOrCleared() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LofitRepository(context).apply {
            data.onboardingComplete = false
            data.heightCm = null
            save()
        }
        val height = withContentDescription("Height")
        withMainActivity { scenario ->
            onView(height).perform(scrollTo(), replaceText("178,5"))
            scenario.recreate()
            onView(height).check(matches(withText("178,5")))
            assertNull(LofitRepository(context).data.heightCm)
            onView(withText("Get started")).perform(scrollTo(), tap())
            assertEquals(178.5, LofitRepository(context).data.heightCm!!, 0.0)
            openTestScreen(R.string.nav_settings)
            onView(height).perform(scrollTo(), replaceText("180"))
            onView(height).perform(replaceText("0"))
            assertEquals(180.0, LofitRepository(context).data.heightCm!!, 0.0)
            scenario.recreate()
            openTestScreen(R.string.nav_settings)
            onView(height).check(matches(withText("180"))).perform(scrollTo(), replaceText(""))
            assertNull(LofitRepository(context).data.heightCm)
        }
    }

    @Test
    fun onboarding_birthDateSurvivesRecreationAndCanBeChangedAndClearedInSettings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LofitRepository(context).apply {
            data.onboardingComplete = false
            save()
        }
        fun pick(date: LocalDate) {
            onView(isAssignableFrom(DatePicker::class.java))
                .inRoot(isDialog())
                .perform(
                    object : ViewAction {
                        override fun getConstraints() = isAssignableFrom(DatePicker::class.java)

                        override fun getDescription() = "Choose birth date"

                        override fun perform(controller: UiController, view: View) {
                            (view as DatePicker).updateDate(
                                date.year,
                                date.monthValue - 1,
                                date.dayOfMonth,
                            )
                        }
                    }
                )
            onView(withText(android.R.string.ok)).inRoot(isDialog()).perform(tapAndAwaitDismissal())
        }
        val date = LocalDate.of(1992, 2, 29)
        val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        withMainActivity { scenario ->
            onView(withContentDescription("Maximum heart rate")).check(doesNotExist())
            onView(withText("Set birth date")).perform(scrollTo(), tap())
            pick(date)
            scenario.recreate()
            onView(withText(date.format(format))).check(matches(isDisplayed()))
            assertNull(LofitRepository(context).data.birthDate)
            onView(withText("Get started")).perform(scrollTo(), tap())
            assertEquals(date, LofitRepository(context).data.birthDate)
            openTestScreen(R.string.nav_settings)
            onView(withText(date.format(format))).perform(scrollTo(), tap())
            val changed = date.plusDays(1)
            pick(changed)
            assertEquals(changed, LofitRepository(context).data.birthDate)
            onView(withText(changed.format(format))).perform(scrollTo(), tap())
            onView(withText("Clear")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertNull(LofitRepository(context).data.birthDate)
        }
    }

    @Test
    fun settings_maximumHeartRatePersistsAndCanBeCleared() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val field = withContentDescription("Maximum heart rate")
        LofitRepository(context).apply {
            data.birthDate = LocalDate.now().minusYears(30)
            save()
        }
        withMainActivity {
            openTestScreen(R.string.nav_settings)
            onView(field).check(matches(withHint("Automatic · 187 bpm")))
            onView(withText("Female")).perform(tap())
            onView(field).check(matches(withHint("Automatic · 187 bpm")))
            onView(field).perform(scrollTo(), replaceText("188"))
            assertEquals(188, LofitRepository(context).data.maximumHeartRateBpm)
            onView(field).perform(replaceText("0"))
            assertEquals(188, LofitRepository(context).data.maximumHeartRateBpm)
        }
        withMainActivity {
            openTestScreen(R.string.nav_settings)
            onView(field).perform(scrollTo()).check(matches(withText("188")))
            onView(field).perform(replaceText("")).check(matches(withHint("Automatic · 187 bpm")))
            assertNull(LofitRepository(context).data.maximumHeartRateBpm)
        }
    }

    @Test
    fun onboarding_femaleAndHealthDeclinedPersistAcrossRestart() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        LofitRepository(context).apply {
            data.bodyMetricsEnabled = null
            data.onboardingComplete = false
            save()
        }
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)

        onView(withText("Welcome to Lofit")).check(matches(isDisplayed()))
        onView(withText("Biological gender")).check(matches(isDisplayed()))
        onView(withText("Female")).perform(tap())
        onView(withContentDescription("Health Connect integration"))
            .check(matches(not(isChecked())))
        onView(withText("Record celebrations")).check(doesNotExist())
        onView(withContentDescription("Progression"))
            .perform(scrollTo())
            .check(matches(isChecked()))
        onView(withText("Get started")).perform(scrollTo(), tap())
        assertEquals(BiologicalGender.FEMALE, LofitRepository(context).data.biologicalGender)
        assertTrue(LofitRepository(context).data.onboardingComplete)
        assertEquals(false, LofitRepository(context).data.bodyMetricsEnabled)
        assertTrue(LofitRepository(context).data.progression.enabled)
        instrumentation.runOnMainSync { activity.finish() }

        val restarted = instrumentation.startActivitySync(intent)
        onView(withText("Welcome to Lofit")).check(doesNotExist())
        onView(withText(R.string.start_workout)).perform(tap())
        assertEquals(false, LofitRepository(context).data.bodyMetricsEnabled)
        assertEquals(null, LofitRepository(context).data.activeWorkout!!.bodyWeightKg)
        instrumentation.runOnMainSync { restarted.finish() }
    }

    @Test
    fun onboarding_soundChoiceSurvivesRecreationAndLeavesVibrationOn() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LofitRepository(context).apply {
            data.onboardingComplete = false
            save()
        }
        withMainActivity { scenario ->
            onView(withText("Vibration")).check(doesNotExist())
            val sound = onView(withContentDescription("Sound"))
            sound.perform(scrollTo()).check(matches(isChecked())).perform(tap())
            assertTrue(LofitRepository(context).data.soundCuesEnabled)
            scenario.recreate()
            sound.perform(scrollTo()).check(matches(not(isChecked())))
            onView(withText("Get started")).perform(scrollTo(), tap())
            val saved = LofitRepository(context).data
            assertFalse(saved.soundCuesEnabled)
            assertTrue(saved.vibrationCuesEnabled)
            scenario.recreate()
            openTestScreen(R.string.nav_settings)
            sound.perform(scrollTo()).check(matches(not(isChecked())))
            onView(withContentDescription("Vibration"))
                .perform(scrollTo())
                .check(matches(isChecked()))
        }
    }

    @Test
    fun onboarding_progressionChoiceSurvivesRecreationAndPersists() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LofitRepository(context).apply {
            data.onboardingComplete = false
            data.progression = data.progression.copy(sessions = 3)
            save()
        }
        withMainActivity { scenario ->
            val toggle = onView(withContentDescription("Progression"))
            toggle.perform(scrollTo()).check(matches(isChecked())).perform(tap())
            assertTrue(LofitRepository(context).data.progression.enabled)
            scenario.recreate()
            toggle.perform(scrollTo()).check(matches(not(isChecked())))
            onView(withText("Get started")).perform(scrollTo(), tap())
            assertFalse(LofitRepository(context).data.suggestedWorkoutsEnabled)
            assertEquals(
                ProgressionSettings(enabled = false, sessions = 3),
                LofitRepository(context).data.progression,
            )
            scenario.recreate()
            openTestScreen(R.string.nav_settings)
            toggle.perform(scrollTo()).check(matches(not(isChecked())))
        }
    }

    @Test
    fun onboarding_suggestedWorkoutsChoiceSurvivesRecreationAndShowsMenuItem() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LofitRepository(context).apply {
            data.onboardingComplete = false
            save()
        }
        withMainActivity { scenario ->
            val toggle = onView(withContentDescription("Suggested workouts"))
            toggle.perform(scrollTo()).check(matches(not(isChecked()))).perform(tap())
            assertFalse(LofitRepository(context).data.suggestedWorkoutsEnabled)
            scenario.recreate()
            toggle.perform(scrollTo()).check(matches(isChecked()))
            onView(withText("Get started")).perform(scrollTo(), tap())
            val saved = LofitRepository(context).data
            assertTrue(saved.suggestedWorkoutsEnabled)
            assertTrue(saved.progression.enabled)
            scenario.recreate()
            onView(withContentDescription("${context.getString(R.string.start_workout)} options"))
                .perform(scrollTo(), tap())
            onMenuItem("Suggest workout").check(matches(isDisplayed()))
            onMenuItem("Open .workout file").check(matches(isDisplayed()))
        }
    }

    @Test
    fun onboarding_healthIntegrationCanBeEnabled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        LofitRepository(context).apply {
            data.bodyMetricsEnabled = null
            data.onboardingComplete = false
            save()
        }
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )

        onView(withContentDescription("Health Connect integration")).perform(tap())
        assertEquals(null, LofitRepository(context).data.bodyMetricsEnabled)
        onView(withText("Get started")).perform(scrollTo(), tap())
        assertEquals(true, LofitRepository(context).data.bodyMetricsEnabled)
        onView(withText("Welcome to Lofit")).check(doesNotExist())
        instrumentation.runOnMainSync { activity.finish() }
    }

    @Test
    fun muscleMaps_usePlannedRoutineSetsAndOnlyLoggedHistorySets() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        LofitRepository(context).apply {
            data.routines.add(
                Routine(
                    name = "Map routine",
                    exercises =
                        mutableListOf(
                            RoutineExercise(
                                exerciseId = catalogId("bench-press"),
                                plannedSets = MutableList(8) { PlannedSet() },
                            ),
                            RoutineExercise(
                                exerciseId = catalogId("cossack-squat"),
                                plannedSets = MutableList(8) { PlannedSet() },
                            ),
                        ),
                )
            )
            data.history.add(
                WorkoutSession(
                    name = "Map workout",
                    completedAt = 200,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                plannedSets = MutableList(8) { PlannedSet() },
                                sets =
                                    MutableList(4) {
                                        LoggedSet(type = SetType.NORMAL, weightKg = 20.0, reps = 8)
                                    },
                            ),
                            WorkoutExercise(
                                exerciseId = catalogId("barbell-curl"),
                                plannedSets = MutableList(8) { PlannedSet() },
                            ),
                        ),
                )
            )
            saveHistory()
            save()
        }
        withMainActivity {
            fun checkMaps(chest: Int, triceps: Int, cossacks: Boolean) {
                onView(withContentDescription("Front muscle map")).perform(scrollTo()).check {
                    view,
                    _ ->
                    val state = view.stateDescription.toString()
                    assertTrue(state, state.contains("Chest $chest%"))
                    assertFalse(state, state.contains("Biceps"))
                    if (cossacks) {
                        assertTrue(state, state.contains("Quadriceps 75%"))
                        assertTrue(state, state.contains("Adductors 75%"))
                    }
                }
                onView(withContentDescription("Back muscle map")).perform(scrollTo()).check {
                    view,
                    _ ->
                    val state = view.stateDescription.toString()
                    assertTrue(state, state.contains("Triceps $triceps%"))
                    if (cossacks) assertTrue(state, state.contains("Adductors 75%"))
                }
                val inMaps = isDescendantOfA(isAssignableFrom(MuscleMapPair::class.java))
                onView(allOf(inMaps, withText("Front"))).check(doesNotExist())
                onView(allOf(inMaps, withText("Back"))).check(doesNotExist())
                onView(withContentDescription("Muscle maps, page 1 of 2"))
                    .check(matches(isSelected()))
                onView(withContentDescription("Muscle visualization pages"))
                    .perform(scrollTo(), swipeLeft())
                onView(withContentDescription("Muscle targeting graph"))
                    .check(matches(isDisplayed()))
                    .check { view, _ ->
                        assertEquals(
                            if (cossacks) "Legs 33%, Arms 11%, Shoulders 11%, Back 0%, Chest 45%"
                            else "Legs 0%, Arms 17%, Shoulders 17%, Back 0%, Chest 66%",
                            view.stateDescription.toString(),
                        )
                    }
                onView(withContentDescription("Muscle targeting, page 2 of 2"))
                    .check(matches(isSelected()))
                onView(withContentDescription("Muscle visualization pages")).perform(swipeRight())
                onView(withContentDescription("Front muscle map")).check(matches(isDisplayed()))
                onView(withContentDescription("Muscle targeting, page 2 of 2"))
                    .perform(scrollTo(), tap())
                onView(withContentDescription("Muscle targeting graph"))
                    .check(matches(isDisplayed()))
                onView(withContentDescription("Muscle maps, page 1 of 2"))
                    .perform(scrollTo(), tap())
            }
            onView(homeTile(R.string.nav_routines)).perform(tap())
            checkMaps(chest = 100, triceps = 25, cossacks = true)
            openTestScreen(R.string.nav_history)
            checkMaps(chest = 50, triceps = 13, cossacks = false)
        }
    }

    @Test
    fun progression_settingsPersistAndRejectInvalidRange() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_settings)
            val toggle = onView(withText("Progression"))
            toggle.perform(scrollTo()).check(matches(isChecked()))
            toggle.perform(tap()).check(matches(not(isChecked()))).perform(tap())
            val count = onView(withContentDescription("Sessions before increasing"))
            count.perform(scrollTo(), replaceText("3"))
            count.perform(replaceText("0"))
            onView(withText(startsWith("Weighted timed"))).perform(scrollTo(), tap())
            onView(withContentDescription("Increase (seconds)"))
                .inRoot(isDialog())
                .perform(replaceText("4"))
            val reset = onView(withContentDescription("Reset to (seconds)")).inRoot(isDialog())
            reset.perform(replaceText("50"))
            onView(withText("Save")).inRoot(isDialog()).perform(tap())
            reset.perform(replaceText("15"))
            onView(withContentDescription("Weight increase (kg)"))
                .inRoot(isDialog())
                .perform(replaceText("1.25"))
            onView(withText("Increase one set at a time"))
                .inRoot(isDialog())
                .perform(scrollTo(), tap())
            onView(withText("Save")).inRoot(isDialog()).perform(tap())
            scenario.recreate()
            openTestScreen(R.string.nav_settings)
            toggle.perform(scrollTo()).check(matches(isChecked()))
            count.perform(scrollTo()).check(matches(withText("3")))
            val settings = LofitRepository(context).data.progression
            assertEquals(
                ProgressionRule(4, 15, 40, 1.25, gradual = true),
                settings.rule(ProgressionKind.WEIGHTED_TIMED),
            )
            assertEquals(
                ProgressionRule(1, 8, 12, 2.5),
                settings.rule(ProgressionKind.WEIGHTED_REPS),
            )
            toggle.perform(scrollTo(), tap())
            assertFalse(LofitRepository(context).data.progression.enabled)
        }
    }

    private fun seedProgression(id: String, vararg amounts: Int, workingSets: Int = 1) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LofitRepository(context).apply {
            data.progression = ProgressionSettings(enabled = true)
            val exercise = data.exercises.single { it.id == catalogId(id) }
            amounts.forEachIndexed { index, amount ->
                val end = System.currentTimeMillis() - (amounts.size - index) * 86_400_000L
                val plans =
                    mutableListOf(PlannedSet(type = SetType.WARMUP, weightKg = 5.0)).apply {
                        repeat(workingSets) {
                            add(PlannedSet(weightKg = 20.0, reps = amount, holdSeconds = amount))
                        }
                    }
                val item =
                    WorkoutExercise(exerciseId = catalogId(id), plannedSets = plans, tag = "A")
                plans.forEach {
                    it.actualHoldSeconds = it.holdSeconds
                    item.sets += loggedSetFrom(it, exercise, end)
                }
                data.history +=
                    WorkoutSession(
                        name = "Previous",
                        startedAt = end - 60000,
                        completedAt = end,
                        exercises = mutableListOf(item),
                    )
            }
            data.activeWorkout =
                WorkoutSession(
                    name = "Today",
                    exercises =
                        mutableListOf(checkNotNull(data.lastKnownExercise(catalogId(id), "A"))),
                )
            saveWorkoutChange()
        }
    }

    @Test
    fun progression_appliesAndUndoesWorkingSetsAndSurvivesRestart() {
        seedProgression("bench-press", 12, 12)
        withMainActivity { scenario ->
            val weight = onView(withContentDescription("Set 2 weight"))
            val reps = onView(withContentDescription("Set 2 Repetitions"))
            val apply = onView(withText("Apply"))
            apply.perform(scrollTo(), tap())
            weight.check(matches(withText(formatWeight(22.5))))
            reps.check(matches(withText("8")))
            onView(withContentDescription("Set 1 weight")).check(matches(withText("5")))
            onView(withText("Undo")).perform(tap())
            weight.check(matches(withText("20")))
            reps.check(matches(withText("12")))
            apply.perform(tap())
            scenario.recreate()
            weight.check(matches(withText(formatWeight(22.5))))
            reps.check(matches(withText("8")))
            apply.check(matches(not(isDisplayed())))
        }
    }

    @Test
    fun progression_customStepsApplyToOneWorkingSetAndCanBeReset() {
        seedProgression("bench-press", 20, workingSets = 3)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        withMainActivity { scenario ->
            fun openProgression() {
                openOptionsForSetup("Bench press")
                selectMenuItem("Progression")
            }
            val defaults = onView(withText("Use global defaults")).inRoot(isDialog())
            val gradual = onView(withText("Increase one set at a time"))
            val sessions = onView(withContentDescription("Sessions before increasing"))
            val save = onView(withText("Save")).inRoot(isDialog())
            openProgression()
            defaults.check(matches(isChecked())).perform(tap())
            onView(withContentDescription("Reset to (reps)")).perform(scrollTo(), replaceText("12"))
            onView(withContentDescription("Increase weight when all sets reach (reps)"))
                .perform(scrollTo(), replaceText("20"))
            onView(withContentDescription("Weight increase (kg)"))
                .perform(scrollTo(), replaceText("2"))
            sessions.perform(scrollTo(), replaceText("1"))
            gradual.perform(scrollTo(), tap())
            save.perform(tap())

            onView(withText("Try 22 kg × 12 · 20 kg × 20/20"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            onView(withText("Apply")).perform(scrollTo(), tap())
            onView(withContentDescription("Set 1 weight")).check(matches(withText("5")))
            onView(withContentDescription("Set 2 weight")).check(matches(withText("22")))
            onView(withContentDescription("Set 2 Repetitions")).check(matches(withText("12")))
            onView(withContentDescription("Set 3 weight")).check(matches(withText("20")))
            onView(withContentDescription("Set 3 Repetitions")).check(matches(withText("20")))
            onView(withText("Undo")).perform(scrollTo(), tap())
            scenario.recreate()
            val settings = LofitRepository(context).data.progression
            assertEquals(2, settings.sessions)
            assertEquals(
                setOf(ProgressionKey(catalogId("bench-press"), "A")),
                settings.overrides.keys,
            )
            openProgression()
            defaults.check(matches(not(isChecked())))
            gradual.perform(scrollTo()).check(matches(isChecked()))
            sessions.check(matches(withText("1")))
            defaults.perform(scrollTo(), tap())
            save.perform(tap())
            assertTrue(LofitRepository(context).data.progression.overrides.isEmpty())
            onView(withText("Apply")).check(matches(not(isDisplayed())))
        }
    }

    @Test
    fun progression_timedChangesGoalWithoutChangingDoneTime() {
        seedProgression("plank", 30, 30)
        withMainActivity {
            onView(withText("Apply")).perform(scrollTo(), tap())
            onView(withContentDescription("Set 2 Goal time")).check(matches(withText("35")))
            onView(withContentDescription("Set 2 Active time")).check(matches(withText("30")))
            onView(withContentDescription("Set 1 Goal time")).check(matches(withText("30")))
        }
    }

    @Test
    fun progression_targetShowsOnlyBeforeLoggingForMatchingTag() {
        seedProgression("bench-press", 10, 10)
        withMainActivity {
            val hint = onView(withText("Try 20 kg × 11"))
            hint.perform(scrollTo()).check(matches(isDisplayed()))
            val done = onView(withContentDescription("Set 2 done"))
            done.perform(scrollTo(), tap())
            onView(withText(startsWith("Next time"))).check(doesNotExist())
            onView(withText("Apply")).check(matches(withEffectiveVisibility(Visibility.GONE)))
            done.perform(scrollTo(), tap())
            hint.perform(scrollTo()).check(matches(isDisplayed()))
            openOptionsForSetup("Bench press")
            selectMenuItem("Set tag")
            onView(withHint("Tag"))
                .inRoot(isDialog())
                .perform(replaceText("B"), closeSoftKeyboard())
            onView(withText("Save")).inRoot(isDialog()).perform(tap())
            hint.check(doesNotExist())
        }
    }

    @Test
    fun progression_regressionSuggestsRestForPrimaryMuscle() {
        seedProgression("bench-press", 12, 11, 10)
        withMainActivity {
            onView(withText("Deload · Chest")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withText(startsWith("Two declines"))).check(matches(isDisplayed()))
            onView(withContentDescription("Set 2 Repetitions")).check(matches(withText("10")))
        }
    }

    @Test
    fun settings_suggestedWorkoutLookbackKeepsLastValidDuration() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_settings)
            fun checkOptions(visibility: Visibility) {
                for (label in listOf("Suggested workout lookback", "Suggested workout sets")) {
                    onView(withText(label)).check(matches(withEffectiveVisibility(visibility)))
                    onView(withContentDescription(label))
                        .check(matches(withEffectiveVisibility(visibility)))
                }
                onView(withText("d = days, w = weeks, m = months"))
                    .check(matches(withEffectiveVisibility(visibility)))
            }
            val field = onView(withContentDescription("Suggested workout lookback"))
            checkOptions(Visibility.GONE)
            onView(withText("Suggested workouts")).perform(scrollTo(), tap())
            checkOptions(Visibility.VISIBLE)
            field.perform(scrollTo()).check(matches(withText("4w")))
            field.perform(replaceText("12m"))
            field.perform(replaceText("12months"))
            assertEquals("12m", LofitRepository(context).data.suggestedWorkoutLookback)
            scenario.recreate()
            openTestScreen(R.string.nav_settings)
            field.perform(scrollTo()).check(matches(withText("12m")))
            onView(withText("Suggested workouts")).perform(scrollTo(), tap())
            checkOptions(Visibility.GONE)
            assertFalse(LofitRepository(context).data.suggestedWorkoutsEnabled)
        }
    }

    @Test
    fun settings_suggestedWorkoutSetsKeepsLastPositiveCount() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LofitRepository(context).apply {
            data.suggestedWorkoutsEnabled = true
            save()
        }
        withMainActivity {
            openTestScreen(R.string.nav_settings)
            val field = onView(withContentDescription("Suggested workout sets"))
            field.perform(scrollTo()).check(matches(withText("30")))
            field.perform(replaceText("18"))
            field.perform(replaceText(""))
            field.perform(replaceText("0"))
            assertEquals(18, LofitRepository(context).data.suggestedWorkoutSets)
        }
    }

    @Test
    fun settings_sevenTapsRevealDebugOnlyInCurrentView() {
        withMainActivity {
            fun checkAtBottom() {
                onView(displayedScrollView()).check { view, _ ->
                    assertFalse(view.canScrollVertically(1))
                }
            }
            openTestScreen(R.string.nav_settings)
            val toggle = onView(withText("Debug mode"))
            val version = onView(withText("v${BuildConfig.VERSION_NAME}"))
            toggle.check(matches(withEffectiveVisibility(Visibility.GONE)))
            version.perform(scrollTo())
            repeat(6) { version.perform(tap()) }
            toggle.check(matches(withEffectiveVisibility(Visibility.GONE)))
            version.perform(tap())
            toggle.check(matches(allOf(isDisplayed(), not(isChecked()))))
            checkAtBottom()
            toggle.perform(tap()).check(matches(isChecked()))
            checkAtBottom()
            toggle.perform(tap()).check(matches(allOf(isDisplayed(), not(isChecked()))))
            checkAtBottom()
            openTestScreen(R.string.nav_workout)
            openTestScreen(R.string.nav_settings)
            toggle.check(matches(withEffectiveVisibility(Visibility.GONE)))
        }
    }

    @Test
    fun settings_hevyTokensSaveWithoutDebugMode() {
        val settings = HevySettings(InstrumentationRegistry.getInstrumentation().targetContext)
        val originalAccess = settings.accessToken
        val originalRefresh = settings.refreshToken
        try {
            settings.saveTokenPair("", "")
            withMainActivity { scenario ->
                openTestScreen(R.string.nav_settings)
                onView(withText("Debug mode"))
                    .check(matches(withEffectiveVisibility(Visibility.GONE)))
                onView(withContentDescription("Hevy API key")).check(doesNotExist())
                val bearer = onView(withContentDescription("Hevy bearer token"))
                val refresh = onView(withContentDescription("Hevy refresh token"))
                val save = onView(withText("Save Hevy tokens"))
                bearer.perform(scrollTo(), replaceText("Bearer test-access"))
                refresh.perform(scrollTo(), replaceText("test-refresh"))
                save.perform(scrollTo(), tap())
                assertEquals("test-access", settings.accessToken)
                assertEquals("test-refresh", settings.refreshToken)

                scenario.recreate()
                openTestScreen(R.string.nav_settings)
                bearer.perform(scrollTo()).check(matches(withText("test-access")))
                refresh.perform(scrollTo()).check(matches(withText("test-refresh")))
                bearer.perform(scrollTo(), replaceText("other-access"))
                save.perform(scrollTo(), tap())
                assertEquals("other-access", settings.accessToken)
                assertEquals("", settings.refreshToken)
            }
        } finally {
            settings.saveTokenPair(originalAccess, originalRefresh)
        }
    }

    @Test
    fun cancellingHeartRateScanLeavesMonitorUnpaired() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
            )
            .forEach(instrumentation::ensurePermission)
        org.junit.Assume.assumeTrue(
            context
                .getSystemService(android.bluetooth.BluetoothManager::class.java)
                ?.adapter
                ?.isEnabled == true
        )
        withMainActivity {
            openTestScreen(R.string.nav_settings)
            onView(withText("Pair monitor")).perform(scrollTo(), tap())
            onView(withText("Pair heart rate monitor"))
                .inRoot(isDialog())
                .check(matches(isDisplayed()))
            onView(withText("Cancel")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            onView(withText("Pair monitor")).check(matches(isDisplayed()))
            assertNull(LofitRepository(context).data.heartRateSensor)
        }
    }

    @Test
    fun heartRateMonitorIsManagedOnlyInSettings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LofitRepository(context).apply {
            data.activeWorkout = WorkoutSession(name = "Workout")
            data.heartRateSensor = HeartRateSensor("00:11:22:33:44:55", "My strap", true)
            save()
        }
        withMainActivity {
            onView(withContentDescription("Rest timer overlay"))
                .check(matches(not(hasDescendant(withText("— bpm")))))
            onView(withText("Pair monitor")).check(doesNotExist())
            onView(withText("Forget monitor")).check(doesNotExist())
            openTestScreen(R.string.nav_settings)
            onView(withText("My strap")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withText("Forget monitor")).perform(scrollTo(), tap())
            assertNull(LofitRepository(context).data.heartRateSensor)
            onView(withText("Pair monitor")).perform(scrollTo()).check(matches(isDisplayed()))
        }
    }

    @Test
    fun restOverlay_keepsHeartRatePlaceholderAfterDisconnect() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workout = WorkoutSession(name = "Workout")
        LofitRepository(context).apply {
            data.activeWorkout = workout
            save()
        }
        withMainActivity { scenario ->
            scenario.onActivity {
                WorkoutVoiceService.currentRuntime!!
                    .heartRate
                    .record(
                        workout.id,
                        123,
                        System.currentTimeMillis(),
                        SystemClock.elapsedRealtime(),
                    )
            }
            awaitWindowText("123 bpm")
            scenario.onActivity { WorkoutVoiceService.currentRuntime!!.heartRate.disconnect() }
            awaitWindowText("— bpm")
            onView(withContentDescription("Rest timer overlay"))
                .check(matches(hasDescendant(withText("— bpm"))))
        }
    }

    @Test
    fun settings_groupsControlsUnderOrderedHeadings() {
        val sections =
            linkedMapOf(
                "Profile" to
                    listOf(
                        "Biological gender",
                        "Birth date",
                        "Height (cm)",
                        "Maximum heart rate (bpm)",
                    ),
                "Workouts" to
                    listOf(
                        "Workout cues",
                        "Vibration",
                        "Sound",
                        "Voice controls",
                        "Media controls",
                        "Lock screen controls",
                        "Suggested workouts",
                        "Progression",
                    ),
                "Home screen" to
                    listOf(
                        "Tiles (4 of 4)",
                        "Routines",
                        "Meal Tracking",
                        "Insights",
                        "History",
                        "Records",
                        "Body Measurements",
                    ),
                "Insight cards" to
                    listOf(
                        "Training",
                        "Strength progress",
                        "Muscle balance",
                        "Cardio",
                        "Strength rhythm",
                        "Nutrition",
                        "Weight trend",
                    ),
                "Integrations" to
                    listOf(
                        "Crane scale",
                        "Heart rate monitor",
                        "Health Connect integration",
                        "Hevy export",
                    ),
                "Data" to listOf("Backups"),
                "Advanced" to listOf("MCP server", "Debug mode"),
            )
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_settings)
            scenario.onActivity { activity ->
                val root = activity.findViewById<View>(android.R.id.content)
                val headings =
                    TreeIterables.depthFirstViewTraversal(root)
                        .filterIsInstance<TextView>()
                        .filter { it.isAccessibilityHeading && it.text.toString() in sections }
                assertEquals(sections.keys.toList(), headings.map { it.text.toString() })
                val body = headings.last().parent.parent as ViewGroup
                val footer = body.getChildAt(body.childCount - 1) as TextView
                assertEquals("v${BuildConfig.VERSION_NAME}", footer.text.toString())
                for (heading in headings) {
                    val options = sections.getValue(heading.text.toString())
                    val labels =
                        TreeIterables.depthFirstViewTraversal(heading.parent as View)
                            .filterIsInstance<TextView>()
                            .filter { it.text.toString() in options }
                    assertEquals(options, labels.map { it.text.toString() })
                    if (heading.text.toString() == "Workouts") {
                        val (cues, titles) =
                            labels.partition { it.text.toString() in setOf("Vibration", "Sound") }
                        assertEquals(
                            1,
                            titles.map { it.textSize to it.typeface.style }.distinct().size,
                        )
                        for (cue in cues) {
                            assertTrue(cue.textSize < titles.first().textSize)
                            assertEquals(activity.getColor(R.color.sage), cue.currentTextColor)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun settings_lockScreenDisplayChoicesPersistIndependently() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun dropdown(title: String) =
            onView(
                allOf(
                    isAssignableFrom(Spinner::class.java),
                    withParent(hasDescendant(withText(title))),
                )
            )
        fun select(title: String, value: String) {
            dropdown(title).perform(scrollTo(), tap())
            onData(equalTo(value)).inRoot(isPlatformPopup()).perform(click())
            dropdown(title).check(matches(withSpinnerText(value)))
        }
        withMainActivity {
            openTestScreen(R.string.nav_settings)
            val optionLabels =
                listOf(
                    "Screen sleep",
                    "Screen dimming",
                    "Swipe up to dismiss",
                    "Show from other apps",
                )
            val styles = mutableSetOf<Triple<Float, Int, Int>>()
            for (label in optionLabels) {
                onView(withText(label)).check { view, _ ->
                    val text = view as TextView
                    styles.add(Triple(text.textSize, text.currentTextColor, text.typeface.style))
                }
            }
            assertEquals(1, styles.size)
            dropdown("Screen sleep").check(matches(withSpinnerText("Auto")))
            dropdown("Screen dimming").check(matches(withSpinnerText("Auto")))
            select("Screen dimming", "Never")
            val settings = LofitRepository(context).data
            assertEquals(LockScreenSleep.AUTO, settings.lockScreenSleep)
            assertEquals(LockScreenDimming.NEVER, settings.lockScreenDimming)
            select("Screen dimming", "Auto")
            select("Screen sleep", "Never")
            select("Screen dimming", "Always")
            onView(withText("Swipe up to dismiss"))
                .check(matches(isChecked()))
                .perform(scrollTo(), tap())
            onView(withText("Lock screen controls")).perform(scrollTo(), tap())
            onView(withText("Screen sleep")).check(matches(not(isDisplayed())))
            onView(withText("Screen dimming")).check(matches(not(isDisplayed())))
            onView(withText("Swipe up to dismiss")).check(matches(not(isDisplayed())))
            onView(withText("Show from other apps")).check(matches(not(isDisplayed())))
            onView(withText("Lock screen controls")).perform(tap())
        }
        withMainActivity {
            openTestScreen(R.string.nav_settings)
            dropdown("Screen sleep").check(matches(withSpinnerText("Never")))
            dropdown("Screen dimming").check(matches(withSpinnerText("Always")))
            onView(withText("Swipe up to dismiss")).check(matches(not(isChecked())))
        }
    }

    @Test
    fun settings_genderHealthAndSoundPersistAcrossRestart() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        LofitRepository(context).apply {
            data.history.add(
                WorkoutSession(
                    name = "Map workout",
                    completedAt = 200,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                sets =
                                    mutableListOf(
                                        LoggedSet(type = SetType.NORMAL, weightKg = 50.0, reps = 8)
                                    ),
                            )
                        ),
                )
            )
            saveHistory()
            save()
        }
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)

        fun checkMaps(gender: BiologicalGender) {
            openTestScreen(R.string.nav_history)
            listOf("Front", "Back").forEach { side ->
                onView(withContentDescription("$side muscle map")).perform(scrollTo()).check {
                    view,
                    _ ->
                    assertEquals(gender, (view as MuscleMapView).biologicalGender)
                    assertTrue(view.stateDescription?.startsWith(gender.label) == true)
                }
            }
        }

        checkMaps(BiologicalGender.MALE)
        openTestScreen(R.string.nav_settings)
        onView(withText("Female")).perform(tap()).check(matches(isChecked()))
        assertEquals(BiologicalGender.FEMALE, LofitRepository(context).data.biologicalGender)
        onView(withContentDescription("Health Connect integration"))
            .check(matches(not(isChecked())))
            .perform(scrollTo(), tap())
            .check(matches(isChecked()))
        assertEquals(true, LofitRepository(context).data.bodyMetricsEnabled)
        onView(withContentDescription("Health Connect integration"))
            .perform(scrollTo(), tap())
            .check(matches(not(isChecked())))
        assertEquals(false, LofitRepository(context).data.bodyMetricsEnabled)
        onView(withContentDescription("Sound"))
            .check(matches(isChecked()))
            .perform(scrollTo(), tap())
            .check(matches(not(isChecked())))
        assertFalse(LofitRepository(context).data.soundCuesEnabled)
        onView(withText("Lock screen controls"))
            .perform(scrollTo())
            .check(matches(isChecked()))
            .perform(tap())
        assertFalse(LofitRepository(context).data.lockScreenControlsEnabled)
        onView(withText("Record celebrations")).check(doesNotExist())
        onView(withContentDescription("Vibration"))
            .perform(scrollTo())
            .check(matches(isChecked()))
            .perform(tap())
            .check(matches(not(isChecked())))
        assertFalse(LofitRepository(context).data.vibrationCuesEnabled)
        checkMaps(BiologicalGender.FEMALE)
        instrumentation.runOnMainSync { activity.finish() }

        val restarted = instrumentation.startActivitySync(intent)
        onView(withText("Welcome to Lofit")).check(doesNotExist())
        checkMaps(BiologicalGender.FEMALE)
        openTestScreen(R.string.nav_settings)
        onView(withContentDescription("Health Connect integration"))
            .perform(scrollTo())
            .check(matches(not(isChecked())))
        onView(withContentDescription("Sound")).perform(scrollTo()).check(matches(not(isChecked())))
        onView(withContentDescription("Vibration"))
            .perform(scrollTo())
            .check(matches(not(isChecked())))
            .perform(tap())
            .check(matches(isChecked()))
        assertTrue(LofitRepository(context).data.vibrationCuesEnabled)
        assertFalse(LofitRepository(context).data.soundCuesEnabled)
        onView(withText("Lock screen controls"))
            .perform(scrollTo())
            .check(matches(not(isChecked())))
        onView(withText("Female")).perform(scrollTo()).check(matches(isChecked()))
        onView(withText("Male")).perform(scrollTo(), tap())
        checkMaps(BiologicalGender.MALE)
        instrumentation.runOnMainSync { restarted.finish() }
    }

    @Test
    fun settings_manageHealthAccessOpensHealthConnectAndReturnsToSettings() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        try {
            openTestScreen(R.string.nav_settings)
            onView(withText("Manage health access")).perform(scrollTo(), click())

            val automation = instrumentation.uiAutomation
            val deadline = android.os.SystemClock.elapsedRealtime() + 5_000
            while (
                automation.rootInActiveWindow
                    ?.packageName
                    ?.toString()
                    ?.endsWith(".healthconnect.controller") != true &&
                    android.os.SystemClock.elapsedRealtime() < deadline
            ) {
                Thread.sleep(100)
            }
            assertTrue(
                "Health Connect should open outside Lofit",
                automation.rootInActiveWindow
                    ?.packageName
                    ?.toString()
                    ?.endsWith(".healthconnect.controller") == true,
            )

            automation.performGlobalAction(
                android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
            )
            onView(withText("Manage health access")).check(matches(isDisplayed()))
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun navigation_eachTabReturnsHomeThenBackLeavesAndWorksAfterReopening() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val activity = instrumentation.startActivitySync(intent)
        try {
            onView(withContentDescription(R.string.home_open_navigation)).perform(systemTap())
            onView(isAssignableFrom(DrawerLayout::class.java))
                .perform(
                    // The label can be visible while the drawer is still sliding.
                    waitUntil("drawer fully open") {
                        (it as DrawerLayout).isDrawerOpen(GravityCompat.START)
                    },
                    waitUntilMatches(
                        hasDescendant(
                            allOf(withText(R.string.nav_workout), isCompletelyDisplayed())
                        )
                    ),
                )
            onView(withText(R.string.nav_workout)).check(matches(withText("Home"))).perform(tap())
            onView(withText("Ready to move?")).check(doesNotExist())
            listOf(
                    R.string.nav_routines,
                    R.string.nav_exercises,
                    R.string.nav_records,
                    R.string.nav_history,
                    R.string.nav_insights,
                    R.string.nav_settings,
                )
                .forEach { tab ->
                    onView(isAssignableFrom(DrawerLayout::class.java)).perform(openDrawer())
                    drawerItem(tab).perform(tap())
                    pressBackTo(withContentDescription("Workout calendar"))
                }

            pressBackUnconditionally()
            instrumentation.uiAutomation.waitForIdle(100, 5_000)
            instrumentation.runOnMainSync { assertFalse(activity.hasWindowFocus()) }

            context.startActivity(intent)
            onView(withContentDescription("Workout calendar")).check(matches(isDisplayed()))
            onView(isAssignableFrom(DrawerLayout::class.java)).perform(openDrawer())
            onView(withText(R.string.nav_settings)).perform(tap())
            pressBackTo(withContentDescription("Workout calendar"))
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun navigation_editorBackReturnsToRoutinesThenHome() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        try {
            onView(isAssignableFrom(DrawerLayout::class.java)).perform(openDrawer())
            drawerItem(R.string.nav_routines).perform(tap())
            onView(withText("Create routine")).perform(tap())
            editRoutineName("Unsaved draft")
            onView(isAssignableFrom(DrawerLayout::class.java)).perform(openDrawer())
            drawerItem(R.string.nav_exercises).perform(tap())
            pressBackTo(withContentDescription("Edit routine name"))
            checkRoutineName("Unsaved draft")
            onView(withText("Add Exercise")).perform(scrollTo(), tap())
            pressBackTo(withContentDescription("Edit routine name"))
            checkRoutineName("Unsaved draft")
            pressBackTo(withText("Create routine"))
            assertTrue(LofitRepository(context).data.routines.isEmpty())
            pressBackTo(withContentDescription("Workout calendar"))
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun navigation_backReturnsToPreviousTab() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity =
            instrumentation.startActivitySync(
                Intent(instrumentation.targetContext, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        try {
            onView(isAssignableFrom(DrawerLayout::class.java)).perform(openDrawer())
            drawerItem(R.string.nav_routines).perform(tap())
            onView(isAssignableFrom(DrawerLayout::class.java)).perform(openDrawer())
            drawerItem(R.string.nav_exercises).perform(tap())
            pressBackTo(withText("Create routine"))
            pressBackTo(withContentDescription("Workout calendar"))
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun navigation_privacyBackReturnsToSettings() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity =
            instrumentation.startActivitySync(
                Intent(instrumentation.targetContext, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        try {
            onView(isAssignableFrom(DrawerLayout::class.java)).perform(openDrawer())
            onView(withText(R.string.nav_settings)).perform(tap())
            onView(withText("Health data privacy")).perform(scrollTo(), click())
            pressBack()
            onView(withText("Health data privacy")).check(matches(isDisplayed()))
            pressBackTo(withContentDescription("Workout calendar"))
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun homeTiles_stayVisibleWhenCalendarNeedsScrolling() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tiles =
            listOf(
                HomeTile.ROUTINES,
                HomeTile.HISTORY,
                HomeTile.RECORDS,
                HomeTile.BODY_MEASUREMENTS,
            )
        val density = context.resources.displayMetrics.density
        val minTouchSize = (48 * density).toInt()
        val calendar = withContentDescription("Workout calendar")
        fun checkLayout(selected: List<HomeTile>, heightDp: Int, scrolls: Boolean = false) {
            val page =
                onView(allOf(isAssignableFrom(ScrollView::class.java), hasDescendant(calendar)))
            page.check { scroll, error ->
                error?.let { throw it }
                val home = scroll.parent as View
                home.layoutParams =
                    home.layoutParams.apply { height = (heightDp * density).toInt() }
            }
            page.perform(waitForStableLayout()).check { scroll, error ->
                error?.let { throw it }
                assertEquals(scrolls, scroll.canScrollVertically(1))
            }
            if (!scrolls) onView(calendar).check(matches(isCompletelyDisplayed()))
            selected.forEach { tile ->
                val button = onView(homeTile(tile.label))
                button.check(matches(isCompletelyDisplayed()))
                button.check { view, error ->
                    error?.let { throw it }
                    assertTrue(
                        "$tile smaller than 48 dp",
                        minOf(view.width, view.height) >= minTouchSize,
                    )
                }
            }
        }
        withMainActivity { checkLayout(HomeTile.defaults, 560) }
        LofitRepository(context).apply {
            data.homeTiles = tiles
            data.activeWorkout =
                WorkoutSession(
                    name = "Live workout",
                    exercises =
                        mutableListOf(WorkoutExercise(exerciseId = catalogId("bench-press"))),
                )
            save()
        }
        withMainActivity {
            pressBackTo(calendar)
            checkLayout(tiles, 400, scrolls = true)
            checkLayout(tiles, 740)
        }
    }

    @Test
    fun homeTiles_limitSelectionAndOpenSavedDestinations() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun option(label: Int) =
            onView(allOf(withText(label), isAssignableFrom(Switch::class.java)))
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_settings)
            option(R.string.nav_history).check(matches(isChecked()))
            option(R.string.nav_insights).check(matches(isChecked()))
            option(R.string.nav_records).check(matches(not(isEnabled())))
            option(R.string.nav_body_measurements).check(matches(not(isEnabled())))
            option(R.string.nav_routines).perform(scrollTo(), tap())
            option(R.string.nav_meal_tracking).perform(scrollTo(), tap())
            option(R.string.nav_records).perform(scrollTo(), tap())
            option(R.string.nav_body_measurements).perform(scrollTo(), tap())
            onView(withContentDescription("Reorder Insights"))
                .perform(scrollTo(), dragRow(1) { it.parent as View })
            onView(withContentDescription("Reorder Records"))
                .perform(scrollTo(), dragRow(-1) { it.parent as View })
            onView(withContentDescription("Reorder Records"))
                .check(isCompletelyAbove(withContentDescription("Reorder Insights")))
            assertEquals(
                listOf(
                    HomeTile.HISTORY,
                    HomeTile.RECORDS,
                    HomeTile.INSIGHTS,
                    HomeTile.BODY_MEASUREMENTS,
                ),
                LofitRepository(context).data.homeTiles,
            )
            pressBackTo(withContentDescription("Workout calendar"))
            scenario.recreate()
            onView(homeTile(R.string.nav_routines)).check(doesNotExist())
            onView(homeTile(R.string.nav_meal_tracking)).check(doesNotExist())
            onView(homeTile(R.string.nav_history))
                .check(isCompletelyLeftOf(homeTile(R.string.nav_records)))
            onView(homeTile(R.string.nav_records))
                .check(isCompletelyAbove(homeTile(R.string.nav_insights)))
            onView(homeTile(R.string.nav_insights))
                .check(isCompletelyLeftOf(homeTile(R.string.nav_body_measurements)))
            fun openTile(label: Int, destination: Matcher<View>) {
                onView(homeTile(label))
                    .check { view, error ->
                        error?.let { throw it }
                        assertTrue((view as MaterialButton).icon != null)
                    }
                    .perform(tap())
                onView(destination).check(matches(isDisplayed()))
                pressBackTo(withContentDescription("Workout calendar"))
            }
            openTile(R.string.nav_history, withText("Complete a workout and it will appear here."))
            openTile(R.string.nav_records, withHint("Search records"))
            openTile(R.string.nav_insights, withContentDescription("4 weeks"))
            openTile(R.string.nav_body_measurements, withText(R.string.progress_photos))
        }
    }

    @Test
    fun homeTiles_canHideAllAndRestoreOne() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_settings)
            fun toggle(label: Int) =
                onView(allOf(withText(label), isAssignableFrom(Switch::class.java)))
                    .perform(scrollTo(), tap())
            HomeTile.defaults.forEach { toggle(it.label) }
            pressBackTo(withContentDescription("Workout calendar"))
            scenario.recreate()
            assertTrue(LofitRepository(context).data.homeTiles.isEmpty())
            HomeTile.entries.forEach { onView(homeTile(it.label)).check(doesNotExist()) }
            openTestScreen(R.string.nav_settings)
            toggle(R.string.nav_body_measurements)
            pressBackTo(withContentDescription("Workout calendar"))
            onView(homeTile(R.string.nav_body_measurements)).check(matches(isCompletelyDisplayed()))
        }
    }

    @Test
    fun home_activeWorkoutButtonReopensSavedSetsAndDisappearsAfterFinishing() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        LofitRepository(context).apply {
            data.activeWorkout =
                WorkoutSession(
                    name = "Live workout",
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                plannedSets = mutableListOf(PlannedSet(weightKg = 60.0, reps = 8)),
                            )
                        ),
                )
            save()
        }
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        try {
            onView(withText("Finish workout")).perform(scrollTo()).check(matches(isDisplayed()))
            pressBackTo(withContentDescription("Workout calendar"))
            onView(withText("Active workout")).check(doesNotExist())
            onView(withText("Live workout")).check(doesNotExist())
            onView(withContentDescription("Workout calendar"))
                .check(isCompletelyAbove(withText(R.string.resume_active_workout)))
            onView(withText(R.string.resume_active_workout))
                .check(matches(isDisplayed()))
                .check(matches(isClickable()))
            onView(withText(R.string.start_workout)).check(doesNotExist())
            onView(withText("Finish workout")).check(doesNotExist())
            onView(withText(R.string.resume_active_workout)).perform(tap())
            onView(withContentDescription("Set 1 Repetitions")).perform(replaceText("12"))
            onView(withContentDescription("Set 1 done")).perform(tap())
            val storedState = context.readRepositoryStateText()

            pressBackTo(withContentDescription("Workout calendar"))
            onView(withText(R.string.resume_active_workout)).perform(tap())
            onView(withContentDescription("Set 1 Repetitions")).check(matches(withText("12")))
            onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
            assertEquals(storedState, context.readRepositoryStateText())

            onView(isAssignableFrom(DrawerLayout::class.java)).perform(openDrawer())
            onView(withText(R.string.nav_workout)).perform(tap())
            onView(withContentDescription("Workout calendar")).check(matches(isDisplayed()))
            val notification =
                context
                    .getSystemService(NotificationManager::class.java)
                    .activeNotifications
                    .single()
            notification.notification.contentIntent.send()
            onView(isAssignableFrom(DrawerLayout::class.java))
                .perform(waitUntilMatches(hasDescendant(withText("Finish workout"))))
            onView(withText("Finish workout")).perform(scrollTo(), tap())
            onView(withText("Finish and save")).perform(tap())
            onView(withContentDescription("Workout calendar")).check(matches(isDisplayed()))
            onView(withText(R.string.resume_active_workout)).check(doesNotExist())
            onView(withText(R.string.start_workout))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            assertEquals(null, LofitRepository(context).data.activeWorkout)
            assertEquals(
                12,
                LofitRepository(context)
                    .data
                    .history
                    .single()
                    .exercises
                    .single()
                    .sets
                    .single()
                    .reps,
            )
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun home_discardsEmptyWorkoutWithoutConfirmation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        withMainActivity(Intent(context, MainActivity::class.java)) { scenario ->
            onView(withText(R.string.start_workout)).perform(scrollTo(), tap())
            val workoutId = LofitRepository(context).data.activeWorkout!!.id
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            pressBackTo(withText("Add exercise"))
            assertEquals(workoutId, LofitRepository(context).data.activeWorkout!!.id)

            pressBackTo(withText(R.string.start_workout))
            onView(withText(R.string.resume_active_workout)).check(doesNotExist())
            onView(withText("Discard workout?")).check(doesNotExist())
            assertEquals(null, LofitRepository(context).data.activeWorkout)
            assertTrue(LofitRepository(context).data.history.isEmpty())
            assertTrue(
                context
                    .getSystemService(NotificationManager::class.java)
                    .activeNotifications
                    .isEmpty()
            )

            scenario.recreate()
            onView(withText(R.string.start_workout)).check(matches(isDisplayed()))
            onView(withText(R.string.resume_active_workout)).check(doesNotExist())
        }
    }

    @Test
    fun home_leavingWorkoutWithExerciseShowsResumeButtonThenBackLeavesApp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        seedWorkout(WorkoutExercise(exerciseId = catalogId("bench-press")))
        val context = instrumentation.targetContext
        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val activity = instrumentation.startActivitySync(intent)
        try {
            onView(withText("Add exercise")).check(matches(isDisplayed()))
            val workoutId = LofitRepository(context).data.activeWorkout!!.id
            pressBackTo(withContentDescription("Workout calendar"))
            onView(withText(R.string.resume_active_workout)).check(matches(isDisplayed()))
            pressBackUnconditionally()
            instrumentation.uiAutomation.waitForIdle(100, 5_000)
            instrumentation.runOnMainSync { assertFalse(activity.hasWindowFocus()) }

            context.startActivity(intent)
            onView(withText("Add exercise")).check(matches(isDisplayed()))
            pressBackTo(withContentDescription("Workout calendar"))
            onView(withText(R.string.resume_active_workout)).perform(waitForStableLayout(), tap())
            onView(withText("Add exercise")).check(matches(isDisplayed()))
            assertEquals(workoutId, LofitRepository(context).data.activeWorkout!!.id)
            onView(withText("Discard workout")).perform(scrollTo(), tap())
            onView(withContentDescription("Workout calendar")).check(matches(isDisplayed()))
            onView(withText(R.string.resume_active_workout)).check(doesNotExist())
            assertEquals(null, LofitRepository(context).data.activeWorkout)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun planFiles_fromSeparateTasksKeepRoutineAndWorkoutAfterResumeAndSave() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val routine =
            Routine(
                name = "Imported routine",
                exercises = mutableListOf(RoutineExercise(exerciseId = catalogId("bench-press"))),
            )
        val share = WorkoutPlanFile.shareIntent(context, routine, DefaultData.exercises())
        val uri = share.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
        val separateTask = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK
        val original =
            instrumentation.startActivitySync(
                Intent.makeMainActivity(ComponentName(context, MainActivity::class.java))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ) as MainActivity
        try {
            fun openFromSeparateTask(file: Intent, name: String) {
                context.startActivity(
                    file
                        .setComponent(null)
                        .setPackage(context.packageName)
                        .addFlags(separateTask or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                )
                awaitWindowText(name)
                instrumentation.runOnMainSync {
                    assertEquals(Lifecycle.State.RESUMED, original.lifecycle.currentState)
                }
            }

            fun switchAwayAndBack() {
                val other =
                    instrumentation.startActivitySync(
                        Intent(context, HealthPrivacyActivity::class.java).addFlags(separateTask)
                    )
                instrumentation.runOnMainSync { other.finish() }
            }

            openFromSeparateTask(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, share.type),
                routine.name,
            )
            onView(withText("Save routine")).inRoot(not(isDialog())).perform(scrollTo(), tap())
            switchAwayAndBack()
            awaitWindowText(routine.name)
            onView(withText(routine.name)).check(matches(isDisplayed()))
            assertEquals(routine.name, LofitRepository(context).data.routines.single().name)

            val workoutName = "Imported workout"
            openFromSeparateTask(workoutFileIntent(workoutName), workoutName)
            onView(withText("Start with shared sets")).inRoot(isDialog()).perform(tap())
            switchAwayAndBack()
            awaitWindowText(workoutName)
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())

            val saved = LofitRepository(context).data
            assertTrue(saved.onboardingComplete)
            assertEquals(routine.name, saved.routines.single().name)
            val workout = requireNotNull(saved.activeWorkout)
            assertEquals(workoutName, workout.name)
            assertEquals(1, workout.setCount())
        } finally {
            instrumentation.runOnMainSync { original.finish() }
        }
    }

    @Test
    fun routineFile_opensEditorAndSavesChangesWithoutChangingActiveWorkout() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        seedWorkout(WorkoutExercise(exerciseId = catalogId("bench-press")))
        val before = LofitRepository(context).data
        val routine =
            Routine(
                name = "Shared routine",
                exercises =
                    mutableListOf(
                        RoutineExercise(exerciseId = catalogId("bench-press"), note = "Pause")
                    ),
            )
        val share = WorkoutPlanFile.shareIntent(context, routine, before.exercises)
        val uri = share.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
        val monitor = monitorRoutineFile(uri)
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_MAIN)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        try {
            openTestScreen(R.string.nav_routines)
            onView(withText("Open .routine file")).perform(scrollTo(), tap())
            awaitWindowText(routine.name)
            assertEquals(1, monitor.hits)
            onView(withContentDescription("Bench press note"))
                .inRoot(not(isDialog()))
                .check(matches(withText("Pause")))
            onView(withText("Cancel")).perform(scrollTo(), tap())
            onView(withText("Open .routine file")).check(matches(isDisplayed()))
            assertTrue(LofitRepository(context).data.routines.isEmpty())
            instrumentation.runOnMainSync {
                activity.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, share.type)
                        .setPackage(context.packageName)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                )
            }
            awaitWindowText(routine.name)
            onView(withContentDescription("Set 1 weight")).perform(scrollTo(), replaceText("42"))
            onView(withText("Add set")).perform(scrollTo(), tap())
            onView(withText("Add Exercise")).perform(scrollTo(), tap())
            onView(withHint("Search name or muscle")).perform(replaceText("Plank"))
            onView(withContentDescription("Add Plank")).perform(scrollTo(), tap())
            assertTrue(LofitRepository(context).data.routines.isEmpty())
            onView(withText("Save routine")).inRoot(not(isDialog())).perform(scrollTo(), tap())
            onView(withText(routine.name)).check(matches(isDisplayed()))
            val saved = LofitRepository(context).data
            assertEquals(before.activeWorkout?.id, saved.activeWorkout?.id)
            val rows = saved.routines.single().exercises
            assertEquals(
                listOf(catalogId("bench-press"), catalogId("plank")),
                rows.map { it.exerciseId },
            )
            val row = rows.first()
            assertEquals(catalogId("bench-press"), row.exerciseId)
            assertEquals("Pause", row.note)
            assertEquals(42.0, row.plannedSets.first().weightKg, 0.0)
            assertEquals(4, row.plannedSets.size)
        } finally {
            instrumentation.removeMonitor(monitor)
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun routineFile_mergeSuggestsExactNameAndCanKeepSetsInAnotherRoutine() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = LofitRepository(context)
        val bench = catalogId("bench-press")
        val saved =
            RoutineExercise(
                exerciseId = bench,
                note = "Local",
                plannedSets = mutableListOf(PlannedSet(weightKg = 55.0)),
            )
        val other =
            Routine(
                name = "push",
                exercises =
                    mutableListOf(
                        saved,
                        RoutineExercise(exerciseId = catalogId("pull-up")),
                        RoutineExercise(exerciseId = catalogId("wall-push-up")),
                    ),
            )
        val exact =
            Routine(name = "Push", exercises = mutableListOf(RoutineExercise(exerciseId = bench)))
        repository.data.routines.addAll(listOf(other, exact))
        repository.save()
        val incoming =
            Routine(
                name = "Push",
                exercises =
                    mutableListOf(
                        RoutineExercise(exerciseId = catalogId("push-up")),
                        RoutineExercise(exerciseId = bench, note = "Shared"),
                        RoutineExercise(exerciseId = catalogId("diamond-push-up")),
                    ),
            )

        withRoutineImport(incoming) { scenario ->
            onView(withText("Create new")).check(matches(isChecked()))
            onView(withText("Merge")).perform(tap())
            onView(allOf(withText("Push"), isAssignableFrom(MaterialButton::class.java)))
                .perform(tap())
            selectMenuItem("push")
            onView(withContentDescription("Imported Bench press")).check(matches(isChecked()))
            onView(withContentDescription("Saved Bench press")).perform(scrollTo(), tap())
            onView(withContentDescription("Bench press note")).check(matches(withText("Local")))
            onView(withText("Add Diamond push-up"))
                .check(matches(isChecked()))
                .perform(scrollTo(), tap())
            onView(withText("Remove Pull-up"))
                .check(matches(not(isChecked())))
                .perform(scrollTo(), tap())
            scenario.recreate()
            onView(withText("Merge")).check(matches(isChecked()))
            onView(withContentDescription("Saved Bench press")).check(matches(isChecked()))
            onView(withText("Add Push-up")).check(matches(isChecked()))
            onView(withText("Remove Wall push-up")).check(matches(not(isChecked())))
            onView(withText("Add Diamond push-up")).check(matches(not(isChecked())))
            onView(withText("Remove Pull-up")).check(matches(isChecked()))
            assertEquals(other, LofitRepository(context).data.routines.single { it.id == other.id })
            onView(withText("Save routine")).perform(scrollTo(), tap())
            val routines = LofitRepository(context).data.routines
            assertEquals(2, routines.size)
            assertEquals(exact, routines.single { it.id == exact.id })
            val merged = routines.single { it.id == other.id }
            assertEquals(
                listOf(catalogId("push-up"), bench, catalogId("wall-push-up")),
                merged.exercises.map { it.exerciseId },
            )
            assertEquals(saved, merged.exercises[1])
        }
    }

    @Test
    fun routineFile_editingEitherVariantSelectsItAndSavesAdjustedSets() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun routine(weight: Double) =
            Routine(
                name = "Push",
                exercises =
                    mutableListOf(
                        RoutineExercise(
                            exerciseId = catalogId("bench-press"),
                            plannedSets = mutableListOf(PlannedSet(weightKg = weight)),
                        )
                    ),
            )
        val saved = routine(50.0)
        LofitRepository(context).apply {
            data.routines.add(saved)
            save()
        }
        withRoutineImport(routine(60.0)) { scenario ->
            val weight = onView(withContentDescription("Set 1 weight"))
            weight.perform(scrollTo(), replaceText("65"))
            onView(withText("Merge")).perform(scrollTo(), tap())
            weight.check(matches(withText("65")))
            onView(withContentDescription("Saved Set 1 weight"))
                .perform(scrollTo(), replaceText("55"))
            onView(withContentDescription("Saved Bench press")).check(matches(isChecked()))
            weight.check(matches(withText("55")))
            KeyboardMonitor(scenario).use { keyboard ->
                onView(withContentDescription("Imported Set 1 weight"))
                    .perform(
                        scrollTo(),
                        systemTap(),
                        keyboard.awaitVisible(true),
                        waitForStableLayout(),
                        scrollTo(),
                        waitUntilMatches(isDisplayed()),
                        replaceText("72.5"),
                    )
                weight
                    .perform(keyboard.awaitVisible(true))
                    .check { field, _ -> assertTrue(field.hasFocus()) }
                    .perform(closeSoftKeyboard(), keyboard.awaitVisible(false))
            }
            onView(withContentDescription("Imported Bench press")).check(matches(isChecked()))
            scenario.recreate()
            weight.check(matches(withText("72.5")))
            onView(withContentDescription("Saved Set 1 weight")).check(matches(withText("55")))
            assertEquals(saved, LofitRepository(context).data.routines.single())
            onView(withText("Save routine")).perform(scrollTo(), tap())
            val merged = LofitRepository(context).data.routines.single()
            assertEquals(saved.id, merged.id)
            assertEquals(72.5, merged.exercises.single().plannedSets.single().weightKg, 0.0)
        }
    }

    @Test
    fun routineFile_editingImportedSupersetSelectsItsRound() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun routine(reps: Int): Routine {
            val pair = Superset(restSeconds = 30)
            return Routine(
                name = "Pair",
                exercises =
                    mutableListOf(
                        RoutineExercise(
                            exerciseId = catalogId("bench-press"),
                            superset = pair,
                            plannedSets = MutableList(2) { PlannedSet(reps = reps) },
                        ),
                        RoutineExercise(exerciseId = catalogId("push-up"), superset = pair),
                    ),
            )
        }
        LofitRepository(context).apply {
            data.routines.add(routine(8))
            save()
        }
        withRoutineImport(routine(10)) {
            onView(withText("Merge")).perform(tap())
            onView(withContentDescription("Saved Bench press")).perform(scrollTo(), tap())
            onView(withContentDescription("Imported Set 2 Repetitions"))
                .perform(scrollTo(), replaceText("12"))
            onView(withContentDescription("Imported Bench press")).check(matches(isChecked()))
            onView(withContentDescription("Round 2")).check(matches(isSelected()))
            onView(withText("Save routine")).perform(scrollTo(), tap())
            val rows = LofitRepository(context).data.routines.single().exercises
            assertEquals(listOf(10, 12), rows.first().plannedSets.map { it.reps })
            assertEquals(rows.first().superset, rows.last().superset)
        }
    }

    @Test
    fun routineFile_mergeWithoutNameMatchRequiresChoosingARoutine() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val target =
            Routine(
                name = "Local",
                exercises = mutableListOf(RoutineExercise(exerciseId = catalogId("bench-press"))),
            )
        LofitRepository(context).apply {
            data.routines.add(target)
            save()
        }
        val incoming =
            Routine(
                name = "Shared",
                exercises =
                    mutableListOf(
                        RoutineExercise(exerciseId = catalogId("bench-press"), note = "New")
                    ),
            )
        withRoutineImport(incoming) { scenario ->
            fun checkImportMenu() {
                onView(withContentDescription("Routine options")).perform(tap())
                onMenuItem("Auto-start cardio").check(matches(isDisplayed()))
                onMenuItem("Share").check(doesNotExist())
                onMenuItem("Share .routine file").check(doesNotExist())
                dismissMenuWithBack()
            }
            checkImportMenu()
            onView(withText("Merge")).perform(tap())
            onView(withText("Save routine")).check(doesNotExist())
            onView(withText("Choose routine")).perform(tap())
            selectMenuItem("Local")
            checkImportMenu()
            onView(withContentDescription("Bench press note")).check(matches(withText("New")))
            val weight =
                allOf(
                    withContentDescription("Set 1 weight"),
                    isAssignableFrom(EditText::class.java),
                )
            onView(weight).perform(scrollTo(), replaceText("75"))
            onView(withContentDescription("Saved Bench press")).perform(scrollTo(), tap())
            onView(weight).check(matches(withText("0")))
            scenario.recreate()
            onView(withContentDescription("Imported Bench press")).perform(scrollTo(), tap())
            onView(weight).check(matches(withText("75")))
            onView(withText("Save routine")).perform(scrollTo(), tap())
            val saved = LofitRepository(context).data.routines.single()
            assertEquals(target.id, saved.id)
            assertEquals("New", saved.exercises.single().note)
            assertEquals(75.0, saved.exercises.single().plannedSets.first().weightKg, 0.0)
        }
    }

    private fun monitorRoutineFile(uri: Uri) =
        InstrumentationRegistry.getInstrumentation()
            .addMonitor(
                IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    addDataType("*/*")
                },
                android.app.Instrumentation.ActivityResult(
                    android.app.Activity.RESULT_OK,
                    Intent().setData(uri),
                ),
                true,
            )

    private fun withRoutineImport(
        routine: Routine,
        test: (ActivityScenario<MainActivity>) -> Unit,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val share =
            WorkoutPlanFile.shareIntent(
                instrumentation.targetContext,
                routine,
                DefaultData.exercises(),
            )
        val monitor =
            monitorRoutineFile(share.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!)
        try {
            withMainActivity { scenario ->
                openTestScreen(R.string.nav_routines)
                onView(withText("Open .routine file")).perform(scrollTo(), tap())
                awaitWindowText("Create new")
                test(scenario)
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test
    fun workoutPlan_filePickerImportsExactPlan() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val incoming = workoutFileIntent("Shared file plan")
        val monitor =
            instrumentation.addMonitor(
                IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    addDataType("*/*")
                },
                android.app.Instrumentation.ActivityResult(
                    android.app.Activity.RESULT_OK,
                    Intent().setData(incoming.data),
                ),
                true,
            )
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java)
                    .setAction(Intent.ACTION_MAIN)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        try {
            onView(withText("Open .workout file")).check(doesNotExist())
            onView(withContentDescription("${context.getString(R.string.start_workout)} options"))
                .perform(scrollTo(), tap())
            onMenuItem("Suggest workout").check(doesNotExist())
            selectMenuItem("Open .workout file")
            awaitWindowText("Shared file plan")
            assertEquals(1, monitor.hits)
            onView(withText("Shared file plan")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("Start with shared sets")).inRoot(isDialog()).perform(tap())
            val saved = LofitRepository(context).data.activeWorkout!!
            assertEquals("Shared file plan", saved.name)
            assertEquals(45, saved.defaultRestSeconds)
            assertEquals(3, saved.exercises.single().plannedSets.size)
            assertEquals(42.5, saved.exercises.single().plannedSets.first().weightKg, 0.0)
            assertEquals(6, saved.exercises.single().plannedSets.first().reps)
            assertTrue(saved.exercises.single().sets.isEmpty())
        } finally {
            instrumentation.removeMonitor(monitor)
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun workoutPlan_fileImportCanUseLastKnownSets() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        LofitRepository(context).apply {
            data.history.add(
                WorkoutSession(
                    name = "Previous workout",
                    completedAt = System.currentTimeMillis(),
                    exercises =
                        mutableListOf(
                            loggedWorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                sets =
                                    mutableListOf(
                                        LoggedSet(type = SetType.NORMAL, weightKg = 60.0, reps = 8)
                                    ),
                            )
                        ),
                )
            )
            saveHistory()
        }
        val activity = instrumentation.startActivitySync(workoutFileIntent("Shared file plan"))
        try {
            awaitWindowText("Shared file plan")
            onView(withText("Start with my last sets")).inRoot(isDialog()).perform(tap())
            val saved = LofitRepository(context).data.activeWorkout!!
            assertEquals("Shared file plan", saved.name)
            val exercise = saved.exercises.single()
            assertEquals(60.0, exercise.plannedSets.single().weightKg, 0.0)
            assertEquals(8, exercise.plannedSets.single().reps)
            assertTrue(exercise.sets.isEmpty())
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun workoutPlan_coldAndWarmFileIntentsKeepActiveWorkout() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        LofitRepository(context).apply {
            data.activeWorkout = WorkoutSession(name = "Mine")
            save()
        }
        val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
        context.startActivity(
            workoutFileIntent("Cold file plan").setComponent(null).setPackage(context.packageName)
        )
        val activity = monitor.waitForActivityWithTimeout(5_000)!!
        instrumentation.removeMonitor(monitor)
        try {
            awaitWindowText("Cold file plan")
            onView(withText("Cold file plan")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("Cancel")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            val warmIntent =
                workoutFileIntent("Warm file plan")
                    .setComponent(null)
                    .setPackage(context.packageName)
            instrumentation.runOnMainSync { activity.startActivity(warmIntent) }
            awaitWindowText("Warm file plan")
            onView(withText("Warm file plan")).inRoot(isDialog()).check(matches(isDisplayed()))
            assertEquals(null, activity.intent.data)
            assertFalse(activity.isFinishing)
            onView(withText("Start with shared sets")).inRoot(isDialog()).perform(tap())
            assertEquals("Mine", LofitRepository(context).data.activeWorkout?.name)
            onView(withText("Cancel")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun workoutPlan_fileShareOpensSystemChooser() {
        seedWorkout()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val monitor =
            instrumentation.addMonitor(
                IntentFilter(Intent.ACTION_CHOOSER),
                android.app.Instrumentation.ActivityResult(
                    android.app.Activity.RESULT_CANCELED,
                    null,
                ),
                true,
            )
        try {
            ActivityScenario.launch<MainActivity>(
                    Intent(context, MainActivity::class.java)
                        .setAction(Intent.ACTION_MAIN)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                .use { scenario ->
                    val workoutId = LofitRepository(context).data.activeWorkout!!.id
                    onView(withText("Share workout")).check(doesNotExist())
                    onView(withContentDescription("Workout options")).perform(tap())
                    onMenuItem("Share via Bluetooth").check(doesNotExist())
                    selectMenuItem("Share .workout file")
                    assertEquals(1, monitor.hits)
                    scenario.recreate()
                    onView(withContentDescription("Workout options")).check(matches(isDisplayed()))
                    assertEquals(workoutId, LofitRepository(context).data.activeWorkout?.id)
                }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun awaitWindowText(text: String) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val until = android.os.SystemClock.elapsedRealtime() + 5_000
        while (android.os.SystemClock.elapsedRealtime() < until) {
            if (
                automation.rootInActiveWindow
                    ?.findAccessibilityNodeInfosByText(text)
                    ?.isNotEmpty() == true
            )
                return
            android.os.SystemClock.sleep(50)
        }
        throw AssertionError("Window did not show $text")
    }

    private fun workoutFileIntent(name: String): Intent {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val movement = DefaultData.exercises().first { it.id == catalogId("bench-press") }
        val workout =
            WorkoutSession(
                name = name,
                defaultRestSeconds = 45,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = movement.id,
                            plannedSets = MutableList(3) { PlannedSet(weightKg = 42.5, reps = 6) },
                        )
                    ),
            )
        val share = WorkoutPlanFile.shareIntent(context, workout, listOf(movement))
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(
                share.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java),
                WorkoutPlanFile.MIME_TYPE,
            )
            .setClass(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    @Test
    fun calendar_loggedDayOpensReadOnlyWorkoutAndReturnsToSameMonth() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = LofitRepository(context)
        val day = LocalDate.now().minusMonths(1).withDayOfMonth(15)
        val completedAt =
            day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        repository.data.history.add(
            WorkoutSession(
                name = "Calendar workout",
                startedAt = completedAt - 120_000,
                completedAt = completedAt,
                bodyWeightKg = 72.5,
                exercises =
                    mutableListOf(
                        loggedWorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            sets =
                                mutableListOf(
                                    LoggedSet(type = SetType.NORMAL, weightKg = 67.5, reps = 6)
                                ),
                        )
                    ),
            )
        )
        repository.saveHistory()
        repository.save()
        val storedState = context.readRepositoryStateText()
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )

        onView(withContentDescription("Previous month")).perform(tap())
        onView(
                withText(
                    context.resources.getQuantityString(R.plurals.calendar_workouts_logged, 1, 1)
                )
            )
            .check(matches(isDisplayed()))
        onView(withContentDescription("${day.minusDays(1)}, no workout"))
            .check(matches(not(isClickable())))
        onView(withContentDescription("$day, workout completed"))
            .check(matches(isClickable()))
            .perform(scrollTo(), tap())
        onView(withText("Calendar workout")).check(matches(isDisplayed()))
        onView(withText("Duration: 2:00")).check(matches(isDisplayed()))
        onView(withContentDescription("Workout body weight"))
            .check(matches(withText("Body weight: 72.50 kg")))
        onView(withContentDescription("Set 1 weight"))
            .perform(scrollTo(), tap())
            .check(matches(withText("67.5")))
        onView(withContentDescription("Set 1 done")).check(doesNotExist())
        onView(isAssignableFrom(android.widget.EditText::class.java)).check(doesNotExist())
        onView(withText("Finish workout")).check(doesNotExist())

        pressBackTo(withContentDescription("Workout calendar"))
        onView(withText(day.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()))))
            .check(matches(isDisplayed()))
        assertEquals(storedState, context.readRepositoryStateText())
        instrumentation.runOnMainSync { activity.finish() }
    }

    @Test
    fun calendar_multipleWorkoutsOnSameDayCanEachBeViewed() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = LofitRepository(context)
        val day = LocalDate.now()
        listOf("Morning" to 9, "Evening" to 17).forEach { (name, hour) ->
            val completedAt =
                day.atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            repository.data.history.add(
                WorkoutSession(
                    name = name,
                    startedAt = completedAt - 60_000,
                    completedAt = completedAt,
                )
            )
        }
        repository.saveHistory()
        repository.save()
        val storedState = context.readRepositoryStateText()
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )

        listOf("Morning", "Evening").forEach { name ->
            onView(withContentDescription("$day, 2 workouts completed")).perform(scrollTo(), tap())
            onView(withText(startsWith("$name · ")))
                .inRoot(isDialog())
                .perform(tapAndAwaitDismissal())
            onView(withText(name)).check(matches(isDisplayed()))
            onView(withText("Duration: 1:00")).check(matches(isDisplayed()))
            pressBackTo(withContentDescription("Workout calendar"))
        }
        assertEquals(storedState, context.readRepositoryStateText())
        instrumentation.runOnMainSync { activity.finish() }
    }

    @Test
    fun emptyWorkout_canStartAddExerciseAndLogWarmupSet() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as MainActivity

        onView(withText(R.string.start_workout)).perform(tap())
        assertEquals(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        )
        onView(withText("This workout is empty. Add any exercise when you’re ready."))
            .check(matches(isDisplayed()))
        onView(withText("Add exercise")).perform(scrollTo(), tap())
        onView(withHint("Search name or muscle")).perform(replaceText("squat"))
        onView(withContentDescription("Barbell Squat illustration")).check(matches(isDisplayed()))
        onView(withContentDescription("Add Barbell Squat")).perform(scrollTo(), tap())
        onView(withText("Barbell Squat")).check(matches(isDisplayed()))
        awaitWorkoutNotification {
            it.extras.getCharSequence(Notification.EXTRA_TEXT).toString() ==
                "Set 1 of 1 · 0 kg × 8 reps"
        }
        var addSetLeft = 0
        onView(withText("Add set")).check { view, _ ->
            var ancestor = view.parent
            while (ancestor !is MaterialCardView) ancestor = ancestor.parent
            val buttonLocation = IntArray(2)
            val cardLocation = IntArray(2)
            view.getLocationOnScreen(buttonLocation)
            ancestor.getLocationOnScreen(cardLocation)
            addSetLeft = buttonLocation[0]
            val leftInset = addSetLeft - cardLocation[0]
            val rightInset = cardLocation[0] + ancestor.width - (addSetLeft + view.width)
            assertTrue(leftInset > 0)
            assertEquals(leftInset, rightInset)
        }
        assertWorkoutTotals("0/1 sets · 0 kg volume")
        var rowBottom = 0
        onView(withContentDescription("Set 1 row")).check { view, _ ->
            var ancestor = view.parent
            while (ancestor !is MaterialCardView) ancestor = ancestor.parent
            val rowLocation = IntArray(2)
            val cardLocation = IntArray(2)
            view.getLocationOnScreen(rowLocation)
            ancestor.getLocationOnScreen(cardLocation)
            assertEquals(cardLocation[0], rowLocation[0])
            assertEquals(cardLocation[0] + ancestor.width, rowLocation[0] + view.width)
            rowBottom = rowLocation[1] + view.height
        }
        onView(withText("Add set")).check { button, _ ->
            val location = IntArray(2)
            button.getLocationOnScreen(location)
            assertTrue("Add set needs a gap below the last row", location[1] > rowBottom)
        }
        onView(withContentDescription("Set 1 weight"))
            .perform(click(), replaceText("7"), closeSoftKeyboard())
            .check(matches(withText("7")))
        onView(withContentDescription("Set 1 Repetitions"))
            .perform(click(), replaceText("8"), closeSoftKeyboard())
            .check(matches(withText("8")))
        var setTypeRight = 0
        onView(withContentDescription("Set 1 type: Normal")).check { view, _ ->
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            assertEquals(addSetLeft, location[0])
            setTypeRight = location[0] + view.width
        }
        onView(withContentDescription("Set 1 weight")).check { view, _ ->
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            assertTrue(location[0] > setTypeRight)
        }
        onView(withContentDescription("Set 1 done")).check { view, _ ->
            val density = view.resources.displayMetrics.density
            val checkbox = view as CheckBox
            assertTrue(view.width >= (40 * density).toInt())
            assertTrue(view.height >= (56 * density).toInt())
            assertTrue((checkbox.buttonDrawable?.intrinsicWidth ?: 0) >= (40 * density).toInt())
        }
        val notificationManager =
            instrumentation.targetContext.getSystemService(NotificationManager::class.java)
        val activeNotification = awaitWorkoutNotification {
            it.extras.getCharSequence(Notification.EXTRA_TEXT).toString() ==
                "Set 1 of 1 · 7 kg × 8 reps"
        }
        assertEquals(
            "Barbell Squat",
            activeNotification.extras.getCharSequence(Notification.EXTRA_TITLE).toString(),
        )
        assertEquals(
            "Set 1 of 1 · 7 kg × 8 reps",
            activeNotification.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )
        onView(withContentDescription("Set 1 type: Normal")).perform(tap())
        onView(withContentDescription("Set 1 type: Warm-up")).check(matches(isDisplayed()))
        onView(withContentDescription("Set 1 weight")).perform(replaceText("20"))
        onView(withContentDescription("Set 1 Repetitions")).perform(replaceText("10"))
        onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
        onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
        onView(withContentDescription("Set 1 row")).check { view, _ ->
            val background = (view.parent as View).background as ColorDrawable
            assertEquals(view.context.getColor(R.color.done_green), background.color)
        }
        val active = LofitRepository(instrumentation.targetContext).data.activeWorkout!!
        val setTime = active.exercises.single().sets.single().completedAt
        assertEquals(setTime, active.firstSetLoggedTime)
        assertEquals(setTime, active.lastSetLoggedTime)
        val restNotification = awaitWorkoutNotification {
            it.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("Rest")
        }
        assert(
            restNotification.extras
                .getCharSequence(Notification.EXTRA_TEXT)
                .toString()
                .contains("Rest")
        )
        assertEquals(
            listOf("−15s", "+15s", "Skip"),
            restNotification.actions.map { it.title.toString() },
        )
        restNotification.actions.single { it.title.toString() == "Skip" }.actionIntent.send()
        instrumentation.waitForIdleSync()
        val notificationDeadline = android.os.SystemClock.uptimeMillis() + 5_000
        while (
            notificationManager.activeNotifications
                .single()
                .notification
                .extras
                .getCharSequence(Notification.EXTRA_TEXT)
                .toString()
                .contains("Rest") && android.os.SystemClock.uptimeMillis() < notificationDeadline
        ) {
            android.os.SystemClock.sleep(50)
        }
        val skippedNotification = notificationManager.activeNotifications.single().notification
        assert(
            !skippedNotification.extras
                .getCharSequence(Notification.EXTRA_TEXT)
                .toString()
                .contains("Rest")
        )
        assertEquals(0, skippedNotification.actions?.size ?: 0)
        assertRestTimer(active = false)
        onView(withText("Add set")).perform(scrollTo(), tap())
        onView(withContentDescription("Set 2 weight")).check(matches(withText("20")))
        onView(withContentDescription("Set 2 Repetitions")).check(matches(withText("10")))
        onView(withText("Finish workout")).perform(scrollTo(), tap())
        onView(withText("Finish and save")).perform(tap())
        val finished = LofitRepository(instrumentation.targetContext).data.history.single()
        assertEquals(maxOf(active.startedAt, setTime - 120_000), finished.startedAt)
        assertEquals(setTime, finished.completedAt)
        assertEquals(
            0,
            activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        )
        assertEquals(0, notificationManager.activeNotifications.size)
        onView(withContentDescription("Rest timer overlay")).check(matches(not(isDisplayed())))
        onView(withContentDescription("${LocalDate.now()}, workout completed"))
            .perform(scrollTo())
            .check(matches(isDisplayed()))
    }

    private fun launchNotificationWorkout(): ActivityScenario<MainActivity> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Older flow tests leave activities open; only the new workout may receive actions.
        return ActivityScenario.launch(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
    }

    private fun awaitWorkoutNotification(predicate: (Notification) -> Boolean): Notification {
        val manager =
            InstrumentationRegistry.getInstrumentation()
                .targetContext
                .getSystemService(NotificationManager::class.java)
        val deadline = SystemClock.uptimeMillis() + 5_000
        do {
            manager.activeNotifications.singleOrNull()?.notification?.let {
                if (predicate(it)) return it
            }
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < deadline)
        val last = manager.activeNotifications.singleOrNull()?.notification
        throw AssertionError(
            "Workout notification did not reach expected state: ${last?.extras?.getCharSequence(Notification.EXTRA_TEXT)}, actions=${last?.actions?.map { it.title }}"
        )
    }

    @Test
    fun notification_completesDisplayedSetInBackgroundAndIgnoresRepeatedAction() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val first = PlannedSet(weightKg = 62.5, reps = 6, type = SetType.WARMUP)
        val second = PlannedSet(weightKg = 65.0, reps = 8)
        seedWorkout(
            WorkoutExercise(
                exerciseId = catalogId("bench-press"),
                plannedSets = mutableListOf(first, second),
            )
        )
        launchNotificationWorkout().use { scenario ->
            val notification = awaitWorkoutNotification {
                it.extras.getCharSequence(Notification.EXTRA_TEXT).toString() ==
                    "Set 1 of 2 · 62.5 kg × 6 reps"
            }
            val complete =
                notification.actions.single { it.title.toString() == "Complete Set" }.actionIntent
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            complete.send()
            val resting = awaitWorkoutNotification {
                it.extras
                    .getCharSequence(Notification.EXTRA_TEXT)
                    .toString()
                    .startsWith("Set 2 of 2 · 65 kg × 8 reps · Rest")
            }
            assertEquals(
                listOf("−15s", "+15s", "Skip"),
                resting.actions.map { it.title.toString() },
            )
            resting.actions.single { it.title.toString() == "Skip" }.actionIntent.send()
            awaitWorkoutNotification {
                it.actions?.singleOrNull()?.title.toString() == "Complete Set"
            }
            complete.send()
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
            onView(withContentDescription("Set 2 done")).check(matches(not(isChecked())))
            val active = LofitRepository(context).data.activeWorkout!!
            val logged = active.exercises.single().sets.single()
            assertEquals(first.id, logged.plannedSetId)
            assertEquals(logged.completedAt, active.firstSetLoggedTime)
            assertEquals(logged.completedAt, active.lastSetLoggedTime)
            assertEquals(62.5, logged.weightKg, 0.0)
            assertEquals(6, logged.reps)
            assertEquals(SetType.WARMUP, logged.type)
            awaitWorkoutNotification {
                it.actions?.singleOrNull()?.title.toString() == "Complete Set"
            }
                .actions
                .single()
                .actionIntent
                .send()
            val lastRest = awaitWorkoutNotification {
                it.extras
                    .getCharSequence(Notification.EXTRA_TEXT)
                    .toString()
                    .startsWith("All 2 sets done · Rest")
            }
            lastRest.actions.single { it.title.toString() == "Skip" }.actionIntent.send()
            awaitWorkoutNotification {
                it.extras.getCharSequence(Notification.EXTRA_TEXT).toString() ==
                    "All 2 sets done" && it.actions.isNullOrEmpty()
            }
            onView(withContentDescription("Set 2 done")).check(matches(isChecked()))
            val updated = LofitRepository(context).data.activeWorkout!!
            assertEquals(logged.completedAt, updated.firstSetLoggedTime)
            assertEquals(
                updated.exercises.single().sets.last().completedAt,
                updated.lastSetLoggedTime,
            )
        }
    }

    @Test
    fun notification_timedSetShowsTargetAndCompletesRunningHold() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        seedWorkout(
            WorkoutExercise(
                exerciseId = catalogId("plank"),
                plannedSets = mutableListOf(PlannedSet(holdSeconds = 100)),
            )
        )
        launchNotificationWorkout().use {
            awaitWorkoutNotification {
                it.extras.getCharSequence(Notification.EXTRA_TEXT).toString() == "Set 1 of 1 · 1m40"
            }
            onView(withContentDescription("Start set 1 hold")).perform(scrollTo(), tap())
            val holding = awaitWorkoutNotification {
                it.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("Hold")
            }
            holding.actions.single { it.title.toString() == "Complete Set" }.actionIntent.send()
            awaitWorkoutNotification {
                it.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("Rest")
            }
            onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
            onView(withContentDescription("Start set 1 hold")).check(matches(isDisplayed()))
            val logged =
                LofitRepository(context).data.activeWorkout!!.exercises.single().sets.single()
            assertTrue(logged.holdSeconds >= 1)
            assertEquals(0, logged.reps)
        }
    }

    @Test
    fun addedSet_preservesFractionalWeightInFieldsStorageAndVolume() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LofitRepository(context).apply {
            data.activeWorkout =
                WorkoutSession(
                    name = "Fractional weights",
                    defaultRestSeconds = 0,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                plannedSets = mutableListOf(PlannedSet(weightKg = 1.25, reps = 1)),
                            )
                        ),
                )
            save()
        }
        val weightText = "1${java.text.DecimalFormatSymbols.getInstance().decimalSeparator}25"
        ActivityScenario.launch<MainActivity>(
                Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
            )
            .use { scenario ->
                onView(withContentDescription("Set 1 weight")).check(matches(withText(weightText)))
                onView(withText("Add set")).perform(scrollTo(), tap())
                onView(withContentDescription("Set 2 weight"))
                    .check(matches(withText(weightText)))
                    .perform(replaceText(weightText))
                onView(withContentDescription("Set 2 Repetitions")).perform(replaceText("2"))
                scenario.recreate()
                onView(withContentDescription("Set 1 weight")).check(matches(withText(weightText)))
                onView(withContentDescription("Set 2 weight")).check(matches(withText(weightText)))
                onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
                onView(withContentDescription("Set 2 done")).perform(scrollTo(), tap())

                val active = LofitRepository(context).data.activeWorkout!!
                val exerciseCatalog = LofitRepository(context).data.exercises
                assertEquals(
                    listOf(1.25, 1.25),
                    active.exercises.single().plannedSets.map { it.weightKg },
                )
                assertEquals(listOf(1.25, 1.25), active.exercises.single().sets.map { it.weightKg })
                assertEquals(3.75, active.totalVolume(exerciseCatalog), 0.0)

                onView(withText("Finish workout")).perform(scrollTo(), tap())
                onView(withText("Finish and save")).perform(tap())
                assertEquals(
                    3.75,
                    LofitRepository(context).data.history.single().totalVolume(exerciseCatalog),
                    0.0,
                )
                onView(withContentDescription("${LocalDate.now()}, workout completed"))
                    .perform(scrollTo(), tap())
                val volumeText =
                    "2 sets · 3${java.text.DecimalFormatSymbols.getInstance().decimalSeparator}75 kg volume"
                onView(withText(volumeText)).check(matches(isDisplayed()))
                onView(withContentDescription("Set 2 weight"))
                    .perform(scrollTo())
                    .check(matches(withText(weightText)))
            }
    }

    @Test
    fun bodyweightExercise_skipsWeightColumnAndLogsRepetitions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = LofitRepository(instrumentation.targetContext)
        repository.data.activeWorkout =
            WorkoutSession(
                name = "Bodyweight workout",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("knee-push-up"),
                            plannedSets = mutableListOf(PlannedSet(reps = 8)),
                        )
                    ),
            )
        repository.save()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)
        onView(allOf(withText("Bodyweight workout"), isDisplayed())).check(matches(isDisplayed()))

        onView(withContentDescription("Set 1 weight")).check(doesNotExist())
        onView(withContentDescription("Set 1 Repetitions")).perform(replaceText("12"))
        onView(withContentDescription("Set 1 done")).perform(tap())

        val loggedSet =
            LofitRepository(instrumentation.targetContext)
                .data
                .activeWorkout!!
                .exercises
                .single()
                .sets
                .single()
        assertEquals(0.0, loggedSet.weightKg, 0.001)
        assertEquals(12, loggedSet.reps)
    }

    @Test
    fun mergedBodyweightExercise_logsNegativeWeight() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = LofitRepository(instrumentation.targetContext)
        repository.data.activeWorkout =
            WorkoutSession(
                name = "Weighted bodyweight workout",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("push-up"),
                            plannedSets = mutableListOf(PlannedSet(weightKg = 10.0, reps = 8)),
                        )
                    ),
            )
        repository.save()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)
        onView(allOf(withText("Weighted bodyweight workout"), isDisplayed()))
            .check(matches(isDisplayed()))

        onView(withText("Push-up")).check(matches(isDisplayed()))
        onView(withContentDescription("Set 1 weight"))
            .check { view, _ ->
                val input = view as EditText
                assertTrue(input.inputType and InputType.TYPE_NUMBER_FLAG_SIGNED != 0)
            }
            .perform(replaceText("-12"))
        onView(withContentDescription("Set 1 done")).perform(tap())
        val set =
            LofitRepository(instrumentation.targetContext)
                .data
                .activeWorkout!!
                .exercises
                .single()
                .sets
                .single()
        assertEquals(-12.0, set.weightKg, 0.0)
        assertEquals(8, set.reps)
    }

    @Test
    fun addingExercise_showsWorkoutBottomOnFirstDraw() {
        // The tall workout is setup; keep one add-set check per card and the final picker action.
        seedWorkout(
            WorkoutExercise(
                exerciseId = catalogId("barbell-squat"),
                plannedSets = MutableList(7) { PlannedSet() },
            ),
            WorkoutExercise(
                exerciseId = catalogId("plank"),
                plannedSets = MutableList(7) { PlannedSet() },
            ),
        )
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)

        listOf("Barbell Squat", "Plank").forEach { name ->
            val addSet =
                allOf(
                    withText("Add set"),
                    isDescendantOfA(
                        allOf(
                            isAssignableFrom(MaterialCardView::class.java),
                            hasDescendant(withText(name)),
                        )
                    ),
                )
            onView(addSet).perform(scrollTo(), systemTap()).check(matches(isCompletelyDisplayed()))
        }

        onView(withText("Add exercise")).perform(scrollTo(), systemTap())
        onView(withHint("Search name or muscle")).perform(replaceText("dumbbell bicep curl"))

        val root = activity.window.decorView
        val drawn = CountDownLatch(1)
        val firstPosition = AtomicReference<Pair<Int, Int>>()
        val listener = ViewTreeObserver.OnDrawListener {
            val buttons = arrayListOf<View>()
            root.findViewsWithText(buttons, "Discard workout", View.FIND_VIEWS_WITH_TEXT)
            var parent = buttons.firstOrNull()?.parent
            while (parent != null && parent !is ScrollView) parent = parent.parent
            (parent as? ScrollView)?.let { scroll ->
                val bottom = scroll.getChildAt(0).height - scroll.height
                if (firstPosition.compareAndSet(null, scroll.scrollY to bottom)) drawn.countDown()
            }
        }
        instrumentation.runOnMainSync { root.viewTreeObserver.addOnDrawListener(listener) }
        try {
            onView(withContentDescription("Add Dumbbell Bicep Curl"))
                .perform(scrollTo(), systemTap())
            assertTrue("Workout never drew", drawn.await(5, TimeUnit.SECONDS))
            val (scrollY, bottom) = firstPosition.get()
            assertTrue("Workout must exceed the viewport", bottom > 0)
            assertEquals("First frame must already show the bottom", bottom, scrollY)
            onView(displayedScrollView()).check { view, _ ->
                val scroll = view as ScrollView
                assertEquals(scroll.getChildAt(0).height - scroll.height, scroll.scrollY)
            }
        } finally {
            instrumentation.runOnMainSync { root.viewTreeObserver.removeOnDrawListener(listener) }
            activity.finish()
        }
    }

    @Test
    fun finishWorkout_previewsLoggedWorkAndSavedDuration() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val start = System.currentTimeMillis() - 600_000L
        val plan = PlannedSet(weightKg = 60.0, reps = 5)
        val bench =
            WorkoutExercise(
                exerciseId = catalogId("bench-press"),
                plannedSets = mutableListOf(plan, PlannedSet()),
            )
        val skipped =
            WorkoutExercise(
                exerciseId = catalogId("barbell-squat"),
                plannedSets = mutableListOf(PlannedSet()),
            )
        val workout =
            WorkoutSession(
                name = "Strength",
                startedAt = start,
                exercises = mutableListOf(bench, skipped),
            )
        workout.addLoggedSet(
            bench,
            LoggedSet(
                type = SetType.NORMAL,
                weightKg = 60.0,
                reps = 5,
                plannedSetId = plan.id,
                completedAt = start + 300_000L,
            ),
        )
        LofitRepository(context).apply {
            data.activeWorkout = workout
            save()
        }
        withMainActivity {
            onView(withText("Finish workout")).perform(scrollTo(), tap())
            onView(withText("Strength")).check(matches(isDisplayed()))
            onView(withText("Duration: 2:00")).check(matches(isDisplayed()))
            onView(withText("1 exercise · 1 set · 300 kg volume")).check(matches(isDisplayed()))
            onView(withText("The workout and all logged sets will be saved to history."))
                .check(doesNotExist())
            onView(withText("Finish and save")).perform(scrollTo(), tap())
            assertEquals(120_000L, LofitRepository(context).data.history.single().durationMillis())
        }
    }

    @Test
    fun finishWorkout_hevyExportRequiresCredentials() {
        val settings = HevySettings(InstrumentationRegistry.getInstrumentation().targetContext)
        val originalAccess = settings.accessToken
        val originalRefresh = settings.refreshToken
        val plan = PlannedSet(weightKg = 60.0, reps = 5)
        seedWorkout(
            WorkoutExercise(
                exerciseId = catalogId("bench-press"),
                plannedSets = mutableListOf(plan),
                sets =
                    mutableListOf(
                        LoggedSet(
                            type = SetType.NORMAL,
                            weightKg = 60.0,
                            reps = 5,
                            plannedSetId = plan.id,
                        )
                    ),
            )
        )
        try {
            settings.saveTokenPair("", "")
            withMainActivity {
                onView(withText("Finish workout")).perform(scrollTo(), tap())
                onView(withText("Export to Hevy")).check(doesNotExist())
                onView(withText("Cancel")).perform(scrollTo(), tap())

                settings.saveTokenPair("test-access", "")
                onView(withText("Finish workout")).perform(scrollTo(), tap())
                onView(withText("Export to Hevy")).check(matches(not(isChecked())))
                onView(withText("Finish and save")).perform(scrollTo(), tap())

                openTestScreen(R.string.nav_history)
                openOptionsForSetup("Open workout")
                onMenuItem("Export to Hevy").check(matches(isDisplayed()))
                pressBack()
                settings.saveTokenPair("", "test-refresh")
                openOptionsForSetup("Open workout")
                onMenuItem("Export to Hevy").check(doesNotExist())
            }
        } finally {
            settings.saveTokenPair(originalAccess, originalRefresh)
        }
    }

    @Test
    fun finishWorkout_requiresDoneSetAndUpdatesAfterChanges() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        seedWorkout(
            WorkoutExercise(
                exerciseId = catalogId("bench-press"),
                restSecondsOverride = 0,
                plannedSets =
                    mutableListOf(
                        PlannedSet(weightKg = 60.0, reps = 5),
                        PlannedSet(weightKg = 70.0, reps = 6),
                    ),
            )
        )
        withMainActivity(Intent(context, MainActivity::class.java)) { scenario ->
            onView(withContentDescription("Workout totals")).check(matches(isDisplayed()))
            assertWorkoutTotals("0/2 sets · 0 kg volume")
            onView(withText("Finish workout")).perform(scrollTo()).check(matches(not(isEnabled())))
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
            assertWorkoutTotals("1/2 sets · 300 kg volume")
            onView(withText("Finish workout")).perform(scrollTo()).check(matches(isEnabled()))
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
            assertWorkoutTotals("0/2 sets · 0 kg volume")
            onView(withText("Finish workout")).perform(scrollTo()).check(matches(not(isEnabled())))
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
            scenario.recreate()
            assertWorkoutTotals("1/2 sets · 300 kg volume")
            onView(withText("Finish workout")).perform(scrollTo()).check(matches(isEnabled()))
            onView(withContentDescription("Options for Bench press")).perform(scrollTo(), tap())
            selectMenuItem("Remove exercise")
            assertWorkoutTotals("0/0 sets · 0 kg volume")
            onView(withText("Finish workout")).perform(scrollTo()).check(matches(not(isEnabled())))
            onView(withText("Discard workout")).perform(scrollTo(), tap())
            assertEquals(null, LofitRepository(context).data.activeWorkout)
            assertEquals(0, LofitRepository(context).data.history.size)
        }
    }

    @Test
    fun discardWorkout_multipleExercisesUsesModalAndKeepsWorkoutOnCancel() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        seedWorkout(
            WorkoutExercise(exerciseId = catalogId("bench-press")),
            WorkoutExercise(exerciseId = catalogId("plank")),
        )
        val workoutId = LofitRepository(context).data.activeWorkout!!.id
        withMainActivity(Intent(context, MainActivity::class.java)) {
            fun openDiscardDialog() {
                onView(withText("Discard workout"))
                    .inRoot(not(isDialog()))
                    .perform(scrollTo(), waitForStableLayout(), tap())
                onView(withText("Discard workout?"))
                    .inRoot(isDialog())
                    .perform(waitForStableLayout())
                    .check(matches(isDisplayed()))
            }

            openDiscardDialog()
            onView(withText("Cancel")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertEquals(workoutId, LofitRepository(context).data.activeWorkout!!.id)
            onView(withText("Add exercise")).check(matches(isDisplayed()))
            openDiscardDialog()
            pressBack()
            assertEquals(workoutId, LofitRepository(context).data.activeWorkout!!.id)
            openDiscardDialog()
            onView(withText("Discard workout")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            onView(withText(R.string.start_workout)).check(matches(isDisplayed()))
            assertEquals(null, LofitRepository(context).data.activeWorkout)
            assertEquals(0, LofitRepository(context).data.history.size)
        }
    }

    private fun inCard(name: String) =
        isDescendantOfA(
            allOf(isAssignableFrom(MaterialCardView::class.java), hasDescendant(withText(name)))
        )

    @Test
    fun cancelRoutine_multipleExercisesUsesModalAndKeepsDraftOnCancel() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        withMainActivity(Intent(context, MainActivity::class.java)) {
            openTestScreen(R.string.nav_routines)
            onView(withText("Create routine")).perform(tap())
            editRoutineName("Strength")
            listOf("Bench press", "Plank").forEach { name ->
                onView(withText("Add Exercise")).perform(scrollTo(), tap())
                onView(withHint("Search name or muscle")).perform(replaceText(name))
                onView(withContentDescription("Add $name")).perform(scrollTo(), tap())
            }
            onView(allOf(withContentDescription("Set 1 weight"), inCard("Bench press")))
                .perform(scrollTo(), replaceText("60"))
            onView(withText("Cancel")).perform(scrollTo(), tap())
            onView(withText("Discard routine?")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("Cancel")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            checkRoutineName("Strength")
            onView(allOf(withContentDescription("Set 1 weight"), inCard("Bench press")))
                .perform(scrollTo())
                .check(matches(withText("60")))
            onView(withText("Plank")).perform(scrollTo()).check(matches(isDisplayed()))
            assertTrue(LofitRepository(context).data.routines.isEmpty())
            onView(withText("Cancel")).perform(scrollTo(), tap())
            onView(withText("Discard routine?")).inRoot(isDialog()).check(matches(isDisplayed()))
            pressBack()
            checkRoutineName("Strength")
            onView(withText("Cancel")).perform(scrollTo(), tap())
            onView(withText("Discard routine")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            onView(withText("Create routine")).check(matches(isDisplayed()))
            assertTrue(LofitRepository(context).data.routines.isEmpty())
        }
    }

    @Test
    fun cancelRoutine_zeroOrOneExerciseNeedsNoConfirmation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        withMainActivity(Intent(context, MainActivity::class.java)) {
            openTestScreen(R.string.nav_routines)
            repeat(2) { exerciseCount ->
                onView(withText("Create routine")).perform(tap())
                if (exerciseCount == 1) {
                    onView(withText("Add Exercise")).perform(scrollTo(), tap())
                    onView(withHint("Search name or muscle")).perform(replaceText("Bench press"))
                    onView(withContentDescription("Add Bench press")).perform(scrollTo(), tap())
                }
                onView(withText("Cancel")).perform(scrollTo(), tap())
                onView(withText("Create routine")).check(matches(isDisplayed()))
                assertTrue(LofitRepository(context).data.routines.isEmpty())
            }
        }
    }

    @Test
    fun routineSetType_isEditableAndUsedForWorkout() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = LofitRepository(instrumentation.targetContext)
        repository.data.routines.add(
            Routine(
                name = "Strength",
                exercises =
                    mutableListOf(
                        RoutineExercise(
                            exerciseId = catalogId("bench-press"),
                            plannedSets = MutableList(3) { PlannedSet(weightKg = 60.0, reps = 5) },
                        )
                    ),
            )
        )
        repository.save()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)

        openTestScreen(R.string.nav_routines)
        onView(withText("Edit")).perform(setupButtonClick)
        onView(withContentDescription("Set 1 type: Normal")).perform(scrollTo(), tap())
        onView(withContentDescription("Set 1 type: Warm-up")).perform(tap())
        onView(withContentDescription("Set 1 type: Failure")).perform(tap())
        onView(withContentDescription("Set 1 type: Normal")).perform(tap())
        onView(withContentDescription("Set 1 type: Warm-up")).perform(tap())
        onView(withContentDescription("Set 1 type: Failure")).check(matches(isDisplayed()))
        onView(withText("Save routine")).perform(scrollTo(), tap())
        onView(withText("Start")).perform(scrollTo(), tap())
        onView(withContentDescription("Set 1 type: Failure")).check(matches(isDisplayed()))
        onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
        onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
        onView(withContentDescription("Set 2 row")).perform(scrollTo(), swipeLeft())
        onView(withContentDescription("Delete set 2 and all below")).perform(tap())
        onView(withContentDescription("Set 1 row")).perform(swipeLeft())
        onView(withContentDescription("Delete set 1")).perform(tap())
    }

    @Test
    fun workoutOverrideBelow_updatesRowsAndLogsWithoutChangingCompletion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sets =
            mutableListOf(
                PlannedSet(weightKg = 10.0, reps = 12),
                PlannedSet(weightKg = 20.0, reps = 8, side = Side.LEFT),
                PlannedSet(weightKg = 30.0, reps = 5, side = Side.RIGHT, type = SetType.FAILURE),
                PlannedSet(weightKg = 40.0, reps = 4, type = SetType.WARMUP),
            )
        val completed =
            LoggedSet(
                plannedSetId = sets[2].id,
                weightKg = 30.0,
                reps = 5,
                side = Side.RIGHT,
                type = SetType.FAILURE,
                completedAt = 1234L,
            )
        seedWorkout(
            WorkoutExercise(
                exerciseId = catalogId("bench-press"),
                plannedSets = sets,
                sets = mutableListOf(completed),
            )
        )
        withMainActivity(Intent(context, MainActivity::class.java)) { scenario ->
            onView(withContentDescription("Set 2 weight")).perform(replaceText("22.5"))
            onView(withContentDescription("Set 2 Repetitions")).perform(replaceText("9"))
            var belowRow: View? = null
            onView(withContentDescription("Set 3 row")).check { view, _ -> belowRow = view }
            onView(withContentDescription("Set 2 row")).perform(swipeLeft())
            onView(withContentDescription("Override down set 2"))
                .check(matches(isCompletelyDisplayed()))
                .perform(tap())
            onView(withContentDescription("Set 3 row")).check { view, _ ->
                assertSame(belowRow, view)
            }
            onView(withContentDescription("Set 3 weight")).check(matches(withText("22.5")))
            onView(withContentDescription("Set 4 Repetitions")).check(matches(withText("9")))
            onView(withContentDescription("Set 3 done")).check(matches(isChecked()))
            onView(withContentDescription("Set 4 done")).check(matches(not(isChecked())))
            val saved = LofitRepository(context).data.activeWorkout!!.exercises.single()
            assertEquals(sets[0], saved.plannedSets[0])
            assertEquals(sets[2].copy(weightKg = 22.5, reps = 9), saved.plannedSets[2])
            assertEquals(sets[3].copy(weightKg = 22.5, reps = 9), saved.plannedSets[3])
            assertEquals(completed.copy(weightKg = 22.5, reps = 9), saved.sets.single())
            scenario.recreate()
            onView(withContentDescription("Set 3 weight")).check(matches(withText("22.5")))
            onView(withContentDescription("Set 3 done")).check(matches(isChecked()))
            onView(withContentDescription("Set 4 row")).perform(scrollTo(), swipeLeft())
            onView(withContentDescription("Override down set 4")).perform(tap())
            assertEquals(saved, LofitRepository(context).data.activeWorkout!!.exercises.single())
        }
    }

    @Test
    fun routineOverrideBelow_usesCurrentIndexAfterDeleteAndSavesTime() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sets =
            mutableListOf(
                PlannedSet(holdSeconds = 10),
                PlannedSet(holdSeconds = 45, side = Side.LEFT),
                PlannedSet(holdSeconds = 20, side = Side.RIGHT, type = SetType.WARMUP),
            )
        LofitRepository(context).apply {
            data.routines.add(
                Routine(
                    name = "Override time",
                    exercises =
                        mutableListOf(
                            RoutineExercise(exerciseId = catalogId("plank"), plannedSets = sets)
                        ),
                )
            )
            save()
        }
        withMainActivity(Intent(context, MainActivity::class.java)) { scenario ->
            openTestScreen(R.string.nav_routines)
            onView(withText("Edit")).perform(setupButtonClick)
            onView(withContentDescription("Set 1 row")).perform(swipeLeft())
            onView(withContentDescription("Delete set 1")).perform(tap())
            onView(withContentDescription("Set 1 Hold duration")).perform(replaceText("55"))
            onView(withContentDescription("Set 1 row")).perform(swipeLeft())
            onView(withContentDescription("Override down set 1")).perform(tap())
            onView(withContentDescription("Set 2 Hold duration")).check(matches(withText("55")))
            onView(withText("Save routine")).perform(scrollTo(), tap())
            val saved =
                LofitRepository(context).data.routines.single().exercises.single().plannedSets
            assertEquals(sets.drop(1).map { it.copy(holdSeconds = 55) }, saved)
            onView(withText("Edit")).perform(setupButtonClick)
            onView(withContentDescription("Set 2 Hold duration")).check(matches(withText("55")))
        }
    }

    @Test
    fun historyOverrideBelow_preservesRecordedTimeAndCompletion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sets =
            mutableListOf(
                PlannedSet(holdSeconds = 45, actualHoldSeconds = 47),
                PlannedSet(
                    holdSeconds = 20,
                    actualHoldSeconds = 23,
                    type = SetType.FAILURE,
                    side = Side.RIGHT,
                ),
                PlannedSet(holdSeconds = 30),
            )
        val completed =
            LoggedSet(
                plannedSetId = sets[1].id,
                weightKg = 0.0,
                holdSeconds = 23,
                reps = 0,
                type = SetType.FAILURE,
                side = Side.RIGHT,
                completedAt = 1234L,
            )
        LofitRepository(context).apply {
            data.history.add(
                WorkoutSession(
                    name = "Past holds",
                    startedAt = 1000L,
                    completedAt = 2000L,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("plank"),
                                plannedSets = sets,
                                sets = mutableListOf(completed),
                            )
                        ),
                )
            )
            saveHistory()
            save()
        }
        withMainActivity(Intent(context, MainActivity::class.java)) {
            openTestScreen(R.string.nav_history)
            onView(withContentDescription("Edit Past holds")).perform(scrollTo(), tap())
            onView(withContentDescription("Set 1 row")).perform(scrollTo(), swipeLeft())
            onView(withContentDescription("Override down set 1")).perform(tap())
            onView(withContentDescription("Set 2 Goal time")).check(matches(withText("45")))
            onView(withContentDescription("Set 2 Active time")).check(matches(withText("23")))
            onView(withContentDescription("Set 2 done")).check(matches(isChecked()))
            onView(withContentDescription("Set 3 done")).check(matches(not(isChecked())))
            onView(withText("Save changes")).perform(scrollTo(), tap())
            val saved = LofitRepository(context).data.history.single().exercises.single()
            assertEquals(sets.map { it.copy(holdSeconds = 45) }, saved.plannedSets)
            assertEquals(completed, saved.sets.single())
        }
    }

    @Test
    fun workoutSetDelete_keepsSurvivingRowsMounted() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = LofitRepository(instrumentation.targetContext)
        repository.data.activeWorkout =
            WorkoutSession(
                name = "Swipe actions",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            plannedSets = MutableList(4) { PlannedSet(weightKg = 60.0, reps = 5) },
                        )
                    ),
            )
        repository.data.activeWorkout!!.exercises.single().apply {
            plannedSets.forEach {
                sets.add(
                    LoggedSet(
                        type = it.type,
                        weightKg = it.weightKg,
                        reps = it.reps,
                        plannedSetId = it.id,
                    )
                )
            }
        }
        repository.save()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)

        assertWorkoutTotals("4/4 sets · 1200 kg volume")
        val page = arrayOfNulls<View>(1)
        val survivingRow = arrayOfNulls<View>(1)
        onView(displayedScrollView()).check { view, _ -> page[0] = view }
        onView(withContentDescription("Set 2 row")).check { view, _ -> survivingRow[0] = view }
        onView(withContentDescription("Set 1 row")).perform(swipeLeft())
        onView(withContentDescription("Delete set 1")).check(matches(isDisplayed())).perform(tap())
        assertWorkoutTotals("3/3 sets · 900 kg volume")
        onView(displayedScrollView()).check { view, _ ->
            assertSame(page[0], view)
        }
        onView(withContentDescription("Set 1 row")).check { view, _ ->
            assertSame(survivingRow[0], view)
        }
        assertEquals(
            3,
            LofitRepository(instrumentation.targetContext)
                .data
                .activeWorkout
                ?.exercises
                ?.single()
                ?.plannedSets
                ?.size,
        )

        onView(withContentDescription("Set 2 row")).perform(swipeLeft())
        onView(withContentDescription("Delete set 2 and all below"))
            .check(matches(isDisplayed()))
            .perform(tap())
        assertWorkoutTotals("1/1 sets · 300 kg volume")
        onView(withContentDescription("Set 1 row")).check { view, _ ->
            assertSame(survivingRow[0], view)
        }
        assertEquals(
            1,
            LofitRepository(instrumentation.targetContext)
                .data
                .activeWorkout
                ?.exercises
                ?.single()
                ?.plannedSets
                ?.size,
        )
    }

    @Test
    fun routineSetDelete_keepsSurvivingRowsMounted() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = LofitRepository(instrumentation.targetContext)
        repository.data.routines.add(
            Routine(
                name = "No flicker",
                exercises =
                    mutableListOf(
                        RoutineExercise(
                            exerciseId = catalogId("bench-press"),
                            plannedSets = MutableList(4) { PlannedSet(weightKg = 60.0, reps = 5) },
                        )
                    ),
            )
        )
        repository.save()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)

        openTestScreen(R.string.nav_routines)
        onView(withText("Edit")).perform(setupButtonClick)
        val page = arrayOfNulls<View>(1)
        val survivingRow = arrayOfNulls<View>(1)
        onView(displayedScrollView()).check { view, _ -> page[0] = view }
        onView(withContentDescription("Set 2 row")).check { view, _ -> survivingRow[0] = view }
        onView(withContentDescription("Set 1 row")).perform(swipeLeft())
        onView(withContentDescription("Delete set 1")).perform(tap())

        onView(displayedScrollView()).check { view, _ ->
            assertSame(page[0], view)
        }
        onView(withContentDescription("Set 1 row")).check { view, _ ->
            assertSame(survivingRow[0], view)
        }
        onView(withContentDescription("Set 2 row")).perform(swipeLeft())
        onView(withContentDescription("Delete set 2 and all below")).perform(tap())
        onView(withContentDescription("Set 1 row")).check { view, _ ->
            assertSame(survivingRow[0], view)
        }
    }

    @Test
    fun workoutExerciseMoveAndDelete_keepCardsMounted() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = LofitRepository(instrumentation.targetContext)
        repository.data.activeWorkout =
            WorkoutSession(
                name = "No exercise flicker",
                exercises =
                    mutableListOf(
                        WorkoutExercise(exerciseId = catalogId("bench-press")),
                        WorkoutExercise(exerciseId = catalogId("plank")),
                        WorkoutExercise(exerciseId = catalogId("barbell-squat")),
                    ),
            )
        repository.save()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)

        val page = arrayOfNulls<View>(1)
        val survivingHeading = arrayOfNulls<View>(1)
        onView(displayedScrollView()).check { view, _ -> page[0] = view }
        onView(withText("Plank")).check { view, _ -> survivingHeading[0] = view }
        onView(withContentDescription("Reorder Plank"))
            .perform(scrollTo(), dragExercise(-1, longPress = false))
        assertEquals(
            listOf("bench-press", "plank", "barbell-squat").map(::catalogId),
            LofitRepository(instrumentation.targetContext).data.activeWorkout!!.exercises.map {
                it.exerciseId
            },
        )
        onView(withContentDescription("Reorder Plank"))
            .perform(scrollTo(), dragExercise(-1, cancel = true))
        onView(withText("Done")).check(matches(isCompletelyDisplayed()))
        pressBackTo(withContentDescription("Reorder Plank"))
        onView(withText("Done")).check(doesNotExist())
        assertEquals(
            listOf("bench-press", "plank", "barbell-squat").map(::catalogId),
            LofitRepository(instrumentation.targetContext).data.activeWorkout!!.exercises.map {
                it.exerciseId
            },
        )
        onView(withContentDescription("Reorder Plank")).perform(scrollTo(), dragExercise(-1))
        finishReordering()
        assertEquals(
            listOf("plank", "bench-press", "barbell-squat").map(::catalogId),
            LofitRepository(instrumentation.targetContext).data.activeWorkout!!.exercises.map {
                it.exerciseId
            },
        )
        onView(displayedScrollView()).check { view, _ ->
            assertSame(page[0], view)
        }
        onView(withText("Plank")).check { view, _ -> assertSame(survivingHeading[0], view) }
        onView(withContentDescription("Reorder Plank")).perform(scrollTo(), dragExercise(1))
        finishReordering()
        assertEquals(
            listOf("bench-press", "plank", "barbell-squat").map(::catalogId),
            LofitRepository(instrumentation.targetContext).data.activeWorkout!!.exercises.map {
                it.exerciseId
            },
        )
        onView(withText("Plank")).check { view, _ -> assertSame(survivingHeading[0], view) }
        onView(withContentDescription("Options for Bench press")).perform(scrollTo(), tap())
        selectMenuItem("Remove exercise")

        onView(displayedScrollView()).check { view, _ ->
            assertSame(page[0], view)
        }
        onView(withText("Plank")).check { view, _ -> assertSame(survivingHeading[0], view) }
    }

    @Test
    fun workoutExerciseDrag_compactsTallCardsAndKeepsSetData() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val bench =
            WorkoutExercise(
                exerciseId = catalogId("bench-press"),
                note = "Keep this note",
                plannedSets = mutableListOf(PlannedSet(weightKg = 65.0, reps = 7)),
            )
        val plank =
            WorkoutExercise(
                exerciseId = catalogId("plank"),
                plannedSets = MutableList(12) { PlannedSet(holdSeconds = 45) },
            )
        LofitRepository(context).apply {
            data.activeWorkout =
                WorkoutSession(name = "Tall cards", exercises = mutableListOf(bench, plank))
            save()
        }
        withMainActivity(Intent(context, MainActivity::class.java)) { scenario ->
            onView(withContentDescription("Reorder Bench press"))
                .perform(scrollTo(), dragExercise(1))
            var saved = LofitRepository(context).data.activeWorkout!!
            assertEquals(listOf(plank.id, bench.id), saved.exercises.map { it.id })
            assertEquals("Keep this note", saved.exercises.last().note)
            assertEquals(65.0, saved.exercises.last().plannedSets.single().weightKg, 0.0)
            assertEquals(12, saved.exercises.first().plannedSets.size)
            finishReordering()
            scenario.recreate()
            saved = LofitRepository(context).data.activeWorkout!!
            assertEquals(listOf(plank.id, bench.id), saved.exercises.map { it.id })
            onView(withContentDescription("Reorder Bench press"))
                .perform(scrollTo(), dragExercise(-1))
            finishReordering()
            assertEquals(
                listOf(bench.id, plank.id),
                LofitRepository(context).data.activeWorkout!!.exercises.map { it.id },
            )
        }
    }

    @Test
    fun workoutExerciseDrag_showsBothSupersetExercisesAndMovesThemTogether() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pair = Superset(restSeconds = 30)
        val bench = WorkoutExercise(exerciseId = catalogId("bench-press"), superset = pair)
        val plank = WorkoutExercise(exerciseId = catalogId("plank"), superset = pair)
        val squat = WorkoutExercise(exerciseId = catalogId("barbell-squat"))
        LofitRepository(context).apply {
            data.activeWorkout =
                WorkoutSession(
                    name = "Pairs",
                    exercises = mutableListOf(bench, plank, squat),
                )
            save()
        }
        withMainActivity {
            onView(withContentDescription("Reorder superset"))
                .perform(
                    scrollTo(),
                    dragExercise(1, names = listOf("Bench press", "Plank", "Barbell Squat")),
                )
            finishReordering()
            onView(withContentDescription("Superset options")).check(matches(isDisplayed()))
            assertEquals(
                listOf(squat.id, bench.id, plank.id),
                LofitRepository(context).data.activeWorkout!!.exercises.map { it.id },
            )
        }
    }

    @Test
    fun historyExerciseDrag_scrollsToEndOfCompactList() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bench = WorkoutExercise(exerciseId = catalogId("bench-press"))
        val exercises = MutableList(16) { WorkoutExercise(exerciseId = catalogId("plank")) }
        exercises.add(0, bench)
        val workout =
            WorkoutSession(
                name = "Long workout",
                startedAt = 100_000,
                completedAt = 220_000,
                exercises = exercises,
            )
        LofitRepository(context).apply {
            data.history.add(workout)
            saveHistory()
            save()
        }
        withMainActivity {
            openTestScreen(R.string.nav_history)
            onView(withContentDescription("Edit Long workout")).perform(scrollTo(), tap())
            onView(withContentDescription("Reorder Bench press")).perform(scrollTo(), tap())
            val done = onView(withText("Done"))
            var buttonTop = 0
            done.check(matches(isCompletelyDisplayed())).check { view, _ -> buttonTop = view.top }
            onView(allOf(withContentDescription("Reorder Bench press"), isDisplayed()))
                .perform(dragExercise(exercises.lastIndex, alreadyCompact = true))
            done.check(matches(isCompletelyDisplayed())).check { view, _ ->
                assertEquals(buttonTop, view.top)
            }
            finishReordering()
            onView(withContentDescription("Reorder Bench press"))
                .check(matches(isCompletelyDisplayed()))
            onView(withText("Save changes")).perform(scrollTo(), tap())
            assertEquals(
                bench.id,
                LofitRepository(context).data.history.single().exercises.last().id,
            )
        }
    }

    @Test
    fun routineExerciseMoveAndDelete_keepCardsMounted() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = LofitRepository(instrumentation.targetContext)
        repository.data.routines.add(
            Routine(
                name = "No exercise flicker",
                exercises =
                    mutableListOf(
                        RoutineExercise(exerciseId = catalogId("bench-press")),
                        RoutineExercise(exerciseId = catalogId("plank")),
                        RoutineExercise(exerciseId = catalogId("barbell-squat")),
                    ),
            )
        )
        repository.save()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)

        openTestScreen(R.string.nav_routines)
        onView(withText("Edit")).perform(setupButtonClick)
        val page = arrayOfNulls<View>(1)
        val survivingHeading = arrayOfNulls<View>(1)
        onView(displayedScrollView()).check { view, _ -> page[0] = view }
        onView(withText("Plank")).check { view, _ -> survivingHeading[0] = view }
        onView(withContentDescription("Reorder Plank")).perform(scrollTo(), dragExercise(-1))
        onView(displayedScrollView()).check { view, _ ->
            assertSame(page[0], view)
        }
        onView(withText("Done")).check(matches(isCompletelyDisplayed()))
        onView(withText("Save routine")).check(matches(withEffectiveVisibility(Visibility.GONE)))
        onView(allOf(withContentDescription("Reorder Plank"), isDisplayed()))
            .perform(dragExercise(1, alreadyCompact = true))
        finishReordering()
        onView(withText("Plank")).check { view, _ -> assertSame(survivingHeading[0], view) }
        openOptionsForSetup("Bench press")
        selectMenuItem("Remove exercise")

        onView(displayedScrollView()).check { view, _ ->
            assertSame(page[0], view)
        }
        onView(withText("Plank")).check { view, _ -> assertSame(survivingHeading[0], view) }
        onView(withText("Save routine")).perform(scrollTo(), tap())
        assertEquals(
            listOf("plank", "barbell-squat").map(::catalogId),
            LofitRepository(instrumentation.targetContext).data.routines.single().exercises.map {
                it.exerciseId
            },
        )
    }

    @Test
    fun startingRoutine_keepsEachExercisesSavedSetCountWhenHistoryDiffers() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = LofitRepository(context)
        repository.data.history.add(
            WorkoutSession(
                name = "Old session",
                completedAt = 200,
                exercises =
                    mutableListOf(
                        loggedWorkoutExercise(
                            catalogId("bench-press"),
                            mutableListOf(
                                LoggedSet(
                                    type = SetType.FAILURE,
                                    weightKg = 90.0,
                                    reps = 1,
                                )
                            ),
                        ),
                        loggedWorkoutExercise(
                                catalogId("plank"),
                                MutableList(4) {
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 0.0,
                                        holdSeconds = 20,
                                    )
                                },
                            )
                            .apply { plannedSets.forEach { it.holdSeconds = 45 } },
                    ),
            )
        )
        repository.data.routines.add(
            Routine(
                name = "Saved prescription",
                defaultRestSeconds = 80,
                exercises =
                    mutableListOf(
                        RoutineExercise(
                            exerciseId = catalogId("bench-press"),
                            restSecondsOverride = 45,
                            plannedSets = MutableList(3) { PlannedSet(weightKg = 60.0, reps = 5) },
                        ),
                        RoutineExercise(
                            exerciseId = catalogId("plank"),
                            restSecondsOverride = 20,
                            plannedSets = mutableListOf(PlannedSet(holdSeconds = 60)),
                        ),
                    ),
            )
        )
        repository.data.history[0] =
            repository.data.history[0].copy(sourceRoutine = repository.data.routines.single())
        repository.saveHistory()
        repository.save()
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        try {
            onView(homeTile(R.string.nav_routines)).perform(tap())
            onView(withText("Start")).perform(scrollTo(), tap())
            val workout = LofitRepository(context).data.activeWorkout!!
            assertEquals(listOf(3, 1), workout.exercises.map { it.plannedSets.size })
            assertEquals(listOf(45, 20), workout.exercises.map { it.restSecondsOverride })
            onView(allOf(withContentDescription("Set 3 Repetitions"), inCard("Bench press")))
                .check(matches(withText("1")))
            onView(allOf(withContentDescription("Set 1 Goal time"), inCard("Plank")))
                .check(matches(withText("45")))
            onView(allOf(withContentDescription("Set 1 Active time"), inCard("Plank")))
                .check(matches(withText("20")))
            onView(allOf(withContentDescription("Set 1 done"), inCard("Plank")))
                .check(matches(not(isChecked())))
            val plank = workout.exercises.last().plannedSets.single()
            assertEquals(20, plank.activeHoldSeconds)
            assertNull(plank.actualHoldSeconds)
            onView(allOf(withContentDescription("Set 2 row"), inCard("Plank")))
                .check(doesNotExist())
            assertEquals(
                listOf(3, 1),
                LofitRepository(context).data.routines.single().exercises.map {
                    it.plannedSets.size
                },
            )
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun recordTrend_opensFromRecordsAndWorkoutHistoryAndChangesSpan() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val zone = ZoneId.systemDefault()
        val now = java.time.ZonedDateTime.now(zone)
        fun logged(monthsAgo: Long, weight: Double, reps: Int = 5) =
            LoggedSet(
                type = SetType.NORMAL,
                weightKg = weight,
                reps = reps,
                completedAt = now.minusMonths(monthsAgo).toInstant().toEpochMilli(),
            )
        val first = logged(18, 40.0)
        val repository = LofitRepository(context)
        repository.data.history.add(
            WorkoutSession(
                name = "Trend workout",
                completedAt = now.toInstant().toEpochMilli(),
                exercises =
                    mutableListOf(
                        loggedWorkoutExercise(
                            catalogId("bench-press"),
                            mutableListOf(
                                first,
                                logged(6, 60.0),
                                logged(0, 70.0),
                                logged(0, 80.0),
                                logged(0, 50.0, reps = 8),
                                logged(0, 200.0, reps = 0),
                                logged(0, 0.0, reps = 100),
                            ),
                        )
                    ),
            )
        )
        repository.data.recordWorkout(repository.data.history.single())
        repository.saveHistory()
        repository.save()
        instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        openTestScreen(R.string.nav_records)
        val name = repository.data.exercises.first { it.id == catalogId("bench-press") }.name
        onView(withContentDescription("View $name trend")).perform(scrollTo(), tap())

        onView(withContentDescription("3 months")).check(matches(isSelected()))
        onView(withContentDescription("Highest weight trend")).check { view, _ ->
            val graph = view as TrendGraphView
            assertEquals(
                now.toLocalDate().minusMonths(3),
                Instant.ofEpochMilli(graph.series.points.first().completedAt)
                    .atZone(zone)
                    .toLocalDate(),
            )
            assertEquals(listOf(60.0, 80.0), graph.series.points.map { it.value })
            assertTrue(graph.startedAt < graph.series.points.first().completedAt)
            assertTrue(graph.endedAt > graph.series.points.last().completedAt)
        }
        onView(withContentDescription("Highest set volume trend")).perform(scrollTo()).check {
            view,
            _ ->
            assertEquals(
                listOf(300.0, 400.0),
                (view as TrendGraphView).series.points.map { it.value },
            )
        }
        listOf("1 month" to 1L, "3 months" to 3L, "6 months" to 6L, "1 year" to 12L).forEach {
            (label, months) ->
            onView(withContentDescription(label))
                .perform(scrollTo(), tap())
                .check(matches(isSelected()))
            onView(withContentDescription("Highest weight trend")).check { view, _ ->
                assertEquals(
                    now.toLocalDate().minusMonths(months),
                    Instant.ofEpochMilli((view as TrendGraphView).series.points.first().completedAt)
                        .atZone(zone)
                        .toLocalDate(),
                )
            }
        }
        onView(withContentDescription("All time")).perform(tap()).check(matches(isSelected()))
        onView(withContentDescription("Highest weight trend")).check { view, _ ->
            val graph = view as TrendGraphView
            assertEquals(first.completedAt, graph.series.points.first().completedAt)
            assertTrue(graph.startedAt < first.completedAt)
        }
        pressBackTo(withHint("Search records"))
        openTestScreen(R.string.nav_history)
        onView(withContentDescription("View Trend workout")).perform(scrollTo(), tap())
        onView(withContentDescription("View $name trend")).perform(scrollTo(), tap())
        onView(withContentDescription("3 months")).check(matches(isSelected()))
        pressBackTo(withContentDescription("View $name trend"))
        onView(withContentDescription("View $name trend")).perform(scrollTo(), tap())
    }

    @Test
    fun records_listsHighestWeightLongestHoldAndSetVolume() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = LofitRepository(instrumentation.targetContext)
        val now = System.currentTimeMillis()
        repository.data.history.add(
            WorkoutSession(
                name = "Records",
                startedAt = now - 5000,
                completedAt = now,
                exercises =
                    mutableListOf(
                        loggedWorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 60.0,
                                        reps = 8,
                                        completedAt = now - 4000,
                                    ),
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 82.5,
                                        reps = 2,
                                        completedAt = now - 3000,
                                    ),
                                ),
                        ),
                        loggedWorkoutExercise(
                            exerciseId = catalogId("plank"),
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 0.0,
                                        holdSeconds = 30,
                                        completedAt = now - 2000,
                                    ),
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 0.0,
                                        holdSeconds = 125,
                                        completedAt = now - 1000,
                                    ),
                                ),
                        ),
                    ),
            )
        )
        repository.data.recordWorkout(repository.data.history.single())
        repository.saveHistory()
        repository.save()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)

        openTestScreen(R.string.nav_records)

        val search = withHint("Search records")
        onView(search).check(matches(isCompletelyDisplayed()))
        onView(withText("2m05")).check(isCompletelyAbove(withText("82.5 kg")))
        onView(withText("82.5 kg")).perform(scrollTo()).check(matches(isDisplayed()))
        onView(withText("480 kg")).perform(scrollTo()).check(matches(isDisplayed()))
        onView(withText("Highest set volume")).perform(scrollTo()).check(matches(isDisplayed()))
        onView(withContentDescription("View Bench press trend")).check(isCompletelyAbove(search))
        onView(search).perform(replaceText("chest BENCH"))
        onView(withText("82.5 kg")).check(matches(isDisplayed()))
        onView(withText("2m05")).check(doesNotExist())
        onView(search).perform(replaceText("unknown"))
        onView(withText("No matching records.")).check(matches(isDisplayed()))
        onView(search).perform(replaceText("plank"))
        onView(withText("82.5 kg")).check(doesNotExist())
        onView(withText("2m05")).perform(scrollTo()).check(matches(isDisplayed()))
        onView(withContentDescription("View Plank trend")).perform(scrollTo(), tap())
        onView(withText("2m05")).check(matches(isDisplayed()))
        pressBackTo(search)
        onView(search).check(matches(withText("plank"))).perform(replaceText(""))
        onView(withText("2m05")).check(isCompletelyAbove(withText("82.5 kg")))
    }

    @Test
    fun completedSets_withoutEarlierWorkoutDoNotShowCrown() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = LofitRepository(instrumentation.targetContext)
        repository.data.activeWorkout =
            WorkoutSession(
                name = "Record attempt",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            plannedSets =
                                mutableListOf(
                                    PlannedSet(weightKg = 50.0, reps = 5),
                                    PlannedSet(weightKg = 55.0, reps = 5),
                                ),
                        )
                    ),
            )
        repository.save()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)

        assertSetDoneState(1, "Not done")
        onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
        assertSetDoneState(1, "Done")
        onView(withContentDescription("Set 2 done")).perform(scrollTo(), tap())
        assertSetDoneState(2, "Done")
        assertTrue(LofitRepository(instrumentation.targetContext).data.exerciseRecords.isEmpty())
        onView(withText("Finish workout")).perform(scrollTo(), tap())
        onView(withText("Finish and save")).perform(tap())
        val saved = LofitRepository(instrumentation.targetContext).data
        assertEquals(
            55.0,
            saved.exerciseRecords.getValue(catalogId("bench-press")).last().set.weightKg,
            0.0,
        )
        assertEquals(2, saved.exerciseRecords.getValue(catalogId("bench-press")).size)
    }

    @Test
    fun completedRecordSet_withEarlierWorkoutShowsCrownImmediately() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = LofitRepository(instrumentation.targetContext)
        repository.data.history.add(
            WorkoutSession(
                name = "Old record",
                completedAt = 100,
                exercises =
                    mutableListOf(
                        loggedWorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            sets =
                                mutableListOf(
                                    LoggedSet(type = SetType.NORMAL, weightKg = 60.0, reps = 5)
                                ),
                        )
                    ),
            )
        )
        repository.data.activeWorkout =
            WorkoutSession(
                name = "Record attempt",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            plannedSets =
                                mutableListOf(
                                    PlannedSet(weightKg = 61.0, reps = 5),
                                    PlannedSet(weightKg = 61.0, reps = 5),
                                ),
                        )
                    ),
            )
        repository.data.recordWorkout(repository.data.history.single())
        repository.saveHistory()
        repository.save()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)

        assertSetDoneState(1, "Not done")
        onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
        assertSetDoneState(1, "Done, record")
        onView(withContentDescription("Set 1 done")).check { view, _ ->
            assertEquals(view.minimumWidth, view.width)
            assertEquals(1, (view.parent as ViewGroup).childCount)
        }
        onView(withContentDescription("Set 2 done")).perform(scrollTo(), tap())
        assertSetDoneState(1, "Done, record")
        assertSetDoneState(2, "Done")
        assertWorkoutTotals("2/2 sets · 610 kg volume", records = 2)
        onView(withContentDescription("Set 2 weight")).perform(replaceText("62"))
        assertWorkoutTotals("2/2 sets · 615 kg volume", records = 2)
        assertSetDoneState(1, "Done")
        assertSetDoneState(2, "Done, record")
        onView(withContentDescription("Set 2 done")).perform(tap())
        assertWorkoutTotals("1/2 sets · 305 kg volume", records = 2)
        assertSetDoneState(2, "Not done")
        assertSetDoneState(1, "Done, record")
        assertEquals(
            1,
            LofitRepository(instrumentation.targetContext).data.activeWorkout!!.setCount(),
        )
        onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
        assertSetDoneState(1, "Not done")
        assertWorkoutTotals("0/2 sets · 0 kg volume")
        assertEquals(
            0,
            LofitRepository(instrumentation.targetContext).data.activeWorkout!!.setCount(),
        )
    }

    @Test
    fun weightedTimedSet_recordUsesDoneSlotAndUpdatesAfterEditingAndRestart() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = LofitRepository(instrumentation.targetContext)
        repository.data.exercises.add(
            Exercise(
                id = catalogId("custom-weighted-hold"),
                name = "Weighted plank",
                type = ExerciseType.TIMED,
                asymmetric = true,
                primaryMuscle = "Abs",
                secondaryMuscles = "",
                custom = true,
                weighted = true,
            )
        )
        val previousWorkout =
            WorkoutSession(
                name = "Old hold",
                completedAt = 100,
                exercises =
                    mutableListOf(
                        loggedWorkoutExercise(
                            exerciseId = catalogId("custom-weighted-hold"),
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 10.0,
                                        holdSeconds = 30,
                                    )
                                ),
                        )
                    ),
            )
        repository.data.recordWorkout(previousWorkout)
        repository.data.history.add(previousWorkout)
        repository.saveHistory()
        repository.data.activeWorkout =
            WorkoutSession(
                name = "Weighted hold",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("custom-weighted-hold"),
                            plannedSets =
                                mutableListOf(
                                    PlannedSet(
                                        weightKg = 10.0,
                                        holdSeconds = 45,
                                        actualHoldSeconds = 6_000,
                                    )
                                ),
                        )
                    ),
            )
        repository.save()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        withMainActivity(intent) { scenario ->
            onView(withContentDescription("Set 1 weight")).check(matches(isDisplayed()))
            onView(withContentDescription("Set 1 side: Both")).check(matches(withText("B")))
            onView(withText("Goal")).check(matches(isDisplayed()))
            onView(withContentDescription("Set 1 Goal time")).check(matches(isDisplayed()))
            onView(withContentDescription("Set 1 Active time")).check { field, _ ->
                val time = field as android.widget.TextView
                assertEquals("100m00", time.text.toString())
                assertTrue(
                    time.paint.measureText(time.text.toString()) <=
                        time.width - time.compoundPaddingLeft - time.compoundPaddingRight + 1
                )
                val control = field.parent as ViewGroup
                assertEquals(1, control.childCount)
                val row = control.parent as ViewGroup
                val playControl = row.getChildAt(row.indexOfChild(control) + 1) as ViewGroup
                val play = playControl.getChildAt(0)
                assertEquals("Start set 1 hold", play.contentDescription)
                val density = field.resources.displayMetrics.density
                assertTrue(play.width >= (36 * density).toInt())
                assertTrue(play.height >= (56 * density).toInt())
                assertTrue(playControl.left >= control.right)
                val doneControl = row.getChildAt(row.childCount - 1)
                assertEquals(
                    doneControl.top + doneControl.height / 2,
                    playControl.top + playControl.height / 2,
                )
                assertTrue(play is android.widget.ImageButton)
                assertEquals(null, play.background)
                assertEquals(
                    0,
                    play.paddingLeft + play.paddingTop + play.paddingRight + play.paddingBottom,
                )
            }
            onView(withContentDescription("Start set 1 hold")).check(matches(isDisplayed()))
            assertWorkoutTotals("0/1 sets · 0 kg volume")
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
            assertSetDoneState(1, "Done, record")
            assertWorkoutTotals("1/1 sets · 20 kg volume", records = 1)
            onView(withContentDescription("Set 1 done")).check { view, _ ->
                val actions = view.parent as ViewGroup
                assertEquals(1, actions.childCount)
                assertEquals(view.minimumWidth, actions.width)
            }
            onView(withContentDescription("Set 1 Active time")).perform(replaceText("20"))
            assertSetDoneState(1, "Done")
            assertWorkoutTotals("1/1 sets · 20 kg volume")
            onView(withContentDescription("Set 1 Active time")).perform(replaceText("46"))
            assertSetDoneState(1, "Done, record")
            onView(withContentDescription("Set 1 weight")).perform(replaceText("15"))
            assertWorkoutTotals("1/1 sets · 30 kg volume", records = 1)
            scenario.recreate()
            assertSetDoneState(1, "Done, record")
            assertWorkoutTotals("1/1 sets · 30 kg volume", records = 1)
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
            assertSetDoneState(1, "Not done")
            assertWorkoutTotals("0/1 sets · 0 kg volume")
            assertEquals(
                0,
                LofitRepository(instrumentation.targetContext).data.activeWorkout!!.setCount(),
            )
            openTestScreen(R.string.nav_history)
            onView(withText("1 sets · 20 kg volume"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            onView(withContentDescription("View Old hold")).perform(scrollTo(), tap())
            onView(withText("1 sets · 20 kg volume")).check(matches(isDisplayed()))
        }
    }

    @Test
    fun historyEntry_canDerivePrefilledRoutineWithEveryExercise() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = LofitRepository(instrumentation.targetContext)
        repository.data.history.add(
            WorkoutSession(
                name = "Push day",
                completedAt = 200,
                defaultRestSeconds = 120,
                exercises =
                    mutableListOf(
                        loggedWorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            restSecondsOverride = 75,
                            sets =
                                mutableListOf(
                                    LoggedSet(type = SetType.WARMUP, weightKg = 20.0, reps = 10),
                                    LoggedSet(type = SetType.NORMAL, weightKg = 67.5, reps = 6),
                                ),
                        ),
                        WorkoutExercise(
                            exerciseId = catalogId("plank"),
                            plannedSets = mutableListOf(PlannedSet(holdSeconds = 45)),
                        ),
                    ),
            )
        )
        repository.saveHistory()
        repository.save()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)

        openTestScreen(R.string.nav_history)
        onView(withContentDescription("Front muscle map"))
            .perform(scrollTo())
            .check(matches(isDisplayed()))
        onView(withContentDescription("Back muscle map")).check(matches(isDisplayed()))
        onView(withText("Bench press")).check(doesNotExist())
        openOptionsForSetup("Push day")
        selectMenuItem("Derive Routine")

        checkRoutineName("Push day")
        onView(withText("Plank")).perform(scrollTo()).check(matches(isDisplayed()))
        onView(allOf(withContentDescription("Set 1 weight"), inCard("Bench press")))
            .check(matches(withText("20")))
        onView(allOf(withContentDescription("Set 2 weight"), inCard("Bench press")))
            .check(matches(withText("67.5")))
        onView(withText("Add Exercise")).perform(scrollTo())
        var exerciseCardBottom = 0
        onView(withText("Bench press")).check { view, _ ->
            var ancestor = view.parent
            while (ancestor !is MaterialCardView) ancestor = ancestor.parent
            val cardLocation = IntArray(2)
            ancestor.getLocationOnScreen(cardLocation)
            exerciseCardBottom = cardLocation[1] + ancestor.height
        }
        onView(withText("Add Exercise")).check { view, _ ->
            val buttonLocation = IntArray(2)
            view.getLocationOnScreen(buttonLocation)
            assertTrue(buttonLocation[1] >= exerciseCardBottom)
        }
        onView(withContentDescription("Routine actions separator"))
            .perform(scrollTo())
            .check(matches(isDisplayed()))
        onView(withText("Save routine")).perform(scrollTo(), tap())

        val routine = LofitRepository(instrumentation.targetContext).data.routines.single()
        assertEquals("Push day", routine.name)
        assertEquals(120, routine.defaultRestSeconds)
        assertEquals(
            listOf(catalogId("bench-press"), catalogId("plank")),
            routine.exercises.map { it.exerciseId },
        )
        assertEquals(75, routine.exercises[0].restSecondsOverride)
        assertEquals(listOf(20.0, 67.5), routine.exercises[0].plannedSets.map { it.weightKg })
        assertEquals(listOf(10, 6), routine.exercises[0].plannedSets.map { it.reps })
        assertEquals(listOf(45), routine.exercises[1].plannedSets.map { it.holdSeconds })
    }

    @Test
    fun asymmetricSet_sideColumnCyclesAndUpdatesLoggedSet() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = LofitRepository(context)
        repository.data.exercises.add(
            Exercise(
                id = catalogId("single-leg"),
                name = "Single leg",
                type = ExerciseType.REPETITIONS,
                asymmetric = true,
                primaryMuscle = "Quads",
                secondaryMuscles = "",
                custom = true,
                weighted = false,
            )
        )
        repository.data.activeWorkout =
            WorkoutSession(
                name = "Side workout",
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("single-leg"),
                            plannedSets = mutableListOf(PlannedSet(reps = 12)),
                        )
                    ),
            )
        repository.save()
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        withMainActivity(intent) { scenario ->
            onView(withText("Side")).check(doesNotExist())
            onView(withText("Set")).check(matches(isDisplayed()))
            lateinit var setButton: MaterialButton
            onView(withContentDescription("Set 1 type: Normal"))
                .check { view, _ -> setButton = view as MaterialButton }
                .perform(tap())
            onView(withContentDescription("Set 1 side: Both"))
                .check(matches(withText("B")))
                .check { view, _ ->
                    val sideButton = view as MaterialButton
                    assertSame(setButton.parent, sideButton.parent)
                    val setLocation = IntArray(2)
                    val sideLocation = IntArray(2)
                    setButton.getLocationOnScreen(setLocation)
                    sideButton.getLocationOnScreen(sideLocation)
                    assertEquals(setLocation[0] + setButton.width, sideLocation[0])
                    assertEquals(setLocation[1], sideLocation[1])
                    assertEquals(setButton.height, sideButton.height)
                    val setShape = setButton.shapeAppearanceModel
                    val sideShape = sideButton.shapeAppearanceModel
                    val bounds =
                        android.graphics.RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())
                    assertEquals(0f, setShape.topRightCornerSize.getCornerSize(bounds), 0f)
                    assertEquals(0f, setShape.bottomRightCornerSize.getCornerSize(bounds), 0f)
                    assertEquals(0f, sideShape.topLeftCornerSize.getCornerSize(bounds), 0f)
                    assertEquals(0f, sideShape.bottomLeftCornerSize.getCornerSize(bounds), 0f)
                    assertTrue(setShape.topLeftCornerSize.getCornerSize(bounds) > 0f)
                    assertTrue(sideShape.topRightCornerSize.getCornerSize(bounds) > 0f)
                }
                .perform(scrollTo(), tap())
            onView(withContentDescription("Set 1 type: Warm-up")).check(matches(withText("W")))
            onView(withContentDescription("Set 1 side: Left"))
                .check(matches(withText("L")))
                .perform(tap())
            onView(withContentDescription("Set 1 side: Right")).check(matches(withText("R")))
            onView(withContentDescription("Set 1 done")).perform(tap())
            assertEquals(
                SetType.WARMUP,
                LofitRepository(context).data.activeWorkout!!.exercises.single().sets.single().type,
            )
            assertEquals(
                Side.RIGHT,
                LofitRepository(context).data.activeWorkout!!.exercises.single().sets.single().side,
            )
            scenario.recreate()
            onView(withContentDescription("Set 1 side: Right"))
                .check(matches(withText("R")))
                .perform(tap())
            onView(withContentDescription("Set 1 side: Both")).check(matches(withText("B")))
        }
    }

    @Test
    fun historyEntry_showsFullReadOnlyWorkoutWhileAnotherWorkoutIsActive() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = LofitRepository(context)
        val benchSet = PlannedSet(weightKg = 60.0, reps = 8)
        val holdSet = PlannedSet(holdSeconds = 45)
        repository.data.exercises.add(
            Exercise(
                id = catalogId("single-leg"),
                name = "Single leg",
                type = ExerciseType.REPETITIONS,
                asymmetric = true,
                primaryMuscle = "Quads",
                secondaryMuscles = "",
                custom = true,
                weighted = false,
            )
        )
        repository.data.activeWorkout = WorkoutSession(name = "Live workout")
        repository.data.recordWorkout(
            WorkoutSession(
                name = "Previous bench workout",
                exercises =
                    mutableListOf(
                        loggedWorkoutExercise(
                            catalogId("bench-press"),
                            mutableListOf(
                                LoggedSet(
                                    type = SetType.NORMAL,
                                    weightKg = 60.0,
                                    reps = 5,
                                    completedAt = 90_000,
                                )
                            ),
                        )
                    ),
            )
        )
        val workout =
            WorkoutSession(
                name = "Past workout",
                startedAt = 100_000,
                completedAt = 220_000,
                defaultRestSeconds = 90,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            restSecondsOverride = 75,
                            plannedSets =
                                mutableListOf(
                                    benchSet,
                                    PlannedSet(type = SetType.FAILURE, weightKg = 50.0, reps = 10),
                                ),
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.WARMUP,
                                        weightKg = 67.5,
                                        reps = 6,
                                        completedAt = 160_000,
                                        plannedSetId = benchSet.id,
                                    )
                                ),
                        ),
                        WorkoutExercise(
                            exerciseId = catalogId("plank"),
                            note = " \n ",
                            plannedSets = mutableListOf(holdSet),
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 0.0,
                                        holdSeconds = 42,
                                        plannedSetId = holdSet.id,
                                    )
                                ),
                        ),
                        loggedWorkoutExercise(
                            exerciseId = catalogId("single-leg"),
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 0.0,
                                        reps = 12,
                                        side = Side.LEFT,
                                    )
                                ),
                        ),
                    ),
            )
        repository.data.history.add(workout)
        repository.data.recordWorkout(workout)
        repository.saveHistory()
        repository.save()
        val storedState = context.readRepositoryStateText()
        val intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)

        openTestScreen(R.string.nav_history)
        onView(withContentDescription("View Past workout")).perform(scrollTo(), tap())

        onView(withText("Duration: 2:00")).check(matches(isDisplayed()))
        onView(withContentDescription("2 records")).check(matches(withText("2")))
        fun centerY(matcher: Matcher<View>): Float {
            var center = 0f
            onView(matcher).check { view, error ->
                if (error != null) throw error
                val top = IntArray(2).also(view::getLocationOnScreen)[1]
                center = top + (view.height + view.paddingTop - view.paddingBottom) / 2f
            }
            return center
        }
        val titleCenter = centerY(withText("Past workout"))
        assertEquals(titleCenter, centerY(withContentDescription("2 records")), 1f)
        val menuButton = withContentDescription("Options for Past workout")
        onView(menuButton).check(matches(isCompletelyDisplayed()))
        assertEquals(titleCenter, centerY(menuButton), 1f)
        onView(withContentDescription("Muscle maps, page 1 of 2")).check(matches(isSelected()))
        onView(
                allOf(
                    withText("Set Rest: 01:30"),
                    not(isDescendantOfA(isAssignableFrom(MaterialCardView::class.java))),
                )
            )
            .check(matches(isDisplayed()))
            .check { rest, _ ->
                val row = rest.parent as ViewGroup
                val totals = row.getChildAt(0) as TextView
                assertTrue(totals.text.endsWith("kg volume"))
                assertEquals(totals.top + totals.baseline, rest.top + rest.baseline)
                assertTrue(totals.right < rest.left)
                assertEquals(row.width, rest.right)
            }
        val benchCard =
            allOf(
                isAssignableFrom(MaterialCardView::class.java),
                hasDescendant(withText("Bench press")),
            )
        val holdCard =
            allOf(isAssignableFrom(MaterialCardView::class.java), hasDescendant(withText("Plank")))
        fun benchField(description: String) =
            allOf(withContentDescription(description), isDescendantOfA(benchCard))
        fun holdField(description: String) =
            allOf(withContentDescription(description), isDescendantOfA(holdCard))
        onView(benchField("Set 1 weight"))
            .perform(scrollTo(), tap())
            .check(matches(withText("67.5")))
        onView(benchField("Set 1 Repetitions")).check(matches(withText("6")))
        onView(benchField("Set 1 type: Warm-up")).perform(tap()).check(matches(withText("W")))
        onView(benchField("Set 1 done")).check(doesNotExist())
        onView(benchField("Set 1 record")).check(matches(isDisplayed()))
        onView(benchField("Set 2 type: Failure")).check(matches(withText("F")))
        onView(benchField("Set 2 done")).check(doesNotExist())
        onView(benchField("Set 2 record")).check(doesNotExist())
        onView(benchField("Set 2 weight")).check(matches(withText("50")))
        onView(allOf(withText("Set Rest: 01:15"), isDescendantOfA(benchCard)))
            .perform(scrollTo())
            .check(matches(isDisplayed()))
        onView(allOf(withText(startsWith("Set Rest:")), isDescendantOfA(holdCard)))
            .check(doesNotExist())
        onView(holdField("Set 1 Goal time")).perform(scrollTo()).check(matches(withText("45")))
        onView(holdField("Set 1 Active time")).check(matches(withText("42")))
        onView(withContentDescription("Set 1 side: Left"))
            .perform(scrollTo())
            .check(matches(withText("L")))
        onView(
                allOf(
                    withContentDescription("Set 1 Repetitions"),
                    isDescendantOfA(
                        allOf(
                            isAssignableFrom(MaterialCardView::class.java),
                            hasDescendant(withText("Single leg")),
                        )
                    ),
                )
            )
            .check(matches(withText("12")))
        onView(isAssignableFrom(android.widget.EditText::class.java)).check(doesNotExist())
        onView(isAssignableFrom(CheckBox::class.java)).check(doesNotExist())
        onView(withContentDescription("Bench press note")).check(doesNotExist())
        onView(withContentDescription("Plank note")).check(doesNotExist())
        onView(withText("Type note here ...")).check(doesNotExist())
        listOf("Add exercise", "Add set", "Finish workout", "Discard workout").forEach {
            onView(withText(it)).check(doesNotExist())
        }
        onView(withContentDescription("Start set 1 hold")).check(doesNotExist())
        onView(withContentDescription("Options for Bench press")).check(doesNotExist())
        onView(withContentDescription("Delete set 1")).check(doesNotExist())
        pressBackTo(withContentDescription("View Past workout"))
        assertEquals(storedState, context.readRepositoryStateText())
        pressBackTo(allOf(withText("Live workout"), isDisplayed()))
        instrumentation.runOnMainSync { activity.finish() }
    }

    @Test
    fun history_usesFirstStartAndSumsIntervalsAcrossMidnight() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = LofitRepository(context)
        val firstDay = LocalDate.now().minusDays(1)
        val startedAt =
            firstDay.atTime(23, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val resumedAt =
            firstDay
                .plusDays(1)
                .atTime(1, 0)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        repository.data.history.add(
            WorkoutSession(
                name = "Two spans",
                intervals =
                    mutableListOf(
                        WorkoutInterval(startedAt, startedAt + 60_000),
                        WorkoutInterval(resumedAt, resumedAt + 120_000),
                    ),
            )
        )
        repository.saveHistory()
        repository.save()
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        val dateText =
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(startedAt))

        if (firstDay.month != LocalDate.now().month) {
            onView(withContentDescription("Previous month")).perform(tap())
        }
        onView(withContentDescription("$firstDay, workout completed")).perform(scrollTo(), tap())
        onView(withText(dateText)).check(matches(isDisplayed()))
        onView(withText("Duration: 3:00")).check(matches(isDisplayed()))
        pressBack()
        openTestScreen(R.string.nav_history)
        onView(withText(dateText)).check(matches(isDisplayed())).check { date, _ ->
            val row = date.parent as ViewGroup
            val duration = row.getChildAt(1) as TextView
            assertEquals("Duration: 3:00", duration.text.toString())
            assertEquals(date.top + date.baseline, duration.top + duration.baseline)
            assertTrue(date.right < duration.left)
            assertEquals(row.width, duration.right)
        }
        onView(withText("0 sets · 0 kg volume")).check(matches(isDisplayed()))
        onView(withContentDescription("View Two spans")).perform(scrollTo(), tap())
        onView(withText(dateText)).check(matches(isDisplayed()))
        onView(withText("Duration: 3:00")).check(matches(isDisplayed()))
        instrumentation.runOnMainSync { activity.finish() }
    }

    @Test
    fun historyEntry_canContinueFinishedWorkout() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = LofitRepository(context)
        val completedAt = System.currentTimeMillis() - 60_000
        val plannedSet = PlannedSet(weightKg = 67.5, reps = 6)
        val workout =
            WorkoutSession(
                name = "Push day",
                startedAt = completedAt - 120_000,
                completedAt = completedAt,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            sets =
                                mutableListOf(
                                    LoggedSet(
                                        type = SetType.NORMAL,
                                        weightKg = 67.5,
                                        reps = 6,
                                        plannedSetId = plannedSet.id,
                                    )
                                ),
                            plannedSets = mutableListOf(plannedSet),
                        )
                    ),
            )
        repository.data.recordWorkout(workout)
        repository.data.history.add(workout)
        val yesterday =
            LocalDate.now()
                .minusDays(1)
                .atTime(23, 59)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        val olderWorkout =
            WorkoutSession(
                name = "Older workout",
                startedAt = yesterday - 60_000,
                completedAt = yesterday,
            )
        repository.data.history.add(olderWorkout)
        repository.saveHistory()
        repository.save()
        val storedState = context.readRepositoryStateText()
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)

        openTestScreen(R.string.nav_history)
        onView(withContentDescription("Continue Older workout")).check(doesNotExist())
        onView(withContentDescription("View Older workout"))
            .perform(scrollTo())
            .check(matches(isDisplayed()))
        onView(withContentDescription("Options for Older workout"))
            .perform(scrollTo())
            .check(matches(isDisplayed()))
        assertEquals(storedState, context.readRepositoryStateText())
        onView(withContentDescription("Continue Push day")).perform(scrollTo(), tap())

        onView(withContentDescription("Workout timer")).check(matches(isDisplayed()))
        onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
        onView(withContentDescription("Set 1 weight")).check(matches(withText("67.5")))
        val savedData = LofitRepository(instrumentation.targetContext).data
        assertEquals(repository.data.exerciseRecords, savedData.exerciseRecords)
        assertEquals(workout.id, savedData.activeWorkout?.id)
        assertEquals(null, savedData.activeWorkout?.completedAt)
        assertEquals(workout.startedAt, savedData.activeWorkout?.startedAt)
        assertEquals(2, savedData.activeWorkout?.intervals?.size)
        val notification =
            instrumentation.targetContext
                .getSystemService(NotificationManager::class.java)
                .activeNotifications
                .single()
                .notification
        assertTrue(
            kotlin.math.abs(System.currentTimeMillis() - notification.`when` - 120_000) < 5_000
        )
        assertEquals(listOf(olderWorkout.id), savedData.history.map { it.id })

        onView(withText("Finish workout")).perform(scrollTo(), tap())
        onView(withText("Finish and save")).perform(tap())
        val finished =
            LofitRepository(instrumentation.targetContext).data.history.single {
                it.id == workout.id
            }
        assertEquals(workout.startedAt, finished.startedAt)
        assertEquals(workout.intervals.single(), finished.intervals.first())
        assertTrue(finished.intervals.all { it.endedAt != null })
        assertEquals(2, finished.intervals.size)
        assertEquals(
            repository.data.exerciseRecords,
            LofitRepository(instrumentation.targetContext).data.exerciseRecords,
        )
    }

    @Test
    fun historyEntry_editAddsExerciseWithoutChangingWorkoutTimes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = LofitRepository(context)
        val finishedAt = System.currentTimeMillis() - 86_400_000L
        val workout =
            WorkoutSession(
                name = "Past workout",
                startedAt = finishedAt - 120_000L,
                completedAt = finishedAt,
                defaultRestSeconds = 60,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            restSecondsOverride = 65,
                            plannedSets = mutableListOf(PlannedSet(weightKg = 60.0, reps = 8)),
                        )
                    ),
            )
        repository.data.history.add(workout)
        repository.data.activeWorkout = WorkoutSession(name = "Live workout")
        repository.saveHistory()
        repository.save()
        val originalIntervals = workout.intervals.toList()
        val activeId = repository.data.activeWorkout!!.id
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )

        openTestScreen(R.string.nav_history)
        onView(withContentDescription("View Past workout")).perform(scrollTo(), tap())
        onView(withContentDescription("Options for Past workout")).perform(tap())
        selectMenuItem("Edit")
        onView(withText("Duration: 2:00")).check(matches(isDisplayed()))
        onView(withContentDescription("Rest duration")).check(doesNotExist())
        onView(withContentDescription("Rest override")).check(doesNotExist())
        onView(withText("Set Rest: 01:00")).check(matches(isDisplayed()))
        onView(withText("Set Rest: 01:05")).perform(scrollTo()).check(matches(isDisplayed()))
        onView(withText("Add exercise")).perform(scrollTo(), tap())
        onView(withHint("Search name or muscle")).perform(replaceText("Plank"))
        onView(withContentDescription("Add Plank")).perform(scrollTo(), tap())
        val plankCard =
            allOf(isAssignableFrom(MaterialCardView::class.java), hasDescendant(withText("Plank")))
        val goal =
            onView(allOf(withContentDescription("Set 1 Goal time"), isDescendantOfA(plankCard)))
        val active =
            onView(allOf(withContentDescription("Set 1 Active time"), isDescendantOfA(plankCard)))
        goal.perform(scrollTo(), replaceText("100")).check(matches(withText("1m40")))
        active.perform(scrollTo(), replaceText("2m05")).check(matches(withText("2m05")))
        onView(withContentDescription("Rest override")).check(doesNotExist())
        onView(allOf(withText(startsWith("Set Rest:")), isDescendantOfA(plankCard)))
            .check(doesNotExist())
        onView(allOf(withContentDescription("Set 1 done"), isDescendantOfA(plankCard)))
            .perform(scrollTo(), tap())

        assertEquals(
            null,
            LofitRepository(context).data.history.single().exercises.firstOrNull {
                it.exerciseId == catalogId("plank")
            },
        )
        onView(withText("Save changes")).perform(scrollTo(), tap())
        val saved = LofitRepository(context).data
        val edited = saved.history.single { it.id == workout.id }
        assertEquals(originalIntervals, edited.intervals)
        assertEquals(60, edited.defaultRestSeconds)
        assertEquals(activeId, saved.activeWorkout?.id)
        val plank = edited.exercises.single { it.exerciseId == catalogId("plank") }
        assertEquals(65, edited.exercises.first().restSecondsOverride)
        assertNull(plank.restSecondsOverride)
        assertEquals(100, plank.plannedSets.single().holdSeconds)
        assertEquals(125, plank.plannedSets.single().actualHoldSeconds)
        assertEquals(125, plank.sets.single().holdSeconds)
        assertEquals(finishedAt, edited.exercises.last().sets.single().completedAt)
        onView(withContentDescription("View Past workout")).perform(scrollTo(), tap())
        onView(withText("Duration: 2:00")).check(matches(isDisplayed()))
        onView(withText("Plank")).perform(scrollTo()).check(matches(isDisplayed()))
        goal.check(matches(withText("1m40")))
        active.check(matches(withText("2m05")))
        onView(withText("Set Rest: 01:05")).perform(scrollTo()).check(matches(isDisplayed()))
        instrumentation.runOnMainSync { activity.finish() }
    }

    @Test
    fun historyEntry_discardChangesKeepsOriginalWorkout() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val repository = LofitRepository(context)
        val workout =
            WorkoutSession(
                name = "Past workout",
                startedAt = 100_000,
                completedAt = 220_000,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            plannedSets = mutableListOf(PlannedSet(weightKg = 60.0, reps = 8)),
                        )
                    ),
            )
        repository.data.history.add(workout)
        repository.saveHistory()
        repository.save()
        val originalHistory = context.readRepositoryHistory().toString()
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )

        openTestScreen(R.string.nav_history)
        onView(withContentDescription("Edit Past workout")).perform(scrollTo(), tap())
        onView(withContentDescription("Set 1 weight")).perform(scrollTo(), replaceText("70"))
        onView(withText("Discard changes")).perform(scrollTo(), tap())

        assertEquals(originalHistory, context.readRepositoryHistory().toString())
        onView(withContentDescription("View Past workout")).perform(scrollTo(), tap())
        onView(withContentDescription("Set 1 weight")).check(matches(withText("60")))
        instrumentation.runOnMainSync { activity.finish() }
    }

    @Test
    fun asymmetricRestMenu_persistsAndRestsOnlyAfterEverySecondSet() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val movement = DefaultData.exercises().first { it.asymmetric && !it.type.tracksDuration }
        LofitRepository(context).apply {
            data.activeWorkout =
                WorkoutSession(
                    name = "Paired rest",
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = movement.id,
                                plannedSets =
                                    MutableList(4) {
                                        PlannedSet(
                                            side = if (it % 2 == 0) Side.LEFT else Side.RIGHT
                                        )
                                    },
                            ),
                            WorkoutExercise(
                                exerciseId = catalogId("plank"),
                                plannedSets = mutableListOf(PlannedSet()),
                            ),
                        ),
                )
            save()
        }
        withMainActivity { scenario ->
            val pairedCard =
                allOf(
                    isAssignableFrom(MaterialCardView::class.java),
                    hasDescendant(withText(movement.name)),
                )
            onView(withContentDescription("Options for Plank")).perform(scrollTo(), tap())
            onMenuItem("Pause every second set").check(doesNotExist())
            dismissMenuWithBack()
            openOptionsForSetup(movement.name)
            selectMenuItem("Pause every second set")
            assertTrue(
                LofitRepository(context)
                    .data
                    .activeWorkout!!
                    .exercises
                    .first { it.exerciseId == movement.id }
                    .pauseEverySecondSet
            )
            scenario.recreate()
            repeat(4) { index ->
                onView(
                        allOf(
                            withContentDescription("Set ${index + 1} done"),
                            isDescendantOfA(pairedCard),
                        )
                    )
                    .perform(scrollTo(), tap())
                assertRestTimer(active = index % 2 == 1)
            }
            onView(withText("Skip")).perform(tap())
            openOptionsForSetup(movement.name)
            selectMenuItem("Pause every second set")
            onView(allOf(withContentDescription("Set 3 done"), isDescendantOfA(pairedCard)))
                .perform(scrollTo(), tap(), tap())
            assertRestTimer(active = true)
            assertFalse(
                LofitRepository(context)
                    .data
                    .activeWorkout!!
                    .exercises
                    .first { it.exerciseId == movement.id }
                    .pauseEverySecondSet
            )
        }
    }

    @Test
    fun weightField_firstTapSelectsAllAndSecondTapPlacesCursor() {
        seedWorkout(
            WorkoutExercise(
                exerciseId = catalogId("bench-press"),
                plannedSets = mutableListOf(PlannedSet(weightKg = 120.5, reps = 8)),
            )
        )
        withMainActivity { scenario ->
            KeyboardMonitor(scenario).use { keyboard ->
                onView(withContentDescription("Set 1 weight"))
                    .perform(
                        scrollTo(),
                        systemTap(),
                        keyboard.awaitVisible(true),
                        waitForStableLayout(),
                    )
                    .check { view, _ ->
                        val field = view as EditText
                        assertEquals(0, field.selectionStart)
                        assertEquals(field.length(), field.selectionEnd)
                    }
                    .perform(systemTap())
                    .check { view, _ ->
                        val field = view as EditText
                        val offset = field.getOffsetForPosition(field.width / 2f, field.height / 2f)
                        assertEquals(offset, field.selectionStart)
                        assertEquals(offset, field.selectionEnd)
                    }
            }
        }
    }

    @Test
    fun completingSet_closesKeyboardAndRestStaysAboveReopenedKeyboard() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LofitRepository(context).apply {
            data.activeWorkout =
                WorkoutSession(
                    name = "Keyboard rest",
                    defaultRestSeconds = 120,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                plannedSets = mutableListOf(PlannedSet(weightKg = 20.0, reps = 8)),
                            )
                        ),
                )
            save()
        }
        withMainActivity { scenario ->
            KeyboardMonitor(scenario).use { keyboard ->
                fun assertKeyboardVisible(expected: Boolean) {
                    onView(withContentDescription("Set 1 weight"))
                        .perform(keyboard.awaitVisible(expected), waitForStableLayout())
                }

                onView(withContentDescription("Set 1 weight"))
                    .perform(scrollTo(), systemTap(), replaceText("5"))
                assertKeyboardVisible(true)
                onView(withContentDescription("Set 1 done"))
                    .perform(scrollTo(), waitForStableLayout(), systemTap())
                onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
                assertKeyboardVisible(false)
                onView(withContentDescription("Rest timer overlay"))
                    .check(matches(isCompletelyDisplayed()))

                onView(withContentDescription("Set 1 weight")).perform(scrollTo(), systemTap())
                assertKeyboardVisible(true)
                onView(withContentDescription("Rest timer overlay"))
                    .check(matches(isCompletelyDisplayed()))
                    .check { view, _ ->
                        val decor = view.rootView
                        val keyboard =
                            ViewCompat.getRootWindowInsets(decor)!!.getInsets(
                                    WindowInsetsCompat.Type.ime()
                                )
                                .bottom
                        assertTrue("Keyboard covers bottom of screen", keyboard > 0)
                        val location = IntArray(2).also { view.getLocationOnScreen(it) }
                        assertTrue(
                            "Rest timer stays above keyboard",
                            location[1] + view.height <= decor.height - keyboard,
                        )
                    }
                onView(withText("+15")).perform(systemTap())
                assertKeyboardVisible(true)
                onView(withText("Skip")).perform(systemTap())
                assertRestTimer(active = false)
            }
        }
    }

    @Test
    fun restTimer_canStartFromIdleAndOnlyShowsActiveRestInExercisePicker() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LofitRepository(context).apply {
            data.activeWorkout = WorkoutSession(name = "Manual rest")
            save()
        }
        withMainActivity {
            assertRestTimer(active = false)
            onView(withContentDescription("Rest timer overlay")).check { bar, _ ->
                val parent = bar.parent as ViewGroup
                assertEquals(0, bar.left)
                assertEquals(parent.width, bar.right)
                assertEquals(parent.height - parent.paddingBottom, bar.bottom)
            }
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            onView(withContentDescription("Rest timer overlay")).check(matches(not(isDisplayed())))
            pressBackTo(withText("+15"))
            onView(withText("+15")).perform(tap())
            assertRestTimer(active = true)
            onView(withText("+15")).perform(tap())
            onView(withText("−15")).perform(tap())
            assertRestTimer(active = true)
            onView(withText("−15")).perform(tap())
            assertRestTimer(active = false)

            onView(withText("+15")).perform(tap())
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            assertRestTimer(active = true)
            onView(withText("Skip")).perform(tap())
            onView(withContentDescription("Rest timer overlay")).check(matches(not(isDisplayed())))
            pressBack()
            assertRestTimer(active = false)
        }
    }

    @Test
    fun restTimer_reachingEndReturnsToIdle() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        LofitRepository(context).apply {
            data.activeWorkout =
                WorkoutSession(
                    name = "Short rest",
                    defaultRestSeconds = 1,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("plank"),
                                plannedSets = mutableListOf(PlannedSet(holdSeconds = 30)),
                            )
                        ),
                )
            save()
        }
        val activity =
            instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )

        onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
        assertRestTimer(active = true)
        onView(withText("Skip")).perform(waitUntilMatches(not(isEnabled())))
        assertRestTimer(active = false)
        onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
        instrumentation.runOnMainSync { activity.finish() }
    }

    @Test
    fun holdTimer_runsInsideWorkoutSetRow() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        seedWorkout(
            WorkoutExercise(
                exerciseId = catalogId("plank"),
                plannedSets = mutableListOf(PlannedSet(type = SetType.NORMAL, holdSeconds = 45)),
            )
        )
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)

        onView(withContentDescription("Set 1 Goal time")).check(matches(withText("45")))
        onView(withContentDescription("Set 1 Active time")).check(matches(withText("00")))
        onView(withContentDescription("Start set 1 hold")).perform(scrollTo(), tap())
        onView(withContentDescription("Stop set 1 hold")).check(matches(isDisplayed()))
        onView(withContentDescription("Stop set 1 hold")).perform(tap())
        onView(withContentDescription("Start set 1 hold")).check(matches(isDisplayed()))
        onView(withContentDescription("Set 1 Goal time")).check(matches(withText("45")))
        onView(withContentDescription("Set 1 Active time"))
            .check(matches(isEnabled()))
            .perform(
                systemTap(),
                waitUntil("duration keyboard opens") {
                    ViewCompat.getRootWindowInsets(it)?.isVisible(WindowInsetsCompat.Type.ime()) ==
                        true
                },
                replaceText("2m"),
                pressImeActionButton(),
            )
            .check(matches(withText("2m00")))
            .perform(
                waitUntil("edited hold duration saved") {
                    LofitRepository(instrumentation.targetContext)
                        .data
                        .activeWorkout
                        ?.exercises
                        ?.single()
                        ?.plannedSets
                        ?.single()
                        ?.actualHoldSeconds == 120
                }
            )
        assertEquals(
            120,
            LofitRepository(instrumentation.targetContext)
                .data
                .activeWorkout
                ?.exercises
                ?.single()
                ?.plannedSets
                ?.single()
                ?.actualHoldSeconds,
        )
    }

    @Test
    fun holdTimer_resumesFromPausedActiveTime() {
        seedWorkout(
            WorkoutExercise(
                exerciseId = catalogId("plank"),
                plannedSets = mutableListOf(PlannedSet(holdSeconds = 45)),
            )
        )
        withMainActivity {
            val active = onView(withContentDescription("Set 1 Active time"))
            val start = onView(withContentDescription("Start set 1 hold"))
            val stop = onView(withContentDescription("Stop set 1 hold"))
            active.perform(scrollTo(), replaceText("20"))
            start.perform(tap())
            stop.perform(tap())
            var paused = 0
            active.check { view, _ -> paused = (view as TextView).text.toString().toInt() }
            assertTrue(paused >= 20)
            start.perform(tap())
            active.perform(
                waitUntil("timer advances past paused time") {
                    (it as TextView).text.toString().toInt() > paused
                }
            )
            stop.perform(tap())
        }
    }

    @Test
    fun holdTimer_finishingInPickerShowsCompletedSetOnBack() {
        seedWorkout(
            WorkoutExercise(
                exerciseId = catalogId("plank"),
                plannedSets = mutableListOf(PlannedSet(holdSeconds = 2)),
            )
        )
        withMainActivity {
            onView(withContentDescription("Start set 1 hold")).perform(scrollTo(), tap())
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            onView(withHint("Search name or muscle")).check(matches(isDisplayed()))
            onView(withContentDescription("Rest timer overlay"))
                .perform(waitUntilMatches(isDisplayed()))
            pressBackTo(withText("Add exercise"))
            onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
            onView(withContentDescription("Start set 1 hold")).check(matches(isEnabled()))
        }
    }

    @Test
    fun holdTimer_normalSetStopsAtTarget() {
        checkHoldTimerAtTarget(SetType.NORMAL)
    }

    @Test
    fun holdTimer_failureSetKeepsRunningAtTarget() {
        checkHoldTimerAtTarget(SetType.FAILURE)
    }

    private fun checkHoldTimerAtTarget(type: SetType) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        seedWorkout(
            WorkoutExercise(
                exerciseId = catalogId("plank"),
                plannedSets = mutableListOf(PlannedSet(type = type, holdSeconds = 1)),
            )
        )
        val intent =
            Intent(instrumentation.targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.startActivitySync(intent)

        onView(withContentDescription("Start set 1 hold")).perform(scrollTo(), tap())
        onView(withContentDescription("Set 1 done")).perform(waitUntilMatches(isChecked()))
        onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
        if (type != SetType.FAILURE) {
            onView(withContentDescription("Start set 1 hold")).check(matches(isDisplayed()))
            onView(withContentDescription("Set 1 Active time")).check(matches(withText("01")))
        } else {
            onView(withContentDescription("Stop set 1 hold"))
                .check(matches(isDisplayed()))
                .perform(tap())
        }
        onView(withContentDescription("Set 1 Active time")).check(matches(isEnabled()))
        val savedSet =
            LofitRepository(instrumentation.targetContext)
                .data
                .activeWorkout
                ?.exercises
                ?.single()
                ?.sets
                ?.single()
        assert(savedSet != null && savedSet.holdSeconds >= 1)
        assertRestTimer(active = true)
        onView(withContentDescription("Set 1 Active time")).perform(replaceText("0"))
        onView(withContentDescription("Start set 1 hold")).perform(tap())
        assertRestTimer(active = false)
        onView(withContentDescription("Stop set 1 hold")).perform(tap())
    }

    private fun assertWorkoutTotals(text: String, records: Int = 0) {
        val label = if (records == 1) "record" else "records"
        onView(withContentDescription("Workout totals"))
            .check(matches(withText("$text · $records $label")))
    }

    private fun assertSetDoneState(index: Int, state: String) {
        onView(withContentDescription("Set $index done")).check { view, _ ->
            val checkbox = view as CheckBox
            assertEquals(state, checkbox.stateDescription)
            assertEquals(state != "Not done", checkbox.isChecked)
            assertEquals(state == "Done, record", checkbox.buttonTintList == null)
        }
    }

    private fun finishReordering() {
        onView(withText("Done")).check(matches(isCompletelyDisplayed())).perform(tap())
        onView(withText("Done")).check(doesNotExist())
    }

    private fun dragExercise(
        direction: Int,
        cancel: Boolean = false,
        longPress: Boolean = true,
        names: List<String>? = null,
        alreadyCompact: Boolean = false,
    ) =
        dragRow(direction, cancel, longPress, compact = !alreadyCompact, names = names) { handle ->
            generateSequence(handle.parent) { it.parent }
                .filterIsInstance<MaterialCardView>()
                .first()
        }

    private fun dragRow(
        direction: Int,
        cancel: Boolean = false,
        longPress: Boolean = true,
        compact: Boolean = false,
        names: List<String>? = null,
        row: (View) -> View,
    ) =
        object : ViewAction {
            override fun getDescription() = "drag row by $direction positions"

            override fun getConstraints(): Matcher<View> = isDisplayed()

            override fun perform(uiController: UiController, view: View) {
                // A preceding short swipe can leave the ScrollView flinging after scrollTo().
                waitForStableLayout().perform(uiController, view)
                val card = row(view)
                val cards = card.parent as ViewGroup
                val neighbor = cards.getChildAt(cards.indexOfChild(card) + direction)
                val location = IntArray(2)
                view.getLocationOnScreen(location)
                val x = location[0] + view.width / 2f
                val startY = location[1] + view.height / 2f
                val originalHeight = card.height
                val originalNeighborHeight = neighbor.height
                val viewport =
                    generateSequence(cards.parent) { it.parent }
                        .filterIsInstance<ScrollView>()
                        .first()
                var endY = startY
                val downTime = SystemClock.uptimeMillis()
                fun send(action: Int, y: Float) {
                    val event =
                        MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
                    try {
                        assertTrue(uiController.injectMotionEvent(event))
                    } finally {
                        event.recycle()
                    }
                }
                var released = false
                try {
                    send(MotionEvent.ACTION_DOWN, startY)
                    if (longPress)
                        awaitCondition(
                            uiController,
                            "${view.contentDescription} starts dragging (direction=$direction, cancel=$cancel)",
                        ) {
                            card.alpha < 1f &&
                                (!compact ||
                                    (!view.isShown &&
                                        card.height < originalHeight &&
                                        neighbor.height < originalNeighborHeight))
                        }
                    if (longPress && compact) {
                        card.getLocationOnScreen(location)
                        assertEquals(startY, location[1] + card.height / 2f, 1f)
                        if (names != null) {
                            val visible =
                                TreeIterables.depthFirstViewTraversal(cards).filter {
                                    it.isShown && it !is ViewGroup
                                }
                            assertEquals(
                                names,
                                visible.filterIsInstance<TextView>().map { it.text.toString() },
                            )
                            assertEquals(
                                names.map { "$it illustration" },
                                visible.filterNot { it is TextView }.map { it.contentDescription },
                            )
                        }
                    }
                    // Measure the destination after the rows have collapsed.
                    val distance =
                        neighbor.top + neighbor.height / 2f - card.top - card.height / 2f +
                            direction.compareTo(0) * 24 * view.resources.displayMetrics.density
                    viewport.getLocationOnScreen(location)
                    endY =
                        (startY + distance).coerceIn(
                            location[1] + 10f,
                            location[1] + viewport.height - 10f,
                        )
                    // One move also starts edge scrolling. Wait for the preview before releasing.
                    send(MotionEvent.ACTION_MOVE, endY)
                    if (longPress) {
                        awaitCondition(uiController, "neighboring card shifts during drag") {
                            neighbor.translationY != 0f
                        }
                    } else {
                        awaitCondition(uiController, "swipe cancels the handle press") {
                            !view.isPressed
                        }
                    }
                    send(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, endY)
                    released = true
                } finally {
                    // A failed wait must not leave a pointer down across subsequent tests.
                    if (!released) runCatching { send(MotionEvent.ACTION_CANCEL, endY) }
                }
                uiController.loopMainThreadUntilIdle()
                if (longPress && compact) {
                    assertFalse(view.isShown)
                    assertTrue(card.height < originalHeight)
                    assertTrue(neighbor.height < originalNeighborHeight)
                }
            }
        }
}

private fun loggedWorkoutExercise(
    exerciseId: Long,
    sets: MutableList<LoggedSet>,
    restSecondsOverride: Int? = null,
): WorkoutExercise {
    val plannedSets =
        sets
            .map { set ->
                PlannedSet(
                        type = set.type,
                        weightKg = set.weightKg,
                        reps = set.reps,
                        holdSeconds = set.holdSeconds,
                        actualHoldSeconds = set.holdSeconds.takeIf { it > 0 },
                        side = set.side,
                    )
                    .also { set.plannedSetId = it.id }
            }
            .toMutableList()
    return WorkoutExercise(
        exerciseId = exerciseId,
        restSecondsOverride = restSecondsOverride,
        sets = sets,
        plannedSets = plannedSets,
    )
}
