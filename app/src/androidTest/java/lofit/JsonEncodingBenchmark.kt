package lofit

import android.os.Bundle
import android.util.JsonWriter
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.StringWriter
import java.io.Writer
import java.util.Locale
import kotlin.system.measureNanoTime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Run `./scripts/test-sharded.py --shards 1 --class lofit.JsonEncodingBenchmark`.
 *
 * Search shard-*.log for jsonBenchmark. Full suite runs only the equivalence checks. Time model ->
 * SQLite payload strings, excluding snapshots, SQLite and fixture setup.
 */
@RunWith(AndroidJUnit4::class)
class JsonEncodingBenchmark {

    @Test
    fun catalog() {
        benchmark(
            "catalog",
            DefaultData.exercises(),
            ::referenceExercise,
            ::encodeExercise,
            JsonFields::writeExercise,
        )
    }

    @Test
    fun workouts() {
        val workout =
            WorkoutSession(
                id = 100L,
                name = "Strength",
                startedAt = 1_750_000_000_000L,
                exercises =
                    MutableList(8) { index ->
                        WorkoutExercise(
                            id = 200L + index,
                            exerciseId = 300L + index,
                            note = "Set \"A\"\n8 × 42.5 kg",
                            sets =
                                MutableList(4) { set ->
                                    LoggedSet(
                                        id = 400L + index * 4 + set,
                                        type = SetType.NORMAL,
                                        weightKg = 42.5 + index,
                                        reps = 8,
                                        completedAt =
                                            1_750_000_000_000L + (index * 4 + set + 1) * 90_000L,
                                    )
                                },
                        )
                    },
            )
        benchmark(
            "workout",
            listOf(workout),
            ::referenceWorkout,
            { encodeWorkout(it) },
            JsonFields::writeWorkout,
        )
        val large = workout.copy(note = "Long note\n".repeat(12_800))
        benchmark(
            "large",
            listOf(large),
            ::referenceWorkout,
            { encodeWorkout(it) },
            JsonFields::writeWorkout,
        )
    }

    @Test
    fun arrayEscapesAndReusesStorage() {
        val array = ArrayJson(1)
        val controls = CharArray(32) { it.toChar() }.concatToString()
        for (text in listOf(controls, "\"\\/\u2028\u2029 × 🏋", "plain", "")) {
            val storage = StringWriter()
            JsonWriter(storage).use { it.beginObject().name(text).value(text).endObject() }
            array.reset()
            array.beginObject()
            array.field(text, text)
            array.endObject()
            assertEquals(storage.toString(), array.result())
        }
    }

    private fun <T> benchmark(
        label: String,
        rows: List<T>,
        reference: (T) -> JSONObject,
        production: (T) -> String,
        write: JsonFields.(T) -> Unit,
    ) {
        val expected = rows.map { reference(it).toString() }
        val fit = expected.maxOf { it.length }
        val small = StringWriter(64)
        val sized = StringWriter(fit)
        val buffered = StringWriter(fit)
        val output = buffered.buffered()
        val unsyncSmall = UnsynchronizedWriter(64)
        val unsyncSized = UnsynchronizedWriter(fit)
        val arraySmall = ArrayJson(64)
        val arraySized = ArrayJson(fit)

        fun encode(row: T, storage: ArrayJson): String {
            storage.reset()
            storage.write(row)
            return storage.result()
        }

        // Each document needs a new JsonWriter. Keep the underlying storage across rows and saves.
        fun writeAndroid(row: T, output: Writer) {
            val writer = JsonWriter(output)
            AndroidJson(writer).write(row)
            writer.flush()
        }

        fun encode(row: T, storage: StringWriter): String {
            storage.buffer.setLength(0)
            writeAndroid(row, storage)
            return storage.toString()
        }

        fun encode(row: T, storage: UnsynchronizedWriter): String {
            storage.buffer.setLength(0)
            writeAndroid(row, storage)
            return storage.buffer.toString()
        }

        val encoders =
            linkedMapOf<String, (T) -> String>(
                "JSONObject" to { reference(it).toString() },
                "JSONStringer" to production,
                "fresh64" to { encode(it, StringWriter(64)) },
                "freshFit" to { encode(it, StringWriter(fit)) },
                "reuse64" to { encode(it, small) },
                "reuseFit" to { encode(it, sized) },
                "reuseBuffered" to
                    { row ->
                        buffered.buffer.setLength(0)
                        writeAndroid(row, output)
                        buffered.toString()
                    },
                "unsyncFresh64" to { encode(it, UnsynchronizedWriter(64)) },
                "unsyncReuse64" to { encode(it, unsyncSmall) },
                "unsyncReuseFit" to { encode(it, unsyncSized) },
                "arrayFresh64" to { encode(it, ArrayJson(64)) },
                "arrayReuse64" to { encode(it, arraySmall) },
                "arrayReuseFit" to { encode(it, arraySized) },
            )
        val lengths = encoders.mapValues { (name, encoder) ->
            var length = 0
            rows.forEachIndexed { index, row ->
                // JSONStringer should match the stored text exactly. Other writers can differ
                // in slash escaping, so normalize their output outside the timed loop.
                val json = encoder(row)
                assertEquals(
                    "$label $name row $index",
                    expected[index],
                    if (name == "JSONStringer") json else JSONObject(json).toString(),
                )
                length += json.length
            }
            length
        }
        val arrayGrown = arraySmall.capacity
        assertTrue(arrayGrown > 64)
        assertEquals(fit, arraySized.capacity)
        val grown = small.buffer.capacity()
        val unsyncGrown = unsyncSmall.buffer.capacity()
        assertTrue(grown > 64)
        assertTrue(unsyncGrown > 64)
        assertEquals(fit, sized.buffer.capacity())
        assertEquals(fit, unsyncSized.buffer.capacity())
        if (InstrumentationRegistry.getArguments().getString("class") != javaClass.name) return

        val chars = expected.sumOf { it.length }
        val batches = maxOf(1, 150_000 / chars)
        val order = encoders.keys.toList()
        val warmup = 2 * order.size
        val rounds = 5 * order.size
        val samples = encoders.mapValues { LongArray(rounds) }
        // Rotate the starting encoder so every variant gets each position equally often.
        repeat(warmup + rounds) { round ->
            for (position in order.indices) {
                val name = order[(position + round) % order.size]
                val encoder = encoders.getValue(name)
                var length = 0
                val elapsed = measureNanoTime {
                    repeat(batches) {
                        for (row in rows) length += encoder(row).length
                    }
                }
                assertEquals(lengths.getValue(name) * batches, length)
                if (round >= warmup) samples.getValue(name)[round - warmup] = elapsed / batches
            }
        }
        assertEquals(arrayGrown, arraySmall.capacity)
        assertEquals(grown, small.buffer.capacity())
        assertEquals(unsyncGrown, unsyncSmall.buffer.capacity())
        val timings =
            samples.entries.joinToString(" ") { (name, times) ->
                times.sort()
                val medianMs = (times[(rounds - 1) / 2] + times[rounds / 2]) / 2_000_000.0
                String.format(Locale.ROOT, "%s=%.3f", name, medianMs)
            }
        val report =
            "$label rows=${rows.size} chars=$chars fit=$fit grown=$grown unsyncGrown=$unsyncGrown arrayGrown=$arrayGrown medianMs $timings"
        InstrumentationRegistry.getInstrumentation()
            .sendStatus(2, Bundle().apply { putString("jsonBenchmark", report) })
    }
}

// One benchmark thread owns each buffer. Closing a document keeps the backing storage reusable.
private class UnsynchronizedWriter(capacity: Int) : Writer() {
    val buffer = StringBuilder(capacity)

    override fun write(c: Int) {
        buffer.append(c.toChar())
    }

    override fun write(str: String) {
        buffer.append(str)
    }

    override fun write(str: String, off: Int, len: Int) {
        buffer.appendRange(str, off, off + len)
    }

    override fun write(chars: CharArray, off: Int, len: Int) {
        buffer.appendRange(chars, off, off + len)
    }

    override fun flush() = Unit

    override fun close() = Unit
}

// All writers visit the same fields in the same order.
private interface JsonFields {
    fun beginObject()

    fun endObject()

    fun beginArray(name: String)

    fun endArray()

    fun field(name: String, value: String?)

    fun field(name: String, value: Number?)

    fun field(name: String, value: Long)

    fun field(name: String, value: Double)

    fun field(name: String, value: Boolean)
}

private class AndroidJson(private val writer: JsonWriter) : JsonFields {
    override fun beginObject() {
        writer.beginObject()
    }

    override fun endObject() {
        writer.endObject()
    }

    override fun beginArray(name: String) {
        writer.name(name).beginArray()
    }

    override fun endArray() {
        writer.endArray()
    }

    override fun field(name: String, value: String?) {
        writer.name(name).value(value)
    }

    override fun field(name: String, value: Number?) {
        writer.name(name).value(value)
    }

    override fun field(name: String, value: Long) {
        writer.name(name).value(value)
    }

    override fun field(name: String, value: Double) {
        writer.name(name).value(value)
    }

    override fun field(name: String, value: Boolean) {
        writer.name(name).value(value)
    }
}

private fun JsonFields.writeExercise(e: Exercise) {
    beginObject()
    field("id", e.id)
    field("name", e.name)
    field("type", e.type.name)
    field("asymmetric", e.asymmetric)
    field("primaryMuscle", e.primaryMuscle)
    field("secondaryMuscles", e.secondaryMuscles)
    field("minimumHoldSeconds", e.minimumHoldSeconds.toLong())
    field("weighted", e.weighted)
    field("cardio", e.cardio)
    field("liveMeasurement", e.supportsLiveMeasurement)
    field("custom", e.custom)
    field("imageResource", e.imageResource)
    field("imageName", e.imageName)
    field("imageFile", e.imageFile)
    endObject()
}

// Only the fields present in the free-form workout fixture. The repository checks above guard
// drift.
private fun JsonFields.writeWorkout(workout: WorkoutSession) {
    beginObject()
    field("id", workout.id)
    field("name", workout.name)
    field("note", workout.note)
    field("firstSetLoggedTime", workout.firstSetLoggedTime)
    field("lastSetLoggedTime", workout.lastSetLoggedTime)
    field("bodyWeightKg", workout.bodyWeightKg)
    field("averageHeartRateBpm", workout.averageHeartRateBpm)
    field("sourceRoutine", null as String?)
    beginArray("intervals")
    for (interval in workout.intervals) {
        beginObject()
        field("startedAt", interval.startedAt)
        field("endedAt", interval.endedAt)
        endObject()
    }
    endArray()
    field("defaultRestSeconds", workout.defaultRestSeconds.toLong())
    field("autoStartCardio", workout.autoStartCardio)
    field("voiceCommandsEnabled", workout.voiceCommandsEnabled)
    beginArray("exercises")
    for (item in workout.exercises) {
        beginObject()
        field("id", item.id)
        field("exerciseId", item.exerciseId)
        field("restSecondsOverride", item.restSecondsOverride)
        field("sourceRoutineExerciseId", item.sourceRoutineExerciseId)
        field("note", item.note)
        field("manualMeasurement", item.manualMeasurement)
        field("pauseEverySecondSet", item.pauseEverySecondSet)
        field("previousNote", item.previousNote)
        beginArray("plannedSets")
        endArray()
        beginArray("sets")
        for (set in item.sets) {
            beginObject()
            if (set.id != 0L) field("id", set.id)
            field("type", set.type.name)
            if (set.weightKg != 0.0) field("weightKg", set.weightKg)
            if (set.reps != 0) field("reps", set.reps.toLong())
            if (set.holdSeconds != 0) field("holdSeconds", set.holdSeconds.toLong())
            field("side", set.side.name)
            if (set.completedAt != 0L) field("completedAt", set.completedAt)
            set.plannedSetId?.takeIf { it != 0L }?.let { field("plannedSetId", it) }
            endObject()
        }
        endArray()
        endObject()
    }
    endArray()
    endObject()
}

// Benchmark-only JSON subset for object fields and arrays of objects. One thread owns the array.
private class ArrayJson(initialCapacity: Int) : JsonFields {
    private var buffer = CharArray(initialCapacity)
    private var size = 0
    private var comma = false
    val capacity: Int
        get() = buffer.size

    fun reset() {
        size = 0
        comma = false
    }

    fun result() = buffer.concatToString(0, size)

    private fun reserve(count: Int) {
        val needed = Math.addExact(size, count)
        if (needed > buffer.size) buffer = buffer.copyOf(maxOf(needed, buffer.size * 2))
    }

    private fun punctuation(c: Char) {
        reserve(1)
        buffer[size++] = c
    }

    private fun writeName(key: String) {
        if (comma) punctuation(',')
        quoted(key)
        punctuation(':')
        comma = true
    }

    override fun beginObject() {
        if (comma) punctuation(',')
        punctuation('{')
        comma = false
    }

    override fun endObject() {
        punctuation('}')
        comma = true
    }

    override fun beginArray(name: String) {
        writeName(name)
        punctuation('[')
        comma = false
    }

    override fun endArray() {
        punctuation(']')
        comma = true
    }

    override fun field(name: String, value: String?) {
        writeName(name)
        if (value == null) literal("null") else quoted(value)
    }

    override fun field(name: String, value: Number?) {
        require(value == null || value.toDouble().isFinite())
        writeName(name)
        literal(value.toString())
    }

    override fun field(name: String, value: Long) {
        writeName(name)
        literal(value.toString())
    }

    override fun field(name: String, value: Double) {
        require(value.isFinite())
        writeName(name)
        literal(value.toString())
    }

    override fun field(name: String, value: Boolean) {
        writeName(name)
        literal(if (value) "true" else "false")
    }

    private fun literal(text: String) {
        reserve(text.length)
        text.toCharArray(buffer, size)
        size += text.length
    }

    // Count escape expansion before reserving so long notes don't need 6x their actual size.
    private fun quoted(text: String) {
        val replacements = escapes
        var extra = 0L
        for (c in text) {
            if (c.code < replacements.size) {
                val replacement = replacements[c.code] ?: continue
                extra += replacement.length - 1
            } else if (c == '\u2028' || c == '\u2029') {
                extra += 5
            }
        }
        reserve(Math.toIntExact(text.length + extra + 2))
        val dest = buffer
        var pos = size
        dest[pos++] = '"'
        if (extra == 0L) {
            text.toCharArray(dest, pos)
            pos += text.length
        } else {
            for (c in text) {
                val replacement =
                    when {
                        c.code < replacements.size -> replacements[c.code]
                        c == '\u2028' -> "\\u2028"
                        c == '\u2029' -> "\\u2029"
                        else -> null
                    }
                if (replacement == null) {
                    dest[pos++] = c
                } else if (replacement.length == 2) {
                    dest[pos++] = '\\'
                    dest[pos++] = replacement[1]
                } else {
                    replacement.toCharArray(dest, pos)
                    pos += replacement.length
                }
            }
        }
        dest[pos++] = '"'
        size = pos
    }

    private companion object {
        val escapes =
            arrayOfNulls<String>(128).apply {
                for (i in 0..31) this[i] = "\\u" + i.toString(16).padStart(4, '0')
                this['"'.code] = "\\\""
                this['\\'.code] = "\\\\"
                this['\b'.code] = "\\b"
                this['\t'.code] = "\\t"
                this['\n'.code] = "\\n"
                this['\u000c'.code] = "\\f"
                this['\r'.code] = "\\r"
            }
    }
}

// LEGACY: Keep the old JSONObject layout for the benchmark fixtures as an independent baseline.
private fun referenceExercise(exercise: Exercise) =
    JSONObject().apply {
        put("id", exercise.id)
        put("name", exercise.name)
        put("type", exercise.type.name)
        put("asymmetric", exercise.asymmetric)
        put("primaryMuscle", exercise.primaryMuscle)
        put("secondaryMuscles", exercise.secondaryMuscles)
        put("minimumHoldSeconds", exercise.minimumHoldSeconds)
        put("weighted", exercise.weighted)
        put("cardio", exercise.cardio)
        put("liveMeasurement", exercise.supportsLiveMeasurement)
        put("custom", exercise.custom)
        put("imageResource", exercise.imageResource ?: JSONObject.NULL)
        put("imageName", exercise.imageName ?: JSONObject.NULL)
        put("imageFile", exercise.imageFile ?: JSONObject.NULL)
    }

private fun referenceWorkout(workout: WorkoutSession): JSONObject =
    JSONObject().apply {
        put("id", workout.id)
        put("name", workout.name)
        put("note", workout.note)
        put("firstSetLoggedTime", workout.firstSetLoggedTime ?: JSONObject.NULL)
        if (workout.firstSetLoggedTime != null)
            put("firstSetHoldSeconds", workout.firstSetHoldSeconds)
        put("lastSetLoggedTime", workout.lastSetLoggedTime ?: JSONObject.NULL)
        workout.startWifiName?.let { put("startWifiName", it) }
        workout.startLocation?.let {
            put("latitude", it.latitude)
            put("longitude", it.longitude)
        }
        put("bodyWeightKg", workout.bodyWeightKg?.let(::roundBodyWeight) ?: JSONObject.NULL)
        put("averageHeartRateBpm", workout.averageHeartRateBpm ?: JSONObject.NULL)
        put("sourceRoutine", JSONObject.NULL)
        put(
            "intervals",
            JSONArray().apply {
                workout.intervals.forEach { interval ->
                    put(
                        JSONObject().apply {
                            put("startedAt", interval.startedAt)
                            put("endedAt", interval.endedAt ?: JSONObject.NULL)
                        }
                    )
                }
            },
        )
        put("defaultRestSeconds", workout.defaultRestSeconds)
        put("autoStartCardio", workout.autoStartCardio)
        put("voiceCommandsEnabled", workout.voiceCommandsEnabled)
        put(
            "exercises",
            JSONArray().apply {
                workout.exercises.forEach { item ->
                    put(
                        JSONObject().apply {
                            put("id", item.id)
                            put("exerciseId", item.exerciseId)
                            put(
                                "restSecondsOverride",
                                item.restSecondsOverride ?: JSONObject.NULL,
                            )
                            put(
                                "sourceRoutineExerciseId",
                                item.sourceRoutineExerciseId ?: JSONObject.NULL,
                            )
                            put("note", item.note)
                            if (item.noteCarriedForward) put("noteCarriedForward", true)
                            put("tag", item.tag)
                            put("manualMeasurement", item.manualMeasurement)
                            put("pauseEverySecondSet", item.pauseEverySecondSet)
                            put("previousNote", item.previousNote)
                            put("plannedSets", JSONArray())
                            put(
                                "sets",
                                JSONArray().apply {
                                    item.sets.forEach { set ->
                                        put(referenceLoggedSet(set))
                                    }
                                },
                            )
                        }
                    )
                }
            },
        )
    }

private fun referenceLoggedSet(set: LoggedSet) =
    JSONObject().apply {
        if (set.id != 0L) put("id", set.id)
        put("type", set.type.name)
        if (set.weightKg != 0.0) put("weightKg", set.weightKg)
        if (set.reps != 0) put("reps", set.reps)
        if (set.holdSeconds != 0) put("holdSeconds", set.holdSeconds)
        put("side", set.side.name)
        if (set.completedAt != 0L) put("completedAt", set.completedAt)
        set.plannedSetId?.takeIf { it != 0L }?.let { put("plannedSetId", it) }
    }
