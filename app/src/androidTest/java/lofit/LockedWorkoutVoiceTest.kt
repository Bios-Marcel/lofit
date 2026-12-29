package lofit

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.action.ViewActions.swipeUp
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyRightOf
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import org.hamcrest.Matchers.endsWith
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LockedWorkoutVoiceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun setup() {
        context.clearRepositoryTestData()
        listOf(
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
            )
            .forEach(instrumentation::ensurePermission)
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            data.activeWorkout =
                WorkoutSession(
                    name = "Locked workout",
                    defaultRestSeconds = 60,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("barbell-squat"),
                                plannedSets =
                                    mutableListOf(
                                        PlannedSet(weightKg = 50.0, reps = 8),
                                        PlannedSet(),
                                    ),
                            )
                        ),
                )
            save()
        }
        wake()
    }

    @After
    fun cleanup() {
        wake()
        context.clearRepositoryTestData()
        await { !microphoneRunning() }
    }

    private fun shell(command: String) =
        instrumentation.uiAutomation.executeShellCommand(command).use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it)
                .bufferedReader()
                .readText()
                .trim()
        }

    private fun wake() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        await { context.getSystemService(PowerManager::class.java).isInteractive }
    }

    private fun await(timeoutMillis: Long = 8000, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMillis
        while (!condition()) {
            check(SystemClock.uptimeMillis() < deadline) { "Voice service condition timed out" }
            SystemClock.sleep(16)
        }
    }

    private fun microphoneRunning() =
        context.getSystemService(AudioManager::class.java).activeRecordingConfigurations.any {
            it.clientAudioSource == MediaRecorder.AudioSource.VOICE_RECOGNITION &&
                !it.isClientSilenced
        }

    private fun background(): Boolean {
        var background = false
        instrumentation.runOnMainSync {
            background = WorkoutVoiceService.current?.runtime?.foreground == false
        }
        return background
    }

    private fun enableVoice() {
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName,
            Manifest.permission.RECORD_AUDIO,
        )
        LofitRepository(context).apply {
            data.activeWorkout!!.voiceCommandsEnabled = true
            save()
        }
    }

    private fun ready() {
        onView(withContentDescription("Set 1 done"))
            .perform(
                scrollTo(),
                waitForStableLayout(),
                waitUntil("workout service ready") {
                    WorkoutVoiceService.current != null
                },
            )
    }

    private fun voiceReady() {
        ready()
        await { microphoneRunning() }
    }

    private fun lock() {
        shell("input keyevent KEYCODE_SLEEP")
        await { !context.getSystemService(PowerManager::class.java).isInteractive && background() }
        await { microphoneRunning() }
        val notification =
            context.getSystemService(NotificationManager::class.java).activeNotifications.single {
                it.id == 1
            }
        assertTrue(notification.notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0)
    }

    private fun command(command: VoiceCommand) {
        instrumentation.runOnMainSync {
            val service = WorkoutVoiceService.current!!
            service.onVoiceCommand(command, service.runtime.session.backgroundTarget()!!)
        }
    }

    /** Exercise the real recognizer while the service owns the locked workout. */
    private fun speak(phrase: String, expected: VoiceCommand? = null) {
        lateinit var service: WorkoutVoiceService
        lateinit var target: WorkoutVoiceTarget
        instrumentation.runOnMainSync {
            service = WorkoutVoiceService.current!!
            target = service.runtime.session.backgroundTarget()!!
        }
        val bytes =
            instrumentation.context.assets.open("voice-time/$phrase.pcm").use { it.readBytes() }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val audio = ShortArray(bytes.size / 2) { buffer.short }
        val commands = mutableListOf<VoiceCommand>()
        TimeKeywordDetector(context).use { detector ->
            for (offset in audio.indices step 320) {
                detector.accept(audio.copyOfRange(offset, minOf(offset + 320, audio.size)))?.let {
                    command ->
                    commands.add(command)
                    instrumentation.runOnMainSync { service.onVoiceCommand(command, target) }
                }
            }
        }
        assertEquals(listOfNotNull(expected), commands)
    }

    private fun withSwipeLock(test: () -> Unit) {
        // The isolated test AVDs normally boot without even a swipe keyguard.
        val enableSwipe = Build.HARDWARE == "ranchu" && shell("locksettings get-disabled") == "true"
        try {
            if (enableSwipe) shell("locksettings set-disabled false")
            test()
        } finally {
            if (enableSwipe) shell("locksettings set-disabled true")
            wake()
        }
    }

    private fun sleepAndWakeLocked() {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        shell("input keyevent KEYCODE_SLEEP")
        await { !power.isInteractive && background() && keyguard.isKeyguardLocked }
        shell("input keyevent KEYCODE_WAKEUP")
        await { power.isInteractive && keyguard.isKeyguardLocked }
    }

    private fun assertLockedRest(active: Boolean) {
        onView(withText("Skip"))
            .perform(waitUntil("rest controls active=$active") { it.isEnabled == active })
        onView(withContentDescription("Rest timer overlay")).check(doesNotExist())
        onView(withText("Rest")).check(matches(if (active) isDisplayed() else not(isDisplayed())))
        if (!active) onView(withText("00s")).check(doesNotExist())
        for (label in listOf("−15s", "+15s", "Skip")) {
            onView(withText(label))
                .check(matches(isDisplayed()))
                .check(matches(if (active || label == "+15s") isEnabled() else not(isEnabled())))
                .check { view, _ ->
                    assertTrue(view.height >= (68 * view.resources.displayMetrics.density).toInt())
                }
        }
    }

    private fun lockedControlPositions(): List<Int> {
        onView(withText("+15s")).perform(waitForStableLayout())
        return listOf("−15s", "+15s", "Skip", "Open workout").map { label ->
            val position = IntArray(2)
            onView(withText(label)).check(matches(isCompletelyDisplayed())).check { view, _ ->
                view.getLocationOnScreen(position)
            }
            position[1]
        }
    }

    private fun withOverlayPermission(test: () -> Unit) {
        org.junit.Assume.assumeTrue(Build.HARDWARE == "ranchu")
        val op = "${context.packageName} SYSTEM_ALERT_WINDOW"
        val original =
            Regex("SYSTEM_ALERT_WINDOW: (\\w+)").find(shell("appops get $op"))?.groupValues?.get(1)
                ?: "default"
        try {
            shell("appops set $op allow")
            await { Settings.canDrawOverlays(context) }
            test()
        } finally {
            shell("appops set $op $original")
        }
    }

    @Test
    fun lockControlsPermissionOpensAndroidSettingsAndRefreshesOnReturn() {
        org.junit.Assume.assumeTrue(Build.HARDWARE == "ranchu")
        withMainActivity {
            openTestScreen(R.string.nav_settings)
            val permission = onView(withText("Show when locking from other apps"))
            permission.perform(scrollTo(), systemTap())
            await {
                instrumentation.uiAutomation.rootInActiveWindow?.packageName ==
                    "com.android.settings"
            }
            withOverlayPermission {
                shell("input keyevent KEYCODE_BACK")
                await { !background() }
                permission.check(matches(isChecked()))
            }
        }
    }

    private fun withControlsOverSettings(test: () -> Unit) = withSwipeLock {
        withOverlayPermission {
            val intent = openWorkoutIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<MainActivity>(intent).use {
                ready()
                shell("am start -W -a android.settings.SETTINGS")
                await { background() }
                sleepAndWakeLocked()
                await { lockControlsResumed() }
                test()
            }
        }
    }

    @Test
    fun controlsFromOtherAppAreReadyWhileScreenIsOff() = withSwipeLock {
        withOverlayPermission {
            ActivityScenario.launch(MainActivity::class.java).use {
                ready()
                shell("am start -W -a android.settings.SETTINGS")
                await { background() }
                val power = context.getSystemService(PowerManager::class.java)
                val display =
                    context
                        .getSystemService(DisplayManager::class.java)
                        .getDisplay(Display.DEFAULT_DISPLAY)
                shell("input keyevent KEYCODE_SLEEP")
                await { !power.isInteractive && display.state == Display.STATE_OFF }
                var controls: WorkoutLockActivity? = null
                await {
                    instrumentation.runOnMainSync {
                        controls =
                            ActivityLifecycleMonitorRegistry.getInstance()
                                .getActivitiesInStage(Stage.STOPPED)
                                .filterIsInstance<WorkoutLockActivity>()
                                .singleOrNull()
                    }
                    controls != null
                }
                assertFalse(power.isInteractive)
                assertEquals(Display.STATE_OFF, display.state)
                shell("input keyevent KEYCODE_WAKEUP")
                await { lockControlsResumed() }
                onView(withText("Unlock")).perform(waitForStableLayout()).check { view, _ ->
                    assertSame(controls?.window?.decorView, view.rootView)
                }
                onView(withText("Unlock")).perform(systemTap())
                await { !lockControlsResumed() }
            }
        }
    }

    @Test
    fun dismissingControlsReturnsToPreviousAppAfterUnlock() = withControlsOverSettings {
        onView(displayedScrollView()).perform(waitForStableLayout(), swipeUp())
        await { !lockControlsResumed() }
        assertTrue(context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
        wake()
        await {
            instrumentation.uiAutomation.rootInActiveWindow?.packageName == "com.android.settings"
        }
        assertTrue(background())
    }

    @Test
    fun disabledSwipeKeepsControlsUntilUnlockReturnsToOtherApp() {
        LofitRepository(context).apply {
            data.lockScreenSwipeEnabled = false
            save()
        }
        withControlsOverSettings {
            onView(displayedScrollView()).perform(waitForStableLayout(), swipeUp())
            assertTrue(context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
            onView(withText("Unlock"))
                .check(matches(isCompletelyDisplayed()))
                .check(isCompletelyRightOf(withText("Open workout")))
                .perform(systemTap())
            await { !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked }
            await {
                instrumentation.uiAutomation.rootInActiveWindow?.packageName ==
                    "com.android.settings"
            }
            assertTrue(background())
        }
    }

    @Test
    fun lockFromOtherAppCanLogSetAndOpenWorkout() = withControlsOverSettings {
        onView(withText("Complete Set")).perform(waitForStableLayout(), systemTap())
        assertLockedRest(active = true)
        onView(withText("Open workout")).perform(systemTap())
        await { !background() }
        onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
    }

    @Test
    fun lockedNotificationOpensControlsAfterWorkoutActivityCloses() = withSwipeLock {
        ActivityScenario.launch(MainActivity::class.java).use { ready() }
        sleepAndWakeLocked()
        val manager = context.getSystemService(NotificationManager::class.java)
        val notification = manager.activeNotifications.single { it.id == 1 }.notification
        notification.contentIntent.send()
        onView(withText("Complete Set")).perform(waitForStableLayout(), systemTap())
        assertLockedRest(active = true)
        assertTrue(context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
        assertEquals(1, LofitRepository(context).data.activeWorkout!!.setCount())
        onView(withText("Skip")).perform(systemTap())
        onView(withText("Complete Set")).perform(systemTap())
        onView(withText("Skip")).perform(systemTap())
        onView(withText("All 2 sets done")).check(matches(isDisplayed()))
        assertFalse(microphoneRunning())
        onView(withText("Complete Set")).check(matches(withEffectiveVisibility(Visibility.GONE)))
        assertLockedRest(active = false)
        onView(withText("+15s")).perform(systemTap())
        assertLockedRest(active = true)
        onView(withText("Skip")).perform(systemTap())
        assertLockedRest(active = false)
        onView(withText("Open workout")).perform(systemTap())
        await { !background() }
        onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
    }

    private fun reading(bpm: Int?) {
        instrumentation.runOnMainSync {
            val runtime = WorkoutVoiceService.current!!.runtime
            runtime.heartRate.record(
                runtime.repository.data.activeWorkout!!.id,
                bpm,
                System.currentTimeMillis(),
                SystemClock.elapsedRealtime(),
            )
        }
    }

    @Test
    fun cardioZoneFollowsReadingAndCurrentSetOnLockScreen() = withSwipeLock {
        LofitRepository(context).apply {
            data.heartRateSensor = HeartRateSensor("00:11:22:33:44:55", "My strap", true)
            data.birthDate = LocalDate.now().minusYears(40)
            data.biologicalGender = BiologicalGender.FEMALE
            val run =
                Exercise(
                    newId(),
                    "Run",
                    ExerciseType.TIMED,
                    false,
                    "",
                    "",
                    custom = true,
                    cardio = true,
                )
            data.exercises.add(run)
            data.activeWorkout!!.apply {
                exercises.clear()
                exercises.add(
                    WorkoutExercise(
                        exerciseId = run.id,
                        plannedSets = mutableListOf(PlannedSet(), PlannedSet(targetZone = 2)),
                    )
                )
            }
            save()
        }
        fun checkColor(color: Int) {
            onView(withText("131 bpm")).check { view, _ ->
                assertEquals(context.getColor(color), (view as TextView).currentTextColor)
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withContentDescription("Set 1 target zone: None"))
                .perform(scrollTo(), systemTap())
            onView(withText("Zone 4")).inRoot(isDialog()).perform(systemTap())
            onView(withContentDescription("Set 1 target zone: 4"))
                .inRoot(not(isDialog()))
                .check(matches(isDisplayed()))
            sleepAndWakeLocked()
            onView(withContentDescription("Set 1 target zone: 4")).check(matches(isDisplayed()))
            reading(131)
            val bpm = withText("131 bpm")
            onView(isRoot()).perform(waitUntilMatches(hasDescendant(bpm)))
            onView(withText("Zone 3 · 120–136 bpm")).check(doesNotExist())
            var bpmSize = 0f
            onView(bpm).check(isCompletelyRightOf(withText("120"))).check { view, _ ->
                bpmSize = (view as TextView).textSize
            }
            onView(withText("136")).check(isCompletelyRightOf(bpm))
            for (bound in listOf("120", "136")) {
                onView(withText(bound)).check(matches(isDisplayed())).check { view, _ ->
                    assertEquals(
                        context.getColor(R.color.white),
                        (view as TextView).currentTextColor,
                    )
                    assertTrue(view.textSize < bpmSize)
                }
            }
            onView(withText("Target Zone 4 · 137–153 bpm")).check(matches(isDisplayed()))
            checkColor(R.color.record_yellow)
            onView(withContentDescription("Set 1 target zone: 4")).perform(systemTap())
            onView(withText("Zone 3")).inRoot(isDialog()).perform(systemTap())
            // The target must change immediately, even when the strap sends no new reading.
            onView(withText("Target Zone 3 · 120–136 bpm"))
                .inRoot(not(isDialog()))
                .check(matches(isDisplayed()))
            onView(withText("120")).check(matches(isDisplayed()))
            onView(withText("136")).check(matches(isDisplayed()))
            checkColor(R.color.cream)
            onView(withText("Complete Set")).perform(systemTap())
            assertLockedRest(active = true)
            onView(withText("Target Zone 3 · 120–136 bpm"))
                .inRoot(not(isDialog()))
                .check(doesNotExist())
            checkColor(R.color.cream)
            onView(withText("Skip")).perform(systemTap())
            checkColor(R.color.heart_rate_red)
            val nextTarget = withText("Target Zone 2 · 103–119 bpm")
            onView(nextTarget).check(matches(isDisplayed()))
            reading(null)
            onView(isRoot()).perform(waitUntilMatches(not(hasDescendant(bpm))))
            onView(withText("120")).check(doesNotExist())
            onView(withText("136")).check(doesNotExist())
            onView(nextTarget).check(doesNotExist())
            val sets = LofitRepository(context).data.activeWorkout!!.exercises.single().plannedSets
            assertEquals(listOf(3, 2), sets.map { it.targetZone })
        }
    }

    @Test
    fun workoutMenuHidesFakeHrmWhenDebugModeIsOff() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withContentDescription("Workout options")).perform(scrollTo(), tap())
            onMenuItem("Auto-start cardio").check(matches(isDisplayed()))
            onMenuItem("Enable fake HRM").check(doesNotExist())
            dismissMenuWithBack()
        }
    }

    @Test
    fun fakeBpmCyclesOnWorkoutAndLockScreenWithoutASensor() = withSwipeLock {
        LofitRepository(context).apply {
            data.debugMode = true
            save()
        }
        val rate = withText(endsWith(" bpm"))
        fun checkChangingRate() {
            onView(isRoot()).perform(waitUntilMatches(hasDescendant(rate)))
            var first: String? = null
            onView(rate)
                .check(matches(isDisplayed()))
                .perform(
                    waitUntil("BPM changes") { view ->
                        val text = (view as TextView).text.toString()
                        if (first == null) first = text
                        text != first
                    }
                )
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            onView(withContentDescription("Workout options")).perform(scrollTo(), tap())
            selectMenuItem("Enable fake HRM")
            checkChangingRate()
            sleepAndWakeLocked()
            checkChangingRate()
            onView(withText("Open workout")).perform(systemTap())
            await { !background() }
            onView(withContentDescription("Workout options")).perform(scrollTo(), tap())
            selectMenuItem("Enable fake HRM")
            onView(isRoot()).perform(waitUntilMatches(not(hasDescendant(rate))))
            instrumentation.runOnMainSync {
                assertNull(WorkoutVoiceService.current!!.runtime.heartRate.detectedWorkoutId)
            }
        }
    }

    @Test
    fun liveHeartRateAboveRestAndOnLockScreenClearsOnContactLoss() = withSwipeLock {
        LofitRepository(context).apply {
            data.heartRateSensor = HeartRateSensor("00:11:22:33:44:55", "My strap", true)
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), waitForStableLayout())
            await { WorkoutVoiceService.current != null }
            reading(122)
            onView(withContentDescription("Rest timer overlay"))
                .perform(waitUntilMatches(hasDescendant(withText("122 bpm"))))
            sleepAndWakeLocked()
            onView(withText("Rest")).check(matches(not(isDisplayed())))
            reading(131)
            onView(isRoot()).perform(waitUntilMatches(hasDescendant(withText("131 bpm"))))
            onView(withText("131 bpm")).check(matches(isDisplayed()))
            reading(null)
            onView(isRoot()).perform(waitUntilMatches(not(hasDescendant(withText("131 bpm")))))
            assertLockedRest(active = false)
        }
    }

    @Test
    fun wakingLockedWorkoutOffersSetAndRestControlsWithoutVoice() = withSwipeLock {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), waitForStableLayout())
            sleepAndWakeLocked()
            onView(withText("Set 1 of 2")).check(matches(isDisplayed()))
            assertLockedRest(active = false)
            val positions = lockedControlPositions()
            val location = IntArray(2)
            var headingBottom = 0
            onView(withText("Weight")).check { view, _ ->
                view.getLocationOnScreen(location)
                headingBottom = location[1] + view.height
            }
            onView(withContentDescription("Set 1 weight")).check { view, _ ->
                view.getLocationOnScreen(location)
                val gapDp = (location[1] - headingBottom) / view.resources.displayMetrics.density
                assertTrue("Header gap was $gapDp dp", gapDp in 0f..4f)
            }
            onView(withText("+15s")).perform(systemTap())
            assertLockedRest(active = true)
            assertEquals(positions, lockedControlPositions())
            onView(withText("−15s")).perform(systemTap())
            assertLockedRest(active = false)
            assertEquals(positions, lockedControlPositions())
            assertEquals(0, LofitRepository(context).data.activeWorkout!!.setCount())
            onView(withContentDescription("Set 1 weight"))
                .perform(
                    // The notification shade can still intercept taps as the screen wakes.
                    waitForStableLayout(),
                    systemTap(),
                    waitUntil("locked keyboard visible") {
                        it.rootWindowInsets.isVisible(WindowInsets.Type.ime())
                    },
                    replaceText("52.5"),
                )
            onView(withContentDescription("Set 1 Repetitions")).perform(replaceText("10"))
            onView(withText("+15s")).check(matches(isCompletelyDisplayed()))
            onView(withText("Open workout")).check(matches(isCompletelyDisplayed()))
            onView(withText("Complete Set")).perform(scrollTo(), systemTap())
            val stored = LofitRepository(context).data.activeWorkout!!.exercises.single()
            assertEquals(52.5, stored.sets.single().weightKg, 0.0)
            assertEquals(10, stored.sets.single().reps)
            assertEquals(8, stored.plannedSets[1].reps)
            onView(withText("Rest")).check(matches(isDisplayed()))
            fun deadline(): Long {
                var value = 0L
                instrumentation.runOnMainSync {
                    value = WorkoutVoiceService.current!!.runtime.session.restEndsAt
                }
                return value
            }
            val original = deadline()
            assertTrue(original > SystemClock.elapsedRealtime())
            onView(withText("+15s")).perform(systemTap())
            assertEquals(original + 15000, deadline())
            onView(withText("−15s")).perform(systemTap())
            assertEquals(original, deadline())
            onView(withText("Skip")).perform(systemTap())
            assertEquals(0L, deadline())
            assertLockedRest(active = false)
            assertTrue(keyguard.isKeyguardLocked)
            onView(withText("Complete Set")).check(matches(isDisplayed()))
            onView(withText("Open workout")).perform(systemTap())
            await { !keyguard.isKeyguardLocked && !background() }
            onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
            onView(withContentDescription("Set 2 done")).check(matches(isNotChecked()))
        }
    }

    private fun lockControlsResumed(): Boolean {
        var visible = false
        instrumentation.runOnMainSync {
            visible =
                ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .any { it is WorkoutLockActivity }
        }
        return visible
    }

    private fun withIdleLockScreen(
        sleep: LockScreenSleep,
        dimming: LockScreenDimming,
        checkIdle: (PowerManager) -> Unit,
    ) = withSwipeLock {
        org.junit.Assume.assumeTrue(Build.HARDWARE == "ranchu")
        val power = context.getSystemService(PowerManager::class.java)
        val timeout = shell("settings get system screen_off_timeout")
        val stayOn = shell("settings get global stay_on_while_plugged_in")
        LofitRepository(context).apply {
            data.lockScreenSleep = sleep
            data.lockScreenDimming = dimming
            save()
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                ready()
                shell("settings put system screen_off_timeout 10000")
                shell("svc power stayon false")
                sleepAndWakeLocked()
                await { lockControlsResumed() }
                // Wait for Android's idle dim interval independently of the actual display policy.
                await(12_000) { "userActivitySummary=0x2" in shell("dumpsys power") }
                checkIdle(power)
                onView(withText("Open workout")).perform(waitForStableLayout(), systemTap())
                await { !background() }
            }
        } finally {
            shell("settings put system screen_off_timeout $timeout")
            shell("settings put global stay_on_while_plugged_in $stayOn")
        }
    }

    @Test
    fun neverDimStillSleepsAtSystemTimeout() =
        withIdleLockScreen(LockScreenSleep.AUTO, LockScreenDimming.NEVER) { power ->
            assertTrue("mPowerRequest=policy=BRIGHT" in shell("dumpsys display"))
            val displays = context.getSystemService(DisplayManager::class.java)
            val display = displays.getDisplay(Display.DEFAULT_DISPLAY)
            // Waking during the screen-off fade can leave Android blocking the next tap.
            await { !power.isInteractive && display.state == Display.STATE_OFF }
            shell("input keyevent KEYCODE_WAKEUP")
            await {
                power.isInteractive && display.state == Display.STATE_ON && lockControlsResumed()
            }
        }

    @Test
    fun neverSleepAllowsAutomaticDimming() =
        withIdleLockScreen(LockScreenSleep.NEVER, LockScreenDimming.AUTO) { power ->
            await { "userActivitySummary=0x2" !in shell("dumpsys power") }
            assertTrue(power.isInteractive)
            assertTrue("mPowerRequest=policy=DIM" in shell("dumpsys display"))
        }

    @Test
    fun alwaysDimCanStayOnWhileLocked() = withSwipeLock {
        LofitRepository(context).apply {
            data.lockScreenSleep = LockScreenSleep.NEVER
            data.lockScreenDimming = LockScreenDimming.ALWAYS
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            sleepAndWakeLocked()
            onView(withText("Open workout")).check { view, _ ->
                val params = view.rootView.layoutParams as WindowManager.LayoutParams
                assertTrue(params.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0)
                assertTrue(params.screenBrightness in 0f..0.1f)
            }
            onView(withText("Open workout")).perform(waitForStableLayout(), systemTap())
            await { !background() }
        }
    }

    @Test
    fun swipeUpDismissesControlsWithoutUnlockingOrLogging() = withSwipeLock {
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            sleepAndWakeLocked()
            onView(withContentDescription("Set 1 Repetitions")).perform(replaceText("12"))
            onView(displayedScrollView()).perform(swipeUp())
            await { !lockControlsResumed() }
            assertTrue(context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
            assertTrue(context.getSystemService(PowerManager::class.java).isInteractive)
            assertTrue(background())
            wake()
            await { !background() }
            onView(withContentDescription("Set 1 Repetitions")).check(matches(withText("12")))
            assertEquals(0, LofitRepository(context).data.activeWorkout!!.setCount())
        }
    }

    @Test
    fun disabledLockControlsLeavePhoneLockedAndNotificationActionsAvailable() = withSwipeLock {
        LofitRepository(context).apply {
            data.lockScreenControlsEnabled = false
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            sleepAndWakeLocked()
            assertFalse(lockControlsResumed())
            val manager = context.getSystemService(NotificationManager::class.java)
            val notification = manager.activeNotifications.single { it.id == 1 }.notification
            notification.actions.single { it.title == "Complete Set" }.actionIntent.send()
            await { LofitRepository(context).data.activeWorkout!!.setCount() == 1 }
            assertFalse(lockControlsResumed())
            assertTrue(context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
            wake()
            await { !background() }
        }
    }

    @Test
    fun lockedTimedSetUsesEditedActiveTimeAndGoal() = withSwipeLock {
        LofitRepository(context).apply {
            data.activeWorkout!!.exercises.apply {
                clear()
                add(
                    WorkoutExercise(
                        exerciseId = catalogId("plank"),
                        plannedSets = mutableListOf(PlannedSet(holdSeconds = 30)),
                    )
                )
            }
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            sleepAndWakeLocked()
            onView(withContentDescription("Set 1 Goal time")).perform(replaceText("45"))
            onView(withContentDescription("Set 1 Active time")).perform(replaceText("42"))
            onView(withText("Complete Set")).perform(systemTap())
            val item = LofitRepository(context).data.activeWorkout!!.exercises.single()
            assertEquals(45, item.plannedSets.single().holdSeconds)
            assertEquals(42, item.sets.single().holdSeconds)
            onView(withText("Open workout")).perform(systemTap())
            await { !background() }
        }
    }

    @Test
    fun lockedScreenIgnoresSetValuesAndStillAcceptsDoneAndSkip() {
        enableVoice()
        ActivityScenario.launch(MainActivity::class.java).use {
            voiceReady()
            lock()
            speak("lessac-set-decimal")
            speak("lessac-done", VoiceCommand.DONE)
            speak("lessac-skip", VoiceCommand.SKIP)
            val item = LofitRepository(context).data.activeWorkout!!.exercises.single()
            assertEquals(50.0, item.sets.single().weightKg, 0.0)
            assertEquals(8, item.sets.single().reps)
            assertEquals(0.0, item.plannedSets[1].weightKg, 0.0)
            assertTrue(microphoneRunning())
            wake()
            onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
            onView(withContentDescription("Set 1 weight")).check(matches(withText("50")))
            assertRestTimer(active = false)
        }
    }

    @Test
    fun serviceKeepsListeningAfterActivityDestructionAndNewScreenUsesSameWorkout() {
        enableVoice()
        ActivityScenario.launch(MainActivity::class.java).use { voiceReady() }
        await { background() && microphoneRunning() }
        command(VoiceCommand.DONE)
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withContentDescription("Set 1 done"))
                .perform(scrollTo(), waitForStableLayout())
                .check(matches(isChecked()))
            onView(withContentDescription("Set 1 weight")).check(matches(withText("50")))
            onView(withContentDescription("Set 2 done")).check(matches(isNotChecked()))
            assertEquals(1, LofitRepository(context).data.activeWorkout!!.setCount())
        }
    }

    @Test
    fun lockedTimerReachesGoalAndRestCanBeSkipped() {
        enableVoice()
        LofitRepository(context).apply {
            data.activeWorkout!!.exercises.apply {
                clear()
                add(
                    WorkoutExercise(
                        exerciseId = catalogId("plank"),
                        plannedSets = mutableListOf(PlannedSet(holdSeconds = 1)),
                    )
                )
            }
            save()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            voiceReady()
            lock()
            speak("time-natural", VoiceCommand.TIME)
            await { LofitRepository(context).data.activeWorkout!!.setCount() == 1 }
            val set = LofitRepository(context).data.activeWorkout!!.exercises.single().sets.single()
            assertTrue(set.holdSeconds >= 1)
            command(VoiceCommand.SKIP)
            await { !microphoneRunning() }
            wake()
            onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
            onView(withContentDescription("Start set 1 hold")).check(matches(isDisplayed()))
        }
    }

    @Test
    fun notificationActionsWorkWithoutActivity() {
        ActivityScenario.launch(MainActivity::class.java).use { ready() }
        await { background() }
        assertFalse(microphoneRunning())
        val manager = context.getSystemService(NotificationManager::class.java)
        fun action(label: String): android.app.PendingIntent? =
            manager.activeNotifications
                .firstOrNull { it.id == 1 }
                ?.notification
                ?.actions
                ?.firstOrNull { it.title.toString() == label }
                ?.actionIntent
        await { action("Complete Set") != null }
        action("Complete Set")!!.send()
        await { LofitRepository(context).data.activeWorkout!!.setCount() == 1 }
        await { action("Skip") != null }
        action("Skip")!!.send()
        await {
            var skipped = false
            instrumentation.runOnMainSync {
                skipped = WorkoutVoiceService.current!!.runtime.session.restEndsAt == 0L
            }
            skipped
        }
    }
}
