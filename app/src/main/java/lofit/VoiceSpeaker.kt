package lofit

import android.content.Context
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.channels.FileChannel
import kotlin.math.ceil
import org.tensorflow.lite.Interpreter

internal class VoiceProfileStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "voice-profile"))

    fun exists() = file.baseFile.exists()

    // An unreadable profile must stop voice controls instead of accepting every speaker.
    fun load(): VoiceProfile? =
        if (exists()) DataInputStream(file.openRead().buffered()).use(VoiceProfile::read) else null

    fun save(profile: VoiceProfile) {
        val stream = file.startWrite()
        try {
            val out = DataOutputStream(stream.buffered())
            profile.write(out)
            out.flush()
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }

    fun delete() {
        file.delete()
        check(!exists())
    }
}

/** Vosk word timestamps are relative to the start of this recognizer's PCM stream. */
internal class VoiceSpeaker(context: Context) : AutoCloseable {
    private val interpreter =
        context.assets.openFd("voice-time/speaker.tflite").use { asset ->
            FileInputStream(asset.fileDescriptor).channel.use { channel ->
                val model =
                    channel.map(FileChannel.MapMode.READ_ONLY, asset.startOffset, asset.length)
                Interpreter(model, Interpreter.Options().setNumThreads(2))
            }
        }

    private val audio = ShortArray(16_000 * 3)
    private var received = 0L

    fun reset() {
        received = 0
        audio.fill(0)
    }

    fun append(samples: ShortArray, count: Int) {
        var offset = 0
        while (offset < count) {
            val index = (received % audio.size).toInt()
            val n = minOf(audio.size - index, count - offset)
            samples.copyInto(audio, index, offset, offset + n)
            received += n
            offset += n
        }
    }

    fun embed(start: Double, end: Double, rate: Double = 1.0): FloatArray? {
        val first = (start * 16_000).toLong()
        val last = (end * 16_000).toLong()
        if (
            first < maxOf(0L, received - audio.size) ||
                last > received ||
                last - first !in 1920L..24000L
        )
            return null
        // Center long words and repeat short words without adding neighboring voices or silence.
        val length = (last - first).toInt()
        val resampledLength = ceil(length / rate).toInt()
        val offset = maxOf(0, resampledLength - INPUT_SAMPLES) / 2
        fun sample(index: Int) = audio[((first + index) % audio.size).toInt()].toFloat()
        val input =
            FloatArray(INPUT_SAMPLES) {
                val position = ((offset + it) % resampledLength) * rate
                val index = position.toInt().coerceAtMost(length - 1)
                val value = sample(index)
                // Interpolate inside the word only, even when the ring buffer wraps.
                if (rate == 1.0 || index == length - 1) value
                else value + (sample(index + 1) - value) * (position - index).toFloat()
            }
        val output = FloatArray(256)
        interpreter.run(arrayOf(input), arrayOf(output))
        return output
    }

    override fun close() {
        reset()
        interpreter.close()
    }

    private companion object {
        const val INPUT_SAMPLES = 10_480
    }
}
