package lofit

import android.Manifest
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.SystemClock
import android.view.ViewGroup
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.PositionAssertions.isLeftAlignedWith
import androidx.test.espresso.assertion.PositionAssertions.isRightAlignedWith
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceTimerFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var item: WorkoutExercise

    @After
    fun stopVoiceService() {
        context.clearRepositoryTestData()
        awaitMicrophone(false)
    }

    @Before
    fun setup() {
        instrumentation.grantWorkoutStartPermissions()
        listOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
            )
            .forEach(instrumentation::ensurePermission)
        context.clearRepositoryTestData()
        item =
            WorkoutExercise(
                exerciseId = catalogId("plank"),
                plannedSets =
                    mutableListOf(PlannedSet(holdSeconds = 60), PlannedSet(holdSeconds = 60)),
            )
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            data.mcpEnabled = false
            data.activeWorkout =
                WorkoutSession(
                    name = "Voice test",
                    exercises = mutableListOf(item),
                    voiceCommandsEnabled = true,
                )
            save()
        }
    }

    private fun microphoneRunning(): Boolean =
        context.getSystemService(AudioManager::class.java).activeRecordingConfigurations.any {
            it.clientAudioSource == MediaRecorder.AudioSource.VOICE_RECOGNITION
        }

    private fun awaitMicrophone(running: Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8_000
        while (microphoneRunning() != running) {
            check(SystemClock.uptimeMillis() < deadline) {
                "Microphone running=$running not reached"
            }
            SystemClock.sleep(16)
        }
    }

    private fun ready() {
        onView(withContentDescription("Start set 1 hold"))
            .perform(scrollTo(), waitForStableLayout())
        awaitMicrophone(true)
    }

    private fun command(scenario: ActivityScenario<MainActivity>, command: VoiceCommand) {
        scenario.onActivity { it.onWorkoutVoiceCommand(command, it.visibleWorkoutVoiceTarget()!!) }
    }

    private fun openTraining() {
        onView(withText("Start training")).perform(scrollTo(), tap())
    }

    private fun enableUnfilteredCommands() {
        onView(withContentDescription("Workout options")).perform(scrollTo(), tap())
        onMenuItem("Voice training").check(doesNotExist())
        selectMenuItem("Voice commands")
        onView(withText("Skip")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
    }

    private fun awaitTraining() {
        onView(isRoot())
            .inRoot(isDialog())
            .perform(
                waitUntil("first voice prompt", 8_000) {
                    hasDescendant(withText("Say “time”")).matches(it)
                }
            )
        awaitMicrophone(true)
    }

    @Test
    fun settingsTrainingWorksWithoutAWorkoutAndStopsWhenLeaving() {
        LofitRepository(context).apply {
            data.activeWorkout = null
            save()
        }
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_settings)
            onView(withText("Remove profile")).check(matches(not(isEnabled())))
            openTraining()
            onView(withText("Start")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            awaitTraining()
            scenario.moveToState(Lifecycle.State.CREATED)
            awaitMicrophone(false)
            scenario.moveToState(Lifecycle.State.RESUMED)
            onView(withText("Say “time”")).check(doesNotExist())
            assertFalse(VoiceProfileStore(context).exists())
            assertNull(LofitRepository(context).data.activeWorkout)
            assertNull(WorkoutVoiceService.current)
        }
    }

    @Test
    fun untrainedWorkoutPromptsBeforeEnablingAndCancelLeavesCommandsOff() {
        LofitRepository(context).apply {
            data.activeWorkout!!.voiceCommandsEnabled = false
            save()
        }
        withMainActivity {
            onView(withContentDescription("Workout options")).perform(scrollTo(), tap())
            selectMenuItem("Voice commands")
            onView(withText("Voice training")).inRoot(isDialog()).check(matches(isDisplayed()))
            assertFalse(microphoneRunning())
            onView(withText("Start")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            awaitTraining()
            onView(withText("Cancel")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
            awaitMicrophone(false)
            assertFalse(LofitRepository(context).data.activeWorkout!!.voiceCommandsEnabled)
            assertFalse(VoiceProfileStore(context).exists())
            enableUnfilteredCommands()
            ready()
        }
    }

    @Test
    fun settingsRequiresConfirmedProfileDeletionBeforeRetraining() {
        val store = VoiceProfileStore(context)
        check(!store.exists())
        val sample = FloatArray(256).apply { this[0] = 1f }
        val training = VoiceTraining()
        repeat(15) { assertTrue(training.add(VoiceSample(training.command, sample))) }
        try {
            store.save(training.profile!!)
            withMainActivity {
                ready()
                onView(withContentDescription("Workout options")).perform(scrollTo(), tap())
                selectMenuItem("Voice commands")
                awaitMicrophone(false)
                onView(withContentDescription("Workout options")).perform(scrollTo(), tap())
                selectMenuItem("Voice commands")
                ready()
                openTestScreen(R.string.nav_settings)
                onView(withText("Start training"))
                    .perform(scrollTo())
                    .check(matches(not(isEnabled())))
                onView(withText("Remove profile")).perform(scrollTo(), tap())
                onView(withText("Delete voice profile?"))
                    .inRoot(isDialog())
                    .check(matches(isDisplayed()))
                onView(withText("Cancel")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
                assertTrue(store.load()!!.matches(VoiceCommand.TIME, sample))
                onView(withText("Start training")).check(matches(not(isEnabled())))
                onView(withText("Remove profile")).perform(tap())
                onView(withText("Delete")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
                assertNull(store.load())
                onView(withText("Remove profile")).check(matches(not(isEnabled())))
                openTraining()
                onView(withText("Start")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
                awaitTraining()
                onView(withText("Cancel")).inRoot(isDialog()).perform(tapAndAwaitDismissal())
                awaitMicrophone(false)
                openTestScreen(R.string.nav_workout)
                onView(withText(R.string.resume_active_workout)).perform(scrollTo(), tap())
                ready()
                assertNull(store.load())
                assertEquals(0, LofitRepository(context).data.activeWorkout!!.setCount())
            }
        } finally {
            store.delete()
        }
    }

    @Test
    fun spokenDoneCompletesRepetitionSetAndSpokenSkipEndsRest() {
        LofitRepository(context).apply {
            item = item.copy(exerciseId = catalogId("barbell-squat"))
            data.activeWorkout!!.exercises[0] = item
            data.activeWorkout!!.defaultRestSeconds = 90
            save()
        }
        withMainActivity { scenario ->
            onView(withContentDescription("Set 1 done")).perform(scrollTo(), waitForStableLayout())
            awaitMicrophone(true)
            lateinit var oldTarget: WorkoutVoiceTarget
            scenario.onActivity { oldTarget = it.visibleWorkoutVoiceTarget()!! }
            command(scenario, VoiceCommand.DONE)
            onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
            onView(withContentDescription("Set 2 done")).check(matches(isNotChecked()))
            assertRestTimer(active = true)
            scenario.onActivity { it.onWorkoutVoiceCommand(VoiceCommand.DONE, oldTarget) }
            assertEquals(1, LofitRepository(context).data.activeWorkout!!.setCount())
            lateinit var oldRest: WorkoutVoiceTarget
            scenario.onActivity { oldRest = it.visibleWorkoutVoiceTarget()!! }
            command(scenario, VoiceCommand.SKIP)
            assertRestTimer(active = false)
            command(scenario, VoiceCommand.DONE)
            scenario.onActivity { it.onWorkoutVoiceCommand(VoiceCommand.SKIP, oldRest) }
            assertRestTimer(active = true)
            awaitMicrophone(true)
            command(scenario, VoiceCommand.SKIP)
            awaitMicrophone(false)
            assertEquals(2, LofitRepository(context).data.activeWorkout!!.setCount())
        }
    }

    @Test
    fun spokenDoneStopsRunningHoldAndStoresItsElapsedTime() {
        withMainActivity { scenario ->
            ready()
            scenario.onActivity { it.onTimerVoiceCommand(item.plannedSets[0].id) }
            command(scenario, VoiceCommand.DONE)
            onView(withContentDescription("Start set 1 hold")).check(matches(isDisplayed()))
            onView(withContentDescription("Set 1 done")).check(matches(isChecked()))
            onView(withContentDescription("Set 2 done")).check(matches(isNotChecked()))
            val saved = LofitRepository(context).data.activeWorkout!!.exercises.single()
            assertTrue(saved.plannedSets[0].actualHoldSeconds!! >= 1)
            assertEquals(1, saved.sets.size)
            assertRestTimer(active = true)
        }
    }

    @Test
    fun queuedActivityCallbacksAreIgnoredWhileServiceOwnsBackgroundCommands() {
        withMainActivity { scenario ->
            ready()
            onView(withContentDescription("Set 1 done")).perform(tap())
            lateinit var target: WorkoutVoiceTarget
            scenario.onActivity { target = it.visibleWorkoutVoiceTarget()!! }
            scenario.moveToState(Lifecycle.State.CREATED)
            awaitMicrophone(true)
            scenario.onActivity {
                it.onWorkoutVoiceCommand(VoiceCommand.DONE, target)
                it.onWorkoutVoiceCommand(VoiceCommand.SKIP, target)
            }
            scenario.moveToState(Lifecycle.State.RESUMED)
            onView(withContentDescription("Set 2 done")).check(matches(isNotChecked()))
            assertRestTimer(active = true)
            assertEquals(1, LofitRepository(context).data.activeWorkout!!.setCount())
        }
    }

    @Test
    fun finishingWorkoutStopsVoiceAndRejectsOldCommands() {
        withMainActivity { scenario ->
            ready()
            onView(withContentDescription("Set 1 done")).perform(tap())
            onView(withText("Finish workout")).perform(scrollTo(), tap())
            onView(withText("Finish and save")).perform(scrollTo(), tap())
            awaitMicrophone(false)
            assertNull(LofitRepository(context).data.activeWorkout)
            scenario.onActivity { it.onTimerVoiceCommand(item.plannedSets[1].id) }
            assertNull(LofitRepository(context).data.activeWorkout)
        }
    }

    @Test
    fun discardingWorkoutStopsVoiceAndRejectsOldCommands() {
        withMainActivity { scenario ->
            ready()
            onView(withText("Discard workout")).perform(scrollTo(), tap())
            awaitMicrophone(false)
            assertNull(LofitRepository(context).data.activeWorkout)
            scenario.onActivity { it.onTimerVoiceCommand(item.plannedSets[0].id) }
            assertNull(LofitRepository(context).data.activeWorkout)
        }
    }

    @Test
    fun onboardingHasNoVoiceChoiceAndWorkoutCanEnableVoiceAfterward() {
        LofitRepository(context).apply {
            data.onboardingComplete = false
            data.activeWorkout!!.voiceCommandsEnabled = false
            save()
        }
        withMainActivity { scenario ->
            onView(withText("Voice commands")).check(doesNotExist())
            onView(withContentDescription("Voice commands")).check(doesNotExist())
            scenario.recreate()
            onView(withText("Voice commands")).check(doesNotExist())
            onView(withText("Get started")).perform(scrollTo(), tap())
            assertFalse(LofitRepository(context).data.activeWorkout!!.voiceCommandsEnabled)
            assertFalse(microphoneRunning())
            enableUnfilteredCommands()
            ready()
            scenario.recreate()
            ready()
        }
    }

    @Test
    fun defaultWorkoutKeepsMicrophoneOffAndManualTimersWorking() {
        LofitRepository(context).apply {
            data.activeWorkout =
                WorkoutSession(name = "Quiet workout", exercises = mutableListOf(item))
            save()
        }
        withMainActivity { scenario ->
            scenario.recreate()
            onView(withContentDescription("Start set 1 hold"))
                .perform(scrollTo(), waitForStableLayout())
            assertFalse(LofitRepository(context).data.activeWorkout!!.voiceCommandsEnabled)
            assertFalse(microphoneRunning())
            scenario.onActivity { it.onTimerVoiceCommand(item.plannedSets[0].id) }
            onView(withContentDescription("Start set 1 hold")).perform(tap())
            onView(withContentDescription("Stop set 1 hold")).check(matches(isDisplayed()))
            assertFalse(microphoneRunning())
        }
    }

    @Test
    fun workoutVoiceOptionStopsListeningKeepsManualTimersAndSurvivesRestart() {
        withMainActivity { scenario ->
            ready()
            lateinit var target: WorkoutVoiceTarget
            lateinit var service: WorkoutVoiceService
            scenario.onActivity {
                target = it.visibleWorkoutVoiceTarget()!!
                service = WorkoutVoiceService.current!!
            }
            onView(withContentDescription("Workout options")).perform(scrollTo(), tap())
            selectMenuItem("Voice commands")
            awaitMicrophone(false)
            assertFalse(LofitRepository(context).data.activeWorkout!!.voiceCommandsEnabled)
            scenario.onActivity {
                assertNull(it.visibleWorkoutVoiceTarget())
                it.onWorkoutVoiceCommand(VoiceCommand.DONE, target)
                service.onVoiceCommand(VoiceCommand.DONE, target)
            }
            assertEquals(0, LofitRepository(context).data.activeWorkout!!.setCount())
            scenario.moveToState(Lifecycle.State.CREATED)
            awaitMicrophone(false)
            scenario.moveToState(Lifecycle.State.RESUMED)
            onView(withContentDescription("Start set 1 hold"))
                .perform(scrollTo(), waitForStableLayout(), tap())
            onView(withContentDescription("Stop set 1 hold")).check(matches(isDisplayed()))
            assertFalse(microphoneRunning())
            onView(withContentDescription("Stop set 1 hold")).perform(tap())

            enableUnfilteredCommands()
            ready()
            assertTrue(LofitRepository(context).data.activeWorkout!!.voiceCommandsEnabled)
            onView(withContentDescription("Workout options")).perform(scrollTo(), tap())
            selectMenuItem("Voice commands")
            awaitMicrophone(false)
            scenario.recreate()
            onView(withContentDescription("Start set 1 hold"))
                .perform(scrollTo(), waitForStableLayout())
            assertFalse(microphoneRunning())
        }
        withMainActivity { scenario ->
            onView(withContentDescription("Start set 1 hold"))
                .perform(scrollTo(), waitForStableLayout())
            assertFalse(microphoneRunning())
            scenario.onActivity { assertNull(it.visibleWorkoutVoiceTarget()) }
            assertFalse(LofitRepository(context).data.activeWorkout!!.voiceCommandsEnabled)
        }
    }

    @Test
    fun workoutVoiceOptionResetsWhenStartingNextWorkout() {
        LofitRepository(context).apply {
            data.routines.add(data.activeWorkout!!.toRoutine())
            save()
        }
        withMainActivity {
            ready()
            val previousId = LofitRepository(context).data.activeWorkout!!.id
            onView(withText("Discard workout")).perform(scrollTo(), tap())
            awaitMicrophone(false)
            assertNull(LofitRepository(context).data.activeWorkout)
            onView(homeTile(R.string.nav_routines)).perform(tap())
            onView(withText("Start")).perform(scrollTo(), tap())
            onView(withContentDescription("Start set 1 hold"))
                .perform(scrollTo(), waitForStableLayout())
            val next = LofitRepository(context).data.activeWorkout!!
            assertNotEquals(previousId, next.id)
            assertFalse(next.voiceCommandsEnabled)
            assertFalse(microphoneRunning())
            enableUnfilteredCommands()
            ready()
        }
    }

    @Test
    fun settingsOffersTrainingAndWorkoutKeepsTheVoiceToggle() {
        withMainActivity { scenario ->
            fun navigate(label: String) {
                scenario.onActivity { activity ->
                    (activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
                            as DrawerLayout)
                        .openDrawer(GravityCompat.START, false)
                }
                onView(
                        org.hamcrest.Matchers.allOf(
                            withText(label),
                            isAssignableFrom(android.widget.Button::class.java),
                        )
                    )
                    .perform(tap())
                if (label == context.getString(R.string.nav_workout)) {
                    onView(withText(R.string.resume_active_workout)).perform(scrollTo(), tap())
                }
            }
            ready()
            navigate("Settings")
            onView(withText("Voice controls")).perform(scrollTo()).check(matches(isDisplayed()))
            val referenceButton = withText("Manage health access")
            onView(withText("Start training")).check(isLeftAlignedWith(referenceButton))
            onView(withText("Remove profile")).check(isRightAlignedWith(referenceButton))
            onView(withText("Voice commands")).check(doesNotExist())
            onView(withContentDescription("Voice commands")).check(doesNotExist())
            scenario.recreate()
            navigate("Settings")
            onView(withText("Voice controls")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withText("Voice commands")).check(doesNotExist())
            navigate(context.getString(R.string.nav_workout))
            ready()
            onView(withContentDescription("Workout options")).perform(scrollTo(), tap())
            selectMenuItem("Voice commands")
            awaitMicrophone(false)
            assertFalse(LofitRepository(context).data.activeWorkout!!.voiceCommandsEnabled)
        }
    }

    @Test
    fun voiceStartsAndStopsRunningTimerBeforeStartingNextSet() {
        withMainActivity { scenario ->
            ready()
            scenario.onActivity { it.onTimerVoiceCommand(item.plannedSets[0].id) }
            onView(withContentDescription("Stop set 1 hold")).check(matches(isDisplayed()))
            awaitMicrophone(true)
            onView(withContentDescription("Set 1 Active time"))
                .perform(
                    waitUntil("timer has advanced") {
                        (it as android.widget.TextView).text.toString().toInt() > 0
                    }
                )
            scenario.onActivity {
                it.onTimerVoiceCommand(item.plannedSets[1].id)
            }
            onView(withContentDescription("Stop set 1 hold")).check(matches(isDisplayed()))
            onView(withContentDescription("Set 1 Active time")).check { view, error ->
                if (error != null) throw error
                assertTrue((view as android.widget.TextView).text.toString().toInt() > 0)
            }
            onView(withContentDescription("Start set 2 hold")).check(matches(isDisplayed()))
            scenario.onActivity { it.onTimerVoiceCommand(item.plannedSets[0].id) }
            onView(withContentDescription("Start set 1 hold")).check(matches(isDisplayed()))
            assertTrue(
                LofitRepository(context)
                    .data
                    .activeWorkout!!
                    .exercises
                    .single()
                    .plannedSets[0]
                    .actualHoldSeconds!! > 0
            )
            awaitMicrophone(true)
            onView(withContentDescription("Set 1 done")).perform(tap())
            awaitMicrophone(true)
            scenario.onActivity { it.onTimerVoiceCommand(item.plannedSets[0].id) }
            onView(withContentDescription("Start set 1 hold")).check(matches(isDisplayed()))
            scenario.onActivity { it.onTimerVoiceCommand(item.plannedSets[1].id) }
            onView(withContentDescription("Stop set 2 hold")).check(matches(isDisplayed()))
        }
        awaitMicrophone(true)
    }

    @Test
    fun drawerStopsListeningButBackgroundAndRecreationKeepServiceAlive() {
        withMainActivity { scenario ->
            ready()
            scenario.onActivity { activity ->
                val drawer =
                    activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
                        as DrawerLayout
                drawer.openDrawer(GravityCompat.START, false)
            }
            awaitMicrophone(false)
            scenario.onActivity { activity ->
                activity.onTimerVoiceCommand(item.plannedSets[0].id)
                val drawer =
                    activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
                        as DrawerLayout
                drawer.closeDrawer(GravityCompat.START, false)
            }
            onView(withContentDescription("Start set 1 hold")).check(matches(isDisplayed()))
            awaitMicrophone(true)
            scenario.moveToState(Lifecycle.State.CREATED)
            awaitMicrophone(true)
            scenario.onActivity { it.onTimerVoiceCommand(item.plannedSets[0].id) }
            scenario.moveToState(Lifecycle.State.RESUMED)
            ready()
            scenario.recreate()
            ready()
        }
        awaitMicrophone(true)
    }

    @Test
    fun oneSpokenTimeStartsAndSecondSpokenTimeStopsWithoutDuplicateToggles() {
        withMainActivity { scenario ->
            ready()
            val bytes =
                instrumentation.context.assets.open("voice-time/time-natural.pcm").use {
                    it.readBytes()
                }
            val buffer = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val audio = ShortArray(bytes.size / 2) { buffer.short }
            TimeKeywordDetector(context).use { detector ->
                var commands = 0
                fun speak() {
                    for (offset in audio.indices step 320) {
                        if (
                            detector.accept(
                                audio.copyOfRange(offset, minOf(offset + 320, audio.size))
                            ) == VoiceCommand.TIME
                        ) {
                            commands++
                            scenario.onActivity { it.onTimerVoiceCommand(item.plannedSets[0].id) }
                        }
                    }
                }
                speak()
                assertEquals(1, commands)
                onView(withContentDescription("Stop set 1 hold")).check(matches(isDisplayed()))
                awaitMicrophone(true)
                speak()
                assertEquals(2, commands)
                onView(withContentDescription("Start set 1 hold")).check(matches(isDisplayed()))
            }
        }
    }

    @Test
    fun voiceStopsFailureTimerEvenAfterItsOnlySetIsMarkedDone() {
        LofitRepository(context).apply {
            data.activeWorkout!!.exercises.single().plannedSets.apply {
                removeAt(1)
                single().type = SetType.FAILURE
                single().holdSeconds = 1
            }
            save()
        }
        withMainActivity { scenario ->
            ready()
            onView(withContentDescription("Start set 1 hold")).perform(tap())
            onView(withContentDescription("Set 1 done")).perform(waitUntilMatches(isChecked()))
            awaitMicrophone(true)
            scenario.onActivity { it.onTimerVoiceCommand(item.plannedSets[0].id) }
            onView(withContentDescription("Start set 1 hold")).check(matches(isDisplayed()))
            awaitMicrophone(true)
            scenario.onActivity {
                it.onWorkoutVoiceCommand(VoiceCommand.SKIP, it.visibleWorkoutVoiceTarget()!!)
            }
            awaitMicrophone(false)
            assertTrue(
                LofitRepository(context)
                    .data
                    .activeWorkout!!
                    .exercises
                    .single()
                    .plannedSets
                    .single()
                    .actualHoldSeconds!! >= 1
            )
        }
    }

    @Test
    fun scrollingRejectsHiddenTimerWhileVisibleRepetitionSetRemainsEligible() {
        LofitRepository(context).apply {
            data.activeWorkout!!
                .exercises
                .add(
                    WorkoutExercise(
                        exerciseId = catalogId("barbell-squat"),
                        plannedSets = MutableList(20) { PlannedSet() },
                    )
                )
            save()
        }
        withMainActivity { scenario ->
            ready()
            onView(withText("Finish workout")).perform(scrollTo())
            awaitMicrophone(true)
            scenario.onActivity {
                assertNull(it.visibleWorkoutVoiceTarget()!!.timer)
                assertNotNull(it.visibleWorkoutVoiceTarget()!!.done)
                it.onTimerVoiceCommand(item.plannedSets[0].id)
            }
            ready()
        }
    }

    @Test
    fun scaleModeListensForDoneAndManualModeCanStartTimer() {
        LofitRepository(context).apply {
            data.craneScale = CraneScaleDevice("AA:BB:CC:DD:EE:01", "Scale")
            val scale =
                Exercise(
                    catalogId("voice-scale"),
                    "Voice Scale",
                    ExerciseType.TIMED,
                    false,
                    "Forearms",
                    "",
                    weighted = true,
                    liveMeasurement = true,
                )
            data.exercises.add(scale)
            item = item.copy(exerciseId = scale.id)
            data.activeWorkout!!.exercises[0] = item
            save()
        }
        withMainActivity { scenario ->
            onView(withContentDescription("Voice Scale live weight graph"))
                .perform(scrollTo(), waitForStableLayout())
            awaitMicrophone(true)
            scenario.onActivity {
                assertNull(it.visibleWorkoutVoiceTarget()!!.timer)
                assertEquals(item.plannedSets[0].id, it.visibleWorkoutVoiceTarget()!!.done!!.setId)
                it.onTimerVoiceCommand(item.plannedSets[0].id)
            }
            onView(withContentDescription("Options for Voice Scale")).perform(scrollTo(), tap())
            selectMenuItem("Use crane scale")
            ready()
            scenario.onActivity { it.onTimerVoiceCommand(item.plannedSets[0].id) }
            onView(withContentDescription("Stop set 1 hold")).check(matches(isDisplayed()))
        }
    }
}
