package lofit

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioTrack
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast

enum class MediaButton(val label: String, internal val actions: Long) {
    PLAY_PAUSE(
        "Play / pause",
        PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE,
    ),
    NEXT("Next", PlaybackState.ACTION_SKIP_TO_NEXT),
    PREVIOUS("Previous", PlaybackState.ACTION_SKIP_TO_PREVIOUS),
    FAST_FORWARD("Fast forward", PlaybackState.ACTION_FAST_FORWARD),
    REWIND("Rewind", PlaybackState.ACTION_REWIND),
    STOP("Stop", PlaybackState.ACTION_STOP);

    companion object {
        fun fromKey(code: Int): MediaButton? =
            when (code) {
                // A single earbud gesture can alternate between play and pause.
                KeyEvent.KEYCODE_HEADSETHOOK,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_MEDIA_PAUSE -> PLAY_PAUSE
                KeyEvent.KEYCODE_MEDIA_NEXT -> NEXT
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> PREVIOUS
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> FAST_FORWARD
                KeyEvent.KEYCODE_MEDIA_REWIND -> REWIND
                KeyEvent.KEYCODE_MEDIA_STOP -> STOP
                else -> null
            }
    }
}

/** One main-thread session shared by the workout service and the Settings capture dialog. */
internal class WorkoutMediaButtons(private val repository: LofitRepository) {
    private val context = repository.context.applicationContext
    private var session: MediaSession? = null
    private var priority: MediaButtonPriority? = null
    private var workout: ((MediaButton) -> Unit)? = null
    private var capture: ((MediaButton) -> Unit)? = null
    private var actions = 0L

    fun setWorkout(listener: ((MediaButton) -> Unit)?) {
        workout = listener
        refresh()
    }

    fun listen(listener: ((MediaButton) -> Unit)?) {
        capture = listener
        refresh()
    }

    fun refresh() {
        val data = repository.data
        val buttons =
            when {
                capture != null -> MediaButton.entries
                workout != null &&
                    data.mediaControlsEnabled &&
                    data.activeWorkout?.let { it.completedAt == null } == true ->
                    data.mediaButtons.values
                else -> emptyList()
            }
        val next = buttons.fold(0L) { mask, button -> mask or button.actions }
        if (actions == next) return
        actions = next
        if (actions == 0L) {
            priority?.close()
            priority = null
            session?.release()
            session = null
            return
        }
        try {
            val controls =
                session
                    ?: MediaSession(context, "Lofit workout").also {
                        session = it
                        it.setCallback(callback, Handler(Looper.getMainLooper()))
                    }
            controls.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(actions)
                    .setState(
                        PlaybackState.STATE_PLAYING,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                        1f,
                    )
                    .build()
            )
            if (!controls.isActive) {
                controls.isActive = true
                priority = MediaButtonPriority(context)
                priority?.start()
            }
        } catch (error: RuntimeException) {
            priority?.close()
            priority = null
            Log.w("WorkoutMedia", "Headset priority unavailable", error)
            Toast.makeText(context, "Headset priority unavailable", Toast.LENGTH_SHORT).show()
        }
    }

    private fun receive(button: MediaButton) {
        capture?.let {
            it(button)
            return
        }
        if (repository.data.mediaControlsEnabled) workout?.invoke(button)
    }

    fun dispatch(event: KeyEvent): Boolean {
        val button = MediaButton.fromKey(event.keyCode) ?: return false
        if (actions and button.actions == 0L) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) receive(button)
        return true
    }

    private val callback =
        object : MediaSession.Callback() {
            override fun onMediaButtonEvent(intent: Intent): Boolean {
                val event = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                return event != null && dispatch(event)
            }

            override fun onPlay() = receive(MediaButton.PLAY_PAUSE)

            override fun onPause() = receive(MediaButton.PLAY_PAUSE)

            override fun onSkipToNext() = receive(MediaButton.NEXT)

            override fun onSkipToPrevious() = receive(MediaButton.PREVIOUS)

            override fun onFastForward() = receive(MediaButton.FAST_FORWARD)

            override fun onRewind() = receive(MediaButton.REWIND)

            override fun onStop() = receive(MediaButton.STOP)
        }
}

/**
 * Android routes headset keys to the most recent local player with a session. Mix zero PCM without
 * requesting audio focus. Keep it running only while another media player is active.
 */
private class MediaButtonPriority(context: Context) : AudioManager.AudioPlaybackCallback() {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var track: AudioTrack? = null
    private var players: Set<AudioPlaybackConfiguration>? = null
    private val pause = Runnable { track?.pause() }

    fun start() {
        val silence = ShortArray(4000)
        val output =
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(16000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(silence.size * 2)
                .build()
        track = output
        check(output.write(silence, 0, silence.size) == silence.size)
        check(output.setLoopPoints(0, silence.size, -1) == AudioTrack.SUCCESS)
        audio.registerAudioPlaybackCallback(this, handler)
        onPlaybackConfigChanged(audio.activePlaybackConfigurations)
    }

    override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
        val output = track ?: return
        // Ignore our own track and workout cues so starting playback cannot trigger a loop.
        val current =
            configs.filterTo(mutableSetOf()) {
                val attributes = it.audioAttributes
                attributes.usage == AudioAttributes.USAGE_MEDIA &&
                    attributes.contentType != AudioAttributes.CONTENT_TYPE_SONIFICATION
            }
        if (players == current) return
        players = current
        handler.removeCallbacks(pause)
        try {
            if (output.playState == AudioTrack.PLAYSTATE_PLAYING) output.pause()
            output.play()
            if (current.isEmpty()) handler.postDelayed(pause, 250)
        } catch (error: IllegalStateException) {
            Log.w("WorkoutMedia", "Cannot start headset routing audio", error)
            close()
        }
    }

    fun close() {
        val output = track ?: return
        handler.removeCallbacks(pause)
        audio.unregisterAudioPlaybackCallback(this)
        track = null
        output.release()
    }
}
