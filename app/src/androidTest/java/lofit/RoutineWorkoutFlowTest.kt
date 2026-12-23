package lofit

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.ViewTreeObserver
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.*
import androidx.test.espresso.assertion.ViewAssertions.*
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.card.MaterialCardView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoutineWorkoutFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun resetTestData() {
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.RECORD_AUDIO,
        )
        instrumentation.grantWorkoutStartPermissions()
        context.getSystemService(NotificationManager::class.java).cancelAll()
        context.clearRepositoryTestData()
        LofitRepository(context).apply {
            data.bodyMetricsEnabled = false
            data.onboardingComplete = true
            data.routines.add(
                Routine(
                    name = "Strength",
                    exercises =
                        mutableListOf(
                            RoutineExercise(
                                exerciseId = catalogId("bench-press"),
                                plannedSets = mutableListOf(PlannedSet(weightKg = 60.0, reps = 5)),
                            )
                        ),
                )
            )
            data.history.add(
                WorkoutSession(
                    name = "Previous",
                    completedAt = 200,
                    sourceRoutine = data.routines.single(),
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                restSecondsOverride = 45,
                                sets =
                                    mutableListOf(
                                        LoggedSet(
                                            type = SetType.WARMUP,
                                            weightKg = 20.0,
                                            reps = 12,
                                        ),
                                        LoggedSet(type = SetType.NORMAL, weightKg = 80.0, reps = 6),
                                    ),
                            )
                        ),
                )
            )
            saveHistory()
            save()
        }
    }

    private fun launch() =
        ActivityScenario.launch<MainActivity>(
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )

    private fun inCard(name: String) =
        isDescendantOfA(
            allOf(
                isAssignableFrom(MaterialCardView::class.java),
                hasDescendant(withText(name)),
            )
        )

    private fun openRoutines(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { activity ->
            val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
            (root.getChildAt(0) as DrawerLayout).openDrawer(GravityCompat.START, false)
        }
        onView(allOf(withText(R.string.nav_routines), isClickable())).perform(click())
    }

    private fun editRoutine(scenario: ActivityScenario<MainActivity>) {
        openRoutines(scenario)
        onView(withText("Edit")).perform(scrollTo(), click())
    }

    private fun seedScrollableRoutines() {
        LofitRepository(context).apply {
            data.routines.addAll((1..12).map { Routine(name = "Routine $it") })
            save()
        }
    }

    private fun routinesScrollY(): Int {
        var scrollY = 0
        onView(
                allOf(
                    isAssignableFrom(ScrollView::class.java),
                    hasDescendant(withHint("Search routines")),
                )
            )
            .check { view, _ -> scrollY = (view as ScrollView).scrollY }
        return scrollY
    }

    private fun setExerciseTag(name: String, current: String, next: String) {
        onView(withContentDescription("Options for $name")).perform(scrollTo(), click())
        onView(withText("Set tag")).perform(click())
        onView(withHint("Tag"))
            .inRoot(isDialog())
            .check(matches(withText(current)))
            .perform(replaceText(next))
        onView(withText("Save")).inRoot(isDialog()).perform(click())
    }

    private fun preparePairedRoutine(
        type: ExerciseType,
        leftWeight: Double = 10.0,
        rightWeight: Double = 15.0,
    ) {
        LofitRepository(context).apply {
            data.exercises.add(
                Exercise(
                    id = catalogId("single-side"),
                    name = "Single side",
                    type = type,
                    asymmetric = true,
                    primaryMuscle = "Core",
                    secondaryMuscles = "",
                    custom = true,
                    weighted = true,
                )
            )
            data.routines.single().exercises.apply {
                clear()
                add(
                    RoutineExercise(
                        exerciseId = catalogId("single-side"),
                        plannedSets =
                            mutableListOf(
                                PlannedSet(
                                    side = Side.LEFT,
                                    weightKg = leftWeight,
                                    reps = 8,
                                    holdSeconds = 40,
                                    actualHoldSeconds = 42,
                                ),
                                PlannedSet(
                                    side = Side.RIGHT,
                                    weightKg = rightWeight,
                                    reps = 6,
                                    holdSeconds = 50,
                                    actualHoldSeconds = 55,
                                ),
                            ),
                    )
                )
            }
            save()
        }
    }

    private fun openProgression() {
        onView(withContentDescription("Options for Bench press")).perform(scrollTo(), click())
        onView(withText("Progression")).perform(click())
    }

    @Test
    fun routineProgression_exerciseScopeSavesImmediatelyAndLeavesDraftIntact() {
        LofitRepository(context).apply {
            data.progression = ProgressionSettings(enabled = true)
            save()
        }
        launch().use { scenario ->
            editRoutine(scenario)
            val reps = onView(withContentDescription("Set 1 Repetitions"))
            reps.perform(scrollTo(), replaceText("15"))
            openProgression()
            onView(isAssignableFrom(RadioGroup::class.java)).inRoot(isDialog()).check { group, _ ->
                val choices = group as RadioGroup
                val routine = choices.getChildAt(0) as RadioButton
                val exercise = choices.getChildAt(1) as RadioButton
                assertEquals(1, routine.lineCount)
                assertEquals(1, exercise.lineCount)
                assertEquals(routine.top + routine.baseline, exercise.top + exercise.baseline)
            }
            onView(withText("Exercise")).inRoot(isDialog()).perform(click())
            onView(withText("Use global defaults")).perform(click())
            onView(withContentDescription("Weight increase (kg)"))
                .perform(scrollTo(), replaceText("0.5"))
            onView(withText("Save")).inRoot(isDialog()).perform(click())
            reps.check(matches(withText("15")))
            val saved = LofitRepository(context).data
            val key = ProgressionKey(catalogId("bench-press"), null)
            assertEquals(0.5, saved.progression.overrides.getValue(key).rule.weightStep, 0.0)
            assertNull(saved.routines.single().exercises.single().progressionOverride)
            assertEquals(5, saved.routines.single().exercises.single().plannedSets.single().reps)
        }
    }

    @Test
    fun routineProgression_savesWithRoutineAndResetsToExerciseRuleInWorkout() {
        val kind = ProgressionKind.WEIGHTED_REPS
        val key = ProgressionKey(catalogId("bench-press"), null)
        val shared = ProgressionOverride(kind, kind.defaults.copy(step = 2), 1)
        LofitRepository(context).apply {
            data.progression = ProgressionSettings(enabled = true, overrides = mapOf(key to shared))
            val end = System.currentTimeMillis() - 60_000
            data.history.single().intervals[0] = WorkoutInterval(end - 60_000, end)
            saveWorkoutChange()
        }
        launch().use { scenario ->
            editRoutine(scenario)
            openProgression()
            onView(withText("Routine")).inRoot(isDialog()).check(matches(isChecked()))
            val defaults = onView(withText("Use exercise defaults"))
            defaults.check(matches(isChecked())).perform(click())
            val step = onView(withContentDescription("Increase (reps)"))
            step.check(matches(withText("2"))).perform(scrollTo(), replaceText("3"))
            val save = onView(withText("Save")).inRoot(isDialog())
            save.perform(click())
            assertNull(
                LofitRepository(context)
                    .data
                    .routines
                    .single()
                    .exercises
                    .single()
                    .progressionOverride
            )
            onView(withText("Save routine")).perform(scrollTo(), click())
            val saved = LofitRepository(context).data
            assertEquals(
                shared.copy(rule = shared.rule.copy(step = 3)),
                saved.routines.single().exercises.single().progressionOverride,
            )
            assertEquals(shared, saved.progression.overrides[key])

            scenario.recreate()
            openRoutines(scenario)
            onView(withText("Start")).perform(scrollTo(), click())
            onView(withText("Try 80 kg × 9")).perform(scrollTo()).check(matches(isDisplayed()))
            openProgression()
            defaults.check(matches(not(isChecked()))).perform(click())
            save.perform(click())
            onView(withText("Try 80 kg × 8")).perform(scrollTo()).check(matches(isDisplayed()))
            val reset = LofitRepository(context).data
            assertNull(reset.routines.single().exercises.single().progressionOverride)
            assertEquals(shared, reset.progression.overrides[key])
        }
    }

    @Test
    fun homeShortcutOpensRoutineCardsWithEstimates() {
        launch().use {
            val duration = context.getString(R.string.estimated_workout_time, "0:30")
            val estimate = onView(allOf(withText(duration), inCard("Strength")))
            onView(withText("Strength")).check(doesNotExist())
            onView(withText(R.string.home_show_routines)).perform(scrollTo(), click())
            estimate.perform(scrollTo()).check(matches(isDisplayed()))
            pressBack()
            onView(withText(R.string.home_show_routines)).check(matches(isDisplayed()))
        }
    }

    @Test
    fun routineSearchExpandsOnlyWhenRecentHasNoMatches() {
        LofitRepository(context).apply {
            data.routines.add(Routine(name = "Upper Body Strength"))
            save()
        }
        launch().use { scenario ->
            openRoutines(scenario)
            val search = onView(withHint("Search routines"))
            val strength = onView(withText("Strength"))
            val upperBody = onView(withText("Upper Body Strength"))
            val note = onView(withText("No matches in Recent. Searching all routines."))
            val recent = onView(withText("Recent"))
            recent.check(matches(isChecked()))
            onView(withText("Custom")).check(doesNotExist())
            strength.check(matches(isDisplayed()))
            upperBody.check(doesNotExist())
            search.perform(replaceText("boD UPP"))
            recent.check(matches(isChecked()))
            note.check(matches(isDisplayed()))
            upperBody.check(matches(isDisplayed()))
            strength.check(doesNotExist())
            search.perform(replaceText("strength"))
            note.check(matches(not(isDisplayed())))
            strength.check(matches(isDisplayed()))
            upperBody.check(doesNotExist())
            onView(withText("All")).perform(scrollTo(), click())
            upperBody.perform(scrollTo()).check(matches(isDisplayed()))
            recent.perform(scrollTo(), click())
            upperBody.check(doesNotExist())
            search.perform(replaceText("missing"))
            note.check(matches(isDisplayed()))
            onView(withText("No matching routines.")).check(matches(isDisplayed()))
            upperBody.check(doesNotExist())
            search.perform(replaceText(""))
            strength.perform(scrollTo()).check(matches(isDisplayed()))
            upperBody.check(doesNotExist())
        }
    }

    @Test
    fun routineEditorBackRestoresListScroll() {
        seedScrollableRoutines()
        launch().use { scenario ->
            openRoutines(scenario)
            onView(withText("All")).perform(scrollTo(), click())
            val edit = onView(allOf(withText("Edit"), inCard("Routine 10")))
            edit.perform(scrollTo())
            val scrollY = routinesScrollY()
            assertTrue(scrollY > 0)
            edit.perform(click())
            checkRoutineName("Routine 10")

            pressBack()

            assertEquals(scrollY, routinesScrollY())
            onView(withText("All")).check(matches(isChecked()))
            edit.check(matches(isDisplayed()))
        }
    }

    @Test
    fun routineEditorBackAfterPickerRestoresFilteredListScroll() {
        seedScrollableRoutines()
        launch().use { scenario ->
            openRoutines(scenario)
            val search = onView(withHint("Search routines"))
            search.perform(replaceText("Routine"))
            val edit = onView(allOf(withText("Edit"), inCard("Routine 10")))
            edit.perform(scrollTo())
            val scrollY = routinesScrollY()
            assertTrue(scrollY > 0)
            edit.perform(click())
            onView(withText("Add Exercise")).perform(scrollTo(), click())
            pressBack()
            onView(withText("Add Exercise")).perform(scrollTo(), click())
            onView(withContentDescription("Add Bench press")).perform(scrollTo(), click())

            pressBack()

            search.check(matches(withText("Routine")))
            assertEquals(scrollY, routinesScrollY())
            edit.check(matches(isDisplayed()))
        }
    }

    @Test
    fun routinePencilKeepsLastNonblankNameUntilSave() {
        launch().use { scenario ->
            editRoutine(scenario)
            checkRoutineName("Strength")
            editRoutineName("  Leg day  ")
            editRoutineName("   ")
            checkRoutineName("Leg day")
            assertEquals("Strength", LofitRepository(context).data.routines.single().name)
            onView(withText("Save routine")).perform(scrollTo(), click())
            assertEquals("Leg day", LofitRepository(context).data.routines.single().name)
        }
    }

    @Test
    fun routineEditorSharesDraftViaFileWithoutSavingOrStarting() {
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
            launch().use { scenario ->
                editRoutine(scenario)
                editRoutineName("My draft")
                onView(withContentDescription("Routine options")).perform(click())
                onView(withText("Share via Bluetooth")).check(doesNotExist())
                onView(withText("Share .routine file")).perform(click())
                assertEquals(1, monitor.hits)
                checkRoutineName("My draft")
                val data = LofitRepository(context).data
                assertEquals("Strength", data.routines.single().name)
                assertNull(data.activeWorkout)
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test
    fun routineAutoStartMenuSavesAndWorkoutsInheritAnIndependentSetting() {
        launch().use { scenario ->
            editRoutine(scenario)
            onView(withContentDescription("Routine options")).perform(click())
            onView(withText("Auto-start cardio")).perform(click())
            onView(withText("Save routine")).perform(scrollTo(), click())
            assertFalse(LofitRepository(context).data.routines.single().autoStartCardio)
            scenario.recreate()
            editRoutine(scenario)
            onView(withContentDescription("Routine options")).perform(click())
            onView(withText("Auto-start cardio")).perform(click())
            onView(withText("Cancel")).perform(scrollTo(), click())
            onView(withText("Discard changes")).inRoot(isDialog()).perform(click())
            assertFalse(LofitRepository(context).data.routines.single().autoStartCardio)
            onView(withText("Start")).perform(scrollTo(), click())
            assertFalse(LofitRepository(context).data.activeWorkout!!.autoStartCardio)
            onView(withContentDescription("Workout options")).perform(click())
            onView(withText("Auto-start cardio")).perform(click())
            val loaded = LofitRepository(context).data
            assertTrue(loaded.activeWorkout!!.autoStartCardio)
            assertFalse(loaded.routines.single().autoStartCardio)
            assertFalse(loaded.activeWorkout!!.sourceRoutine!!.autoStartCardio)
        }
    }

    @Test
    fun newRoutineHasAutoStartMenuAndSavesChoice() {
        launch().use { scenario ->
            scenario.onActivity { activity ->
                val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
                (root.getChildAt(0) as DrawerLayout).openDrawer(GravityCompat.START, false)
            }
            onView(allOf(withText(R.string.nav_routines), isClickable())).perform(click())
            onView(withText("Create routine")).perform(scrollTo(), click())
            checkRoutineName("New routine")
            onView(withContentDescription("Edit routine name")).perform(click())
            onView(withContentDescription("Routine name"))
                .check(matches(withText("")))
                .perform(replaceText("Cardio plan"), pressImeActionButton())
            checkRoutineName("Cardio plan")
            onView(withContentDescription("Routine options")).perform(click())
            onView(withText("Auto-start cardio")).perform(click())
            onView(withText("Save routine")).perform(scrollTo(), click())
            onView(withText("All")).check(matches(isChecked()))
            onView(withText("Cardio plan")).perform(scrollTo()).check(matches(isDisplayed()))
            assertFalse(
                LofitRepository(context)
                    .data
                    .routines
                    .single { it.name == "Cardio plan" }
                    .autoStartCardio
            )
        }
    }

    @Test
    fun routineAddSetCopiesLeftAndRightRepsAndLatestWeights() {
        preparePairedRoutine(ExerciseType.REPETITIONS, leftWeight = 10.25, rightWeight = 15.125)
        val separator = java.text.DecimalFormatSymbols.getInstance().decimalSeparator
        val leftWeight = "10${separator}25"
        val rightWeight = "15${separator}125"
        val editedWeight = "12${separator}375"
        launch().use { scenario ->
            editRoutine(scenario)
            onView(withContentDescription("Set 1 weight")).check(matches(withText(leftWeight)))
            onView(withContentDescription("Set 2 weight")).check(matches(withText(rightWeight)))
            onView(withText("Add set")).perform(scrollTo(), click())
            onView(withText("Add set")).check(matches(isCompletelyDisplayed()))
            onView(withContentDescription("Set 3 side: Left")).check(matches(withText("L")))
            onView(withContentDescription("Set 4 side: Right")).check(matches(withText("R")))
            onView(withContentDescription("Set 3 weight"))
                .check(matches(withText(leftWeight)))
                .perform(scrollTo(), replaceText(editedWeight))
            onView(withContentDescription("Set 4 weight")).check(matches(withText(rightWeight)))
            onView(withContentDescription("Set 3 Repetitions")).check(matches(withText("8")))
            onView(withContentDescription("Set 4 Repetitions")).check(matches(withText("6")))
            onView(withText("Add set")).perform(scrollTo(), click())
            onView(withText("Add set")).check(matches(isCompletelyDisplayed()))
            onView(withContentDescription("Set 5 weight")).check(matches(withText(editedWeight)))
            onView(withContentDescription("Set 6 weight")).check(matches(withText(rightWeight)))
            onView(withText("Save routine")).perform(scrollTo(), click())
            val sets =
                LofitRepository(context).data.routines.single().exercises.single().plannedSets
            assertEquals(
                listOf(Side.LEFT, Side.RIGHT, Side.LEFT, Side.RIGHT, Side.LEFT, Side.RIGHT),
                sets.map { it.side },
            )
            assertEquals(
                listOf(10.25, 15.125, 12.375, 15.125, 12.375, 15.125),
                sets.map { it.weightKg },
            )
            assertEquals(listOf(8, 6, 8, 6, 8, 6), sets.map { it.reps })
            assertEquals(6, sets.map { it.id }.toSet().size)
        }
    }

    @Test
    fun workoutAddSetCopiesLeftAndRightHoldGoalsAndPersists() {
        preparePairedRoutine(ExerciseType.TIMED)
        launch().use { scenario ->
            onView(withText(R.string.home_show_routines)).perform(scrollTo(), click())
            onView(withText("Start")).perform(scrollTo(), click())
            onView(withText("Add set")).perform(scrollTo(), click())
            onView(withText("Add set")).check(matches(isCompletelyDisplayed()))
            scenario.recreate()
            onView(withContentDescription("Set 3 side: Left")).check(matches(withText("L")))
            onView(withContentDescription("Set 4 side: Right")).check(matches(withText("R")))
            onView(withContentDescription("Set 3 weight")).check(matches(withText("10")))
            onView(withContentDescription("Set 4 weight")).check(matches(withText("15")))
            onView(withContentDescription("Set 3 Goal time")).check(matches(withText("40")))
            onView(withContentDescription("Set 4 Goal time")).check(matches(withText("50")))
            val item = LofitRepository(context).data.activeWorkout!!.exercises.single()
            assertEquals(
                listOf(Side.LEFT, Side.RIGHT, Side.LEFT, Side.RIGHT),
                item.plannedSets.map { it.side },
            )
            assertEquals(listOf(40, 50, 40, 50), item.plannedSets.map { it.holdSeconds })
            assertTrue(item.plannedSets.takeLast(2).all { it.actualHoldSeconds == null })
            assertEquals(4, item.plannedSets.map { it.id }.toSet().size)
            assertTrue(item.sets.isEmpty())
        }
    }

    @Test
    fun asymmetricRoutineSet_sideColumnSavesSelection() {
        LofitRepository(context).apply {
            data.exercises.add(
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
            data.routines
                .single()
                .exercises
                .add(
                    RoutineExercise(
                        exerciseId = catalogId("single-leg"),
                        plannedSets = mutableListOf(PlannedSet(reps = 12, side = Side.LEFT)),
                    )
                )
            save()
        }
        launch().use { scenario ->
            editRoutine(scenario)
            onView(allOf(withContentDescription("Set 1 side: Left"), inCard("Single leg")))
                .check(matches(withText("L")))
                .perform(scrollTo(), click())
            onView(allOf(withContentDescription("Set 1 side: Right"), inCard("Single leg")))
                .check(matches(withText("R")))
            onView(withContentDescription("Options for Single leg")).perform(scrollTo(), click())
            onView(withText("Pause every second set")).perform(click())
            onView(withText("Save routine")).perform(scrollTo(), click())
            assertTrue(
                LofitRepository(context).data.routines.single().exercises.last().pauseEverySecondSet
            )
            assertEquals(
                Side.RIGHT,
                LofitRepository(context)
                    .data
                    .routines
                    .single()
                    .exercises
                    .last()
                    .plannedSets
                    .single()
                    .side,
            )
        }
    }

    @Test
    fun cancelUnchangedOrRevertedRoutineDoesNotAskToDiscard() {
        LofitRepository(context).apply {
            data.routines
                .single()
                .exercises
                .add(
                    RoutineExercise(
                        exerciseId = catalogId("plank"),
                        plannedSets = mutableListOf(PlannedSet(actualHoldSeconds = 45)),
                    )
                )
            save()
        }
        val original = LofitRepository(context).data.routines.single()
        launch().use { scenario ->
            editRoutine(scenario)
            onView(withText("Cancel")).perform(scrollTo(), click())
            onView(withText("Create routine")).check(matches(isDisplayed()))
            onView(withText("Edit")).perform(scrollTo(), click())
            editRoutineName("Changed")
            onView(allOf(withContentDescription("Set 1 weight"), inCard("Bench press")))
                .perform(scrollTo(), replaceText("85"))
            editRoutineName("Strength")
            onView(allOf(withContentDescription("Set 1 weight"), inCard("Bench press")))
                .perform(scrollTo(), replaceText("60"))
            onView(withText("Cancel")).perform(scrollTo(), click())
            onView(withText("Create routine")).check(matches(isDisplayed()))
            assertEquals(original, LofitRepository(context).data.routines.single())
        }
    }

    @Test
    fun cancelChangedOrEmptiedRoutineKeepsSavedRoutine() {
        val original = LofitRepository(context).data.routines.single()
        launch().use { scenario ->
            editRoutine(scenario)
            onView(withContentDescription("Set 1 weight")).perform(scrollTo(), replaceText("85"))
            onView(withText("Cancel")).perform(scrollTo(), click())
            onView(withText("Discard changes?")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("Cancel")).inRoot(isDialog()).perform(click())
            onView(withContentDescription("Set 1 weight"))
                .perform(scrollTo())
                .check(matches(withText("85")))
            assertEquals(original, LofitRepository(context).data.routines.single())
            onView(withText("Cancel")).perform(scrollTo(), click())
            onView(withText("Discard changes")).inRoot(isDialog()).perform(click())
            onView(withText("Create routine")).check(matches(isDisplayed()))
            assertEquals(original, LofitRepository(context).data.routines.single())
            onView(withText("Edit")).perform(scrollTo(), click())
            onView(withContentDescription("Set 1 weight")).check(matches(withText("60")))

            onView(withContentDescription("Options for Bench press")).perform(scrollTo(), click())
            onView(withText("Remove exercise")).perform(click())
            onView(withText("Cancel")).perform(scrollTo(), click())
            onView(withText("Discard changes?")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("Discard changes")).inRoot(isDialog()).perform(click())
            onView(withText("Create routine")).check(matches(isDisplayed()))
            assertEquals(original, LofitRepository(context).data.routines.single())
        }
    }

    private fun assertKeyboardVisible(scenario: ActivityScenario<MainActivity>, expected: Boolean) {
        var visible: Boolean? = null
        val deadline = android.os.SystemClock.uptimeMillis() + 5_000
        do {
            scenario.onActivity { activity ->
                visible =
                    ViewCompat.getRootWindowInsets(activity.window.decorView)
                        ?.isVisible(WindowInsetsCompat.Type.ime())
            }
            if (visible == expected) return
            android.os.SystemClock.sleep(50)
        } while (android.os.SystemClock.uptimeMillis() < deadline)
        assertEquals("Keyboard visibility", expected, visible)
    }

    @Test
    fun addingExerciseToWorkoutClosesSearchKeyboard() {
        launch().use { scenario ->
            onView(withText(R.string.start_workout)).perform(scrollTo(), click())
            onView(withText("Add exercise")).perform(scrollTo(), click())
            onView(withHint("Search name or muscle")).perform(click(), replaceText("Bench press"))
            assertKeyboardVisible(scenario, true)

            onView(withContentDescription("Add Bench press")).perform(scrollTo(), click())

            assertKeyboardVisible(scenario, false)
            onView(withText("Bench press")).check(matches(isDisplayed()))
            onView(withHint("Search name or muscle")).check(doesNotExist())
        }
    }

    @Test
    fun addingExerciseToRoutineClosesSearchKeyboard() {
        launch().use { scenario ->
            scenario.onActivity { activity ->
                val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
                (root.getChildAt(0) as DrawerLayout).openDrawer(GravityCompat.START, false)
            }
            onView(allOf(withText(R.string.nav_routines), isClickable())).perform(click())
            onView(withText("Create routine")).perform(click())
            onView(withText("Add Exercise")).perform(scrollTo(), click())
            onView(withHint("Search name or muscle")).perform(click(), replaceText("Bench press"))
            assertKeyboardVisible(scenario, true)

            onView(withContentDescription("Add Bench press")).perform(scrollTo(), click())

            assertKeyboardVisible(scenario, false)
            onView(withText("New routine")).check(matches(isDisplayed()))
            onView(withHint("Search name or muscle")).check(doesNotExist())
        }
    }

    @Test
    fun routinePickerReturnsAtBottomOnFirstDrawForAddAndBack() {
        launch().use { scenario ->
            scenario.onActivity { activity ->
                val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
                (root.getChildAt(0) as DrawerLayout).openDrawer(GravityCompat.START, false)
            }
            onView(allOf(withText(R.string.nav_routines), isClickable())).perform(click())
            onView(withText("Create routine")).perform(click())
            onView(withText("Add Exercise")).perform(scrollTo(), click())
            onView(withContentDescription("Add Bench press")).perform(scrollTo(), click())

            fun checkFirstDrawAtBottom(returnFromPicker: () -> Unit) {
                val drawn = CountDownLatch(1)
                val firstPosition = AtomicReference<Pair<Int, Int>>()
                lateinit var root: View
                val listener = ViewTreeObserver.OnDrawListener {
                    val titles = arrayListOf<View>()
                    root.findViewsWithText(titles, "New routine", View.FIND_VIEWS_WITH_TEXT)
                    var parent = titles.firstOrNull()?.parent
                    while (parent != null && parent !is ScrollView) parent = parent.parent
                    (parent as? ScrollView)?.let { scroll ->
                        val bottom = scroll.getChildAt(0).height - scroll.height
                        if (firstPosition.compareAndSet(null, scroll.scrollY to bottom))
                            drawn.countDown()
                    }
                }
                scenario.onActivity { activity ->
                    root = activity.window.decorView
                    root.viewTreeObserver.addOnDrawListener(listener)
                }
                try {
                    returnFromPicker()
                    assertTrue("Routine editor never drew", drawn.await(5, TimeUnit.SECONDS))
                    val (scrollY, bottom) = firstPosition.get()
                    assertTrue("Routine must exceed the viewport", bottom > 0)
                    assertEquals("First frame must already show the bottom", bottom, scrollY)
                } finally {
                    scenario.onActivity { root.viewTreeObserver.removeOnDrawListener(listener) }
                }
                onView(withText("Cancel")).check(matches(isCompletelyDisplayed()))
            }

            onView(withText("Add Exercise")).perform(scrollTo(), click())
            checkFirstDrawAtBottom {
                onView(withContentDescription("Add Bench press")).perform(scrollTo(), click())
            }
            onView(withText("Add Exercise")).perform(click())
            checkFirstDrawAtBottom { pressBack() }
        }
    }

    @Test
    fun emptyWorkoutReusesLoggedSetsWithoutRestOverride() {
        launch().use {
            onView(withText(R.string.start_workout)).perform(scrollTo(), click())
            onView(withText("Add exercise")).perform(scrollTo(), click())
            onView(withHint("Search name or muscle")).perform(replaceText("Bench press"))
            onView(withContentDescription("Add Bench press")).perform(scrollTo(), click())
            onView(withContentDescription("Set 1 weight")).check(matches(withText("20")))
            onView(withContentDescription("Set 2 weight")).check(matches(withText("80")))
            onView(withContentDescription("Set 2 Repetitions")).check(matches(withText("6")))
            onView(withContentDescription("Set 3 row")).check(doesNotExist())
            val item = LofitRepository(context).data.activeWorkout!!.exercises.single()
            assertEquals(listOf(SetType.WARMUP, SetType.NORMAL), item.plannedSets.map { it.type })
            assertNull(item.restSecondsOverride)
            assertEquals(2, item.plannedSets.size)
            assertTrue(item.sets.isEmpty())
        }
    }

    @Test
    fun routineTagWithoutMatchingHistoryKeepsConfiguredSetsAndClearsNote() {
        launch().use { scenario ->
            editRoutine(scenario)
            onView(withText("Add Exercise")).perform(scrollTo(), click())
            onView(withHint("Search name or muscle")).perform(replaceText("Plank"))
            onView(withContentDescription("Add Plank")).perform(scrollTo(), click())
            val goal = onView(allOf(withContentDescription("Set 1 Hold duration"), inCard("Plank")))
            val note = onView(withContentDescription("Plank note"))
            goal.perform(scrollTo(), replaceText("55"))
            note.perform(scrollTo(), replaceText("Short hold cue"))
            setExerciseTag("Plank", "", "  Long hold  ")
            goal.check(matches(withText("55")))
            note.check(matches(withText("")))
            onView(withText("Save routine")).perform(scrollTo(), click())
            val plank = LofitRepository(context).data.routines.single().exercises.last()
            assertEquals("Long hold", plank.tag)
            assertEquals(55, plank.plannedSets.first().holdSeconds)
            assertEquals("", plank.note)
        }
    }

    @Test
    fun workoutTagSwitchesBetweenMatchingAndUntaggedHistory() {
        LofitRepository(context).apply {
            data.history.single().exercises.single().note = "Normal tempo"
            data.history.add(
                WorkoutSession(
                    name = "Paused bench",
                    completedAt = 300,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                tag = "Paused",
                                note = "Pause at bottom",
                                sets =
                                    mutableListOf(
                                        LoggedSet(type = SetType.NORMAL, weightKg = 55.0)
                                    ),
                            )
                        ),
                )
            )
            saveHistory()
        }
        launch().use { scenario ->
            onView(withText(R.string.start_workout)).perform(scrollTo(), click())
            onView(withText("Add exercise")).perform(scrollTo(), click())
            onView(withHint("Search name or muscle")).perform(replaceText("Bench press"))
            onView(withContentDescription("Add Bench press")).perform(scrollTo(), click())
            val weight = onView(withContentDescription("Set 1 weight"))
            val note = onView(withContentDescription("Bench press note"))
            weight.check(matches(withText("20")))
            note.check(matches(withHint("Normal tempo")))
            setExerciseTag("Bench press", "", "Paused")
            weight.check(matches(withText("55")))
            note.check(matches(withHint("Pause at bottom")))
            weight.perform(scrollTo(), replaceText("57"))
            note.perform(scrollTo(), replaceText("Pause longer"))
            setExerciseTag("Bench press", "Paused", "New tag")
            weight.check(matches(withText("57")))
            scenario.recreate()
            note.check(matches(allOf(withText(""), withHint("Type note here ..."))))
            setExerciseTag("Bench press", "New tag", " ")
            weight.check(matches(withText("20")))
            note.check(matches(allOf(withText(""), withHint("Normal tempo"))))
            assertNull(LofitRepository(context).data.activeWorkout!!.exercises.single().tag)
        }
    }

    @Test
    fun retaggingHistoryClearsTheOldNote() {
        LofitRepository(context).apply {
            data.history.single().exercises.single().apply {
                tag = "Paused"
                note = "Pause at bottom"
            }
            saveHistory()
        }
        launch().use { scenario ->
            scenario.onActivity { activity ->
                val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
                (root.getChildAt(0) as DrawerLayout).openDrawer(GravityCompat.START, false)
            }
            onView(allOf(withText(R.string.nav_history), isClickable())).perform(click())
            onView(withContentDescription("Edit Previous")).perform(scrollTo(), click())
            setExerciseTag("Bench press", "Paused", " ")
            onView(withContentDescription("Bench press note"))
                .check(matches(allOf(withText(""), withHint("Type note here ..."))))
            onView(withText("Save changes")).perform(scrollTo(), click())
            val saved = LofitRepository(context).data.history.single().exercises.single()
            assertNull(saved.tag)
            assertEquals("", saved.effectiveNote)
        }
    }

    @Test
    fun routineAndOpenWorkoutUseNewestMatchingHistory() {
        LofitRepository(context).apply {
            val source = data.routines.single()
            source.exercises.single().plannedSets.apply {
                clear()
                repeat(3) { add(PlannedSet(weightKg = 60.0, reps = 5)) }
            }
            val own =
                WorkoutSession(
                    name = "Older routine",
                    completedAt = 300,
                    sourceRoutine = source,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                sets =
                                    MutableList(2) {
                                        LoggedSet(type = SetType.NORMAL, weightKg = 70.0, reps = 8)
                                    },
                            ),
                            WorkoutExercise(
                                exerciseId = catalogId("plank"),
                                sets =
                                    mutableListOf(
                                        LoggedSet(
                                            type = SetType.NORMAL,
                                            weightKg = 0.0,
                                            holdSeconds = 45,
                                        )
                                    ),
                            ),
                        ),
                )
            val other =
                WorkoutSession(
                    name = source.name,
                    completedAt = 500,
                    sourceRoutine = Routine(name = source.name),
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                sets =
                                    MutableList(4) {
                                        LoggedSet(type = SetType.NORMAL, weightKg = 150.0, reps = 1)
                                    },
                            )
                        ),
                )
            val open =
                WorkoutSession(
                    name = "Open workout",
                    completedAt = 600,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                sets =
                                    MutableList(5) {
                                        LoggedSet(type = SetType.NORMAL, weightKg = 120.0, reps = 2)
                                    },
                            ),
                            WorkoutExercise(
                                exerciseId = catalogId("plank"),
                                sets =
                                    mutableListOf(
                                        LoggedSet(
                                            type = SetType.NORMAL,
                                            weightKg = 0.0,
                                            holdSeconds = 90,
                                        )
                                    ),
                            ),
                        ),
                )
            data.history.addAll(listOf(other, open, own))
            saveHistory()
            save() // Exercise source preference must survive storage, not rely on object identity.
        }
        launch().use {
            onView(withText(R.string.home_show_routines)).perform(scrollTo(), click())
            onView(withText("Start")).perform(scrollTo(), click())
            onView(withContentDescription("Set 1 weight")).check(matches(withText("120")))
            onView(withContentDescription("Set 3 Repetitions")).check(matches(withText("2")))
            onView(withContentDescription("Set 4 row")).check(doesNotExist())
            onView(withText("Add exercise")).perform(scrollTo(), click())
            onView(withHint("Search name or muscle")).perform(replaceText("Plank"))
            onView(withContentDescription("Add Plank")).perform(scrollTo(), click())
            onView(withContentDescription("Set 1 Goal time")).check(matches(withText("90")))
            onView(withText("Discard workout")).perform(scrollTo(), click())
            onView(withText("Discard workout")).inRoot(isDialog()).perform(click())
            onView(withText(R.string.start_workout)).perform(scrollTo(), click())
            onView(withText("Add exercise")).perform(scrollTo(), click())
            onView(withHint("Search name or muscle")).perform(replaceText("Bench press"))
            onView(withContentDescription("Add Bench press")).perform(scrollTo(), click())
            onView(withContentDescription("Set 1 weight")).check(matches(withText("120")))
            onView(withContentDescription("Set 5 Repetitions")).check(matches(withText("2")))
            assertEquals(
                5,
                LofitRepository(context).data.activeWorkout!!.exercises.single().plannedSets.size,
            )
        }
    }

    @Test
    fun routineWithoutOwnHistoryRefreshesTargetsAndKeepsSetCounts() {
        LofitRepository(context).apply {
            val source = data.routines.single()
            source.exercises.single().plannedSets.apply {
                clear()
                add(PlannedSet(type = SetType.WARMUP, weightKg = 20.0, reps = 12))
                add(PlannedSet(weightKg = 60.0, reps = 5))
                add(PlannedSet(type = SetType.FAILURE, weightKg = 65.0, reps = 3))
            }
            source.exercises.add(
                RoutineExercise(
                    exerciseId = catalogId("plank"),
                    plannedSets =
                        mutableListOf(
                            PlannedSet(holdSeconds = 45),
                            PlannedSet(holdSeconds = 60),
                        ),
                )
            )
            data.history.clear()
            data.history.add(
                WorkoutSession(
                    name = source.name,
                    completedAt = 500,
                    sourceRoutine = Routine(name = source.name),
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                sets =
                                    MutableList(4) {
                                        LoggedSet(type = SetType.NORMAL, weightKg = 150.0, reps = 1)
                                    },
                            ),
                            WorkoutExercise(
                                exerciseId = catalogId("plank"),
                                sets =
                                    MutableList(4) {
                                        LoggedSet(
                                            type = SetType.NORMAL,
                                            weightKg = 0.0,
                                            holdSeconds = 120,
                                        )
                                    },
                            ),
                        ),
                )
            )
            data.history.add(
                WorkoutSession(
                    name = "Open workout",
                    completedAt = 600,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                sets =
                                    MutableList(5) {
                                        LoggedSet(type = SetType.NORMAL, weightKg = 200.0, reps = 2)
                                    },
                            ),
                            WorkoutExercise(
                                exerciseId = catalogId("plank"),
                                sets =
                                    mutableListOf(
                                        LoggedSet(
                                            type = SetType.NORMAL,
                                            weightKg = 0.0,
                                            holdSeconds = 180,
                                        )
                                    ),
                            ),
                        ),
                )
            )
            saveHistory()
            save()
        }
        launch().use {
            onView(withText(R.string.home_show_routines)).perform(scrollTo(), click())
            onView(withText("Start")).perform(scrollTo(), click())
            onView(allOf(withContentDescription("Set 1 weight"), inCard("Bench press")))
                .check(matches(withText("200")))
            onView(allOf(withContentDescription("Set 2 weight"), inCard("Bench press")))
                .check(matches(withText("200")))
            onView(allOf(withContentDescription("Set 3 weight"), inCard("Bench press")))
                .check(matches(withText("200")))
            onView(withContentDescription("Set 1 Repetitions")).check(matches(withText("2")))
            onView(withContentDescription("Set 2 Repetitions")).check(matches(withText("2")))
            onView(withContentDescription("Set 3 Repetitions")).check(matches(withText("2")))
            onView(withContentDescription("Set 1 Goal time")).check(matches(withText("3m00")))
            onView(withContentDescription("Set 2 Goal time")).check(matches(withText("3m00")))
            onView(allOf(withContentDescription("Set 4 row"), inCard("Bench press")))
                .check(doesNotExist())
            onView(allOf(withContentDescription("Set 3 row"), inCard("Plank")))
                .check(doesNotExist())
            assertEquals(
                listOf(3, 2),
                LofitRepository(context).data.activeWorkout!!.exercises.map { it.plannedSets.size },
            )
            onView(withText("Discard workout")).perform(scrollTo(), click())
            onView(withText("Discard workout")).inRoot(isDialog()).perform(click())
            onView(withText(R.string.start_workout)).perform(scrollTo(), click())
            onView(withText("Add exercise")).perform(scrollTo(), click())
            onView(withHint("Search name or muscle")).perform(replaceText("Bench press"))
            onView(withContentDescription("Add Bench press")).perform(scrollTo(), click())
            onView(allOf(withContentDescription("Set 1 weight"), inCard("Bench press")))
                .check(matches(withText("200")))
            onView(withContentDescription("Set 5 Repetitions")).check(matches(withText("2")))
        }
    }

    @Test
    fun unchangedRoutineDoesNotAskToUpdateJustBecauseHistoryPrefilledWeights() {
        launch().use {
            onView(withText(R.string.home_show_routines)).perform(scrollTo(), click())
            onView(withText("Start")).perform(scrollTo(), click())
            onView(withContentDescription("Set 1 weight")).check(matches(withText("80")))
            onView(withContentDescription("Set 1 done")).perform(click())
            onView(withText("Finish workout")).perform(scrollTo(), click())
            onView(withText("Update sets, notes and tags in Strength")).check(doesNotExist())
            onView(withText("Add new exercises to Strength")).check(doesNotExist())
            onView(withText("Finish and save")).perform(click())
            assertEquals(
                60.0,
                LofitRepository(context)
                    .data
                    .routines
                    .single()
                    .exercises
                    .single()
                    .plannedSets
                    .single()
                    .weightKg,
                0.0,
            )
        }
    }

    private fun changedWorkout(includeUpdates: Boolean, includeAdded: Boolean) {
        launch().use { scenario ->
            onView(withText(R.string.home_show_routines)).perform(scrollTo(), click())
            onView(withText("Start")).perform(scrollTo(), click())
            onView(withContentDescription("Set 1 weight")).perform(replaceText("85"))
            onView(withText("Add set")).perform(scrollTo(), click())
            onView(withContentDescription("Set 1 done")).perform(click())
            onView(withText("Add exercise")).perform(scrollTo(), click())
            onView(withHint("Search name or muscle")).perform(replaceText("Plank"))
            onView(withContentDescription("Add Plank")).perform(scrollTo(), click())
            onView(allOf(withText("Add set"), inCard("Plank"))).perform(scrollTo(), click())
            scenario
                .recreate() // Source identity and initial prescription must survive a saved-data
            // reload.
            assertNotNull(LofitRepository(context).data.activeWorkout!!.sourceRoutine)
            onView(withText("Finish workout")).perform(scrollTo(), click())
            onView(withText("Update sets, notes and tags in Strength"))
                .check(matches(not(isChecked())))
            onView(withText("Add new exercises to Strength")).check(matches(not(isChecked())))
            if (includeUpdates)
                onView(withText("Update sets, notes and tags in Strength")).perform(click())
            if (includeAdded) onView(withText("Add new exercises to Strength")).perform(click())
            onView(withText("Finish and save")).perform(scrollTo(), click())
            val data = LofitRepository(context).data
            assertNull(data.activeWorkout)
            val source = data.routines.single()
            assertEquals(
                (if (includeAdded) listOf("bench-press", "plank") else listOf("bench-press")).map(
                    ::catalogId
                ),
                source.exercises.map { it.exerciseId },
            )
            assertEquals(if (includeUpdates) 2 else 1, source.exercises.first().plannedSets.size)
            assertEquals(
                if (includeUpdates) 85.0 else 60.0,
                source.exercises.first().plannedSets.first().weightKg,
                0.0,
            )
            assertEquals(2, data.history.size)
            assertEquals(85.0, data.history.last().exercises.first().sets.single().weightKg, 0.0)
            if (includeAdded) assertEquals(1, source.exercises.last().plannedSets.size)
        }
    }

    @Test fun finishCanDeclineAllRoutineChanges() = changedWorkout(false, false)

    @Test fun finishCanUpdateSetsWithoutAddingExercises() = changedWorkout(true, false)

    @Test fun finishCanAddExercisesWithoutUpdatingExistingSets() = changedWorkout(false, true)

    @Test fun finishCanUpdateSetsAndIncludeAddedExercises() = changedWorkout(true, true)

    @Test
    fun changedRoutineWithNoDoneSetsCannotFinish() {
        launch().use {
            onView(withText(R.string.home_show_routines)).perform(scrollTo(), click())
            onView(withText("Start")).perform(scrollTo(), click())
            onView(withText("Add set")).perform(scrollTo(), click())
            onView(withText("Finish workout")).perform(scrollTo()).check(matches(not(isEnabled())))
            val data = LofitRepository(context).data
            assertNotNull(data.activeWorkout)
            assertEquals(1, data.history.size)
            assertEquals(1, data.routines.single().exercises.single().plannedSets.size)
        }
    }

    @Test
    fun cancelThenDiscardNeverUpdatesSource() {
        launch().use {
            onView(withText(R.string.home_show_routines)).perform(scrollTo(), click())
            onView(withText("Start")).perform(scrollTo(), click())
            onView(withContentDescription("Set 1 weight")).perform(replaceText("85"))
            onView(withContentDescription("Set 1 done")).perform(click())
            onView(withText("Finish workout")).perform(scrollTo(), click())
            onView(withText("Update sets, notes and tags in Strength")).perform(click())
            onView(withText("Cancel")).perform(click())
            onView(withText("Discard workout")).perform(scrollTo(), click())
            onView(withText("Update sets, notes and tags in Strength")).check(doesNotExist())
            onView(withText("Discard workout")).inRoot(isDialog()).perform(click())
            val data = LofitRepository(context).data
            assertNull(data.activeWorkout)
            assertEquals(1, data.history.size)
            assertEquals(
                60.0,
                data.routines.single().exercises.single().plannedSets.single().weightKg,
                0.0,
            )
        }
    }
}
