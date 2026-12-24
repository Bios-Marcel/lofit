package lofit

import android.view.View
import android.widget.Button
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.matcher.RootMatchers.isPlatformPopup
import androidx.test.espresso.matcher.ViewMatchers.*
import org.hamcrest.Matchers.allOf

internal fun openInsights() = openTestScreen(R.string.nav_insights)

internal fun openDrawer() =
    object : ViewAction {
        override fun getDescription() = "open navigation drawer"

        override fun getConstraints() = isDisplayed()

        override fun perform(uiController: UiController, view: View) {
            (view as DrawerLayout).openDrawer(GravityCompat.START, false)
            uiController.loopMainThreadUntilIdle()
        }
    }

/** Navigation and gesture tests still tap the drawer buttons. */
internal fun openTestScreen(label: Int) {
    onView(isAssignableFrom(DrawerLayout::class.java)).perform(openDrawer())
    // The home screen also has a meal tracking button.
    onView(allOf(withText(label), hasSibling(withText(R.string.lofit_brand))))
        .perform(scrollTo(), setupButtonClick)
}

internal fun onMenuItem(label: String) = onView(withText(label)).inRoot(isPlatformPopup())

internal fun selectMenuItem(label: String) {
    onMenuItem(label).perform(tapAndAwaitDismissal())
}

internal fun openOptionsForSetup(name: String) {
    onView(withContentDescription("Options for $name")).perform(scrollTo(), setupButtonClick)
}

/**
 * Enter a prerequisite screen or menu through its normal button listener. This skips touch
 * dispatch, so use tap() for ordinary controls under test and click() for keyboard or focus
 * changes.
 */
internal val setupButtonClick =
    object : ViewAction {
        override fun getDescription() = "click button for test setup"

        override fun getConstraints() =
            allOf(
                isAssignableFrom(Button::class.java),
                isDisplayingAtLeast(90),
                isEnabled(),
                isClickable(),
            )

        override fun perform(uiController: UiController, view: View) {
            check(view.performClick()) { "Setup button did not handle click" }
            uiController.loopMainThreadUntilIdle()
        }
    }
