package lofit

import android.widget.SeekBar
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.action.ViewActions.swipeLeft
import androidx.test.espresso.action.ViewActions.swipeRight
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.startsWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AnimationsFlowTest {
    @Test
    fun playScrubChangeSpeedAndRestorePausedSquat() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.clearRepositoryTestData()
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            data.biologicalGender = BiologicalGender.FEMALE
            save()
        }
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_animations)
            val timeline = onView(withContentDescription("Animation position"))
            val speed = onView(withContentDescription("Playback speed"))
            onView(withText(startsWith("Hinge "))).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withText("Pause")).perform(scrollTo(), tap())
            timeline.perform(swipeRight()).check { v, _ ->
                assertTrue((v as SeekBar).progress > 3000)
            }
            timeline.perform(swipeLeft()).check { v, _ ->
                assertTrue((v as SeekBar).progress < 1000)
            }
            speed.perform(swipeLeft())
            onView(withText("0.4×")).check(matches(isDisplayed()))
            onView(withText("Barbell Squat")).perform(scrollTo(), tap())
            onView(withText(startsWith("Lower "))).perform(scrollTo()).check(matches(isDisplayed()))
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
            pressBackTo(withContentDescription("Workout calendar"))
        }
    }
}
