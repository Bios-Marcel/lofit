package lofit

import kotlin.math.abs

/** Operations on the label crop, in packed ARGB. */
internal object NutritionLabelImage {
    private fun luma(rgb: Int): Int =
        (77 * ((rgb ushr 16) and 255) + 150 * ((rgb ushr 8) and 255) + 29 * (rgb and 255)) shr 8

    // A lowercase g starts lower than a digit and extends below the digits' baseline.
    // Measure both edges from the ink because OCR boxes often span the entire line.
    fun strokeRows(pixels: IntArray, width: Int): IntRange? {
        val contrast =
            IntArray(pixels.size / width) { y ->
                var dark = 255
                var light = 0
                for (x in 0 until width) {
                    val value = luma(pixels[y * width + x])
                    dark = minOf(dark, value)
                    light = maxOf(light, value)
                }
                light - dark
            }
        val peak = contrast.maxOrNull() ?: return null
        if (peak < 24) return null
        val threshold = peak * 2 / 5
        val top = contrast.indexOfFirst { it >= threshold }
        val bottom = contrast.indexOfLast { it >= threshold }
        return (top..bottom).takeIf { bottom - top >= contrast.size / 3 }
    }

    fun isLowercaseGram(digit: IntRange, suffix: IntRange): Boolean {
        val shift = maxOf(2.0, (digit.last - digit.first) * 0.12)
        return suffix.first - digit.first >= shift && suffix.last - digit.last >= shift
    }

    // Strong edges across printed strokes. Ignore small differences from low-light sensor noise.
    fun sharpness(pixels: IntArray, width: Int): Long {
        var score = 0L
        for (i in width until pixels.size - width) {
            if (i % width == 0 || i % width == width - 1) continue
            val dx = abs(luma(pixels[i + 1]) - luma(pixels[i - 1]))
            val dy = abs(luma(pixels[i + width]) - luma(pixels[i - width]))
            val edge = (maxOf(dx, dy) - 16).coerceAtLeast(0)
            score += edge * edge
        }
        return score
    }

    /** Remove slow lighting changes with a sliding local mean, then sharpen small strokes. */
    fun enhance(pixels: IntArray, width: Int, highContrast: Boolean) {
        val height = pixels.size / width
        val gray = ByteArray(pixels.size) { luma(pixels[it]).toByte() }
        fun light(index: Int) = gray[index].toInt() and 255

        val radius = (maxOf(width, height) / 45).coerceAtLeast(8)
        val columns = IntArray(width)
        fun addRow(y: Int, sign: Int) {
            val start = y * width
            for (x in 0 until width) columns[x] += sign * light(start + x)
        }
        for (y in 0 until minOf(radius, height)) addRow(y, 1)
        var polarity = 0L
        for (y in 0 until height) {
            if (y > radius) addRow(y - radius - 1, -1)
            if (y + radius < height) addRow(y + radius, 1)
            val rows = minOf(height, y + radius + 1) - maxOf(0, y - radius)
            var sum = 0
            for (x in 0 until minOf(radius, width)) sum += columns[x]
            for (x in 0 until width) {
                if (x > radius) sum -= columns[x - radius - 1]
                if (x + radius < width) sum += columns[x + radius]
                val count = rows * (minOf(width, x + radius + 1) - maxOf(0, x - radius))
                val i = y * width + x
                val center = light(i)
                val difference = center - (sum + count / 2) / count
                // Ink occupies less area than the background and has the larger deviations.
                polarity += difference * abs(difference)
                val detail =
                    if (x >= 2 && x + 2 < width && y >= 2 && y + 2 < height)
                        center -
                            (light(i - 2) +
                                light(i + 2) +
                                light(i - 2 * width) +
                                light(i + 2 * width)) / 4
                    else 0
                pixels[i] = difference + detail / 2
            }
        }
        val gain = if (highContrast) 9 else 3
        for (i in pixels.indices) {
            val ink = if (polarity > 0) pixels[i] else -pixels[i]
            val tone = (255 - gain * (ink - 4)).coerceIn(0, 255)
            pixels[i] = 0xff000000.toInt() or (tone * 0x010101)
        }
    }

    // Stronger sharpening for defocused text, retaining the background tone.
    fun sharpen(pixels: IntArray, width: Int) {
        val green = ByteArray(pixels.size) { (pixels[it] ushr 8).toByte() }
        fun light(index: Int) = green[index].toInt() and 255
        val radius = 3
        val offset = radius * width
        for (i in offset until pixels.size - offset) {
            if (i % width !in radius until width - radius) continue
            val center = light(i)
            val surrounding =
                (light(i - radius) + light(i + radius) + light(i - offset) + light(i + offset)) / 4
            val tone = (center + 2 * (center - surrounding)).coerceIn(0, 255)
            pixels[i] = 0xff000000.toInt() or (tone * 0x010101)
        }
    }
}
