package lofit

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NutritionLabelScanTest {
    @Test
    fun distinguishesAttachedGramFromDecimalNineInCondensedPrint() {
        val bitmap = Bitmap.createBitmap(800, 800, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.rgb(205, 185, 160))
            val canvas = Canvas(bitmap)
            val paint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = 48f
                    typeface = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
                    maskFilter = BlurMaskFilter(1.2f, BlurMaskFilter.Blur.NORMAL)
                }
            listOf(
                    "pro" to "100 g",
                    "Fett" to "30,6g",
                    "Kohlenhydrate" to "4,2g",
                    "Zucker" to "0,6g",
                    "Ballaststoffe" to "29,9g",
                    "Eiweiß" to "23,8g",
                    "Salz" to "<0,01g",
                )
                .forEachIndexed { index, (name, value) ->
                    val y = 60f + 76f * index
                    canvas.drawText(name, 30f, y, paint)
                    canvas.drawText(value, 550f, y, paint)
                }
            val label = NutritionLabelScanner.scan(bitmap)
            assertEquals(4.2, label.amounts[FoodMetric.CARBS])
            assertEquals(29.9, label.amounts[FoodMetric.FIBER])
            assertEquals(NutrientLimit("<", 0.01), label.limits[FoodMetric.SALT])
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun readsSoftFocusGermanLabelInPartialShadow() {
        val bitmap = Bitmap.createBitmap(1000, 620, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader =
                LinearGradient(
                    0f,
                    0f,
                    1000f,
                    0f,
                    Color.rgb(170, 170, 170),
                    Color.rgb(65, 65, 65),
                    Shader.TileMode.CLAMP,
                )
            canvas.drawPaint(paint)
            paint.shader = null
            paint.color = Color.rgb(18, 18, 18)
            paint.typeface = Typeface.MONOSPACE
            paint.textSize = 46f
            paint.maskFilter = BlurMaskFilter(2f, BlurMaskFilter.Blur.NORMAL)
            canvas.drawText("Nährwerte", 50f, 70f, paint)
            canvas.drawText("pro 100 g", 650f, 70f, paint)
            listOf(
                    "Energie" to "178 kcal",
                    "Fett" to "6 g",
                    "Kohlenhydrate" to "21 g",
                    "davon Zucker" to "19 g",
                    "Ballaststoffe" to "4 g",
                    "Eiweiß" to "8 g",
                    "Salz" to "0,8 g",
                )
                .forEachIndexed { index, (label, amount) ->
                    val y = 140f + index * 70f
                    canvas.drawText(label, 50f, y, paint)
                    canvas.drawText(amount, 650f, y, paint)
                }

            val result = NutritionLabelScanner.scan(bitmap)
            assertFalse(result.basisUnconfirmed)
            assertEquals(
                mapOf(
                    FoodMetric.CALORIES to 178.0,
                    FoodMetric.FAT to 6.0,
                    FoodMetric.CARBS to 21.0,
                    FoodMetric.SUGAR to 19.0,
                    FoodMetric.FIBER to 4.0,
                    FoodMetric.PROTEIN to 8.0,
                    FoodMetric.SALT to 0.8,
                ),
                result.amounts,
            )
        } finally {
            bitmap.recycle()
        }
    }
}
