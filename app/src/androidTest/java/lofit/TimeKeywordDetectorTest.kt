package lofit

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Random
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TimeKeywordDetectorTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun freshExtractionMatchesOriginalVoskFiles() {
        val context = instrumentation.targetContext
        val staging = File(context.cacheDir, "voice-model-${System.nanoTime()}")
        check(staging.mkdir())
        try {
            extractVoiceModel(context.assets, staging)
            // Digest the sorted relative names and contents of the original upstream ZIP.
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            val files = staging.walk().filter { it.isFile }.sortedBy { it.relativeTo(staging).path }
            for (file in files) {
                digest.update(file.relativeTo(staging).path.toByteArray())
                file.inputStream().use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                    }
                }
            }
            assertEquals(
                "bf3363c1ce5e5d7ddb6cc713fdd29e6cb5984ad62c454469d000f2141799bd72",
                digest.digest().toHexString(),
            )
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun samples(name: String): ShortArray {
        val bytes =
            instrumentation.context.assets.open("voice-time/$name.pcm").use { it.readBytes() }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return ShortArray(bytes.size / 2) { buffer.short }
    }

    private fun detect(model: TimeKeywordDetector, samples: ShortArray): List<Int> {
        val detections = mutableListOf<Int>()
        for (offset in samples.indices step 320) {
            val end = minOf(offset + 320, samples.size)
            if (model.accept(samples.copyOfRange(offset, end)) != null) detections.add(end)
        }
        return detections
    }

    private fun variedSpeech(name: String, rate: Double, noise: Int): ShortArray {
        val audio = samples(name)
        val random = Random(42)
        return ShortArray((audio.size / rate).toInt()) {
            val position = it * rate
            val i = position.toInt()
            val value =
                audio[i] + (position - i) * (audio[minOf(i + 1, audio.lastIndex)] - audio[i])
            (value + random.nextGaussian() * noise).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    @Test
    fun trainedCommandsHandleVolumeSpeedAndNoiseAndRejectAnotherVoice() {
        val training = VoiceTraining()
        val enrolled = listOf("time-natural", "lessac-done", "lessac-skip")
        val other = listOf("time-female", "amy-done", "amy-skip")
        val context = instrumentation.targetContext
        TimeKeywordDetector(
                context,
                training = { assertTrue("Unexpected ${it.command}", training.add(it)) },
            )
            .use { model ->
                for (name in enrolled) {
                    val audio = samples(name)
                    repeat(VoiceTraining.REPETITIONS) {
                        assertTrue(detect(model, audio).isEmpty())
                    }
                }
            }
        val store = VoiceProfileStore(context)
        check(!store.exists())
        try {
            store.save(requireNotNull(training.profile))
            TimeKeywordDetector(context).use { model ->
                for (i in enrolled.indices) {
                    val audio = samples(enrolled[i])
                    val quiet = ShortArray(audio.size) { (audio[it] / 3).toShort() }
                    assertTrue(other[i], detect(model, samples(other[i])).isEmpty())
                    assertEquals(enrolled[i], 1, detect(model, quiet).size)
                }
                for (i in enrolled.indices) {
                    for (rate in listOf(0.92, 1.08)) {
                        val noise = if (i == 0) 160 else 60
                        model.reset()
                        assertEquals(
                            "${enrolled[i]} at $rate",
                            1,
                            detect(model, variedSpeech(enrolled[i], rate, noise)).size,
                        )
                        model.reset()
                        assertTrue(
                            "${other[i]} at $rate",
                            detect(model, variedSpeech(other[i], rate, noise)).isEmpty(),
                        )
                    }
                }
                model.reset()
                assertTrue(detect(model, samples("lessac-timer")).isEmpty())
                assertEquals(1, detect(model, samples("time-natural")).size)
            }
        } finally {
            store.delete()
        }
    }

    @Test
    fun independentRecognizersCanLoadAndDecodeConcurrently() {
        val audio = samples("time-natural")
        val workers = Executors.newFixedThreadPool(2)
        val start = CyclicBarrier(2)
        try {
            val results =
                List(2) {
                    workers.submit<List<Int>> {
                        List(3) {
                            start.await(15, TimeUnit.SECONDS)
                            TimeKeywordDetector(instrumentation.targetContext).use { model ->
                                detect(model, audio).size
                            }
                        }
                    }
                }
            results.forEach { assertEquals(listOf(1, 1, 1), it.get(30, TimeUnit.SECONDS)) }
        } finally {
            workers.shutdownNow()
        }
    }

    @Test
    fun partialPcmBuffersIgnoreUnusedTail() {
        TimeKeywordDetector(instrumentation.targetContext).use { model ->
            val audio = samples("time-natural")
            val buffer = ShortArray(640) { Short.MAX_VALUE }
            var commands = 0
            for (offset in audio.indices step 193) {
                val count = minOf(193, audio.size - offset)
                audio.copyInto(buffer, 0, offset, offset + count)
                if (model.accept(buffer, count) != null) commands++
            }
            assertEquals(1, commands)
        }
    }

    @Test
    fun removedSetCommandsDoNotTriggerWorkoutControls() {
        TimeKeywordDetector(instrumentation.targetContext).use { model ->
            for (voice in listOf("lessac", "amy")) {
                for (phrase in
                    listOf(
                        "set-values",
                        "set-decimal",
                        "set-hundred",
                        "set-zero",
                        "set-single",
                        "set-seconds",
                        "set-four",
                        "set-four-pair",
                        "set-timed",
                        "set-for",
                        "set-incomplete",
                        "set-reversed",
                        "set-negative",
                    )) {
                    model.reset()
                    val audio = samples("$voice-$phrase")
                    val commands = mutableListOf<VoiceCommand>()
                    for (offset in audio.indices step 320) {
                        model
                            .accept(audio.copyOfRange(offset, minOf(offset + 320, audio.size)))
                            ?.let(commands::add)
                    }
                    assertTrue(
                        "Unexpected control for $voice-$phrase: $commands",
                        commands.isEmpty(),
                    )
                }
            }
        }
    }

    @Test
    fun recognizesSkipAndDoneOncePerUtteranceAlongsideTime() {
        TimeKeywordDetector(instrumentation.targetContext).use { model ->
            for (voice in listOf("lessac", "amy")) {
                model.reset()
                val audio =
                    samples("$voice-skip") + samples("$voice-done") + samples("time-natural")
                val commands = mutableListOf<VoiceCommand>()
                for (offset in audio.indices step 320) {
                    model
                        .accept(audio.copyOfRange(offset, minOf(offset + 320, audio.size)))
                        ?.let(commands::add)
                }
                assertEquals(
                    voice,
                    listOf(VoiceCommand.SKIP, VoiceCommand.DONE, VoiceCommand.TIME),
                    commands,
                )
            }
        }
    }

    @Test
    fun bundledModelRecognizesTimeFromStreamingAudioWithoutAnExternalSpeechService() {
        TimeKeywordDetector(instrumentation.targetContext).use { model ->
            for (name in
                listOf(
                    "time-us",
                    "time-uk",
                    "time-natural",
                    "time-female",
                    "time-robotic-female",
                )) {
                model.reset()
                val audio = samples(name)
                val started = SystemClock.elapsedRealtime()
                val detections = detect(model, audio)
                assertEquals("$name detections", 1, detections.size)
                val lastSpeech = audio.indexOfLast { kotlin.math.abs(it.toInt()) > 163 }
                val latencyMs = (detections.single() - lastSpeech) / 16
                assertTrue("$name detection lag: ${latencyMs}ms", latencyMs <= 640)
                Log.i(
                    "TimerVoiceTest",
                    "$name: detection lag=${latencyMs}ms, processing=${SystemClock.elapsedRealtime() - started}ms",
                )
            }
        }
    }

    @Test
    fun silenceAndOtherWordsDoNotStartTimer() {
        TimeKeywordDetector(instrumentation.targetContext).use { model ->
            assertTrue(detect(model, ShortArray(16_000 * 10)).isEmpty())
            assertTrue(detect(model, samples("other-words")).isEmpty())
            for (voice in listOf("lessac", "amy")) {
                for (word in
                    listOf("timer", "timed", "times", "tiny", "dime", "climb", "nine", "tie")) {
                    model.reset()
                    assertTrue(
                        "False start for $voice/$word",
                        detect(model, samples("$voice-$word")).isEmpty(),
                    )
                }
            }
        }
    }

    @Test
    fun captureCanRestartAfterOnlyAFewAudioFrames() {
        TimeKeywordDetector(instrumentation.targetContext).use { model ->
            val audio = samples("time-natural")
            for (frames in listOf(1, 2, 4, 8, 16, 24)) {
                model.reset()
                repeat(frames) { model.accept(audio.copyOfRange(it * 320, (it + 1) * 320)) }
                model.reset()
                assertTrue(detect(model, ShortArray(16000)).isEmpty())
                assertEquals(1, detect(model, audio).size)
            }
        }
    }

    @Test
    fun continuousListeningRecognizesLaterCommandsAndResetDropsOldAudio() {
        TimeKeywordDetector(instrumentation.targetContext).use { model ->
            val command = samples("time-us")
            assertEquals(2, detect(model, command + ShortArray(16_000) + command).size)
            model.reset()
            model.accept(command.copyOfRange(0, 4_000))
            model.reset()
            assertTrue(detect(model, ShortArray(16_000)).isEmpty())
            assertEquals(1, detect(model, command).size)
        }
    }

    @Test
    fun quieterCommandsAndCommandsWithBackgroundHissStillWork() {
        TimeKeywordDetector(instrumentation.targetContext).use { model ->
            for (name in listOf("time-natural", "time-female")) {
                val original = samples(name)
                val random = Random(1)
                val quiet = ShortArray(original.size) { (original[it] * 0.2f).toInt().toShort() }
                val hiss =
                    ShortArray(original.size) {
                        ((original[it] / 32768f + random.nextGaussian().toFloat() * 0.005f) *
                                32768f)
                            .toInt()
                            .coerceIn(-32768, 32767)
                            .toShort()
                    }
                for (audio in listOf(quiet, hiss)) {
                    model.reset()
                    assertEquals(name, 1, detect(model, audio).size)
                }
            }
        }
    }

    @Test
    fun commandsAreRecognizedAfterDifferentLengthsOfSilence() {
        TimeKeywordDetector(instrumentation.targetContext).use { model ->
            for (name in
                listOf(
                    "time-us",
                    "time-uk",
                    "time-natural",
                    "time-female",
                    "time-robotic-female",
                )) {
                for (silence in listOf(4_000, 8_000, 16_000, 32_000)) {
                    model.reset()
                    assertEquals(
                        "$name after $silence samples",
                        1,
                        detect(model, ShortArray(silence) + samples(name)).size,
                    )
                }
            }
        }
    }
}
