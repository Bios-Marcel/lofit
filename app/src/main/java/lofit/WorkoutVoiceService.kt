package lofit

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.SoundPool
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData

internal class WorkoutVoiceRuntime(val repository: LofitRepository) {
    val mediaButtons = WorkoutMediaButtons(repository)
    val session =
        WorkoutVoiceSession({ repository.data }, repository::save, SystemClock::elapsedRealtime)
    val heartRate = LiveHeartRate(repository::saveHeartRates)
    var fakeHeartRate: FakeHeartRate? = null
        get() = field?.takeIf { it.workoutId == repository.data.activeWorkout?.id }

    fun displayBpm(now: Long) = fakeHeartRate?.bpmAt(now) ?: heartRate.bpm

    var foreground = false
    var foregroundTarget: WorkoutVoiceTarget? = null
    var onCommand: ((VoiceCommand, WorkoutVoiceTarget) -> Unit)? = null
    var onChanged: (() -> Unit)? = null
    var revision = 0
    var failed = false
    var serviceFailed = false
}

/** Owns workout timers, cues and optional microphone capture independently of the activity. */
class WorkoutVoiceService : Service() {
    companion object {
        private const val CHANNEL = "active-workout"
        private const val NOTIFICATION_ID = 1
        private var pending: WorkoutVoiceRuntime? = null
        private var stopRequested = false
        internal var current: WorkoutVoiceService? = null
            private set

        internal val currentRuntime: WorkoutVoiceRuntime?
            get() = current?.takeUnless { it.closed }?.runtime ?: pending

        internal fun start(context: Context, runtime: WorkoutVoiceRuntime) {
            if (current != null || pending != null || runtime.serviceFailed) return
            stopRequested = false
            pending = runtime
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, WorkoutVoiceService::class.java),
                )
            } catch (error: RuntimeException) {
                pending = null
                runtime.serviceFailed = true
                Log.w("WorkoutVoice", "Cannot start workout service", error)
                Toast.makeText(
                        context,
                        "Open the workout to resume timers.",
                        Toast.LENGTH_LONG,
                    )
                    .show()
            }
        }

        internal fun stop() {
            // A queued start must first enter foreground, even if the workout was just ended.
            // Stopping it before Android delivers onStartCommand can crash the whole process.
            stopRequested = true
            current
                ?.takeIf { it.foregroundStarted }
                ?.let {
                    it.shutdown()
                    it.stopSelf()
                }
        }
    }

    internal lateinit var runtime: WorkoutVoiceRuntime
        private set

    private lateinit var monitor: WorkoutHeartRateMonitor
    private val currentBpm = MutableLiveData<Int?>()
    internal val lockScreenBpm: LiveData<Int?>
        get() = currentBpm

    private lateinit var voice: OfflineTimerVoice
    private var training: VoiceTrainingListener? = null
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var sounds: SoundPool
    private lateinit var audioManager: AudioManager
    private lateinit var audioFocus: AudioFocusRequest
    private var completionSound = 0
    private var doneSound = 0
    private val handler = Handler(Looper.getMainLooper())
    private var closed = false
    private var foregroundStarted = false
    private var foregroundType = 0
    private var wakeRenewedAt = 0L
    private var notificationAt = 0L
    private var lastNotification: WorkoutVoiceNotificationState? = null
    private val controls = MutableLiveData<WorkoutVoiceNotificationState?>()
    internal val lockScreenState: LiveData<WorkoutVoiceNotificationState?>
        get() = controls

    // SCREEN_OFF can precede the keyguard. WorkoutLockActivity exits on an unlocked
    // wake, leaving the previous app in front.
    private val screenOff =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val data = runtime.repository.data
                val workout = data.activeWorkout ?: return
                if (
                    closed ||
                        workout.completedAt != null ||
                        !data.lockScreenControlsEnabled ||
                        (context.getSystemService(PowerManager::class.java).isInteractive &&
                            !context
                                .getSystemService(KeyguardManager::class.java)
                                .isKeyguardLocked) ||
                        !Settings.canDrawOverlays(context)
                )
                    return
                try {
                    startActivity(
                        WorkoutLockActivity.intent(context, workout.id)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (error: SecurityException) {
                    Log.w("WorkoutVoice", "Cannot show locked workout", error)
                }
            }
        }

    private val releaseFocus = Runnable { audioManager.abandonAudioFocusRequest(audioFocus) }
    private val tick =
        object : Runnable {
            override fun run() {
                if (closed) return
                if (!runtime.foreground && runtime.session.tick()) {
                    runtime.revision++
                    cue(WorkoutVoiceSession.Cue.CHANGE)
                }
                refresh()
                if (!closed) handler.postDelayed(this, 250)
            }
        }

    override fun onCreate() {
        super.onCreate()
        runtime = pending ?: WorkoutVoiceRuntime(LofitRepository(applicationContext))
        pending = null
        monitor =
            WorkoutHeartRateMonitor(
                HeartRateGatt(this),
                runtime.heartRate,
                SystemClock::elapsedRealtime,
            )
        current = this
        wakeLock =
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lofit:workout-voice")
                .apply { setReferenceCounted(false) }
        val attributes =
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        audioManager = getSystemService(AudioManager::class.java)
        audioFocus =
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attributes)
                .build()
        sounds = SoundPool.Builder().setMaxStreams(1).setAudioAttributes(attributes).build()
        completionSound = sounds.load(this, R.raw.completion_chime, 1)
        doneSound = sounds.load(this, R.raw.checkmark_chime, 1)
        voice =
            OfflineTimerVoice(
                applicationContext,
                ::onVoiceCommand,
                {
                    runtime.failed = true
                    Toast.makeText(
                            this,
                            "Voice commands unavailable. Reopen the workout to retry.",
                            Toast.LENGTH_LONG,
                        )
                        .show()
                    voice.unload()
                    refresh()
                },
            )
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(
                NotificationChannel(CHANNEL, "Active workout", NotificationManager.IMPORTANCE_LOW)
                    .apply {
                        setShowBadge(false)
                        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    }
            )
        ContextCompat.registerReceiver(
            this,
            screenOff,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    internal fun startTraining(listener: VoiceTrainingListener) {
        if (closed || !foregroundStarted || !runtime.foreground || !hasMicrophonePermission()) {
            listener.failed()
            return
        }
        training = listener
        refresh()
        if (!closed) voice.train(listener)
    }

    internal fun resetVoice() {
        if (closed) return
        training = null
        voice.unload()
        runtime.failed = false
        refresh()
    }

    private fun hasMicrophonePermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun voiceEligible(): Boolean =
        training == null && runtime.session.enabled && !runtime.failed && hasMicrophonePermission()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (closed) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!foregroundStarted) {
            try {
                val state =
                    runtime.session.notificationState(
                        runtime.repository.data,
                        runtime.session.backgroundTarget(includeManual = true),
                        SystemClock.elapsedRealtime(),
                        voiceEnabled = voiceEligible(),
                    )
                startForeground(
                    NOTIFICATION_ID,
                    notification(state),
                    serviceType(),
                )
                foregroundType = serviceType()
                foregroundStarted = true
                lastNotification = state
                controls.value = state
                notificationAt = SystemClock.elapsedRealtime()
            } catch (error: RuntimeException) {
                runtime.serviceFailed = true
                Log.w("WorkoutVoice", "Workout foreground service unavailable", error)
                shutdown()
                stopSelf()
                return START_NOT_STICKY
            }
            runtime.mediaButtons.setWorkout(::onMediaControl)
            handler.post(tick)
        }
        if (stopRequested || runtime.repository.data.activeWorkout == null) {
            shutdown()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent != null) {
            WorkoutControl.entries
                .firstOrNull { it.action == intent.action }
                ?.let {
                    handleControl(
                        it,
                        intent.getLongExtra("workoutId", 0L).takeUnless { it == 0L },
                        intent.getLongExtra("setId", 0L).takeUnless { it == 0L },
                        intent.getLongExtra("restEndsAt", -1L).takeIf { end -> end > 0L },
                    )
                }
        }
        refresh()
        return START_NOT_STICKY
    }

    internal fun editCurrentSet(workoutId: Long, draft: PlannedSet) {
        if (closed || !runtime.session.editCurrentSet(workoutId, draft)) return
        runtime.repository.saveDeferred()
        runtime.revision++
        controls.value = notificationState()
    }

    private fun onMediaControl(button: MediaButton) {
        val workout = runtime.repository.data.activeWorkout ?: return
        if (closed || workout.completedAt != null) return
        val target = runtime.session.backgroundTarget(includeManual = true)
        val control =
            runtime.repository.data.mediaControl(button, resting = target?.restEndsAt != null)
                ?: return
        if (control == WorkoutControl.COMPLETE) {
            target ?: return
            val command = runtime.session.startOrDone(target) ?: return
            applyBackground(command, target)
            controls.value = notificationState()
        } else {
            handleControl(control, workout.id, target?.done?.setId, target?.restEndsAt)
        }
        refresh()
    }

    internal fun handleControl(
        control: WorkoutControl,
        workoutId: Long?,
        setId: Long?,
        restEndsAt: Long?,
    ) {
        val workout = runtime.repository.data.activeWorkout ?: return
        if (closed || workout.id != workoutId || workout.completedAt != null) return
        val session = runtime.session
        val target = session.backgroundTarget(includeManual = true)
        if (target?.restEndsAt != restEndsAt) return
        when (control) {
            WorkoutControl.COMPLETE -> {
                if (restEndsAt != null || setId == null || target?.done?.setId != setId) return
                applyBackground(VoiceCommand.DONE, target)
            }
            WorkoutControl.SKIP -> {
                if (restEndsAt == null || target == null) return
                applyBackground(VoiceCommand.SKIP, target)
            }
            WorkoutControl.ADD,
            WorkoutControl.SUBTRACT -> {
                if (control == WorkoutControl.ADD) {
                    // The lock screen can start a rest even after the last set.
                    if (restEndsAt == null && target?.done?.setId != setId) return
                    session.addRest()
                } else {
                    if (restEndsAt == null) return
                    session.restEndsAt = maxOf(SystemClock.elapsedRealtime(), restEndsAt - 15_000L)
                }
                runtime.revision++
                runtime.onChanged?.invoke()
            }
        }
        controls.value = notificationState()
    }

    internal fun onVoiceCommand(command: VoiceCommand, target: WorkoutVoiceTarget) {
        if (closed || !voiceEligible()) return
        if (runtime.foreground) runtime.onCommand?.invoke(command, target)
        else applyBackground(command, target)
        refresh()
    }

    private fun applyBackground(command: VoiceCommand, target: WorkoutVoiceTarget) {
        val result = runtime.session.apply(command, target, includeManual = true) ?: return
        runtime.revision++
        cue(result)
        runtime.onChanged?.invoke()
    }

    internal fun refresh() {
        if (closed || !foregroundStarted) return
        val workout = runtime.repository.data.activeWorkout
        if (workout == null) {
            shutdown()
            stopSelf()
            return
        }
        runtime.mediaButtons.refresh()
        val voiceTarget =
            if (!voiceEligible()) null
            else if (runtime.foreground) runtime.foregroundTarget
            else runtime.session.backgroundTarget()
        val type = serviceType()
        if (type != foregroundType) {
            // Microphone access can be enabled while this timer-only service is already running.
            // Android requires the microphone service type before starting capture.
            startForeground(NOTIFICATION_ID, notification(notificationState()), type)
            foregroundType = type
        }
        if (training == null) {
            if (voiceEligible()) voice.prepare() else voice.unload()
            voice.update(voiceTarget)
        }
        val now = SystemClock.elapsedRealtime()
        val sensor =
            runtime.repository.data.heartRateSensor?.takeIf {
                type and ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE != 0
            }
        monitor.update(sensor, workout.id, now)
        val bpm = runtime.displayBpm(now)
        if (currentBpm.value != bpm) currentBpm.value = bpm
        val timerRunning =
            runtime.session.restEndsAt > now || runtime.session.activeHoldPlannedSetId != null
        if (voiceTarget == null && !timerRunning) {
            if (wakeLock.isHeld) wakeLock.release()
        } else if (!wakeLock.isHeld || now - wakeRenewedAt > 60_000) {
            // Keep timers and cues running with the screen off, without keeping the display awake.
            wakeLock.acquire(10 * 60_000L)
            wakeRenewedAt = now
        }
        if (now - notificationAt >= 500) {
            notificationAt = now
            val state = notificationState()
            if (controls.value != state) controls.value = state
            if (state != lastNotification) {
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, notification(state))
                lastNotification = state
            }
        }
    }

    private fun serviceType(): Int =
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
            (if (voiceEligible() || training != null) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            else 0) or
            (if (
                runtime.repository.data.heartRateSensor != null &&
                    checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
                        PackageManager.PERMISSION_GRANTED
            )
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            else 0)

    private fun notificationState() =
        runtime.session.notificationState(
            runtime.repository.data,
            runtime.session.backgroundTarget(includeManual = true),
            SystemClock.elapsedRealtime(),
            voiceEnabled = voiceEligible(),
        )

    private fun notification(state: WorkoutVoiceNotificationState): Notification {
        val open =
            PendingIntent.getActivity(
                this,
                0,
                if (state.lockScreenControlsEnabled)
                    WorkoutLockActivity.intent(this, state.workoutId, fromNotification = true)
                else openWorkoutIntent(this),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val builder =
            NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_workout_notification)
                .setContentTitle(state.title)
                .setContentText(state.detail)
                .setStyle(NotificationCompat.BigTextStyle().bigText(state.detail))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setWhen(
                    System.currentTimeMillis() -
                        (runtime.repository.data.activeWorkout?.durationMillis() ?: 0)
                )
                .setUsesChronometer(!state.voiceEnabled && state.restEndsAt == null)
        for (control in state.controls) {
            val name = control.action
            val intent =
                Intent(this, WorkoutVoiceService::class.java)
                    .setAction(name)
                    // Keep old notification actions tied to their original set and rest deadline.
                    .setIdentifier("${state.workoutId}:$name:${state.setId}:${state.restEndsAt}")
                    .putExtra("workoutId", state.workoutId)
                    .putExtra("setId", state.setId)
                    .putExtra("restEndsAt", state.restEndsAt ?: -1)
            builder.addAction(
                0,
                control.label,
                PendingIntent.getService(
                    this,
                    control.requestCode,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
        return builder.build()
    }

    private fun cue(kind: WorkoutVoiceSession.Cue) {
        getSystemService(VibratorManager::class.java)
            ?.defaultVibrator
            ?.takeIf { it.hasVibrator() }
            ?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 180, 100, 180), -1))
        if (!runtime.repository.data.soundCuesEnabled) return
        handler.removeCallbacks(releaseFocus)
        audioManager.requestAudioFocus(audioFocus)
        sounds.play(
            if (kind == WorkoutVoiceSession.Cue.DONE) doneSound else completionSound,
            1f,
            1f,
            1,
            0,
            1f,
        )
        handler.postDelayed(releaseFocus, 1200)
    }

    private fun shutdown() {
        if (closed) return
        closed = true
        runtime.mediaButtons.setWorkout(null)
        unregisterReceiver(screenOff)
        monitor.close()
        controls.value = null
        handler.removeCallbacksAndMessages(null)
        voice.close()
        training?.failed()
        training = null
        if (wakeLock.isHeld) wakeLock.release()
        audioManager.abandonAudioFocusRequest(audioFocus)
        sounds.release()
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        shutdown()
        if (current === this) current = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
