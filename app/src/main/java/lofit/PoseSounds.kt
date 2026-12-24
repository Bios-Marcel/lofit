package lofit

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Handler
import android.os.SystemClock
import android.widget.Toast

internal class PoseSounds(private val context: Context) : AutoCloseable {
    private val pool =
        SoundPool.Builder()
            .setMaxStreams(1)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build()
    private val chime: Int
    private val samples = mutableMapOf<PoseFeedback, Int>()
    private val loaded = mutableSetOf<Int>()
    private var chimeEndsAt = 0L
    private var hintStream = 0
    private var hints = PoseHints()

    init {
        pool.setOnLoadCompleteListener { _, sample, status ->
            if (status == 0) loaded.add(sample)
            else Toast.makeText(context, "Could not load pose sound", Toast.LENGTH_SHORT).show()
        }
        chime = pool.load(context, R.raw.completion_chime, 1)
        for (feedback in PoseFeedback.entries) {
            feedback.sound?.let { samples[feedback] = pool.load(context, it, 1) }
        }
    }

    fun guide(feedback: PoseFeedback?, now: Long) {
        val hint = hints.update(feedback, now) ?: return
        val sample = samples[hint] ?: return
        if (sample in loaded && SystemClock.uptimeMillis() >= chimeEndsAt) {
            hintStream = pool.play(sample, 1f, 1f, 1, 0, 1f)
        }
    }

    fun stopHints() {
        hints = PoseHints()
        if (hintStream != 0) pool.stop(hintStream)
        hintStream = 0
    }

    fun playChime() {
        stopHints()
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
            Toast.makeText(context, "Media volume is muted", Toast.LENGTH_SHORT).show()
        } else if (chime in loaded && pool.play(chime, 1f, 1f, 2, 0, 1f) != 0) {
            chimeEndsAt = SystemClock.uptimeMillis() + 1_200L
        }
    }

    override fun close() {
        stopHints()
        // A fast auto capture can finish the activity before the confirmation sound ends.
        pool.setOnLoadCompleteListener(null)
        if (chimeEndsAt > SystemClock.uptimeMillis()) {
            Handler(context.mainLooper).postAtTime(pool::release, chimeEndsAt)
        } else pool.release()
    }
}
