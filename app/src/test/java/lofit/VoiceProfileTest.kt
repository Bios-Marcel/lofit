package lofit

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import org.junit.Assert.*
import org.junit.Test

class VoiceProfileTest {
    private fun example(index: Int) = FloatArray(256).apply { this[index] = 1f }

    @Test
    fun onlyBorderlineMatchesRetryAndRequireStrongerEvidenceFromTheSameWord() {
        val profile =
            VoiceProfile(
                mapOf(
                    VoiceCommand.TIME to example(0),
                    VoiceCommand.DONE to example(1),
                    VoiceCommand.SKIP to example(2),
                )
            )
        fun score(value: Float) =
            FloatArray(256).apply {
                this[0] = value
                this[3] = kotlin.math.sqrt(1f - value * value)
            }
        val rates = mutableListOf<Double>()
        fun match(original: Float, alternate: Float) =
            profile.matches(VoiceCommand.TIME, score(original)) {
                rates.add(it)
                score(alternate)
            }
        assertTrue(match(0.5f, 0f))
        assertFalse(match(0.29f, 1f))
        assertTrue(rates.isEmpty())
        assertFalse(match(0.45f, 0.53f))
        assertEquals(listOf(1.06, 0.94), rates)
        rates.clear()
        assertTrue(match(0.4f, 0.6f))
        assertEquals(listOf(1.06), rates)
        assertTrue(
            profile.matches(VoiceCommand.TIME, score(0.4f)) {
                if (it < 1) score(0.6f) else score(0.4f)
            }
        )
        assertFalse(profile.matches(VoiceCommand.TIME, score(0.45f)) { example(1) })
        assertFalse(profile.matches(VoiceCommand.TIME, score(0.45f)) { null })
    }

    @Test
    fun onlyConsistentExamplesOfThePromptedWordAdvanceTraining() {
        val training = VoiceTraining()
        assertFalse(training.add(VoiceSample(VoiceCommand.DONE, example(0))))
        assertFalse(training.add(VoiceSample(null, null)))
        assertFalse(training.add(VoiceSample(VoiceCommand.TIME, FloatArray(256))))
        assertFalse(training.add(VoiceSample(VoiceCommand.TIME, FloatArray(256) { Float.NaN })))
        assertEquals(1, training.repetition)
        repeat(5) { training.add(VoiceSample(VoiceCommand.TIME, example(it))) }
        assertEquals(VoiceCommand.TIME, training.command)
        assertEquals(1, training.repetition)
        repeat(5) {
            assertTrue(training.add(VoiceSample(VoiceCommand.TIME, example(if (it < 3) 0 else 1))))
        }
        assertEquals(VoiceCommand.DONE, training.command)
        assertNull(training.profile)
    }

    @Test
    fun savedVoiceIsWordSpecificAndRejectsIsolatedOutliersAndDamagedFiles() {
        val training = VoiceTraining()
        val words = listOf(VoiceCommand.TIME, VoiceCommand.DONE, VoiceCommand.SKIP)
        for ((i, word) in words.withIndex()) {
            repeat(5) {
                assertNull(training.profile)
                assertTrue(training.add(VoiceSample(word, example(if (it < 4) i else 3))))
            }
        }
        assertFalse(training.add(VoiceSample(VoiceCommand.TIME, example(0))))
        val bytes =
            ByteArrayOutputStream()
                .apply { training.profile!!.write(DataOutputStream(this)) }
                .toByteArray()
        fun read(data: ByteArray) = VoiceProfile.read(DataInputStream(ByteArrayInputStream(data)))
        val profile = read(bytes)
        for ((i, word) in words.withIndex()) {
            assertTrue(profile.matches(word, example(i)))
            assertFalse(profile.matches(word, example((i + 1) % 3)))
            assertFalse(profile.matches(word, example(3)))
            assertFalse(profile.matches(word, FloatArray(0)))
        }
        assertThrows(EOFException::class.java) { read(bytes.copyOf(bytes.size - 1)) }
        assertThrows(IllegalArgumentException::class.java) { read(bytes + 0.toByte()) }
        assertThrows(IllegalArgumentException::class.java) { read(bytes.apply { fill(0, 4) }) }
    }
}
