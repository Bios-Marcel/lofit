package lofit

import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.GeneralClickAction
import androidx.test.espresso.action.GeneralLocation
import androidx.test.espresso.action.MotionEvents
import androidx.test.espresso.action.Press
import androidx.test.espresso.action.Tapper
import androidx.test.espresso.action.ViewActions.actionWithAssertions

/**
 * Real tap for controls that handle a single ACTION_UP. Keep Espresso click() for text fields,
 * gestures and popup menu items, which can dispatch after release and switch the focused window.
 * GeneralClickAction still checks visibility, retries injection and waits for the pressed state.
 */
internal fun tap(): ViewAction =
    actionWithAssertions(
        GeneralClickAction(
            ControlTap,
            GeneralLocation.VISIBLE_CENTER,
            Press.FINGER,
            InputDevice.SOURCE_UNKNOWN,
            MotionEvent.BUTTON_PRIMARY,
        )
    )

private object ControlTap : Tapper {
    override fun toString() = "single control"

    @Suppress("OVERRIDE_DEPRECATION")
    override fun sendTap(controller: UiController, coordinates: FloatArray, precision: FloatArray) =
        sendTap(
            controller,
            coordinates,
            precision,
            InputDevice.SOURCE_UNKNOWN,
            MotionEvent.BUTTON_PRIMARY,
        )

    override fun sendTap(
        controller: UiController,
        coordinates: FloatArray,
        precision: FloatArray,
        inputDevice: Int,
        buttonState: Int,
    ): Tapper.Status {
        val press =
            MotionEvents.sendDown(controller, coordinates, precision, inputDevice, buttonState)
        try {
            if (!MotionEvents.sendUp(controller, press.down)) {
                MotionEvents.sendCancel(controller, press.down)
                return Tapper.Status.FAILURE
            }
            if (press.longPress) return Tapper.Status.WARNING
            // Drain the posted click listener in place of Tap.SINGLE's extra 1.5 × tap timeout.
            controller.loopMainThreadUntilIdle()
            return Tapper.Status.SUCCESS
        } finally {
            press.down.recycle()
        }
    }
}
