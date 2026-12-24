package lofit

import android.view.WindowInsets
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

internal fun editRoutineName(name: String, expectedName: String? = null) {
    val pencil = onView(withContentDescription("Edit routine name"))
    pencil.perform(scrollTo(), click())
    val field = onView(withContentDescription("Routine name"))
    if (expectedName != null) field.check(matches(withText(expectedName)))
    // Let the keyboard open before Done so a late resize cannot move the next tap.
    field.perform(
        systemTap(),
        waitUntil("routine keyboard opens") {
            it.rootWindowInsets.isVisible(WindowInsets.Type.ime())
        },
        replaceText(name),
        pressImeActionButton(),
    )
    pencil.perform(
        waitUntil("routine keyboard closes") {
            !it.rootWindowInsets.isVisible(WindowInsets.Type.ime())
        },
        waitForStableLayout(),
    )
}

internal fun checkRoutineName(name: String) {
    onView(allOf(withText(name), withEffectiveVisibility(Visibility.VISIBLE)))
        .perform(scrollTo())
        .check(matches(isDisplayed()))
    onView(withContentDescription("Edit routine name")).check(matches(isDisplayed()))
}
