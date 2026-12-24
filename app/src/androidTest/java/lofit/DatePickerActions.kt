package lofit

import android.view.View
import android.widget.DatePicker
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.withText
import java.time.LocalDate

internal fun selectDate(day: LocalDate) {
    onView(isAssignableFrom(DatePicker::class.java))
        .inRoot(isDialog())
        .perform(
            object : ViewAction {
                override fun getConstraints() = isAssignableFrom(DatePicker::class.java)

                override fun getDescription() = "Choose $day"

                override fun perform(uiController: UiController, view: View) {
                    (view as DatePicker).updateDate(
                        day.year,
                        day.monthValue - 1,
                        day.dayOfMonth,
                    )
                }
            }
        )
    onView(withText("OK")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
}
