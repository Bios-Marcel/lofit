package lofit

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.tensorflow.lite.Interpreter

/** Single-threaded MoveNet inference for the visible photo area. */
internal class PhotoPoseDetector(assets: AssetManager) : AutoCloseable {
    private companion object {
        const val SIZE = 192
        const val PHOTO_WIDTH = SIZE * 3 / 4
        const val PADDING = (SIZE - PHOTO_WIDTH) / 2
    }

    private val interpreter =
        assets.open("pose/lightning.tflite").use { stream ->
            val bytes = stream.readBytes()
            val model = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
            model.put(bytes).rewind()
            Interpreter(model, Interpreter.Options().setNumThreads(2))
        }
    private val input = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(input)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pixels = IntArray(SIZE * SIZE)
    private val rgb = ByteBuffer.allocateDirect(pixels.size * 3)
    private val output = Array(1) { Array(1) { Array(17) { FloatArray(3) } } }

    fun detect(
        bitmap: Bitmap,
        pose: PhotoPose,
        crop: Rect = Rect(0, 0, bitmap.width, bitmap.height),
        rotation: Int = 0,
        mirror: Boolean = false,
    ): BodyFrame? {
        // Center-crop like the preview/overlay, then pad the sides for MoveNet's square input.
        val sideways = rotation % 180 != 0
        val width = if (sideways) crop.height() else crop.width()
        val height = if (sideways) crop.width() else crop.height()
        val scale = maxOf(PHOTO_WIDTH.toFloat() / width, SIZE.toFloat() / height)
        input.eraseColor(Color.BLACK)
        canvas.save()
        canvas.clipRect(PADDING, 0, SIZE - PADDING, SIZE)
        canvas.translate(SIZE / 2f, SIZE / 2f)
        canvas.scale(if (mirror) -scale else scale, scale)
        canvas.rotate(rotation.toFloat())
        canvas.drawBitmap(bitmap, -crop.exactCenterX(), -crop.exactCenterY(), paint)
        canvas.restore()

        input.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        rgb.rewind()
        for (color in pixels) {
            rgb.put((color shr 16).toByte())
            rgb.put((color shr 8).toByte())
            rgb.put(color.toByte())
        }
        rgb.rewind()
        interpreter.run(rgb, output)

        fun point(index: Int, minScore: Float = .3f): BodyPoint? {
            val (y, paddedX, score) = output[0][0][index]
            val x = (paddedX * SIZE - PADDING) / PHOTO_WIDTH
            if (score < minScore || x !in 0f..1f || y !in 0f..1f) return null
            return BodyPoint(x, y)
        }

        // A side view can hide every joint on the far side.
        fun center(left: BodyPoint?, right: BodyPoint?): BodyPoint? {
            if (left == null || right == null)
                return if (pose == PhotoPose.SIDE) left ?: right else null
            return BodyPoint((left.x + right.x) / 2, (left.y + right.y) / 2)
        }

        val left = point(5)
        val right = point(6)
        val shoulders = center(left, right) ?: return null
        val hips = center(point(11, .4f), point(12, .4f))
        val nose = point(0)
        // A cropped profile can hide the far shoulder. Don't match on a single point.
        if ((left == null || right == null) && hips == null && nose == null) return null
        return BodyFrame(
            shoulders = shoulders,
            hips = hips,
            shoulderSpan = if (left != null && right != null) left.x - right.x else 0f,
            noseOffset = nose?.let { it.x - shoulders.x },
            earHeight =
                if (pose == PhotoPose.SIDE)
                    center(point(3, .45f), point(4, .45f))
                        ?.let { shoulders.y - it.y }
                        ?.takeIf { it > .05f }
                else null,
        )
    }

    override fun close() = interpreter.close()
}
