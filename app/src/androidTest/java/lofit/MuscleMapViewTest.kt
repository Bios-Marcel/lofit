package lofit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MuscleMapViewTest {
    @Test
    fun selectionSeparatesSelectedAvailableAndUnavailableMuscles() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val view =
                MuscleMapView(
                    context,
                    MuscleMapSide.FRONT,
                    BiologicalGender.MALE,
                    setOf("Chest", "Core"),
                ) {}
            view.layout(0, 0, 724, 1295)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            fun paint(selected: Set<String>) {
                bitmap.eraseColor(Color.TRANSPARENT)
                view.bindSelection(selected)
                view.draw(canvas)
            }
            val available = ContextCompat.getColor(context, R.color.sage)
            val selected = ContextCompat.getColor(context, R.color.coral)
            paint(setOf("Chest"))
            assertEquals(selected, bitmap.getPixel(310, 375 - 80))
            assertEquals(available, bitmap.getPixel(331, 516 - 80))
            val unavailable = bitmap.getPixel(205, 442 - 80)
            assertTrue(abs(Color.red(unavailable) - Color.green(unavailable)) <= 3)
            assertTrue(Color.green(unavailable) < Color.green(available))
            paint(setOf("Core"))
            assertEquals(available, bitmap.getPixel(310, 375 - 80))
            assertEquals(selected, bitmap.getPixel(331, 516 - 80))
            assertEquals(unavailable, bitmap.getPixel(205, 442 - 80))
            bitmap.recycle()
        }
    }

    @Test
    fun bothBodyModelsAndSidesRenderDistinctSetLevelsAndCapSecondaryColor() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            BiologicalGender.entries.forEach { gender ->
                MuscleMapSide.entries.forEach { side ->
                    val group = if (side == MuscleMapSide.FRONT) "Chest" else "Triceps"
                    val offSideGroup = if (side == MuscleMapSide.FRONT) "Lats" else "Chest"
                    fun render(sets: Int, secondary: Boolean = false): Bitmap {
                        val exercise =
                            Exercise(
                                id = catalogId("test"),
                                name = "Test",
                                type = ExerciseType.REPETITIONS,
                                asymmetric = false,
                                primaryMuscle = if (secondary) offSideGroup else group,
                                secondaryMuscles = if (secondary) group else "",
                            )
                        val view =
                            MuscleMapView(
                                instrumentation.targetContext,
                                side,
                                MuscleWorkload(listOf(exercise to sets.toDouble())),
                                gender,
                            )
                        view.measure(
                            View.MeasureSpec.makeMeasureSpec(296, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(528, View.MeasureSpec.EXACTLY),
                        )
                        view.layout(0, 0, 296, 528)
                        return Bitmap.createBitmap(296, 528, Bitmap.Config.ARGB_8888).also {
                            view.draw(Canvas(it))
                        }
                    }
                    val levels = (0..8).map { render(it) }
                    levels.zipWithNext().forEach { (before, after) ->
                        assertFalse("$gender $side must show each set level", before.sameAs(after))
                    }
                    val secondaryAtCap = render(8, secondary = true)
                    val secondaryAboveCap = render(80, secondary = true)
                    val quarterPrimary = render(2)
                    val abovePrimaryCap = render(80)
                    assertTrue(
                        "Secondary color stops at 25%",
                        secondaryAtCap.sameAs(secondaryAboveCap),
                    )
                    assertTrue(
                        "Secondary cap equals two primary sets",
                        secondaryAtCap.sameAs(quarterPrimary),
                    )
                    assertTrue(
                        "Primary color stops at eight sets",
                        levels.last().sameAs(abovePrimaryCap),
                    )
                    (levels + secondaryAtCap + secondaryAboveCap + quarterPrimary + abovePrimaryCap)
                        .forEach(Bitmap::recycle)
                }
            }
        }
    }
}
