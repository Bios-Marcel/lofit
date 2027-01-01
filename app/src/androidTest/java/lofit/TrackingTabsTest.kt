package lofit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.ContextThemeWrapper
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrackingTabsTest {
    @Test
    fun heldHighlightStaysInsideSelectedTabCorners() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Lofit)
            val ui = LofitViews(context, ExercisePictures(context)) { BiologicalGender.MALE }
            val tabs = ui.tabs(listOf("Photos", "Circumference", "Health"), 0) {}
            val width = ui.dp(360)
            val height = ui.dp(48)
            tabs.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            tabs.layout(0, 0, width, height)
            val tab = checkNotNull(tabs.getTabAt(1)).view
            fun render(drawable: Drawable): Bitmap {
                val bitmap = Bitmap.createBitmap(tab.width, tab.height, Bitmap.Config.ARGB_8888)
                drawable.setBounds(0, 0, tab.width, tab.height)
                drawable.draw(Canvas(bitmap))
                return bitmap
            }
            val selected = render(checkNotNull(tabs.tabSelectedIndicator))
            val foreground = checkNotNull(tab.foreground)
            tab.isPressed = true
            val held = render(foreground)
            assertTrue(Color.alpha(held.getPixel(tab.width / 2, tab.height / 2)) > 0)
            for (y in 0 until tab.height) {
                for (x in 0 until tab.width) {
                    val alpha = Color.alpha(selected.getPixel(x, y))
                    val pressed = Color.alpha(held.getPixel(x, y))
                    if (alpha == 0) assertEquals(0, pressed)
                    if (alpha == 255) assertTrue(pressed > 0)
                }
            }
        }
    }
}
