package lofit

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.camera.core.TorchState
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt

internal class IngredientCameraActivity : CameraActivity() {
    companion object {
        const val OUTPUT_PATH = "outputPath"
        const val SCAN_LABEL = "scanLabel"
        const val LABEL_FRAME = "labelFrame"
    }

    private lateinit var output: File
    private var guide: NutritionLabelGuide? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra(OUTPUT_PATH)
        if (path == null) {
            finish()
            return
        }
        output = File(path)
        val scanLabel = intent.getBooleanExtra(SCAN_LABEL, false)
        if (scanLabel && requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        val wideScan =
            scanLabel && resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        val frame = FrameLayout(this).apply { addView(preview, FrameLayout.LayoutParams(-1, -1)) }
        if (scanLabel) {
            torch =
                ui.smallButton("Light on") {
                        val camera = controller ?: return@smallButton
                        camera.enableTorch(camera.torchState.value != TorchState.ON)
                    }
                    .apply { visibility = View.GONE }
            guide =
                NutritionLabelGuide(this, wideScan).also {
                    frame.addView(it, FrameLayout.LayoutParams(-1, -1))
                }
        }
        val instruction =
            if (scanLabel) {
                ui.metaText("Fit the table and headings in the box. Tap to focus.")
            } else null
        val layout =
            LinearLayout(this).apply {
                setBackgroundColor(ui.color(R.color.charcoal))
                if (wideScan) {
                    orientation = LinearLayout.HORIZONTAL
                    addView(frame, LinearLayout.LayoutParams(0, -1, 1f))
                    val controls =
                        LinearLayout(this@IngredientCameraActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(ui.dp(12), 0, ui.dp(12), 0)
                            instruction?.let { addView(it, ui.foodSpacing()) }
                            addView(shutter, ui.foodSpacing())
                            torch?.let { addView(it, ui.foodSpacing()) }
                            addView(switchCamera, ui.foodSpacing())
                        }
                    addView(controls, LinearLayout.LayoutParams(ui.dp(144), -1))
                } else {
                    orientation = LinearLayout.VERTICAL
                    addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
                    instruction?.let {
                        it.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), 0)
                        addView(it)
                    }
                    torch?.let { addView(it, ui.foodSpacing()) }
                    addView(ui.horizontalActions(switchCamera, shutter))
                }
            }
        installCamera(layout, savedInstanceState)
    }

    override fun takePhoto() {
        val framing = guide?.framing()
        setBusy(true, if (framing == null) "Taking photo…" else "Hold still…")

        fun complete(file: File?) {
            if (isFinishing || isDestroyed) {
                file?.delete()
                return
            }
            if (file != null && file.renameTo(output)) {
                setResult(RESULT_OK, Intent().putExtra(LABEL_FRAME, framing))
                finish()
                return
            }
            file?.delete()
            setBusy(false)
            Toast.makeText(this, "Could not take photo", Toast.LENGTH_SHORT).show()
        }

        capture(output.parentFile) { first ->
            if (first == null || framing == null || isFinishing || isDestroyed) {
                complete(first)
            } else {
                capture(output.parentFile) { second ->
                    if (second == null) complete(first)
                    else
                        thread(name = "label-focus") {
                            val winner =
                                if (sharpness(second, framing) > sharpness(first, framing)) {
                                    first.delete()
                                    second
                                } else {
                                    second.delete()
                                    first
                                }
                            runOnUiThread { complete(winner) }
                        }
                }
            }
        }
    }

    private fun sharpness(file: File, framing: Bundle): Long = runCatching {
        val bitmap =
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val size = info.size
                val scale = minOf(1f, 1600f / maxOf(size.width, size.height))
                val width = (size.width * scale).roundToInt()
                val height = (size.height * scale).roundToInt()
                decoder.setTargetSize(width, height)
                decoder.setCrop(framing.labelFrameRegion(width, height))
            }
        try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            NutritionLabelImage.sharpness(pixels, bitmap.width)
        } finally {
            bitmap.recycle()
        }
    }
        .getOrDefault(-1L)
}

internal fun Bundle.labelFrameRegion(width: Int, height: Int): Rect? {
    val frame = getParcelable("fraction", RectF::class.java) ?: return null
    val previewAspect = getFloat("previewAspect")
    val photoAspect = width.toFloat() / height
    // A quarter turn in the JPEG metadata swaps the axes of the centered guide.
    val crop =
        if (abs(1f / photoAspect - previewAspect) < abs(photoAspect - previewAspect))
            RectF(frame.top, frame.left, frame.bottom, frame.right)
        else frame
    return Rect(
        (crop.left * width).roundToInt(),
        (crop.top * height).roundToInt(),
        (crop.right * width).roundToInt(),
        (crop.bottom * height).roundToInt(),
    )
}

private class NutritionLabelGuide(context: Context, private val landscape: Boolean) :
    View(context) {
    private val outline =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2 * resources.displayMetrics.density
            color = Color.WHITE
        }
    private val frame = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val aspect = if (landscape) 3f / 2 else 4f / 3
        val heightLimit = if (landscape) 0.88f else 0.80f
        val width = minOf(w * 0.90f, h * heightLimit * aspect)
        val height = width / aspect
        frame.set((w - width) / 2, (h - height) / 2, (w + width) / 2, (h + height) / 2)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.clipOutRect(frame)
        canvas.drawColor(0x80000000.toInt())
        canvas.restore()
        canvas.drawRect(frame, outline)
    }

    fun framing() =
        Bundle().apply {
            putParcelable(
                "fraction",
                RectF(
                    frame.left / width,
                    frame.top / height,
                    frame.right / width,
                    frame.bottom / height,
                ),
            )
            putFloat("previewAspect", width.toFloat() / height)
        }
}
