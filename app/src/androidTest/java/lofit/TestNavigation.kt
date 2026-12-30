package lofit

import android.view.KeyEvent
import android.view.View
import android.widget.Button
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isPlatformPopup
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matcher
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not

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

internal fun homeTile(label: Int): Matcher<View> =
    allOf(
        withText(label),
        isAssignableFrom(Button::class.java),
        not(hasSibling(withText(R.string.lofit_brand))),
    )

internal fun drawerItem(label: Int) =
    onView(allOf(withText(label), hasSibling(withText(R.string.lofit_brand))))

/** Navigation and gesture tests still tap the drawer buttons. */
internal fun openTestScreen(label: Int) {
    onView(isAssignableFrom(DrawerLayout::class.java)).perform(openDrawer())
    drawerItem(label).perform(scrollTo(), setupButtonClick)
}

/**
 * Back inside the same activity. Espresso's normal pressBack also waits for an activity transition,
 * so keep it for windows, the keyboard and leaving the app.
 */
internal fun pressBackTo(destination: Matcher<View>) {
    onView(isRoot()).perform(waitUntil("window focus before Back") { it.hasWindowFocus() })
    InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
    onView(isRoot()).perform(waitUntilMatches(hasDescendant(allOf(destination, isDisplayed()))))
    onView(destination).check(matches(isDisplayed()))
}

internal fun dismissMenuWithBack() {
    onView(isRoot())
        .inRoot(isPlatformPopup())
        .perform(waitUntil("menu focus before Back") { it.hasWindowFocus() })
    InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
    onView(isRoot())
        .inRoot(not(isPlatformPopup()))
        .perform(waitUntil("window focus after menu dismissal") { it.hasWindowFocus() })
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
 * dispatch, so use tap() for ordinary controls under test and systemTap() when input needs to go
 * through Android.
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
