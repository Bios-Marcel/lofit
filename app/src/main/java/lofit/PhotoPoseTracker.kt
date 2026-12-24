package lofit

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import java.util.concurrent.Executors

/** CameraX delivers on main. Serialize model setup, inference and release off the UI thread. */
internal class PhotoPoseTracker(private val context: Context, private val pose: PhotoPose) :
    AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor()
    private var detector: PhotoPoseDetector? = null
    private var lastFrame = 0L

    fun prepare(overlay: Bitmap?, done: (Result<BodyFrame?>) -> Unit) {
        worker.execute {
            val result = runCatching {
                val model = PhotoPoseDetector(context.assets)
                detector = model
                overlay?.let { model.detect(it, pose) }?.takeIf { it.usableFor(pose) }
            }
            context.mainExecutor.execute { done(result) }
        }
    }

    fun analyze(image: ImageProxy, mirror: Boolean, done: (Result<BodyFrame?>) -> Unit) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastFrame < 125) return image.close()
        lastFrame = now
        worker.execute {
            val result = runCatching {
                image.use {
                    val bitmap = it.toBitmap()
                    try {
                        checkNotNull(detector)
                            .detect(bitmap, pose, it.cropRect, it.imageInfo.rotationDegrees, mirror)
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
            context.mainExecutor.execute { done(result) }
        }
    }

    override fun close() {
        worker.execute { detector?.close() }
        worker.shutdown()
    }
}
