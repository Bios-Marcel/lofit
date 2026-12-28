package lofit

import android.graphics.drawable.ColorDrawable
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.hasDescendant
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withText
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
import org.junit.Assert.assertEquals

internal fun assertRestTimer(active: Boolean) {
    val enabled = if (active) isEnabled() else not(isEnabled())
    val overlay = onView(withContentDescription("Rest timer overlay"))
    overlay.check(matches(isDisplayed()))
    overlay.check { bar, _ ->
        val color = if (active) R.color.coral_dark else R.color.rest_idle
        assertEquals(bar.context.getColor(color), (bar.background as ColorDrawable).color)
    }
    overlay.check(matches(hasDescendant(allOf(withText("Skip"), enabled))))
    overlay.check(matches(hasDescendant(allOf(withText("−15"), enabled))))
    overlay.check(matches(hasDescendant(allOf(withText("+15"), isEnabled()))))
    if (!active) overlay.check(matches(hasDescendant(withText("Rest 00"))))
}
