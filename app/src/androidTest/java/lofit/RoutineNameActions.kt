package lofit

import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.pressImeActionButton
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.Visibility
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility
import androidx.test.espresso.matcher.ViewMatchers.withText
import org.hamcrest.Matchers.allOf

internal fun editRoutineName(name: String) {
    onView(withContentDescription("Edit routine name")).perform(scrollTo(), click())
    onView(withContentDescription("Routine name"))
        .perform(replaceText(name), pressImeActionButton())
}

internal fun checkRoutineName(name: String) {
    onView(allOf(withText(name), withEffectiveVisibility(Visibility.VISIBLE)))
        .perform(scrollTo())
        .check(matches(isDisplayed()))
    onView(withContentDescription("Edit routine name")).check(matches(isDisplayed()))
}
