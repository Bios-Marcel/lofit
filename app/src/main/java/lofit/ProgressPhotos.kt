package lofit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.io.File
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

internal enum class PhotoPose(val label: String) {
    FRONT("Front"),
    SIDE("Side"),
    BACK("Back"),
}

internal data class PhoneAngle(val tilt: Int, val roll: Int) {
    companion object {
        fun fromGravity(x: Float, y: Float, z: Float): PhoneAngle {
            fun degrees(value: Float) = Math.toDegrees(value.toDouble()).roundToInt()
            return PhoneAngle(degrees(atan2(z, hypot(x, y))), degrees(atan2(x, y)))
        }
    }
}

internal data class ProgressPhoto(
    val file: File,
    val time: Long,
    val frontCamera: Boolean,
    val angle: PhoneAngle?,
) {
    // ImageDecoder applies CameraX's EXIF orientation, including selfie mirroring.
    fun decode(maxHeight: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val size = info.size
            val scale = minOf(1f, maxHeight.toFloat() / size.height)
            decoder.setTargetSize(
                (size.width * scale).roundToInt(),
                (size.height * scale).roundToInt(),
            )
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
}

internal class ProgressPhotos(context: Context, pose: PhotoPose) {
    private val directory = File(context.noBackupFilesDir, "progress-photos/${pose.name}")

    // Keep each capture and its alignment data together in a single atomic rename.
    fun save(
        source: File,
        frontCamera: Boolean,
        angle: PhoneAngle?,
        time: Long = System.currentTimeMillis(),
    ): Boolean {
        directory.mkdirs()
        val lens = if (frontCamera) "front" else "rear"
        val angles = if (angle == null) "" else "_${angle.tilt}_${angle.roll}"
        val target = File(directory, "${time}_$lens$angles.jpg")
        return !target.exists() && source.renameTo(target)
    }

    fun list(): List<ProgressPhoto> =
        directory
            .listFiles()
            .orEmpty()
            .mapNotNull { file ->
                if (file.extension != "jpg") return@mapNotNull null
                val parts = file.nameWithoutExtension.split('_')
                if (parts.size != 2 && parts.size != 4) return@mapNotNull null
                val time = parts[0].toLongOrNull() ?: return@mapNotNull null
                val tilt = parts.getOrNull(2)?.toIntOrNull()
                val roll = parts.getOrNull(3)?.toIntOrNull()
                val angle = if (tilt != null && roll != null) PhoneAngle(tilt, roll) else null
                ProgressPhoto(file, time, parts[1] == "front", angle)
            }
            .sortedBy { it.time }
}
