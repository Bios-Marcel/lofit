package lofit

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.media.SoundPool
import android.widget.ImageView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.hamcrest.Matchers.not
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

    private fun withPhotos(test: (ActivityScenario<MainActivity>) -> Unit) {
        val original = context.readRepositoryState()
        try {
            LofitRepository(context).apply {
                data.onboardingComplete = true
                data.activeWorkout = null
                data.bodyMetricsEnabled = false
                data.soundCuesEnabled = true
                data.mcpEnabled = false
                save()
            }
            withMainActivity { scenario ->
                openTestScreen(R.string.nav_body_measurements)
                onView(withText(R.string.progress_photos)).perform(tap())
                test(scenario)
            }
        } finally {
            context.writeRepositoryState(original)
        }
    }

    private fun seed(time: Long, color: Int) {
        val file = File.createTempFile("photo", ".jpg", context.cacheDir)
        val bitmap = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        assertTrue(front.save(file, true, PhoneAngle(-6, 3), time))
    }

    @Test
    fun allSpokenDirectionsLoadInSoundPool() {
        val clips = PoseFeedback.entries.mapNotNull { it.sound }
        assertEquals(6, clips.distinct().size)
        val ready = CountDownLatch(clips.size)
        val pool = SoundPool.Builder().setMaxStreams(1).build()
        try {
            pool.setOnLoadCompleteListener { _, _, status -> if (status == 0) ready.countDown() }
            clips.forEach { assertTrue(pool.load(context, it, 1) != 0) }
            assertTrue("Voice hints did not load", ready.await(10, TimeUnit.SECONDS))
        } finally {
            pool.release()
        }
    }

    @Test
    fun detectsProfileAndBackWithoutNeedingVisibleEyes() {
        PhotoPoseDetector(context.assets).use { detector ->
            fun detect(image: Int, pose: PhotoPose): BodyFrame {
                val bitmap = BitmapFactory.decodeResource(context.resources, image)
                return checkNotNull(detector.detect(bitmap, pose)) { "No landmarks for $pose" }
            }
            val side = detect(R.drawable.exercise_calf_raise_hold, PhotoPose.SIDE)
            assertTrue(side.toString(), side.matches(PhotoPose.SIDE, side))
            val back = detect(R.drawable.exercise_pullup, PhotoPose.BACK)
            assertTrue(back.toString(), back.matches(PhotoPose.BACK, back))
            val front = detect(R.drawable.exercise_dumbbell_lateral_raise_hold, PhotoPose.FRONT)
            assertTrue(front.toString(), front.usableFor(PhotoPose.FRONT))
            val bitmap =
                BitmapFactory.decodeResource(context.resources, R.drawable.exercise_calf_raise_hold)
            val rotated =
                Bitmap.createBitmap(
                    bitmap,
                    0,
                    0,
                    bitmap.width,
                    bitmap.height,
                    Matrix().apply { setRotate(-90f) },
                    true,
                )
            val preview = detector.detect(rotated, PhotoPose.SIDE, rotation = 90)
            assertTrue(preview?.matches(PhotoPose.SIDE, side) == true)
            val selfie =
                checkNotNull(detector.detect(rotated, PhotoPose.SIDE, rotation = 90, mirror = true))
            assertEquals(1f - side.shoulders.x, selfie.shoulders.x, .04f)
            assertFalse(selfie.matches(PhotoPose.SIDE, side))
            assertNull(
                detector.detect(
                    Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888),
                    PhotoPose.SIDE,
                )
            )
        }
    }

    @Test
    fun croppedTorsoCanTriggerAutoCaptureWithoutLegs() {
        PhotoPoseDetector(context.assets).use { detector ->
            val examples =
                mapOf(
                    PhotoPose.SIDE to R.drawable.exercise_calf_raise_hold,
                    PhotoPose.FRONT to R.drawable.exercise_dumbbell_lateral_raise_hold,
                    PhotoPose.BACK to R.drawable.exercise_pullup,
                )
            for ((pose, image) in examples) {
                val bitmap = BitmapFactory.decodeResource(context.resources, image)
                val crop = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height / 2)
                val frame = checkNotNull(detector.detect(crop, pose)) { "No shoulders for $pose" }
                assertTrue("$pose $frame", frame.usableFor(pose))
                // Offset the visible 3:4 crop by about 4% of its width.
                val dx = (crop.height * .75f * .04f).toInt()
                val shifted =
                    checkNotNull(
                        detector.detect(crop, pose, Rect(2 * dx, 0, crop.width, crop.height))
                    )
                assertFalse("$pose $frame shifted to $shifted", shifted.matches(pose, frame))
                val alignment = PoseAlignment(autoCapture = true)
                repeat(5) { index ->
                    val live = detector.detect(crop, pose)
                    val expected =
                        if (index == 4) PoseAlignment.Action.CAPTURE else PoseAlignment.Action.NONE
                    assertEquals(
                        expected,
                        alignment.update(live?.matches(pose, frame), index * 125L),
                    )
                }
            }
        }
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
        withPhotos { scenario ->
            onView(withText("Delete")).perform(waitUntilMatches(isEnabled()))
            onView(withContentDescription("Front photo 2")).check(matches(isDisplayed()))
            onView(withText("2 fps")).perform(tap())
            scenario.recreate()
            onView(withText("4 fps")).check(matches(isDisplayed()))
            onView(withText("Play")).perform(tap())
            onView(isRoot())
                .perform(
                    waitUntil("first frame") {
                        hasDescendant(withContentDescription("Front photo 1")).matches(it)
                    },
                    waitUntil("second frame") {
                        hasDescendant(withContentDescription("Front photo 2")).matches(it)
                    },
                )
            onView(withText("Pause")).perform(tap())
            onView(withText("Side")).perform(tap())
            onView(withText("Take two side photos to start a timelapse."))
                .check(matches(isDisplayed()))
            onView(withText("Front")).perform(tap())
            onView(withText("Delete")).perform(waitUntilMatches(isEnabled()), tap())
            onView(withText("Cancel")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertEquals(2, front.list().size)
            onView(withText("Delete")).perform(tap())
            onView(withText("Delete")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            assertEquals(listOf(1000L), front.list().map { it.time })
            onView(withText("Play")).check(matches(withEffectiveVisibility(Visibility.GONE)))
        }
    }

    @Test
    fun sideChimeUsesFirstPhotoEvenWithHiddenOverlayAndKeepsMuteChoice() {
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.CAMERA,
        )
        val file = File.createTempFile("photo", ".jpg", context.cacheDir)
        val bitmap =
            BitmapFactory.decodeResource(context.resources, R.drawable.exercise_calf_raise_hold)
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        val photos = ProgressPhotos(context, PhotoPose.SIDE)
        assertTrue(photos.save(file, true, null))
        val intent =
            Intent(context, ProgressCameraActivity::class.java)
                .putExtra(ProgressCameraActivity.POSE, PhotoPose.SIDE.name)
                .putExtra(ProgressCameraActivity.CHIME, false)
        ActivityScenario.launch<ProgressCameraActivity>(intent).use { scenario ->
            onView(withText("Take photo"))
                .perform(waitUntil("camera ready", 15000) { it.isEnabled })
            onView(withText("Hide overlay")).perform(tap())
            onView(isRoot()).perform(waitUntilMatches(hasDescendant(withText("Match first photo"))))
            onView(withText("Voice hints")).check(matches(isNotChecked())).perform(tap())
            onView(withText("Pose chime")).check(matches(isNotChecked()))
            onView(withText("Auto capture")).perform(waitUntilMatches(isEnabled()), tap())
            onView(withText("Waiting for pose…")).check(matches(not(isEnabled())))
            onView(withText("Timer off")).check(matches(not(isEnabled())))
            onView(withText("Cancel auto")).perform(tap())
            onView(withText("Take photo")).check(matches(isEnabled()))
            onView(withText("Pose chime")).check(matches(isNotChecked())).perform(tap())
            onView(withText("Voice hints")).check(matches(isChecked())).perform(tap())
            onView(withText("Auto capture")).perform(tap())
            scenario.recreate()
            onView(withText("Pose chime")).check(matches(isChecked()))
            onView(withText("Voice hints")).check(matches(isNotChecked()))
            onView(withText("Auto capture")).perform(waitUntilMatches(isEnabled()))
            onView(withText("Take photo"))
                .perform(waitUntil("camera ready", 15000) { it.isEnabled })
            assertEquals(1, photos.list().size)
        }
    }

    @Test
    fun takesPhotoAndReusesFirstFrameAsGuide() {
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.CAMERA,
        )
        withPhotos {
            onView(withText("Add photo")).perform(click())
            onView(withContentDescription("Framing guide")).check(matches(isDisplayed()))
            onView(withText("Pose chime")).check(matches(isChecked()))
            onView(withText("Voice hints")).check(matches(isChecked()))
            onView(isRoot()).perform(waitUntilMatches(hasDescendant(withText("Center torso"))))
            onView(withText("Take photo"))
                .perform(waitUntil("camera ready", 15000) { it.isEnabled }, systemTap())
            onView(isRoot()).perform(waitUntil("photo saved", 15000) { front.list().isNotEmpty() })
            onView(withText("Delete")).perform(waitUntilMatches(isEnabled()))
            assertTrue(front.list().single().decode(480).height > 0)
            onView(withText("Add photo")).perform(click())
            val overlay = withContentDescription("First front photo overlay")
            onView(isRoot()).perform(waitUntilMatches(hasDescendant(overlay)))
            onView(overlay).check { view, _ -> assertNotNull((view as ImageView).drawable) }
            onView(withText("Hide overlay")).perform(tap())
            onView(withText("Show overlay")).check(matches(isDisplayed()))
            onView(withText("Timer off")).perform(tap())
            onView(withText("Timer 5s")).check(matches(isDisplayed()))
            pressBack()
            assertEquals(1, front.list().size)
        }
    }
}
