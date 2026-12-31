package lofit

import android.content.Context
import java.io.File
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

internal data class WorkoutVoiceTarget(
    val timer: VoiceTimerTarget? = null,
    val done: VoiceTimerTarget? = null,
    val restEndsAt: Long? = null,
)

/** One streaming, local keyword model. All instance calls belong to the audio worker. */
internal interface VoiceKeywordDetector : AutoCloseable {
    fun reset()

    /** Consume only [count] PCM samples; the caller reuses the buffer after this returns. */
    fun accept(samples: ShortArray, count: Int = samples.size): VoiceCommand?
}

internal class TimeKeywordDetector(
    context: Context,
    private val training: ((VoiceSample) -> Unit)? = null,
) : VoiceKeywordDetector {
    private val profile = if (training == null) VoiceProfileStore(context).load() else null
    private val speaker = if (training != null || profile != null) VoiceSpeaker(context) else null
    // LEGACY: Keep number words as ignored competitors to reduce false controls from set phrases.
    private val grammar =
        context.assets.open("voice-time/grammar.json").bufferedReader().use { it.readText() }
    private val model = synchronized(voskLock) { Model(prepareModel(context).absolutePath) }
    private var recognizer: Recognizer? = null
    private val commands = VoiceCommandGate()

    override fun reset() =
        synchronized(voskLock) {
            // A capture may stop before even one decoder frame exists. Replace the decoder
            // because reusing Vosk's partial pipeline in that state can abort natively.
            recognizer?.close()
            recognizer = null
            speaker?.reset()
            commands.reset()
        }

    override fun accept(samples: ShortArray, count: Int): VoiceCommand? {
        speaker?.append(samples, count)
        val result =
            synchronized(voskLock) {
                val decoder =
                    recognizer
                        ?: Recognizer(model, 16_000f, grammar).also {
                            recognizer = it
                            if (speaker != null) {
                                it.setWords(true)
                                it.setEndpointerDelays(5f, 0.20f, 20f)
                            }
                        }
                val ended = decoder.acceptWaveForm(samples, count)
                if (speaker == null) {
                    // LEGACY: Without a profile keep the original low-latency partial commands.
                    val result = JSONObject(if (ended) decoder.result else decoder.partialResult)
                    return commands.accept(
                        result.optString(if (ended) "text" else "partial"),
                        ended,
                    )
                }
                if (!ended) return null
                JSONObject(decoder.result)
            }

        // Wait for the final alignment so only audio from this word can authorize it.
        val text = result.optString("text")
        if (text.isBlank()) return null
        val command = parseVoiceCommand(text)
        val word = result.optJSONArray("result")?.optJSONObject(0)
        if (command == null || word == null || word.optString("word") != text || speaker == null) {
            training?.invoke(VoiceSample(null, null))
            return null
        }
        val start = word.getDouble("start")
        val end = word.getDouble("end")
        val embedding = speaker.embed(start, end)
        if (training != null) {
            training.invoke(VoiceSample(command, embedding))
            return null
        }
        if (embedding == null || profile == null) return null
        return command.takeIf {
            profile.matches(it, embedding) { rate -> speaker.embed(start, end, rate) }
        }
    }

    override fun close() =
        synchronized(voskLock) {
            recognizer?.close()
            recognizer = null
            speaker?.close()
            model.close()
        }

    companion object {
        const val MODEL_NAME = "vosk-model-small-en-us-0.15"
        const val STAGING_NAME = "$MODEL_NAME.tmp"

        // Vosk's Android OpenBLAS build shares scratch buffers across models without locking.
        // Loading one model while another decodes can corrupt the decoder and abort the process.
        private val voskLock = Any()

        /** Extract once from the APK, never the network. A failed copy cannot become a model. */
        private fun prepareModel(context: Context): File {
            val directory = File(context.noBackupFilesDir, MODEL_NAME)
            if (File(directory, ".ready").isFile) return directory
            val staging = File(context.noBackupFilesDir, STAGING_NAME)
            staging.deleteRecursively()
            check(staging.mkdirs())
            try {
                ZipInputStream(context.assets.open("voice-time/model.zip").buffered()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        require(entry.name.startsWith("$MODEL_NAME/"))
                        val output = File(staging, entry.name.removePrefix("$MODEL_NAME/"))
                        require(
                            output.canonicalPath == staging.canonicalPath ||
                                output.canonicalPath.startsWith(
                                    staging.canonicalPath + File.separator
                                )
                        )
                        if (entry.isDirectory) output.mkdirs()
                        else {
                            output.parentFile!!.mkdirs()
                            output.outputStream().use { zip.copyTo(it) }
                        }
                        zip.closeEntry()
                    }
                }
                check(File(staging, "am/final.mdl").isFile)
                File(staging, ".ready").writeText(MODEL_NAME)
                directory.deleteRecursively()
                check(staging.renameTo(directory))
                return directory
            } finally {
                staging.deleteRecursively()
            }
        }
    }
}
