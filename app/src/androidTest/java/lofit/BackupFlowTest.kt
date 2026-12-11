package lofit

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.view.ViewGroup
import androidx.core.content.FileProvider
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupFlowTest {
    @Test
    fun settingsBackupAndRestoreRoundTripThroughTheDocumentPicker() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.runOnMainSync { WorkoutVoiceService.stop() }
        instrumentation.waitForIdleSync()
        val original = context.readRepositoryState()
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.activeWorkout = null
            data.bodyMetricsEnabled = false
            data.mcpEnabled = false
            data.soundCuesEnabled = true
            save()
        }
        val directory =
            File(context.cacheDir, "shared-workouts/backup-${UUID.randomUUID()}").apply { mkdirs() }
        val file = File(directory, "lofit-backup.zip").apply { createNewFile() }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.workout-files", file)
        val picker =
            object : Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                    if (
                        intent.action != Intent.ACTION_CREATE_DOCUMENT &&
                            intent.action != Intent.ACTION_OPEN_DOCUMENT
                    )
                        return null
                    return Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
                }
            }
        instrumentation.addMonitor(picker)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var previous: MainActivity
                scenario.onActivity { activity ->
                    previous = activity
                    (activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
                            as DrawerLayout)
                        .openDrawer(GravityCompat.START, false)
                }
                onView(withText(R.string.nav_settings)).perform(click())
                onView(withText("Create backup")).perform(scrollTo(), click())
                onView(isRoot())
                    .perform(
                        waitUntil("complete backup archive") {
                            runCatching { ZipFile(file).use { it.getEntry("data.db") != null } }
                                .getOrDefault(false)
                        }
                    )
                onView(withContentDescription("Sound cues")).perform(scrollTo(), click())
                assertFalse(LofitRepository(context).data.soundCuesEnabled)

                onView(withText("Restore backup")).perform(scrollTo(), click())
                onView(withText("Restore backup?")).check(matches(isDisplayed()))
                assertFalse(LofitRepository(context).data.soundCuesEnabled)
                onView(withText("Restore")).perform(click())
                onView(isRoot())
                    .perform(
                        waitUntil("LoFit opens with its restored state") {
                            ActivityLifecycleMonitorRegistry.getInstance()
                                .getActivitiesInStage(Stage.RESUMED)
                                .any { it is MainActivity && it !== previous }
                        }
                    )
                assertTrue(LofitRepository(context).data.soundCuesEnabled)
            }
        } finally {
            instrumentation.removeMonitor(picker)
            instrumentation.runOnMainSync {
                ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>()
                    .forEach { it.finish() }
            }
            instrumentation.waitForIdleSync()
            context.writeRepositoryState(original)
            directory.deleteRecursively()
        }
    }
}
