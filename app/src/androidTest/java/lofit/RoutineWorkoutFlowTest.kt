package lofit

import android.app.NotificationManager
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.ViewTreeObserver
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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

    private fun editRoutine() {
        openTestScreen(R.string.nav_routines)
        onView(withText("Edit")).perform(scrollTo(), setupButtonClick)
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
        openOptionsForSetup(name)
        selectMenuItem("Set tag")
        onView(withHint("Tag"))
            .inRoot(isDialog())
            .check(matches(withText(current)))
            .perform(replaceText(next))
        onView(withText("Save")).inRoot(isDialog()).perform(tap())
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
        openOptionsForSetup("Bench press")
        selectMenuItem("Progression")
    }

    @Test
    fun routineProgression_exerciseScopeSavesImmediatelyAndLeavesDraftIntact() {
        LofitRepository(context).apply {
            data.progression = ProgressionSettings(enabled = true)
            save()
        }
        launch().useMainActivity {
            editRoutine()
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
            onView(withText("Exercise")).inRoot(isDialog()).perform(tap())
            onView(withText("Use global defaults")).perform(tap())
            onView(withContentDescription("Weight increase (kg)"))
                .perform(scrollTo(), replaceText("0.5"))
            onView(withText("Save")).inRoot(isDialog()).perform(tap())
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
        launch().useMainActivity { scenario ->
            editRoutine()
            openProgression()
            onView(withText("Routine")).inRoot(isDialog()).check(matches(isChecked()))
            val defaults = onView(withText("Use exercise defaults")).inRoot(isDialog())
            defaults.check(matches(isChecked())).perform(tap())
            val step = onView(withContentDescription("Increase (reps)"))
            step.check(matches(withText("2"))).perform(scrollTo(), replaceText("3"))
            val save = onView(withText("Save")).inRoot(isDialog())
            save.perform(tap())
            assertNull(
                LofitRepository(context)
                    .data
                    .routines
                    .single()
                    .exercises
                    .single()
                    .progressionOverride
            )
            onView(withText("Save routine")).perform(scrollTo(), tap())
            val saved = LofitRepository(context).data
            assertEquals(
                shared.copy(rule = shared.rule.copy(step = 3)),
                saved.routines.single().exercises.single().progressionOverride,
            )
            assertEquals(shared, saved.progression.overrides[key])

            scenario.recreate()
            openTestScreen(R.string.nav_routines)
            onView(withText("Start")).perform(scrollTo(), tap())
            onView(withText("Try 80 kg × 9")).perform(scrollTo()).check(matches(isDisplayed()))
            openProgression()
            defaults.check(matches(not(isChecked()))).perform(tap())
            save.perform(tap())
            onView(withText("Try 80 kg × 8")).perform(scrollTo()).check(matches(isDisplayed()))
            val reset = LofitRepository(context).data
            assertNull(reset.routines.single().exercises.single().progressionOverride)
            assertEquals(shared, reset.progression.overrides[key])
        }
    }

    @Test
    fun homeShortcutOpensRoutineCardsWithEstimates() {
        launch().useMainActivity {
            val duration = context.getString(R.string.estimated_workout_time, "0:30")
            val estimate = onView(allOf(withText(duration), inCard("Strength")))
            onView(withText("Strength")).check(doesNotExist())
            onView(withText(R.string.home_show_routines)).perform(scrollTo(), tap())
            estimate.perform(scrollTo()).check(matches(isDisplayed()))
            pressBackTo(withText(R.string.home_show_routines))
        }
    }

    @Test
    fun routineSearchExpandsOnlyWhenRecentHasNoMatches() {
        LofitRepository(context).apply {
            data.routines.add(Routine(name = "Upper Body Strength"))
            save()
        }
        launch().useMainActivity {
            openTestScreen(R.string.nav_routines)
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
            onView(withText("All")).perform(scrollTo(), tap())
            upperBody.perform(scrollTo()).check(matches(isDisplayed()))
            recent.perform(scrollTo(), tap())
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
        launch().useMainActivity {
            openTestScreen(R.string.nav_routines)
            onView(withText("All")).perform(scrollTo(), tap())
            val edit = onView(allOf(withText("Edit"), inCard("Routine 10")))
            edit.perform(scrollTo())
            val scrollY = routinesScrollY()
            assertTrue(scrollY > 0)
            edit.perform(tap())
            checkRoutineName("Routine 10")

            pressBackTo(allOf(withText("Edit"), inCard("Routine 10")))

            assertEquals(scrollY, routinesScrollY())
            onView(withText("All")).check(matches(isChecked()))
            edit.check(matches(isDisplayed()))
        }
    }

    @Test
    fun routineEditorBackAfterPickerRestoresFilteredListScroll() {
        seedScrollableRoutines()
        launch().useMainActivity {
            openTestScreen(R.string.nav_routines)
            val search = onView(withHint("Search routines"))
            search.perform(replaceText("Routine"))
            val edit = onView(allOf(withText("Edit"), inCard("Routine 10")))
            edit.perform(scrollTo())
            val scrollY = routinesScrollY()
            assertTrue(scrollY > 0)
            edit.perform(tap())
            onView(withText("Add Exercise")).perform(scrollTo(), tap())
            pressBack()
            onView(withText("Add Exercise")).perform(scrollTo(), tap())
            onView(withContentDescription("Add Bench press")).perform(scrollTo(), tap())

            pressBackTo(allOf(withText("Edit"), inCard("Routine 10")))

            search.check(matches(withText("Routine")))
            assertEquals(scrollY, routinesScrollY())
            edit.check(matches(isDisplayed()))
        }
    }

    @Test
    fun routinePencilKeepsLastNonblankNameUntilSave() {
        launch().useMainActivity {
            editRoutine()
            checkRoutineName("Strength")
            editRoutineName("  Leg day  ")
            editRoutineName("   ")
            checkRoutineName("Leg day")
            assertEquals("Strength", LofitRepository(context).data.routines.single().name)
            onView(withText("Save routine")).perform(scrollTo(), tap())
            assertEquals("Leg day", LofitRepository(context).data.routines.single().name)
        }
    }

    @Test
    fun routineCardSharesSavedRoutineWithoutStarting() {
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
            launch().useMainActivity {
                openTestScreen(R.string.nav_routines)
                onView(withContentDescription("Options for Strength")).perform(scrollTo(), tap())
                selectMenuItem("Share")
                assertEquals(1, monitor.hits)
                val data = LofitRepository(context).data
                assertEquals("Strength", data.routines.single().name)
                assertNull(data.activeWorkout)
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test
    fun routineCardDeleteRequiresConfirmationAndOnlyRemovesSelectedRoutine() {
        LofitRepository(context).apply {
            data.routines.add(Routine(name = "Cardio"))
            save()
        }
        launch().useMainActivity {
            openTestScreen(R.string.nav_routines)
            onView(withText("All")).perform(scrollTo(), tap())
            onView(withText("Delete")).check(doesNotExist())
            onView(withContentDescription("Options for Cardio")).perform(scrollTo(), tap())
            selectMenuItem("Delete")
            onView(withText("Cancel")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertEquals(2, LofitRepository(context).data.routines.size)
            onView(withContentDescription("Options for Cardio")).perform(scrollTo(), tap())
            selectMenuItem("Delete")
            onView(withText("Delete routine")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            onView(withContentDescription("Options for Cardio")).check(doesNotExist())
            onView(withText("All")).check(matches(isChecked()))
            assertEquals("Strength", LofitRepository(context).data.routines.single().name)
        }
    }

    @Test
    fun routineAutoStartMenuSavesAndWorkoutsInheritAnIndependentSetting() {
        launch().useMainActivity { scenario ->
            editRoutine()
            onView(withContentDescription("Routine options")).perform(tap())
            onMenuItem("Share").check(doesNotExist())
            onMenuItem("Share .routine file").check(doesNotExist())
            selectMenuItem("Auto-start cardio")
            onView(withText("Save routine")).perform(scrollTo(), tap())
            assertFalse(LofitRepository(context).data.routines.single().autoStartCardio)
            scenario.recreate()
            editRoutine()
            onView(withContentDescription("Routine options")).perform(tap())
            selectMenuItem("Auto-start cardio")
            onView(withText("Cancel")).perform(scrollTo(), tap())
            onView(withText("Discard changes")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertFalse(LofitRepository(context).data.routines.single().autoStartCardio)
            onView(withText("Start")).perform(scrollTo(), tap())
            assertFalse(LofitRepository(context).data.activeWorkout!!.autoStartCardio)
            onView(withContentDescription("Workout options")).perform(tap())
            selectMenuItem("Auto-start cardio")
            val loaded = LofitRepository(context).data
            assertTrue(loaded.activeWorkout!!.autoStartCardio)
            assertFalse(loaded.routines.single().autoStartCardio)
            assertFalse(loaded.activeWorkout!!.sourceRoutine!!.autoStartCardio)
        }
    }

    @Test
    fun newRoutineHasAutoStartMenuAndSavesChoice() {
        launch().useMainActivity {
            openTestScreen(R.string.nav_routines)
            onView(withText("Create routine")).perform(scrollTo(), tap())
            checkRoutineName("New routine")
            editRoutineName("Cardio plan", expectedName = "")
            checkRoutineName("Cardio plan")
            onView(withContentDescription("Routine options")).perform(tap())
            selectMenuItem("Auto-start cardio")
            onView(withText("Save routine")).perform(scrollTo(), tap())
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
        launch().useMainActivity {
            editRoutine()
            onView(withContentDescription("Set 1 weight")).check(matches(withText(leftWeight)))
            onView(withContentDescription("Set 2 weight")).check(matches(withText(rightWeight)))
            onView(withText("Add set")).perform(scrollTo(), tap())
            onView(withText("Add set")).check(matches(isCompletelyDisplayed()))
            onView(withContentDescription("Set 3 side: Left")).check(matches(withText("L")))
            onView(withContentDescription("Set 4 side: Right")).check(matches(withText("R")))
            onView(withContentDescription("Set 3 weight"))
                .check(matches(withText(leftWeight)))
                .perform(scrollTo(), replaceText(editedWeight))
            onView(withContentDescription("Set 4 weight")).check(matches(withText(rightWeight)))
            onView(withContentDescription("Set 3 Repetitions")).check(matches(withText("8")))
            onView(withContentDescription("Set 4 Repetitions")).check(matches(withText("6")))
            onView(withText("Add set")).perform(scrollTo(), tap())
            onView(withText("Add set")).check(matches(isCompletelyDisplayed()))
            onView(withContentDescription("Set 5 weight")).check(matches(withText(editedWeight)))
            onView(withContentDescription("Set 6 weight")).check(matches(withText(rightWeight)))
            onView(withText("Save routine")).perform(scrollTo(), tap())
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
        launchRoutineWorkout().useMainActivity { scenario ->
            onView(withText("Add set")).perform(scrollTo(), tap())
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
        launch().useMainActivity {
            editRoutine()
            onView(allOf(withContentDescription("Set 1 side: Left"), inCard("Single leg")))
                .check(matches(withText("L")))
                .perform(scrollTo(), tap())
            onView(allOf(withContentDescription("Set 1 side: Right"), inCard("Single leg")))
                .check(matches(withText("R")))
            openOptionsForSetup("Single leg")
            selectMenuItem("Pause every second set")
            onView(withText("Save routine")).perform(scrollTo(), tap())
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
        launch().useMainActivity {
            editRoutine()
            onView(withText("Cancel")).perform(scrollTo(), tap())
            onView(withText("Create routine")).check(matches(isDisplayed()))
            onView(withText("Edit")).perform(scrollTo(), setupButtonClick)
            editRoutineName("Changed")
            onView(allOf(withContentDescription("Set 1 weight"), inCard("Bench press")))
                .perform(scrollTo(), replaceText("85"))
            editRoutineName("Strength")
            onView(allOf(withContentDescription("Set 1 weight"), inCard("Bench press")))
                .perform(scrollTo(), replaceText("60"))
            onView(withText("Cancel")).perform(scrollTo(), waitForStableLayout(), tap())
            onView(withText("Create routine")).check(matches(isDisplayed()))
            assertEquals(original, LofitRepository(context).data.routines.single())
        }
    }

    @Test
    fun cancelChangedOrEmptiedRoutineKeepsSavedRoutine() {
        val original = LofitRepository(context).data.routines.single()
        launch().useMainActivity {
            editRoutine()
            onView(withContentDescription("Set 1 weight")).perform(scrollTo(), replaceText("85"))
            onView(withText("Cancel")).perform(scrollTo(), tap())
            onView(withText("Discard changes?")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("Cancel")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            onView(withContentDescription("Set 1 weight"))
                .perform(scrollTo())
                .check(matches(withText("85")))
            assertEquals(original, LofitRepository(context).data.routines.single())
            onView(withText("Cancel")).perform(scrollTo(), tap())
            onView(withText("Discard changes")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            onView(withText("Create routine")).check(matches(isDisplayed()))
            assertEquals(original, LofitRepository(context).data.routines.single())
            onView(withText("Edit")).perform(scrollTo(), setupButtonClick)
            onView(withContentDescription("Set 1 weight")).check(matches(withText("60")))

            openOptionsForSetup("Bench press")
            selectMenuItem("Remove exercise")
            onView(withText("Cancel")).perform(scrollTo(), tap())
            onView(withText("Discard changes?")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("Discard changes")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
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
        seedWorkout()
        launch().useMainActivity { scenario ->
            onView(withText("Add exercise")).perform(scrollTo(), systemTap())
            onView(withHint("Search name or muscle"))
                .perform(systemTap(), replaceText("Bench press"))
            assertKeyboardVisible(scenario, true)

            onView(withContentDescription("Add Bench press")).perform(scrollTo(), systemTap())

            assertKeyboardVisible(scenario, false)
            onView(withText("Bench press")).check(matches(isDisplayed()))
            onView(withHint("Search name or muscle")).check(doesNotExist())
        }
    }

    @Test
    fun addingExerciseToRoutineClosesSearchKeyboard() {
        launch().useMainActivity { scenario ->
            openTestScreen(R.string.nav_routines)
            onView(withText("Create routine")).perform(systemTap())
            onView(withText("Add Exercise")).perform(scrollTo(), systemTap())
            onView(withHint("Search name or muscle"))
                .perform(systemTap(), replaceText("Bench press"))
            assertKeyboardVisible(scenario, true)

            onView(withContentDescription("Add Bench press")).perform(scrollTo(), systemTap())

            assertKeyboardVisible(scenario, false)
            onView(withText("New routine")).check(matches(isDisplayed()))
            onView(withHint("Search name or muscle")).check(doesNotExist())
        }
    }

    @Test
    fun routinePickerReturnsAtBottomOnFirstDrawForAddAndBack() {
        launch().useMainActivity { scenario ->
            openTestScreen(R.string.nav_routines)
            onView(withText("Create routine")).perform(systemTap())
            onView(withText("Add Exercise")).perform(scrollTo(), systemTap())
            onView(withContentDescription("Add Bench press")).perform(scrollTo(), systemTap())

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

            onView(withText("Add Exercise")).perform(scrollTo(), systemTap())
            checkFirstDrawAtBottom {
                onView(withContentDescription("Add Bench press")).perform(scrollTo(), systemTap())
            }
            onView(withText("Add Exercise")).perform(systemTap())
            checkFirstDrawAtBottom { pressBack() }
        }
    }

    @Test
    fun emptyWorkoutReusesLoggedSetsWithoutRestOverride() {
        seedWorkout()
        launch().useMainActivity {
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            onView(withHint("Search name or muscle")).perform(replaceText("Bench press"))
            onView(withContentDescription("Add Bench press")).perform(scrollTo(), tap())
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
        LofitRepository(context).apply {
            data.routines
                .single()
                .exercises
                .add(
                    RoutineExercise(
                        exerciseId = catalogId("plank"),
                        plannedSets = MutableList(3) { PlannedSet(holdSeconds = 45) },
                    )
                )
            save()
        }
        launch().useMainActivity {
            editRoutine()
            val goal = onView(allOf(withContentDescription("Set 1 Hold duration"), inCard("Plank")))
            val note = onView(withContentDescription("Plank note"))
            goal.perform(scrollTo(), replaceText("55"))
            note.perform(scrollTo(), replaceText("Short hold cue"))
            setExerciseTag("Plank", "", "  Long hold  ")
            goal.check(matches(withText("55")))
            note.check(matches(withText("")))
            onView(withText("Save routine")).perform(scrollTo(), tap())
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
            data.activeWorkout = WorkoutSession(name = "Open workout")
            saveHistory()
            save()
        }
        launch().useMainActivity { scenario ->
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            onView(withHint("Search name or muscle")).perform(replaceText("Bench press"))
            onView(withContentDescription("Add Bench press")).perform(scrollTo(), tap())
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
        launch().useMainActivity {
            openTestScreen(R.string.nav_history)
            onView(withContentDescription("Edit Previous")).perform(scrollTo(), tap())
            setExerciseTag("Bench press", "Paused", " ")
            onView(withContentDescription("Bench press note"))
                .check(matches(allOf(withText(""), withHint("Type note here ..."))))
            onView(withText("Save changes")).perform(scrollTo(), tap())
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
        launch().useMainActivity {
            onView(withText(R.string.home_show_routines)).perform(scrollTo(), tap())
            onView(withText("Start")).perform(scrollTo(), tap())
            onView(withContentDescription("Set 1 weight")).check(matches(withText("120")))
            onView(withContentDescription("Set 3 Repetitions")).check(matches(withText("2")))
            onView(withContentDescription("Set 4 row")).check(doesNotExist())
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            onView(withHint("Search name or muscle")).perform(replaceText("Plank"))
            onView(withContentDescription("Add Plank")).perform(scrollTo(), tap())
            onView(withContentDescription("Set 1 Goal time")).check(matches(withText("90")))
            onView(withText("Discard workout")).perform(scrollTo(), tap())
            onView(withText("Discard workout")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            onView(withText(R.string.start_workout)).perform(scrollTo(), tap())
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            onView(withHint("Search name or muscle")).perform(replaceText("Bench press"))
            onView(withContentDescription("Add Bench press")).perform(scrollTo(), tap())
            onView(withContentDescription("Set 1 weight")).check(matches(withText("120")))
            onView(withContentDescription("Set 5 Repetitions")).check(matches(withText("2")))
            assertEquals(
                5,
                LofitRepository(context).data.activeWorkout!!.exercises.single().plannedSets.size,
            )
        }
    }

    @Test
    fun unchangedRoutineDoesNotAskToUpdateJustBecauseHistoryPrefilledWeights() {
        launch().useMainActivity {
            onView(withText(R.string.home_show_routines)).perform(scrollTo(), tap())
            onView(withText("Start")).perform(scrollTo(), tap())
            onView(withContentDescription("Set 1 weight")).check(matches(withText("80")))
            onView(withContentDescription("Set 1 done")).perform(tap())
            onView(withText("Finish workout")).perform(scrollTo(), tap())
            onView(withText("Update sets, notes and tags in Strength")).check(doesNotExist())
            onView(withText("Add new exercises to Strength")).check(doesNotExist())
            onView(withText("Finish and save")).perform(tap())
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

    private fun launchRoutineWorkout(): ActivityScenario<MainActivity> {
        LofitRepository(context).apply {
            data.activeWorkout = data.workoutFromRoutine(data.routines.single())
            save()
        }
        return launch()
    }

    // Keep one end-to-end edit. The other cases exercise the choices in the finish dialog.
    @Test
    fun finishCanUpdateSetsAndIncludeAddedExercises() {
        launchRoutineWorkout().useMainActivity { scenario ->
            onView(withContentDescription("Set 1 weight")).perform(replaceText("85"))
            onView(withText("Add set")).perform(scrollTo(), tap())
            onView(withContentDescription("Set 1 done")).perform(tap())
            onView(withText("Add exercise")).perform(scrollTo(), tap())
            onView(withHint("Search name or muscle")).perform(replaceText("Plank"))
            onView(withContentDescription("Add Plank")).perform(scrollTo(), tap())
            onView(allOf(withText("Add set"), inCard("Plank"))).perform(scrollTo(), tap())
            scenario.finishChangedWorkout(includeUpdates = true, includeAdded = true)
        }
    }

    private fun finishSavedWorkout(includeUpdates: Boolean) {
        LofitRepository(context).apply {
            val workout = data.workoutFromRoutine(data.routines.single())
            val bench = workout.exercises.single()
            val first = bench.plannedSets.single()
            first.weightKg = 85.0
            bench.plannedSets.add(first.freshCopy())
            val movement = data.exercises.single { it.id == bench.exerciseId }
            workout.addLoggedSet(bench, loggedSetFrom(first, movement))
            workout.exercises.add(
                WorkoutExercise(
                    exerciseId = catalogId("plank"),
                    plannedSets = mutableListOf(PlannedSet(holdSeconds = 45)),
                )
            )
            data.activeWorkout = workout
            save()
        }
        launch().useMainActivity { it.finishChangedWorkout(includeUpdates, includeAdded = false) }
    }

    private fun ActivityScenario<MainActivity>.finishChangedWorkout(
        includeUpdates: Boolean,
        includeAdded: Boolean,
    ) {
        // Source identity and initial prescription must survive a saved-data reload.
        recreate()
        assertNotNull(LofitRepository(context).data.activeWorkout!!.sourceRoutine)
        onView(withText("Finish workout")).perform(scrollTo(), tap())
        onView(withText("Update sets, notes and tags in Strength")).check(matches(not(isChecked())))
        onView(withText("Add new exercises to Strength")).check(matches(not(isChecked())))
        if (includeUpdates)
            onView(withText("Update sets, notes and tags in Strength")).perform(tap())
        if (includeAdded) onView(withText("Add new exercises to Strength")).perform(tap())
        onView(withText("Finish and save")).perform(scrollTo(), tap())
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

    @Test fun finishCanDeclineAllRoutineChanges() = finishSavedWorkout(includeUpdates = false)

    @Test
    fun finishCanUpdateSetsWithoutAddingExercises() = finishSavedWorkout(includeUpdates = true)

    @Test
    fun changedRoutineWithNoDoneSetsCannotFinish() {
        launchRoutineWorkout().useMainActivity {
            onView(withText("Add set")).perform(scrollTo(), tap())
            onView(withText("Finish workout")).perform(scrollTo()).check(matches(not(isEnabled())))
            val data = LofitRepository(context).data
            assertNotNull(data.activeWorkout)
            assertEquals(1, data.history.size)
            assertEquals(1, data.routines.single().exercises.single().plannedSets.size)
        }
    }

    @Test
    fun cancelThenDiscardNeverUpdatesSource() {
        launchRoutineWorkout().useMainActivity {
            onView(withContentDescription("Set 1 weight")).perform(replaceText("85"))
            onView(withContentDescription("Set 1 done")).perform(tap())
            onView(withText("Finish workout")).perform(scrollTo(), tap())
            onView(withText("Update sets, notes and tags in Strength")).perform(tap())
            onView(withText("Cancel")).perform(tap())
            onView(withText("Discard workout")).perform(scrollTo(), tap())
            onView(withText("Discard workout?")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(withText("Update sets, notes and tags in Strength"))
                .inRoot(isDialog())
                .check(doesNotExist())
            onView(withText("Discard workout")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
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
