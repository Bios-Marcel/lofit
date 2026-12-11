package lofit

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import kotlin.math.abs

internal const val ACTION_OPEN_WORKOUT = "lofit.action.OPEN_WORKOUT"

internal fun openWorkoutIntent(context: Context) =
    Intent(context, MainActivity::class.java)
        .setAction(ACTION_OPEN_WORKOUT)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

/** Only this window can cover the keyguard. The workout editor always needs an unlocked phone. */
internal class WorkoutLockActivity : AppCompatActivity() {
    companion object {
        private const val WORKOUT = "workoutId"

        fun intent(context: Context, workoutId: String?, fromNotification: Boolean = false) =
            Intent(context, WorkoutLockActivity::class.java)
                .putExtra(WORKOUT, workoutId)
                .setAction(if (fromNotification) ACTION_OPEN_WORKOUT else null)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    private lateinit var page: View
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var canDismiss = false

    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val unlocked =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!keyguard.isKeyguardLocked) leaveControls()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val service = WorkoutVoiceService.current
        val workout = service?.runtime?.repository?.data?.activeWorkout
        if (
            service == null ||
                workout == null ||
                workout.id != intent.getStringExtra(WORKOUT) ||
                workout.completedAt != null ||
                !service.runtime.repository.data.lockScreenControlsEnabled ||
                (intent.action == ACTION_OPEN_WORKOUT && !keyguard.isKeyguardLocked)
        ) {
            leaveControls()
            return
        }

        val ui = LofitViews(this, ExercisePictures(this)) { BiologicalGender.MALE }
        val exercise =
            ui.titleText("").apply {
                textSize = 30f
                gravity = Gravity.CENTER
            }
        val details =
            ui.metaText("").apply {
                textSize = 20f
                gravity = Gravity.CENTER
            }
        val timerLabel = ui.metaText("").apply { gravity = Gravity.CENTER }
        val timer =
            ui.titleText("").apply {
                gravity = Gravity.CENTER
                textSize = 54f
                setTextColor(ui.color(R.color.coral))
            }
        val elapsed =
            Chronometer(this).apply {
                base = SystemClock.elapsedRealtime() - workout.durationMillis()
                setTextColor(ui.color(R.color.cream))
                textSize = 32f
                gravity = Gravity.CENTER
                start()
            }
        val editor = LockedSetEditor(this, ui, service, workout.id)
        val buttons =
            WorkoutControl.entries.associateWith { control ->
                val secondary = control == WorkoutControl.SUBTRACT || control == WorkoutControl.ADD
                ui.actionButton(control.label, secondary = secondary) {
                        val shown = service.lockScreenState.value ?: return@actionButton
                        if (control == WorkoutControl.COMPLETE && !editor.canComplete(shown.setId))
                            return@actionButton
                        service.handleControl(
                            control,
                            shown.workoutId,
                            shown.setId,
                            shown.restEndsAt,
                        )
                    }
                    .apply {
                        minHeight = ui.dp(68)
                        textSize = 18f
                    }
            }
        val actions = ui.horizontalActions(*buttons.values.toTypedArray())
        page = ui.page { body ->
            body.gravity = Gravity.CENTER
            body.addView(exercise)
            body.addView(details)
            body.addView(editor)
            body.addView(
                timerLabel,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(30) },
            )
            body.addView(timer)
            body.addView(elapsed)
            body.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(24) })
            body.addView(
                ui.smallButton("Open workout") {
                    if (!keyguard.isKeyguardLocked) leaveControls()
                    else
                        keyguard.requestDismissKeyguard(
                            this,
                            object : KeyguardManager.KeyguardDismissCallback() {
                                override fun onDismissSucceeded() {
                                    leaveControls()
                                }
                            },
                        )
                },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(16) },
            )
        }
        setInsetContent(FrameLayout(this).apply { addView(page) }, includeIme = true)
        service.lockScreenState.observe(this) { state ->
            if (
                state == null || state.workoutId != workout.id || !state.lockScreenControlsEnabled
            ) {
                finish()
                return@observe
            }
            exercise.text = state.title
            editor.bind(state)
            details.text = if (editor.isVisible) state.setLabel else state.setText
            timerLabel.text =
                when {
                    state.rest != null -> "Rest"
                    state.hold != null -> "Hold"
                    else -> "Workout"
                }
            timer.text = state.rest ?: state.hold
            timer.isVisible = timer.text.isNotEmpty()
            elapsed.isVisible = !timer.isVisible
            val available = state.controls
            actions.isVisible = available.isNotEmpty()
            buttons.forEach { (control, button) -> button.isVisible = control in available }
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeStartX = event.x
                swipeStartY = event.y
                canDismiss = ::page.isInitialized && !page.canScrollVertically(1)
            }
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_CANCEL -> canDismiss = false
            MotionEvent.ACTION_UP -> {
                val rise = swipeStartY - event.y
                if (
                    canDismiss &&
                        rise >= 88 * resources.displayMetrics.density &&
                        rise > abs(event.x - swipeStartX) * 1.5f
                ) {
                    // Cancel a button press under the swipe. Leave the keyguard in place.
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    finish()
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onPause() {
        WorkoutVoiceService.current?.runtime?.repository?.flushPendingSave()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            unlocked,
            IntentFilter(Intent.ACTION_USER_PRESENT),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onResume() {
        super.onResume()
        if (getSystemService(PowerManager::class.java).isInteractive && !keyguard.isKeyguardLocked)
            leaveControls()
    }

    override fun onStop() {
        unregisterReceiver(unlocked)
        super.onStop()
    }

    private fun leaveControls() {
        if (isFinishing || isDestroyed) return
        if (intent.action == ACTION_OPEN_WORKOUT) {
            startActivity(openWorkoutIntent(this))
        }
        finish()
    }
}
