package lofit

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkoutPlanFileTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val movement =
        Exercise(
            catalogId("hold"),
            "Partner hold",
            ExerciseType.TIMED,
            true,
            "Core",
            "Shoulders",
            weighted = true,
            custom = true,
        )

    private fun workout() =
        WorkoutSession(
            name = "Partner / workout",
            defaultRestSeconds = 45,
            bodyWeightKg = 80.0,
            exercises =
                mutableListOf(
                    WorkoutExercise(
                        exerciseId = movement.id,
                        restSecondsOverride = 30,
                        plannedSets =
                            MutableList(8) {
                                PlannedSet(
                                    weightKg = 2.5,
                                    holdSeconds = 45,
                                    actualHoldSeconds = 12,
                                    side = Side.LEFT,
                                )
                            },
                    )
                ),
        )

    @Test
    fun shareIntentGrantsReadAccessToNamedWorkoutAttachment() {
        val share = WorkoutPlanFile.shareIntent(context, workout(), listOf(movement))
        assertEquals(Intent.ACTION_SEND, share.action)
        assertEquals("application/vnd.lofit.workout", share.type)
        assertTrue(share.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, share.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val uri = share.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
        assertEquals("content", uri.scheme)
        assertEquals(uri, share.clipData!!.getItemAt(0).uri)
        assertEquals(WorkoutPlanFile.MIME_TYPE, context.contentResolver.getType(uri))
        context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)!!
            .use {
                assertTrue(it.moveToFirst())
                assertEquals("Partner _ workout.workout", it.getString(0))
            }
        val plan = context.contentResolver.openInputStream(uri)!!.use(WorkoutPlanFile::decode)
        assertEquals(workout().name, plan.routine.name)
        assertEquals(45, plan.routine.defaultRestSeconds)
        assertEquals(movement, plan.exercises.single())
        val item = plan.routine.exercises.single()
        assertEquals(30, item.restSecondsOverride)
        assertEquals(8, item.plannedSets.size)
        assertTrue(
            item.plannedSets.all {
                it.weightKg == 2.5 &&
                    it.holdSeconds == 45 &&
                    it.side == Side.LEFT &&
                    it.actualHoldSeconds == null
            }
        )
        val again = WorkoutPlanFile.shareIntent(context, workout(), listOf(movement))
        assertNotEquals(uri, again.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
    }

    @Test
    fun shareIntentGrantsReadAccessToNamedRoutineAttachment() {
        val routine = workout().toRoutine()
        val share = WorkoutPlanFile.shareIntent(context, routine, listOf(movement))
        assertEquals(Intent.ACTION_SEND, share.action)
        assertEquals("application/vnd.lofit.routine", share.type)
        assertTrue(share.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, share.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val uri = share.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)!!
        assertEquals("Partner _ workout.routine", uri.lastPathSegment)
        assertEquals(uri, share.clipData!!.getItemAt(0).uri)
        assertEquals(share.type, context.contentResolver.getType(uri))
        val plan = context.contentResolver.openInputStream(uri)!!.use(WorkoutPlanFile::decode)
        assertTrue(plan.isRoutine)
        assertEquals(routine.name, plan.routine.name)
    }

    @Test
    fun manifestHandlesCustomMimeAndWorkoutExtensionWithOrWithoutMime() {
        fun handles(uri: String, mime: String?): Boolean {
            val intent =
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse(uri), mime)
                    .addCategory(Intent.CATEGORY_DEFAULT)
            return context.packageManager
                .queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                .any { it.activityInfo.packageName == context.packageName }
        }
        assertTrue(handles("content://test/document/opaque-id", WorkoutPlanFile.ROUTINE_MIME_TYPE))
        assertTrue(handles("content://test/document/a.b.routine", "application/octet-stream"))
        assertTrue(handles("file:///sdcard/Download/plan.routine", null))
        assertFalse(handles("content://test/document/a.routine.exe", "application/gzip"))
        assertTrue(handles("content://test/document/opaque-id", WorkoutPlanFile.MIME_TYPE))
        assertTrue(
            handles(
                "content://test/document/Download/a.b.workout",
                "application/octet-stream",
            )
        )
        assertTrue(handles("content://test/document/workout.workout", "application/gzip"))
        assertTrue(handles("file:///sdcard/Download/workout.workout", null))
        assertTrue(handles("file:///sdcard/Download/workout.workout", "application/octet-stream"))
        assertFalse(handles("content://test/document/opaque-id", "application/vnd.other.workout"))
        assertFalse(handles("file:///sdcard/Download/old.lofit", null))
        assertFalse(handles("content://test/old.lofit", "application/gzip"))
        assertFalse(handles("content://test/document/workout.json", "application/json"))
        assertFalse(handles("content://test/document/workout.zip", "application/octet-stream"))
        assertFalse(
            handles("content://test/document/workout.workout.exe", "application/octet-stream")
        )
    }
}
