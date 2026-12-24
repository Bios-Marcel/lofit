package lofit

import android.content.Intent
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.*
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyAbove
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.not
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExerciseNotesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun resetData() {
        instrumentation.grantWorkoutStartPermissions()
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
                                plannedSets = mutableListOf(PlannedSet(weightKg = 60.0)),
                            )
                        ),
                )
            )
            save()
        }
    }

    private fun launch() =
        ActivityScenario.launch<MainActivity>(
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )

    private fun exportedBenchNote(item: WorkoutExercise): String =
        HevyExport(context, HevySettings(context))
            .exerciseNote(
                DefaultData.exercises().first { it.id == item.exerciseId },
                item,
                item.sets,
                HevyTemplate("79D0BB3A", "Bench Press (Barbell)", "weight_reps"),
            )

    @Test
    fun routineAndWorkoutNotesPersistShowAboveSetsAndCarryForwardFromHistory() {
        launch().useMainActivity { scenario ->
            openTestScreen(R.string.nav_routines)
            onView(withText("Edit")).perform(scrollTo(), setupButtonClick)
            onView(withContentDescription("Bench press note"))
                .check(matches(withHint("Type note here ...")))
                .check(isCompletelyAbove(withContentDescription("Set 1 weight")))
                .perform(
                    scrollTo(),
                    replaceText("Keep elbows tucked\nSlow descent"),
                )
            onView(withText("Save routine")).perform(scrollTo(), tap())
            assertEquals(
                "Keep elbows tucked\nSlow descent",
                LofitRepository(context).data.routines.single().exercises.single().note,
            )
            scenario.recreate()
            openTestScreen(R.string.nav_routines)
            onView(withText("Start")).perform(scrollTo(), tap())
            onView(withContentDescription("Bench press note"))
                .check(matches(withText("Keep elbows tucked\nSlow descent")))
                .check(isCompletelyAbove(withContentDescription("Set 1 weight")))
                .perform(
                    scrollTo(),
                    replaceText("Pause at bottom\nBreathe out"),
                )
            scenario.recreate()
            onView(withContentDescription("Bench press note"))
                .check(matches(withText("Pause at bottom\nBreathe out")))
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
            onView(withText("Finish workout")).perform(scrollTo(), tap())
            onView(withText("Update sets, notes and tags in Strength"))
                .check(matches(not(isChecked())))
            onView(withText("Finish and save")).perform(scrollTo(), tap())
            val data = LofitRepository(context).data
            assertEquals(
                "Pause at bottom\nBreathe out",
                data.history.single().exercises.single().note,
            )
            assertEquals(
                "Keep elbows tucked\nSlow descent",
                data.routines.single().exercises.single().note,
            )
            openTestScreen(R.string.nav_history)
            onView(withContentDescription("View Strength")).perform(scrollTo(), setupButtonClick)
            onView(withContentDescription("Bench press note"))
                .check(matches(withText("Pause at bottom\nBreathe out")))
                .check(matches(not(isAssignableFrom(EditText::class.java))))
                .check(isCompletelyAbove(withContentDescription("Set 1 weight")))
            pressBack()
            openOptionsForSetup("Strength")
            selectMenuItem("Derive Routine")
            onView(withContentDescription("Bench press note"))
                .check(matches(withText("Pause at bottom\nBreathe out")))
            pressBack()
            openTestScreen(R.string.nav_routines)
            onView(withText("Start")).perform(scrollTo(), tap())
            onView(withContentDescription("Bench press note"))
                .check(matches(withText("")))
                .check(matches(withHint("Pause at bottom\nBreathe out")))
            scenario.recreate()
            onView(withContentDescription("Bench press note"))
                .check(matches(withText("")))
                .check(matches(withHint("Pause at bottom\nBreathe out")))
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
            onView(withText("Finish workout")).perform(scrollTo(), tap())
            onView(withText("Finish and save")).perform(scrollTo(), tap())
            assertEquals(
                "Pause at bottom\nBreathe out",
                LofitRepository(context).data.history.last().exercises.single().note,
            )
        }
    }

    @Test
    fun untouchedNoteHintStaysInHistoryAndIsSkippedByHevy() {
        LofitRepository(context).apply {
            data.history.add(
                WorkoutSession(
                    name = "Previous",
                    completedAt = 200,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                note = "Pause at bottom",
                                sets =
                                    mutableListOf(
                                        LoggedSet(type = SetType.NORMAL, weightKg = 70.0, reps = 8)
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
            onView(withContentDescription("Bench press note"))
                .check(matches(withText("")))
                .check(matches(withHint("Pause at bottom")))
            scenario.recreate()
            onView(withContentDescription("Bench press note"))
                .check(matches(withText("")))
                .check(matches(withHint("Pause at bottom")))
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
            onView(withText("Finish workout")).perform(scrollTo(), tap())
            onView(withText("Finish and save")).perform(scrollTo(), tap())
            val history = LofitRepository(context).data.history
            val saved = history.last().exercises.single()
            assertEquals("Pause at bottom", saved.note)
            assertEquals("", saved.previousNote)
            assertEquals("", exportedBenchNote(saved))
            assertEquals("Pause at bottom", exportedBenchNote(history.first().exercises.single()))

            openTestScreen(R.string.nav_history)
            onView(withContentDescription("Continue Open workout")).perform(scrollTo(), tap())
            onView(withText("Finish workout")).perform(scrollTo(), tap())
            onView(withText("Finish and save")).perform(scrollTo(), tap())
            assertEquals(
                "",
                exportedBenchNote(LofitRepository(context).data.history.last().exercises.single()),
            )

            openTestScreen(R.string.nav_history)
            onView(withContentDescription("Edit Open workout"))
                .perform(scrollTo(), setupButtonClick)
            onView(withContentDescription("Bench press note"))
                .check(matches(withText("Pause at bottom")))
                .perform(scrollTo(), replaceText("Keep a longer pause"))
            onView(withText("Save changes")).perform(scrollTo(), tap())
            assertEquals(
                "Keep a longer pause",
                exportedBenchNote(LofitRepository(context).data.history.last().exercises.single()),
            )
        }
    }

    @Test
    fun typingNewNoteReplacesHintAndClearingRestoresIt() {
        LofitRepository(context).apply {
            data.activeWorkout =
                WorkoutSession(
                    name = "Notes",
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("bench-press"),
                                previousNote = "Old cue",
                                plannedSets = mutableListOf(PlannedSet(weightKg = 60.0)),
                            )
                        ),
                )
            save()
        }
        launch().useMainActivity { scenario ->
            onView(withContentDescription("Bench press note"))
                .check(matches(withText("")))
                .check(matches(withHint("Old cue")))
                .perform(scrollTo(), replaceText("New cue"))
            scenario.recreate()
            onView(withContentDescription("Bench press note"))
                .check(matches(withText("New cue")))
                .perform(scrollTo(), replaceText(""))
            scenario.recreate()
            onView(withContentDescription("Bench press note"))
                .check(matches(withText("")))
                .check(matches(withHint("Old cue")))
                .perform(scrollTo(), replaceText("Final cue"))
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), tap())
            onView(withText("Finish workout")).perform(scrollTo(), tap())
            onView(withText("Finish and save")).perform(scrollTo(), tap())
            val saved = LofitRepository(context).data.history.last().exercises.single()
            assertEquals("Final cue", saved.note)
            assertEquals("Final cue", exportedBenchNote(saved))
        }
    }

    @Test
    fun existingDataWithoutNotesStillLoads() {
        LofitRepository(context).apply {
            data.activeWorkout = data.workoutFromRoutine(data.routines.single())
            data.history.add(
                data.activeWorkout!!.copy(
                    id = newId(),
                    intervals = mutableListOf(WorkoutInterval(100, 200)),
                )
            )
            saveHistory()
            save()
        }
        val root = JSONObject(context.readRepositoryStateText())
        val history = org.json.JSONArray(context.readRepositoryHistory().toString())
        root
            .getJSONArray("routines")
            .getJSONObject(0)
            .getJSONArray("exercises")
            .getJSONObject(0)
            .remove("note")
        listOf(root.getJSONObject("activeWorkout"), history.getJSONObject(0)).forEach { workout ->
            workout.getJSONArray("exercises").getJSONObject(0).remove("note")
            workout.getJSONArray("exercises").getJSONObject(0).remove("previousNote")
            workout
                .getJSONObject("sourceRoutine")
                .getJSONArray("exercises")
                .getJSONObject(0)
                .remove("note")
        }
        context.writeRepositoryState(root)
        context.writeRepositoryHistory(history)
        val loaded = LofitRepository(context).data
        assertEquals("", loaded.routines.single().exercises.single().note)
        assertEquals("", loaded.activeWorkout!!.exercises.single().note)
        assertEquals("", loaded.activeWorkout!!.exercises.single().previousNote)
        assertEquals("", loaded.activeWorkout!!.sourceRoutine!!.exercises.single().note)
        assertEquals("", loaded.history.single().exercises.single().note)
    }
}
