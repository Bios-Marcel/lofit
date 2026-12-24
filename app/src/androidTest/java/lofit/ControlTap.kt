package lofit

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.AbsListView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.GeneralLocation
import androidx.test.espresso.action.ViewActions.actionWithAssertions
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.isDisplayingAtLeast

/**
 * Dispatch at the focused window so Android still hit-tests the coordinates, routes the gesture
 * through parent views and posts the click. Keep system injection for keyboard, gesture and
 * cross-window tests.
 */
internal fun tap(): ViewAction = actionWithAssertions(ControlTap)

/** Wait for the original window to detach even if the click opens another one. */
internal fun tapAndAwaitDismissal(): ViewAction =
    actionWithAssertions(
        object : ViewAction by ControlTap {
            override fun getDescription() = "tap and wait for window dismissal"

            override fun perform(uiController: UiController, view: View) {
                val window = view.rootView
                ControlTap.perform(uiController, view)
                awaitCondition(uiController, "window dismissal") { !window.isAttachedToWindow }
                uiController.loopMainThreadUntilIdle()
            }
        }
    )

private object ControlTap : ViewAction {
    override fun getDescription() = "tap control through focused window"

    override fun getConstraints() = isDisplayingAtLeast(90)

    override fun perform(uiController: UiController, view: View) {
        val root = view.rootView
        // A scrolling parent can keep its child pressed after UP. Wait before tapping that
        // control again, without blocking unrelated actions on the pressed-state animation.
        awaitCondition(uiController, "focused window and released control") {
            view.hasWindowFocus() && !root.isLayoutRequested && !view.isPressed
        }
        check(constraints.matches(view)) { "Control moved out of view" }
        // The IME is a separate window. Let Android route the tap if it could cover the target.
        if (root.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true) {
            click().perform(uiController, view)
            return
        }
        val list =
            generateSequence(view.parent) { it.parent }
                .filterIsInstance<AbsListView>()
                .firstOrNull()
        val center = GeneralLocation.VISIBLE_CENTER.calculateCoordinates(view)
        val origin = IntArray(2).also(root::getLocationOnScreen)
        val downTime = SystemClock.uptimeMillis()
        fun dispatch(action: Int) {
            val event =
                MotionEvent.obtain(
                    downTime,
                    SystemClock.uptimeMillis(),
                    action,
                    center[0],
                    center[1],
                    0,
                )
            try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                event.offsetLocation(-origin[0].toFloat(), -origin[1].toFloat())
                check(root.dispatchTouchEvent(event)) {
                    "Unhandled ${MotionEvent.actionToString(action)}"
                }
            } finally {
                event.recycle()
            }
        }
        dispatch(MotionEvent.ACTION_DOWN)
        dispatch(MotionEvent.ACTION_UP)
        // ListView defers the item callback until its pressed-state reset (including popup
        // menus). A quiet main queue alone doesn't mean the item was selected.
        if (list != null) {
            awaitCondition(uiController, "list item release") {
                !list.isAttachedToWindow || !list.isPressed
            }
        }
        // View posts PerformClick during UP. Queue behind it, then let Espresso drain
        // the resulting layout work. An unchanged window needn't draw another frame.
        var delivered = false
        if (root.isAttachedToWindow) root.post { delivered = true }
        uiController.loopMainThreadUntilIdle()
        awaitCondition(uiController, "click delivery and layout or window dismissal") {
            !root.isAttachedToWindow ||
                root.windowVisibility != View.VISIBLE ||
                (delivered && !root.isLayoutRequested)
        }
    }
}
