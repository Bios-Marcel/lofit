package lofit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NutritionLabelImageTest {
    private val width = 240

    private fun gray(value: Int) = 0xff000000.toInt() or (value * 0x010101)

    // Vertical strokes under a lighting gradient. Simulate defocus by softening both edges.
    private fun strokes(blur: Boolean, inverted: Boolean = false) =
        IntArray(width * 60) { index ->
            val x = index % width
            val paper = 55 + x * 2 / 3
            val ink =
                when (x % 24) {
                    11,
                    12 -> if (blur) 28 else 40
                    10,
                    13 -> if (blur) 16 else 0
                    9,
                    14 -> if (blur) 6 else 0
                    else -> 0
                }
            gray(if (inverted) 255 - paper + ink else paper - ink)
        }

    @Test
    fun lowercaseGramStartsAndEndsLowerThanThePrecedingDigit() {
        fun strokes(rows: IntRange) =
            NutritionLabelImage.strokeRows(
                IntArray(20 * 48) { i -> gray(if (i % 20 in 3..12 && i / 20 in rows) 38 else 180) },
                20,
            )
        val digit = requireNotNull(strokes(2..36))
        assertTrue(NutritionLabelImage.isLowercaseGram(digit, requireNotNull(strokes(10..45))))
        assertTrue(!NutritionLabelImage.isLowercaseGram(digit, requireNotNull(strokes(3..37))))
        assertTrue(!NutritionLabelImage.isLowercaseGram(digit, requireNotNull(strokes(2..45))))
        assertEquals(null, strokes(IntRange.EMPTY))
    }

    @Test
    fun picksSharperStrokesOverBlurAndSmallNoise() {
        val sharp = NutritionLabelImage.sharpness(strokes(false), width)
        val blurred = NutritionLabelImage.sharpness(strokes(true), width)
        assertTrue(sharp > blurred)
        assertTrue(blurred > 0)
        val noise = IntArray(width * 60) { gray(55 + it % 12) }
        assertEquals(0L, NutritionLabelImage.sharpness(noise, width))
    }

    @Test
    fun sharpensBlurredStrokesOnBothSidesOfAShadowAndHandlesReversePrint() {
        for (inverted in listOf(false, true)) {
            for (highContrast in listOf(false, true)) {
                val pixels = strokes(blur = true, inverted)
                NutritionLabelImage.enhance(pixels, width, highContrast)
                for (x in listOf(35, 203)) {
                    val index = width * 30 + x
                    val paper = pixels[index - 8] and 255
                    val ink = pixels[index] and 255
                    assertTrue(paper >= 245)
                    assertTrue(paper - ink >= if (highContrast) 195 else 65)
                }
            }
        }
    }

    @Test
    fun uniformCropsStayBlankEvenWhenSmallerThanTheWindow() {
        for (w in listOf(1, 4, 17, 200)) {
            val pixels = IntArray(w * 5) { gray(42) }
            NutritionLabelImage.enhance(pixels, w, true)
            assertTrue(pixels.all { it == gray(255) })
        }
    }
}
