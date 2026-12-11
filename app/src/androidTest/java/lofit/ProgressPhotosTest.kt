package lofit

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.widget.ImageView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProgressPhotosTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val directory = File(context.noBackupFilesDir, "progress-photos")
    private val saved = File(context.noBackupFilesDir, "progress-photos-saved")
    private val front = ProgressPhotos(context, PhotoPose.FRONT)
    private var isolated = false

    @Before
    fun isolate() {
        check(!saved.exists())
        if (directory.exists()) check(directory.renameTo(saved))
        isolated = true
    }

    @After
    fun restore() {
        if (!isolated) return
        directory.deleteRecursively()
        if (saved.exists()) check(saved.renameTo(directory))
    }

    private fun seed(time: Long, color: Int) {
        val file = File.createTempFile("photo", ".jpg", context.cacheDir)
        val bitmap = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        assertTrue(front.save(file, true, PhoneAngle(-6, 3), time))
    }

    @Test
    fun exportUsesCaptureOrderAndChosenSpeed() {
        seed(3000, Color.BLUE)
        seed(1000, Color.RED)
        seed(2000, Color.GREEN)
        val photos = front.list()
        assertTrue(ProgressPhotos(context, PhotoPose.BACK).list().isEmpty())
        assertEquals(PhoneAngle(-6, 3), photos.first().angle)
        assertTrue(photos.first().frontCamera)
        val video = File.createTempFile("video", ".mp4", context.cacheDir)
        try {
            Timelapse.write(video, photos, 2)
            MediaMetadataRetriever().use { reader ->
                reader.setDataSource(video.path)
                assertEquals(
                    "3",
                    reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT),
                )
                assertEquals(
                    "1500",
                    reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION),
                )
                val colors =
                    (0..2).map { checkNotNull(reader.getFrameAtIndex(it)).getPixel(100, 100) }
                assertTrue(Color.red(colors[0]) > 220)
                assertTrue(Color.green(colors[1]) > 220)
                assertTrue(Color.blue(colors[2]) > 220)
            }
        } finally {
            video.delete()
        }
    }

    @Test
    fun playsByPoseAndDeletesOnlyConfirmedPhoto() {
        seed(1000, Color.RED)
        seed(2000, Color.GREEN)
        ActivityScenario.launch(ProgressPhotosActivity::class.java).use { scenario ->
            onView(withText("Delete")).perform(waitUntilMatches(isEnabled()))
            onView(withContentDescription("Front photo 2")).check(matches(isDisplayed()))
            onView(withText("2 fps")).perform(click())
            scenario.recreate()
            onView(withText("4 fps")).check(matches(isDisplayed()))
            onView(withText("Play")).perform(click())
            onView(isRoot())
                .perform(
                    waitUntil("first frame") {
                        hasDescendant(withContentDescription("Front photo 1")).matches(it)
                    },
                    waitUntil("second frame") {
                        hasDescendant(withContentDescription("Front photo 2")).matches(it)
                    },
                )
            onView(withText("Pause")).perform(click())
            onView(withText("Side")).perform(click())
            onView(withText("Take two side photos to start a timelapse."))
                .check(matches(isDisplayed()))
            onView(withText("Front")).perform(click())
            onView(withText("Delete")).perform(waitUntilMatches(isEnabled()), click())
            onView(withText("Cancel")).perform(click())
            assertEquals(2, front.list().size)
            onView(withText("Delete")).perform(click())
            onView(withText("Delete")).perform(click())
            assertEquals(listOf(1000L), front.list().map { it.time })
            onView(withText("Play")).check(matches(withEffectiveVisibility(Visibility.GONE)))
        }
    }

    @Test
    fun takesPhotoAndReusesFirstFrameAsGuide() {
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.CAMERA,
        )
        ActivityScenario.launch(ProgressPhotosActivity::class.java).use {
            onView(withText("Add photo")).perform(click())
            onView(withContentDescription("Framing guide")).check(matches(isDisplayed()))
            onView(withText("Take photo"))
                .perform(waitUntil("camera ready", 15000) { it.isEnabled }, click())
            onView(isRoot()).perform(waitUntil("photo saved", 15000) { front.list().isNotEmpty() })
            onView(withText("Delete")).perform(waitUntilMatches(isEnabled()))
            assertTrue(front.list().single().decode(480).height > 0)
            onView(withText("Add photo")).perform(click())
            val overlay = withContentDescription("First front photo overlay")
            onView(isRoot()).perform(waitUntilMatches(hasDescendant(overlay)))
            onView(overlay).check { view, _ -> assertNotNull((view as ImageView).drawable) }
            onView(withText("Hide overlay")).perform(click())
            onView(withText("Show overlay")).check(matches(isDisplayed()))
            onView(withText("Timer off")).perform(click())
            onView(withText("Timer 5s")).check(matches(isDisplayed()))
            pressBack()
            assertEquals(1, front.list().size)
        }
    }
}
