package lofit

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.InputStream
import java.util.UUID

/** Workout and routine files use the same size-limited gzip format. */
object WorkoutPlanFile {
    const val EXTENSION = ".workout"
    const val MIME_TYPE = "application/vnd.lofit.workout"
    const val ROUTINE_EXTENSION = ".routine"
    const val ROUTINE_MIME_TYPE = "application/vnd.lofit.routine"

    fun encode(workout: WorkoutSession, catalog: List<Exercise>): ByteArray =
        SharedWorkoutPlan.compressForTransfer(SharedWorkoutPlan.encode(workout, catalog))

    fun encode(routine: Routine, catalog: List<Exercise>): ByteArray =
        SharedWorkoutPlan.compressForTransfer(SharedWorkoutPlan.encode(routine, catalog))

    internal class Preview(val bytes: ByteArray) {
        val plan = SharedWorkoutPlan.decodeTransfer(bytes)
    }

    internal fun readPreview(input: InputStream) =
        Preview(input.readNBytes(SharedWorkoutPlan.MAX_TRANSFER_BYTES + 1))

    fun decode(input: InputStream): SharedWorkoutPlan = readPreview(input).plan

    fun shareIntent(context: Context, workout: WorkoutSession, catalog: List<Exercise>): Intent =
        shareIntent(context, workout.name, EXTENSION, MIME_TYPE, encode(workout, catalog))

    fun shareIntent(context: Context, routine: Routine, catalog: List<Exercise>): Intent =
        shareIntent(
            context,
            routine.name,
            ROUTINE_EXTENSION,
            ROUTINE_MIME_TYPE,
            encode(routine, catalog),
        )

    private fun shareIntent(
        context: Context,
        title: String,
        extension: String,
        mime: String,
        bytes: ByteArray,
    ): Intent {
        val directory =
            File(context.cacheDir, "shared-workouts/${UUID.randomUUID()}").apply { mkdirs() }
        val name =
            title
                .map { if (it.isLetterOrDigit() || it in " -_") it else '_' }
                .joinToString("")
                .trim(' ', '_')
                .take(64)
                .ifBlank { extension.drop(1) }
        val file = File(directory, "$name$extension").apply { writeBytes(bytes) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.workout-files", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            clipData = ClipData.newUri(context.contentResolver, file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}

class WorkoutFileProvider : FileProvider() {
    override fun getType(uri: Uri): String? =
        when {
            uri.lastPathSegment?.endsWith(WorkoutPlanFile.ROUTINE_EXTENSION) == true ->
                WorkoutPlanFile.ROUTINE_MIME_TYPE
            uri.lastPathSegment?.endsWith(WorkoutPlanFile.EXTENSION) == true ->
                WorkoutPlanFile.MIME_TYPE
            else -> super.getType(uri)
        }
}
