package lofit

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.core.content.FileProvider
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyLeftOf
import androidx.test.espresso.assertion.PositionAssertions.isLeftAlignedWith
import androidx.test.espresso.assertion.PositionAssertions.isRightAlignedWith
import androidx.test.espresso.assertion.PositionAssertions.isTopAlignedWith
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import java.util.UUID
import net.lingala.zip4j.ZipFile
import org.hamcrest.Matchers.not
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupFlowTest {
    @Test fun settingsBackupAndRestoreRoundTripThroughTheDocumentPicker() = roundTrip("")

    @Test fun encryptedRoundTripThroughTheDocumentPicker() = roundTrip("test passphrase")

    // Restoring replaces the activity. Keep pumping the UI thread from the original action
    // so Espresso never tries to focus a progress dialog or an activity that's going away.
    private fun confirmAndWait(label: String, description: String, done: () -> Boolean) {
        val confirm = tapAndAwaitDismissal()
        onView(withText(label))
            .inRoot(isDialog())
            .perform(
                object : ViewAction by confirm {
                    override fun getDescription() = "confirm $label and wait for $description"

                    override fun perform(uiController: UiController, view: View) {
                        confirm.perform(uiController, view)
                        awaitCondition(uiController, description, 60_000, done)
                        uiController.loopMainThreadUntilIdle()
                    }
                }
            )
    }

    private fun roundTrip(password: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.runOnMainSync { WorkoutVoiceService.stop() }
        instrumentation.waitForIdleSync()
        val prefs = "backup-flow-${UUID.randomUUID()}"
        assertTrue(
            context.getSharedPreferences(prefs, 0).edit().putString("secret", "at export").commit()
        )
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
                onView(withText(R.string.nav_settings)).perform(systemTap())
                val referenceButton = withText("Manage health access")
                onView(withText("Restore")).check(isRightAlignedWith(referenceButton))
                onView(withText("Create"))
                    .perform(scrollTo())
                    .check(isLeftAlignedWith(referenceButton))
                    .check(isCompletelyLeftOf(withText("Restore")))
                    .check(isTopAlignedWith(withText("Restore")))
                    .perform(tap())
                if (password.isNotEmpty())
                    onView(withHint("Password (optional)"))
                        .inRoot(isDialog())
                        .perform(replaceText(password))
                confirmAndWait("Save", "complete backup archive") {
                    runCatching {
                            ZipFile(file).use {
                                it.fileHeaders.any { entry ->
                                    entry.fileName == "databases/data.db"
                                }
                            }
                        }
                        .getOrDefault(false)
                }
                onView(withContentDescription("Sound"))
                    .inRoot(not(isDialog()))
                    .perform(scrollTo(), tap())
                assertFalse(LofitRepository(context).data.soundCuesEnabled)

                assertTrue(
                    context
                        .getSharedPreferences(prefs, 0)
                        .edit()
                        .putString("secret", "changed")
                        .commit()
                )
                onView(withText("Restore")).perform(scrollTo(), tap())
                onView(withText("Restore backup?")).inRoot(isDialog()).check(matches(isDisplayed()))
                assertFalse(LofitRepository(context).data.soundCuesEnabled)
                if (password.isNotEmpty())
                    onView(withHint("Password if encrypted"))
                        .inRoot(isDialog())
                        .perform(replaceText(password))
                confirmAndWait("Restore", "LoFit opens with its restored state") {
                    ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED)
                        .any { it is MainActivity && it !== previous }
                }
                assertTrue(LofitRepository(context).data.soundCuesEnabled)
                assertEquals(
                    "at export",
                    context.getSharedPreferences(prefs, 0).getString("secret", null),
                )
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
            context.deleteSharedPreferences(prefs)
            context.writeRepositoryState(original)
            directory.deleteRecursively()
        }
    }
}
