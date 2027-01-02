package lofit

import android.widget.SeekBar
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.action.ViewActions.swipeLeft
import androidx.test.espresso.action.ViewActions.swipeRight
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyBelow
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withHint
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.startsWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExerciseDetailFlowTest {
    @Before
    fun setup() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.grantWorkoutStartPermissions()
        val context = instrumentation.targetContext
        context.clearRepositoryTestData()
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            data.biologicalGender = BiologicalGender.FEMALE
            save()
        }
    }

    @Test
    fun libraryShowsMatchingCuesAndReturnsToSearch() {
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_exercises)
            val search = onView(withHint("Search name or muscle"))
            search.perform(replaceText("Romanian"))
            onView(withText("Barbell Romanian Deadlift")).perform(scrollTo(), tap())
            onView(withContentDescription("Barbell Romanian Deadlift animation"))
                .check(matches(isDisplayed()))
            onView(withText(startsWith("Hinge "))).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withText(startsWith("Lower "))).check(doesNotExist())
            onView(withText(startsWith("Hamstrings last trained as primary: Never")))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            scenario.recreate()
            pressBackTo(withText("Barbell Romanian Deadlift"))
            search.check(matches(withText("Romanian")))
            search.perform(scrollTo(), replaceText("Barbell Cur"))
            onView(withText("Barbell Curl")).perform(scrollTo(), tap())
            onView(withContentDescription("Barbell Curl illustration"))
                .check(matches(isDisplayed()))
            onView(withText("Primary: Biceps")).check(matches(isDisplayed()))
            onView(withText(startsWith("Secondary: Forearms"))).check(matches(isDisplayed()))
            onView(withText("Repetitions · Weighted")).check(matches(isDisplayed()))
            onView(withContentDescription("Animation position")).check(doesNotExist())
            onView(withText(startsWith("Set up "))).check(doesNotExist())
        }
    }

    @Test
    fun squatRotatesWhilePausedAndRestoresTheCamera() {
        checkCamera("barbell-squat", "Barbell Squat")
    }

    @Test
    fun deadliftRotatesWhilePausedAndRestoresTheCamera() {
        checkCamera("barbell-romanian-deadlift", "Barbell Romanian Deadlift")
    }

    @Test
    fun benchPressRotatesAndRestoresTheCamera() {
        checkCamera("bench-press", "Bench press")
    }

    @Test
    fun bulgarianSplitSquatRotatesAndRestoresTheCamera() {
        checkCamera("dumbbell-bulgarian-split-squat", "Dumbbell Bulgarian split squat")
    }

    @Test
    fun cossackSquatRotatesAndRestoresTheCamera() {
        checkCamera("cossack-squat", "Cossack squat")
    }

    @Test
    fun hangingLegRaiseRotatesAndRestoresTheCamera() {
        checkCamera("hanging-leg-raise", "Hanging Leg Raise")
    }

    @Test
    fun handstandPushUpsRotateAndRestoreTheCamera() {
        checkCamera("handstand-push-ups", "Handstand Push-Ups")
    }

    @Test
    fun conventionalDeadliftShowsFloorSetupInsteadOfRomanianCues() {
        seedWorkout(WorkoutExercise(exerciseId = catalogId("deadlift")))
        withMainActivity {
            onView(withText("Deadlift")).perform(scrollTo(), tap())
            onView(withContentDescription("Deadlift animation")).check(matches(isDisplayed()))
            onView(withText(startsWith("Pull "))).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withText(startsWith("Hinge "))).check(doesNotExist())
        }
    }

    private fun checkCamera(slug: String, name: String) {
        seedWorkout(WorkoutExercise(exerciseId = catalogId(slug)))
        withMainActivity { scenario ->
            onView(withText(name)).perform(scrollTo(), tap())
            onView(withText("Pause")).perform(scrollTo(), tap())
            val stage = onView(withContentDescription("$name animation"))
            fun camera(): String {
                var description = ""
                stage.check { view, _ -> description = view.stateDescription.toString() }
                return description
            }
            val initial = camera()
            for (label in listOf("Front", "Side", "Reset")) onView(withText(label))
                .check(doesNotExist())
            stage.perform(scrollTo())
            onView(withText(initial)).check(matches(isDisplayed()))
            stage.perform(swipeLeft())
            val rotated = camera()
            assertTrue(rotated != initial)
            onView(withText(rotated)).check(matches(isDisplayed()))
            scenario.recreate()
            assertEquals(rotated, camera())
            onView(withText("Play")).check(matches(isDisplayed()))
            stage.perform(scrollTo(), swipeRight())
            assertTrue(camera() != rotated)
            onView(withText(camera())).check(matches(isDisplayed()))
        }
    }

    @Test
    fun workoutInfoOpensAnimationCuesAndTrainingDates() {
        seedWorkout(WorkoutExercise(exerciseId = catalogId("barbell-squat")))
        withMainActivity {
            openOptionsForSetup("Barbell Squat")
            selectMenuItem("Info")
            onView(withContentDescription("Barbell Squat animation")).check(matches(isDisplayed()))
            val lastCue = withText(startsWith("Drive up "))
            val primary = withText("Primary: Quadriceps, Glutes")
            val tracking = withText("Repetitions · Weighted")
            onView(lastCue).perform(scrollTo()).check(matches(isDisplayed()))
            onView(primary).check(isCompletelyBelow(lastCue))
            onView(tracking).check(isCompletelyBelow(primary))
            onView(withText(startsWith("Quadriceps last trained as primary: Never")))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
                .check(isCompletelyBelow(tracking))
            pressBackTo(withContentDescription("Options for Barbell Squat"))
        }
    }

    @Test
    fun workoutCanPlayScrubChangeSpeedAndRestorePausedSquat() {
        seedWorkout(WorkoutExercise(exerciseId = catalogId("barbell-squat")))
        withMainActivity { scenario ->
            onView(withContentDescription("Barbell Squat illustration")).perform(scrollTo(), tap())
            onView(withText(startsWith("Lower "))).perform(scrollTo()).check(matches(isDisplayed()))
            val timeline = onView(withContentDescription("Animation position"))
            val speed = onView(withContentDescription("Playback speed"))
            onView(withText("Pause")).perform(scrollTo(), tap())
            timeline.perform(swipeRight()).check { v, _ ->
                assertTrue((v as SeekBar).progress > 3000)
            }
            timeline.perform(swipeLeft()).check { v, _ ->
                assertTrue((v as SeekBar).progress < 1000)
            }
            speed.perform(swipeLeft())
            onView(withText("0.4×")).check(matches(isDisplayed()))
            onView(withText("Play")).perform(scrollTo(), tap())
            timeline.perform(waitUntil("squat advances") { (it as SeekBar).progress > 10 })
            timeline.perform(tap())
            var paused = 0
            timeline.check { v, _ ->
                paused = (v as SeekBar).progress
                assertTrue(paused in 1900..2100)
            }
            scenario.recreate()
            onView(withContentDescription("Barbell Squat animation")).check(matches(isDisplayed()))
            onView(withText("Play")).check(matches(isDisplayed()))
            onView(withText("0.4×")).check(matches(isDisplayed()))
            timeline.check { v, _ -> assertEquals(paused, (v as SeekBar).progress) }
            speed.perform(swipeRight())
            onView(withText("1.0×")).check(matches(isDisplayed()))
            pressBackTo(withContentDescription("Options for Barbell Squat"))
        }
    }
}
