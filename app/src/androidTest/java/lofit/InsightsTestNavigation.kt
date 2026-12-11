package lofit

import android.view.View
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.*
import org.hamcrest.Matchers.allOf

internal fun openInsights() {
    onView(isAssignableFrom(DrawerLayout::class.java))
        .perform(
            object : ViewAction {
                override fun getDescription() = "open navigation drawer"

                override fun getConstraints() = isDisplayed()

                override fun perform(uiController: UiController, view: View) {
                    (view as DrawerLayout).openDrawer(GravityCompat.START, false)
                    uiController.loopMainThreadUntilIdle()
                }
            }
        )
    onView(allOf(withText(R.string.nav_insights), isClickable())).perform(click())
}
