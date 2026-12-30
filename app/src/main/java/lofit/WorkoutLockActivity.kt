package lofit

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Chronometer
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

        fun intent(context: Context, workoutId: Long?, fromNotification: Boolean = false) =
            Intent(context, WorkoutLockActivity::class.java)
                .putExtra(WORKOUT, workoutId)
                .setAction(if (fromNotification) ACTION_OPEN_WORKOUT else null)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    private lateinit var page: View
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var canDismiss = false
    private var swipeEnabled = false
    private var openWorkoutOnUnlock = false
    private var screenLock: PowerManager.WakeLock? = null
    private var brightTimeoutMillis = 0L

    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val unlocked =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!keyguard.isKeyguardLocked) leaveControls()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openWorkoutOnUnlock = intent.action == ACTION_OPEN_WORKOUT
        val service = WorkoutVoiceService.current
        val workout = service?.runtime?.repository?.data?.activeWorkout
        if (
            service == null ||
                workout == null ||
                workout.id != intent.getLongExtra(WORKOUT, 0L).takeUnless { it == 0L } ||
                workout.completedAt != null ||
                !service.runtime.repository.data.lockScreenControlsEnabled ||
                (intent.action == ACTION_OPEN_WORKOUT && !keyguard.isKeyguardLocked)
        ) {
            leaveControls()
            return
        }

        val data = service.runtime.repository.data
        swipeEnabled = data.lockScreenSwipeEnabled
        val ui = LofitViews(this, ExercisePictures(this)) { data.biologicalGender }
        val maximum = service.runtime.fakeHeartRate?.maximum ?: workout.heartRateMaximum(data)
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
        fun largeTimer() =
            ui.titleText("").apply {
                gravity = Gravity.CENTER
                textSize = 54f
                setTextColor(ui.color(R.color.coral))
            }
        val holdTimer = largeTimer()
        val restLabel = ui.metaText("Rest").apply { gravity = Gravity.CENTER }
        val restTimer = largeTimer()
        val elapsed =
            Chronometer(this).apply {
                base = SystemClock.elapsedRealtime() - workout.durationMillis()
                setTextColor(ui.color(R.color.cream))
                textSize = 32f
                gravity = Gravity.CENTER
                start()
            }
        val heartRate =
            ui.titleText("").apply {
                gravity = Gravity.CENTER
                textSize = 24f
            }
        fun zoneBound(alignment: Int) =
            ui.metaText("").apply {
                gravity = alignment
                textSize = 16f
                setTextColor(ui.color(R.color.white))
            }
        val low = zoneBound(Gravity.END)
        val high = zoneBound(Gravity.START)
        val heartRateRow =
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                isBaselineAligned = false
                isVisible = false
                addView(low, LinearLayout.LayoutParams(0, -2, 1f))
                addView(
                    heartRate,
                    LinearLayout.LayoutParams(-2, -2).apply {
                        marginStart = ui.dp(14)
                        marginEnd = ui.dp(14)
                    },
                )
                addView(high, LinearLayout.LayoutParams(0, -2, 1f))
            }
        val targetLabel =
            ui.metaText("").apply {
                gravity = Gravity.CENTER
                textSize = 18f
                isVisible = false
            }
        fun renderHeartRate(bpm: Int?, target: Int?) {
            heartRateRow.isVisible = bpm != null
            heartRate.text = bpm?.let { getString(R.string.live_heart_rate, it.toString()) }
            targetLabel.isVisible = bpm != null && maximum != null && target != null
            if (bpm == null || maximum == null) {
                low.text = null
                high.text = null
                targetLabel.text = null
                return
            }
            val zone = heartRateZone(bpm, maximum)
            val range = heartRateZoneRange(zone, maximum)
            low.text = range.first.toString()
            high.text = if (zone == 5) "${range.last}+" else range.last.toString()
            targetLabel.text = target?.let { "Target ${heartRateZoneLabel(it, maximum)}" }
            val color =
                when {
                    target == null -> R.color.cream
                    zone > target -> R.color.heart_rate_red
                    zone < target -> R.color.record_yellow
                    else -> R.color.cream
                }
            heartRate.setTextColor(ui.color(color))
        }
        service.lockScreenBpm.observe(this) { bpm ->
            renderHeartRate(bpm, service.lockScreenState.value?.targetZone)
        }
        val editor = LockedSetEditor(this, ui, service, workout.id)
        fun controlButton(control: WorkoutControl, secondary: Boolean = false) =
            ui.actionButton(control.label, secondary = secondary) {
                    val shown = service.lockScreenState.value ?: return@actionButton
                    if (control == WorkoutControl.COMPLETE && !editor.canComplete(shown.setId))
                        return@actionButton
                    service.handleControl(control, shown.workoutId, shown.setId, shown.restEndsAt)
                }
                .apply {
                    minHeight = ui.dp(68)
                    textSize = 18f
                }
        val complete = controlButton(WorkoutControl.COMPLETE)
        val subtract = controlButton(WorkoutControl.SUBTRACT, secondary = true)
        val add = controlButton(WorkoutControl.ADD, secondary = true)
        val skip = controlButton(WorkoutControl.SKIP)
        page = ui.page { body ->
            val info =
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    addView(exercise)
                    addView(details)
                    addView(editor)
                    addView(
                        timerLabel,
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(30) },
                    )
                    addView(holdTimer)
                    addView(elapsed)
                    addView(heartRateRow)
                    addView(targetLabel)
                }
            // Let the workout details take spare height so the rest timer stays by its buttons.
            body.addView(info, LinearLayout.LayoutParams(-1, -2, 1f))
            body.addView(
                complete,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(24) },
            )
            body.addView(
                restLabel,
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(24) },
            )
            body.addView(restTimer)
        }
        val footer =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(14), 0, ui.dp(14), ui.dp(20))
                addView(ui.horizontalActions(subtract, add, skip))
                addView(
                    ui.horizontalActions(
                        ui.smallButton("Open workout") { unlock(openWorkout = true) },
                        ui.smallButton("Unlock") { unlock(openWorkout = false) },
                    )
                )
            }
        setInsetContent(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(page, LinearLayout.LayoutParams(-1, 0, 1f))
                addView(footer, LinearLayout.LayoutParams(-1, -2))
            },
            includeIme = true,
        )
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
            val resting = state.rest != null
            timerLabel.isVisible = !resting
            timerLabel.text = if (state.hold != null) "Hold" else "Workout"
            holdTimer.text = state.hold
            holdTimer.isVisible = !resting && state.hold != null
            elapsed.isVisible = !resting && state.hold == null
            complete.isVisible = WorkoutControl.COMPLETE in state.controls
            restLabel.isVisible = resting
            restTimer.isVisible = resting
            restTimer.text = state.rest
            renderHeartRate(service.lockScreenBpm.value, state.targetZone)
            subtract.isEnabled = resting
            skip.isEnabled = resting
        }
    }

    // FLAG_KEEP_SCREEN_ON also prevents idle dimming. Use separate wake locks only
    // when the user wants Android to handle one of the two behaviors.
    @SuppressLint("WakelockTimeout") // Never sleep lasts until onPause.
    @Suppress("DEPRECATION")
    private fun resumeDisplay(data: AppData) {
        fun wakeLock(level: Int) =
            getSystemService(PowerManager::class.java)
                .newWakeLock(level, "lofit:workout-controls")
                .apply { setReferenceCounted(false) }

        val stayOn = data.lockScreenSleep == LockScreenSleep.NEVER
        if (data.lockScreenDimming == LockScreenDimming.ALWAYS) {
            window.attributes = window.attributes.apply { screenBrightness = 0.05f }
        }
        // Android can briefly resume the controls during screen-off. Leave the display asleep.
        if (!getSystemService(PowerManager::class.java).isInteractive) return
        when {
            stayOn && data.lockScreenDimming == LockScreenDimming.AUTO ->
                screenLock = wakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK).apply { acquire() }
            stayOn -> window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            data.lockScreenDimming == LockScreenDimming.NEVER -> {
                // No ON_AFTER_RELEASE. Android can sleep as soon as its idle timeout expires.
                val timeout =
                    Settings.System.getLong(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 0L)
                val limit =
                    getSystemService(DevicePolicyManager::class.java).getMaximumTimeToLock(null)
                brightTimeoutMillis = if (limit > 0) minOf(timeout, limit) else timeout
                screenLock = wakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK)
                keepBrightUntilSleep()
            }
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        keepBrightUntilSleep()
    }

    internal fun keepBrightUntilSleep() {
        if (brightTimeoutMillis > 0) screenLock?.acquire(brightTimeoutMillis)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeStartX = event.x
                swipeStartY = event.y
                canDismiss = swipeEnabled && ::page.isInitialized && !page.canScrollVertically(1)
            }
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_CANCEL -> canDismiss = false
            MotionEvent.ACTION_UP -> {
                keepBrightUntilSleep()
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

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        WorkoutVoiceService.currentRuntime?.mediaButtons?.dispatch(event) == true ||
            super.dispatchKeyEvent(event)

    override fun onPause() {
        brightTimeoutMillis = 0L
        screenLock?.takeIf { it.isHeld }?.release()
        screenLock = null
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
        if (
            getSystemService(PowerManager::class.java).isInteractive && !keyguard.isKeyguardLocked
        ) {
            leaveControls()
            return
        }
        if (!isFinishing)
            WorkoutVoiceService.current?.runtime?.repository?.data?.let(::resumeDisplay)
    }

    override fun onStop() {
        unregisterReceiver(unlocked)
        super.onStop()
    }

    private fun unlock(openWorkout: Boolean) {
        // A foreground workout already sits directly below its controls.
        openWorkoutOnUnlock = openWorkout && isTaskRoot
        if (!keyguard.isKeyguardLocked) return leaveControls()
        keyguard.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = leaveControls()

                override fun onDismissCancelled() {
                    openWorkoutOnUnlock = false
                }

                override fun onDismissError() {
                    openWorkoutOnUnlock = false
                }
            },
        )
    }

    private fun leaveControls() {
        if (isFinishing || isDestroyed) return
        if (openWorkoutOnUnlock) {
            startActivity(openWorkoutIntent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}
