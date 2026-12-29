package lofit

import java.io.DataInputStream
import java.io.DataOutputStream
import kotlin.math.sqrt

private val words = listOf(VoiceCommand.TIME, VoiceCommand.DONE, VoiceCommand.SKIP)
private const val DIMENSIONS = 256

private fun FloatArray.dot(other: FloatArray): Float {
    var sum = 0f
    for (i in indices) sum += this[i] * other[i]
    return sum
}

private fun FloatArray.isEmbedding() = size == DIMENSIONS && dot(this) in 0.99f..1.01f

/** One normalized speaker centroid per word. Never compare across different commands. */
internal class VoiceProfile(private val centroids: Map<VoiceCommand, FloatArray>) {
    init {
        require(words.all { centroids[it]?.isEmbedding() == true })
    }

    /** Recheck a borderline word at slightly different speaking rates, using the same audio. */
    fun matches(
        command: VoiceCommand,
        sample: FloatArray,
        resample: ((Double) -> FloatArray?)? = null,
    ): Boolean {
        if (!sample.isEmbedding()) return false
        val reference = centroids.getValue(command)
        val score = reference.dot(sample)
        if (score >= 0.50f) return true
        if (score < 0.30f || resample == null) return false

        // Require stronger evidence on a retry than for the unmodified command.
        for (rate in doubleArrayOf(1.06, 0.94)) {
            val alternate = resample(rate) ?: return false
            if (!alternate.isEmbedding()) return false
            if (reference.dot(alternate) >= 0.55f) return true
        }
        return false
    }

    fun write(out: DataOutputStream) {
        out.writeInt(VERSION)
        for (command in words) centroids.getValue(command).forEach(out::writeFloat)
    }

    companion object {
        private const val VERSION = 1

        fun read(input: DataInputStream): VoiceProfile {
            require(input.readInt() == VERSION)
            val profile =
                VoiceProfile(words.associateWith { FloatArray(DIMENSIONS) { input.readFloat() } })
            require(input.read() == -1)
            return profile
        }
    }
}

internal data class VoiceSample(val command: VoiceCommand?, val embedding: FloatArray?)

internal class VoiceTraining {
    private val centroids = mutableMapOf<VoiceCommand, FloatArray>()
    private val samples = mutableListOf<FloatArray>()
    val command
        get() = words.getOrNull(centroids.size)

    val repetition
        get() = samples.size + 1

    val profile
        get() = if (command == null) VoiceProfile(centroids.toMap()) else null

    fun add(sample: VoiceSample): Boolean {
        val expected = command ?: return false
        val embedding = sample.embedding ?: return false
        if (sample.command != expected || !embedding.isEmbedding()) return false
        samples.add(embedding)
        if (samples.size < REPETITIONS) return true
        // Discard isolated voices. Require at least three mutually supported examples.
        val consistent = samples.filter { a -> samples.count { b -> a.dot(b) >= 0.30f } >= 3 }
        samples.clear()
        if (consistent.size < 3) return false
        val sum = FloatArray(DIMENSIONS)
        for (example in consistent) for (i in sum.indices) sum[i] += example[i]
        val norm = sqrt(sum.dot(sum))
        centroids[expected] = FloatArray(DIMENSIONS) { sum[it] / norm }
        return true
    }

    companion object {
        const val REPETITIONS = 5
    }
}
