package lofit

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.view.ViewGroup
import android.widget.Button
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isChecked
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withHint
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExerciseEditingFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun resetData() {
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.RECORD_AUDIO,
        )
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        context.getSystemService(NotificationManager::class.java).cancelAll()
        context.clearRepositoryTestData()
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            data.activeWorkout =
                WorkoutSession(
                    name = "Exercise edits",
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                restSecondsOverride = 45,
                                note = "Bench setup",
                                plannedSets =
                                    mutableListOf(
                                        PlannedSet(
                                            weightKg = 60.0,
                                            reps = 5,
                                            type = SetType.WARMUP,
                                        ),
                                        PlannedSet(weightKg = 70.0, reps = 7),
                                    ),
                            ),
                            WorkoutExercise(exerciseId = catalogId("plank")),
                        ),
                )
            save()
        }
    }

    private fun launch() =
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))

    private fun active() = LofitRepository(context).data.activeWorkout!!

    private fun chooseAction(exercise: String, action: String) {
        onView(withContentDescription("Options for $exercise")).perform(scrollTo(), click())
        onView(withText(action)).perform(click())
    }

    private fun search(query: String) {
        onView(withHint("Search name or muscle")).perform(replaceText(query))
    }

    private fun navigate(scenario: ActivityScenario<MainActivity>, label: Int) {
        scenario.onActivity { activity ->
            val root = activity.findViewById<ViewGroup>(android.R.id.content)
            (root.getChildAt(0) as DrawerLayout).openDrawer(GravityCompat.START, false)
        }
        onView(allOf(withText(label), isAssignableFrom(Button::class.java))).perform(click())
    }

    @Test
    fun cardioDraftSurvivesRecreationAndOnlySavesOnConfirmation() {
        launch().use { scenario ->
            navigate(scenario, R.string.nav_exercises)
            onView(withText("Create custom exercise")).perform(scrollTo(), click())
            onView(withHint("Exercise name")).perform(replaceText("Cardio movement"))
            onView(withText("Cardio"))
                .perform(scrollTo())
                .check(matches(not(isChecked())))
                .perform(click())
            scenario.recreate()
            onView(withText("Cardio")).check(matches(isChecked()))
            onView(withText("Repetitions")).check(matches(isChecked()))
            onView(withText("Weighted")).check(matches(not(isChecked())))
            onView(withText("Asymmetrical")).check(matches(not(isChecked())))
            onView(withText("Use crane scale")).check(matches(not(isChecked())))
            onView(withText("Primary muscles (optional)"))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            onView(withText("Save exercise")).perform(scrollTo(), click())
            val saved =
                LofitRepository(context).data.exercises.single { it.name == "Cardio movement" }
            assertTrue(saved.cardio)
            assertEquals("", saved.primaryMuscle)

            onView(withText("Custom")).perform(scrollTo(), click())
            onView(withText("Cardio")).check(matches(isDisplayed()))
            onView(withText("Edit")).perform(scrollTo(), click())
            onView(withText("Cardio"))
                .perform(scrollTo())
                .check(matches(isChecked()))
                .perform(click())
            onView(withText("Cancel")).perform(scrollTo(), click())
            assertEquals(
                saved,
                LofitRepository(context).data.exercises.single { it.id == saved.id },
            )

            onView(withText("Custom")).perform(scrollTo(), click())
            onView(withText("Edit")).perform(scrollTo(), click())
            onView(withText("Cardio"))
                .perform(scrollTo())
                .check(matches(isChecked()))
                .perform(click())
            onView(withText("Save exercise")).perform(scrollTo(), click())
            assertEquals(
                saved,
                LofitRepository(context).data.exercises.single { it.id == saved.id },
            )
            onView(withHint("Search primary muscles"))
                .perform(scrollTo(), replaceText("Core, chest, CORE, "))
            onView(withText("Save exercise")).perform(scrollTo(), click())
            assertEquals(
                saved.copy(cardio = false, primaryMuscle = "Core, Chest"),
                LofitRepository(context).data.exercises.single { it.id == saved.id },
            )
        }
    }

    @Test
    fun switchingDrawerScreensClosesKeyboard() {
        launch().use { scenario ->
            navigate(scenario, R.string.nav_exercises)
            KeyboardMonitor(scenario).use { keyboard ->
                onView(withHint("Search name or muscle")).perform(click(), replaceText("bench"))
                onView(withHint("Search name or muscle")).perform(keyboard.awaitVisible(true))
                navigate(scenario, R.string.nav_records)
                onView(isRoot()).perform(keyboard.awaitVisible(false))
            }
        }
    }

    @Test
    fun openingEditorClosesKeyboardAndAllowsTypingAgain() {
        launch().use { scenario ->
            navigate(scenario, R.string.nav_exercises)
            KeyboardMonitor(scenario).use { keyboard ->
                onView(withHint("Search name or muscle")).perform(click(), replaceText("bench"))
                onView(withHint("Search name or muscle")).perform(keyboard.awaitVisible(true))
                onView(withText("Create custom exercise")).perform(scrollTo(), click())
                onView(withHint("Exercise name")).perform(keyboard.awaitVisible(false))
                onView(withHint("Exercise name")).perform(click(), replaceText("Custom press"))
                onView(withHint("Exercise name")).perform(keyboard.awaitVisible(true))
            }
        }
    }

    @Test
    fun menuShowsRemoveFirstAndOpeningOrCancellingDoesNotChangeWorkout() {
        val before = active()
        launch().use {
            onView(withContentDescription("Options for Bench press")).perform(scrollTo(), click())
            val positions =
                listOf(
                        "Remove exercise",
                        "Replace exercise",
                        "Add exercise above",
                        "Add exercise below",
                    )
                    .map { label ->
                        var top = 0
                        onView(withText(label)).check { view, error ->
                            if (error != null) throw error
                            val location = IntArray(2)
                            view.getLocationOnScreen(location)
                            top = location[1]
                        }
                        top
                    }
            assertTrue(positions.zipWithNext().all { (first, second) -> first < second })
            assertEquals(before, active())
            pressBack()
            chooseAction("Bench press", "Replace exercise")
            onView(withText("Replace Bench press")).check(matches(isDisplayed()))
            onView(withContentDescription("Add selected exercises")).check(doesNotExist())
            onView(withContentDescription("Select Dumbbell Bicep Curl")).check(doesNotExist())
            pressBack()
            assertEquals(before, active())
            chooseAction("Bench press", "Remove exercise")
            assertEquals(listOf(catalogId("plank")), active().exercises.map { it.exerciseId })
        }
    }

    @Test
    fun insertAboveKeepsSelectionOrderAndUndoThenInsertBelowUsesAnchor() {
        launch().use {
            chooseAction("Plank", "Add exercise above")
            onView(withText("Add above Plank")).check(matches(isDisplayed()))
            search("Dumbbell Bicep Curl")
            onView(withContentDescription("Select Dumbbell Bicep Curl"))
                .perform(scrollTo(), click())
            search("Barbell Squat")
            onView(withContentDescription("Select Barbell Squat")).perform(scrollTo(), click())
            onView(withContentDescription("Add selected exercises")).perform(click())
            assertEquals(
                listOf("bench-press", "dumbbell-bicep-curl", "barbell-squat", "plank")
                    .map(::catalogId),
                active().exercises.map { it.exerciseId },
            )
            onView(withText("Undo")).perform(click())
            assertEquals(
                listOf(catalogId("bench-press"), catalogId("plank")),
                active().exercises.map { it.exerciseId },
            )
            chooseAction("Bench press", "Add exercise below")
            search("Dumbbell Bicep Curl")
            onView(withContentDescription("Add Dumbbell Bicep Curl")).perform(scrollTo(), click())
            assertEquals(
                listOf("bench-press", "dumbbell-bicep-curl", "plank").map(::catalogId),
                active().exercises.map { it.exerciseId },
            )
        }
    }

    @Test
    fun replacementKeepsPrescriptionAndUsesNewExercisesLoadThenUndoRestoresOriginal() {
        LofitRepository(context).apply {
            data.history.add(
                WorkoutSession(
                    name = "Previous curls",
                    completedAt = 200,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("dumbbell-bicep-curl"),
                                note = "Curl setup",
                                sets =
                                    mutableListOf(
                                        LoggedSet(type = SetType.NORMAL, weightKg = 17.5, reps = 10)
                                    ),
                            )
                        ),
                )
            )
            saveHistory()
        }
        val before = active()
        launch().use { scenario ->
            chooseAction("Bench press", "Replace exercise")
            search("Dumbbell Bicep Curl")
            onView(withContentDescription("Replace with Dumbbell Bicep Curl"))
                .perform(scrollTo(), click())
            val replaced = active()
            assertEquals(
                listOf("dumbbell-bicep-curl", "plank").map(::catalogId),
                replaced.exercises.map { it.exerciseId },
            )
            val curl = replaced.exercises.first()
            assertEquals(listOf(5, 7), curl.plannedSets.map { it.reps })
            assertEquals(listOf(SetType.WARMUP, SetType.NORMAL), curl.plannedSets.map { it.type })
            assertEquals(listOf(17.5, 17.5), curl.plannedSets.map { it.weightKg })
            assertEquals(45, curl.restSecondsOverride)
            assertEquals("Curl setup", curl.effectiveNote)
            assertTrue(curl.sets.isEmpty())
            onView(withText("Undo")).perform(click())
            assertEquals(before, active())
            scenario.recreate()
            assertEquals(before, active())
        }
    }

    private fun seedLoggedBench(count: Int = 2) {
        LofitRepository(context).apply {
            val bench = data.activeWorkout!!.exercises.first()
            bench.plannedSets.take(count).forEachIndexed { index, planned ->
                bench.sets.add(
                    LoggedSet(
                        type = planned.type,
                        weightKg = planned.weightKg,
                        reps = planned.reps,
                        completedAt = 1000L + index,
                        plannedSetId = planned.id,
                    )
                )
            }
            val original = data.exercises.first { it.id == catalogId("bench-press") }
            data.exercises.addAll(
                listOf(
                    original.copy(
                        id = catalogId("compatible-press"),
                        name = "Compatible press",
                        custom = true,
                    ),
                    original.copy(
                        id = catalogId("timed-press"),
                        name = "Timed press",
                        type = ExerciseType.TIMED,
                        custom = true,
                    ),
                    original.copy(
                        id = catalogId("asymmetric-press"),
                        name = "Asymmetric press",
                        asymmetric = true,
                        custom = true,
                    ),
                    original.copy(
                        id = catalogId("unweighted-press"),
                        name = "Unweighted press",
                        weighted = false,
                        custom = true,
                    ),
                )
            )
            save()
        }
    }

    @Test
    fun replaceRemainingKeepsLoggedSetsOnOriginalAndUndoRestoresPendingSets() {
        seedLoggedBench(count = 1)
        val before = active()
        launch().use {
            chooseAction("Bench press", "Replace exercise")
            search("Unweighted press")
            onView(withText("Replace remaining")).perform(scrollTo(), click())
            val updated = active()
            assertEquals(
                listOf("bench-press", "unweighted-press", "plank").map(::catalogId),
                updated.exercises.map { it.exerciseId },
            )
            assertEquals(before.exercises.first().sets, updated.exercises.first().sets)
            assertEquals(1, updated.exercises.first().plannedSets.size)
            assertEquals(7, updated.exercises[1].plannedSets.single().reps)
            assertEquals(0.0, updated.exercises[1].plannedSets.single().weightKg, 0.0)
            onView(withText("Undo")).perform(click())
            assertEquals(before, active())
        }
    }

    @Test
    fun fullyLoggedExerciseReplacesOnlyWithMatchingFlagsAndSupportsUndoAndRecreation() {
        seedLoggedBench()
        val before = active()
        val expected = before.exercises.first().copy(exerciseId = catalogId("compatible-press"))
        launch().use { scenario ->
            chooseAction("Bench press", "Replace exercise")
            listOf("Timed press", "Asymmetric press", "Unweighted press").forEach { name ->
                search(name)
                onView(withContentDescription("Replace with $name")).check(doesNotExist())
            }
            search("Compatible press")
            onView(withContentDescription("Replace with Compatible press"))
                .perform(scrollTo(), click())
            assertEquals(listOf(expected, before.exercises.last()), active().exercises)
            onView(withText("Undo")).perform(click())
            assertEquals(before, active())
            chooseAction("Bench press", "Replace exercise")
            search("Compatible press")
            onView(withContentDescription("Replace with Compatible press"))
                .perform(scrollTo(), click())
            scenario.recreate()
            assertEquals(listOf(expected, before.exercises.last()), active().exercises)
        }
    }

    @Test
    fun compatibleReplacementKeepsBothLoggedAndPendingSets() {
        seedLoggedBench(count = 1)
        val before = active()
        launch().use {
            chooseAction("Bench press", "Replace exercise")
            search("Compatible press")
            onView(withContentDescription("Replace with Compatible press"))
                .perform(scrollTo(), click())
            assertEquals(
                listOf(
                    before.exercises.first().copy(exerciseId = catalogId("compatible-press")),
                    before.exercises.last(),
                ),
                active().exercises,
            )
        }
    }

    @Test
    fun compatibleReplacementKeepsLoggedSetsWithoutPlans() {
        seedLoggedBench()
        LofitRepository(context).apply {
            data.activeWorkout!!.exercises.first().apply {
                plannedSets.clear()
                sets.forEach { it.plannedSetId = null }
            }
            save()
        }
        val before = active()
        launch().use {
            chooseAction("Bench press", "Replace exercise")
            search("Compatible press")
            onView(withContentDescription("Replace with Compatible press"))
                .perform(scrollTo(), click())
            assertEquals(
                before.exercises.first().copy(exerciseId = catalogId("compatible-press")),
                active().exercises.first(),
            )
            onView(withText("Undo")).perform(click())
            assertEquals(before, active())
        }
    }

    @Test
    fun loggedTimedAsymmetricWeightedHistoryReplacementStaysInDraftUntilSave() {
        val original =
            Exercise(
                id = catalogId("timed-original"),
                name = "Original hold",
                type = ExerciseType.TIMED,
                asymmetric = true,
                weighted = true,
                primaryMuscle = "Core",
                secondaryMuscles = "",
                custom = true,
            )
        val replacement =
            original.copy(
                id = catalogId("timed-replacement"),
                name = "Replacement hold",
                minimumHoldSeconds = 60,
                liveMeasurement = true,
            )
        val planned =
            PlannedSet(weightKg = 12.5, holdSeconds = 40, actualHoldSeconds = 42, side = Side.LEFT)
        val item =
            WorkoutExercise(
                exerciseId = original.id,
                plannedSets = mutableListOf(planned),
                sets =
                    mutableListOf(
                        LoggedSet(
                            type = SetType.NORMAL,
                            weightKg = 12.5,
                            holdSeconds = 42,
                            side = Side.LEFT,
                            completedAt = 100000,
                            plannedSetId = planned.id,
                        )
                    ),
                note = "Keep setup",
            )
        val finished =
            WorkoutSession(
                name = "Past holds",
                startedAt = 1000,
                completedAt = 121000,
                exercises = mutableListOf(item),
            )
        LofitRepository(context).apply {
            data.exercises.addAll(listOf(original, replacement))
            data.history.add(finished)
            save()
            saveHistory()
        }
        val activeBefore = active()
        launch().use { scenario ->
            navigate(scenario, R.string.nav_history)
            onView(withContentDescription("Edit Past holds")).perform(scrollTo(), click())
            chooseAction("Original hold", "Replace exercise")
            search("Replacement hold")
            onView(withContentDescription("Replace with Replacement hold"))
                .perform(scrollTo(), click())
            assertEquals(finished, LofitRepository(context).data.history.single())
            onView(withText("Save changes")).perform(scrollTo(), click())
            val saved = LofitRepository(context).data.history.single()
            assertEquals(listOf(item.copy(exerciseId = replacement.id)), saved.exercises)
            assertEquals(finished.intervals, saved.intervals)
            assertEquals(activeBefore, active())
            scenario.recreate()
            assertEquals(saved, LofitRepository(context).data.history.single())
        }
    }

    @Test
    fun routineInsertAndReplaceStayInDraftUntilSave() {
        val routine =
            Routine(
                name = "Strength",
                exercises =
                    mutableListOf(
                        RoutineExercise(
                            exerciseId = catalogId("bench-press"),
                            restSecondsOverride = 45,
                            plannedSets = mutableListOf(PlannedSet(weightKg = 60.0, reps = 5)),
                        )
                    ),
            )
        LofitRepository(context).apply {
            data.routines.add(routine)
            save()
        }
        val activeBefore = active()
        launch().use { scenario ->
            navigate(scenario, R.string.nav_routines)
            onView(withText("Edit")).perform(scrollTo(), click())
            chooseAction("Bench press", "Add exercise above")
            search("Dumbbell Bicep Curl")
            onView(withContentDescription("Add Dumbbell Bicep Curl")).perform(scrollTo(), click())
            chooseAction("Bench press", "Add exercise below")
            search("Plank")
            onView(withContentDescription("Add Plank")).perform(scrollTo(), click())
            chooseAction("Bench press", "Replace exercise")
            search("Barbell Squat")
            onView(withContentDescription("Replace with Barbell Squat"))
                .perform(scrollTo(), click())
            assertEquals(routine, LofitRepository(context).data.routines.single())
            onView(withText("Save routine")).perform(scrollTo(), click())
            val saved = LofitRepository(context).data.routines.single()
            assertEquals(
                listOf("dumbbell-bicep-curl", "barbell-squat", "plank").map(::catalogId),
                saved.exercises.map { it.exerciseId },
            )
            assertEquals(5, saved.exercises[1].plannedSets.single().reps)
            assertEquals(45, saved.exercises[1].restSecondsOverride)
            assertEquals(0.0, saved.exercises[1].plannedSets.single().weightKg, 0.0)
            assertEquals(activeBefore, active())
        }
    }

    @Test
    fun historyInsertAndReplaceStayInDraftAndKeepActiveWorkoutUntouched() {
        val finished =
            WorkoutSession(
                name = "Past workout",
                startedAt = 1000,
                completedAt = 121000,
                exercises =
                    mutableListOf(
                        WorkoutExercise(
                            exerciseId = catalogId("bench-press"),
                            plannedSets = mutableListOf(PlannedSet(weightKg = 60.0, reps = 5)),
                        )
                    ),
            )
        LofitRepository(context).apply {
            data.history.add(finished)
            saveHistory()
        }
        val activeBefore = active()
        launch().use { scenario ->
            navigate(scenario, R.string.nav_history)
            onView(withContentDescription("Edit Past workout")).perform(scrollTo(), click())
            chooseAction("Bench press", "Add exercise below")
            search("Plank")
            onView(withContentDescription("Add Plank")).perform(scrollTo(), click())
            chooseAction("Bench press", "Replace exercise")
            search("Dumbbell Bicep Curl")
            onView(withContentDescription("Replace with Dumbbell Bicep Curl"))
                .perform(scrollTo(), click())
            assertEquals(finished, LofitRepository(context).data.history.single())
            onView(withText("Save changes")).perform(scrollTo(), click())
            val saved = LofitRepository(context).data.history.single()
            assertEquals(
                listOf("dumbbell-bicep-curl", "plank").map(::catalogId),
                saved.exercises.map { it.exerciseId },
            )
            assertEquals(finished.intervals, saved.intervals)
            assertEquals(activeBefore, active())
        }
    }
}
