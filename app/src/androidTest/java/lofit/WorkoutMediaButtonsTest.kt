package lofit

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.session.MediaSessionManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.KeyEvent
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class WorkoutMediaButtonsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val sessions = context.getSystemService(MediaSessionManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)

    @Before
    fun setup() {
        context.clearRepositoryTestData()
        instrumentation.ensurePermission(Manifest.permission.POST_NOTIFICATIONS)
        instrumentation.uiAutomation.adoptShellPermissionIdentity(
            Manifest.permission.MEDIA_CONTENT_CONTROL
        )
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.bodyMetricsEnabled = false
            data.soundCuesEnabled = false
            save()
        }
    }

    @After
    fun cleanup() {
        context.clearRepositoryTestData()
        instrumentation.uiAutomation.dropShellPermissionIdentity()
    }

    private fun await(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5000
        while (!condition()) {
            check(SystemClock.uptimeMillis() < deadline) { "Timed out waiting for $description" }
            SystemClock.sleep(16)
        }
    }

    private fun dispatch(command: String) {
        val result =
            instrumentation.uiAutomation.executeShellCommand("cmd media_session dispatch $command")
        ParcelFileDescriptor.AutoCloseInputStream(result).use { it.readBytes() }
    }

    private fun hasPriority() = sessions.mediaKeyEventSessionPackageName == context.packageName

    private fun workout() {
        LofitRepository(context).apply {
            data.mediaControlsEnabled = true
            data.mediaButtons =
                mapOf(
                    WorkoutControl.COMPLETE to MediaButton.PLAY_PAUSE,
                    WorkoutControl.SKIP to MediaButton.STOP,
                    WorkoutControl.ADD to MediaButton.NEXT,
                    WorkoutControl.SUBTRACT to MediaButton.PREVIOUS,
                )
            data.activeWorkout =
                WorkoutSession(
                    name = "Headset test",
                    defaultRestSeconds = 60,
                    exercises =
                        mutableListOf(
                            WorkoutExercise(
                                exerciseId = catalogId("plank"),
                                plannedSets =
                                    mutableListOf(
                                        PlannedSet(holdSeconds = 60),
                                        PlannedSet(holdSeconds = 60),
                                    ),
                            )
                        ),
                )
            save()
        }
    }

    @Test
    fun settingsLearnMoveCancelAndClearOutsideWorkout() {
        withMainActivity { scenario ->
            openTestScreen(R.string.nav_settings)
            onView(withText("Media controls")).perform(scrollTo(), click())
            onView(withContentDescription("Map Skip Rest")).perform(scrollTo(), click())
            await("capture") { hasPriority() }
            dispatch("next")
            await("saved assignment") {
                LofitRepository(context).data.mediaButtons[WorkoutControl.SKIP] == MediaButton.NEXT
            }
            await("capture released") { !hasPriority() }
            scenario.recreate()
            openTestScreen(R.string.nav_settings)
            onView(withContentDescription("Map Skip Rest")).check(matches(withText("Next")))
            onView(withContentDescription("Map Add Rest")).perform(scrollTo(), click())
            await("new capture") { hasPriority() }
            dispatch("next")
            await("moved button") {
                LofitRepository(context).data.mediaButtons ==
                    mapOf(WorkoutControl.ADD to MediaButton.NEXT)
            }
            onView(withContentDescription("Map Skip Rest")).check(matches(withText("Map")))
            onView(withContentDescription("Map Add Rest")).perform(scrollTo(), click())
            onView(withText("Cancel")).inRoot(isDialog()).perform(click())
            onView(withContentDescription("Map Add Rest"))
                .check(matches(withText("Next")))
                .perform(click())
            onView(withText("Clear")).inRoot(isDialog()).perform(click())
            assertTrue(LofitRepository(context).data.mediaButtons.isEmpty())
            await("session closed") { !hasPriority() }
        }
    }

    private fun musicPlaying() =
        audio.activePlaybackConfigurations.any {
            it.audioAttributes.contentType == AudioAttributes.CONTENT_TYPE_MUSIC
        }

    private fun waitFor(description: String, condition: (WorkoutVoiceSession) -> Boolean) {
        await(description) {
            var ready = false
            instrumentation.runOnMainSync {
                ready = WorkoutVoiceService.currentRuntime?.session?.let(condition) == true
            }
            ready
        }
    }

    private fun withMusic(test: () -> Unit) {
        val connection =
            object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) = Unit

                override fun onServiceDisconnected(name: ComponentName) = Unit
            }
        val intent = Intent(instrumentation.context, TestMusicService::class.java)
        assertTrue(context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
        try {
            await("music playing", ::musicPlaying)
            test()
        } finally {
            context.unbindService(connection)
        }
    }

    @Test
    fun backgroundCommandsTakePriorityOverMusicAndReleaseAtWorkoutEnd() {
        workout()
        withMusic {
            await("other music owns headset") {
                musicPlaying() &&
                    sessions.mediaKeyEventSessionPackageName == instrumentation.context.packageName
            }
            withMainActivity {
                await("workout priority") { hasPriority() }
            }
            dispatch("play-pause")
            waitFor("hold started") { it.activeHoldPlannedSetId != null }
            dispatch("pause")
            var end = 0L
            waitFor("hold logged") {
                end = it.restEndsAt
                it.activeHoldPlannedSetId == null && end > SystemClock.elapsedRealtime()
            }
            dispatch("play")
            dispatch("next")
            waitFor("rest extended once") { it.restEndsAt == end + 15000L }
            dispatch("previous")
            waitFor("rest reduced") { it.restEndsAt == end }
            dispatch("stop")
            waitFor("rest skipped") { it.restEndsAt == 0L && it.activeHoldPlannedSetId == null }
            assertEquals(1, LofitRepository(context).data.activeWorkout!!.setCount())
            assertTrue(musicPlaying())
            instrumentation.runOnMainSync { WorkoutVoiceService.stop() }
            await("music regains headset") {
                sessions.mediaKeyEventSessionPackageName == instrumentation.context.packageName
            }
            assertTrue(musicPlaying())
        }
    }

    @Test
    fun sharedButtonStartsLogsAndSkipsWithoutTriggeringTheNextSet() {
        workout()
        withMainActivity {
            openTestScreen(R.string.nav_settings)
            onView(withContentDescription("Map Skip Rest")).perform(scrollTo(), click())
            onView(withText("Skip Rest")).inRoot(isDialog()).check(matches(isDisplayed()))
            await("capture") { hasPriority() }
            dispatch("play-pause")
            await("shared assignment saved") {
                val saved = LofitRepository(context).data.mediaButtons
                saved[WorkoutControl.COMPLETE] == MediaButton.PLAY_PAUSE &&
                    saved[WorkoutControl.SKIP] == MediaButton.PLAY_PAUSE
            }
            for (label in listOf("Skip Rest", "Start Timer / Mark Done")) {
                onView(withContentDescription("Map $label"))
                    .check(matches(withText("Play / pause")))
            }
        }
        dispatch("play-pause")
        waitFor("hold started") { it.activeHoldPlannedSetId != null }
        dispatch("play-pause")
        waitFor("rest started") { it.activeHoldPlannedSetId == null && it.restEndsAt > 0L }
        dispatch("play-pause")
        waitFor("rest skipped only") { it.restEndsAt == 0L && it.activeHoldPlannedSetId == null }
        val saved = LofitRepository(context).data.activeWorkout!!
        assertEquals(1, saved.setCount())
        dispatch("play-pause")
        waitFor("next hold started") {
            it.activeHoldPlannedSetId == saved.exercises.single().plannedSets.last().id
        }
    }

    @Test
    fun workoutReclaimsKeysWhenMusicStartsLater() {
        workout()
        withMainActivity {
            await("idle session without continuous playback") {
                hasPriority() && !audio.isMusicActive
            }
            withMusic {
                await("workout owns keys during new playback") {
                    hasPriority() &&
                        audio.activePlaybackConfigurations.any {
                            it.audioAttributes.contentType ==
                                AudioAttributes.CONTENT_TYPE_SONIFICATION
                        }
                }
                dispatch("play")
                waitFor("hold running") { it.activeHoldPlannedSetId != null }
                assertTrue(musicPlaying())
            }
            await("music stopped and priority retained") { hasPriority() && !audio.isMusicActive }
            dispatch("play")
            waitFor("hold logged") { it.activeHoldPlannedSetId == null && it.restEndsAt > 0L }
        }
    }

    @Test
    fun marksVisibleRepetitionSetWithoutStartingAnOffscreenTimer() {
        workout()
        val reps =
            WorkoutExercise(
                exerciseId = catalogId("barbell-squat"),
                plannedSets = MutableList(20) { PlannedSet(weightKg = 55.0, reps = 8) },
            )
        LofitRepository(context).apply {
            data.activeWorkout!!.exercises.add(reps)
            save()
        }
        withMainActivity {
            onView(withText("Finish workout")).perform(scrollTo())
            waitFor("visible squat") { it.preferredExerciseId == reps.id }
            await("headset control") { hasPriority() }
            dispatch("play-pause")
            waitFor("rest") { it.restEndsAt > 0L && it.activeHoldPlannedSetId == null }
            val saved = LofitRepository(context).data.activeWorkout!!
            assertTrue(saved.exercises.first().sets.isEmpty())
            val logged = saved.exercises.last().sets.single()
            assertEquals(reps.plannedSets.first().id, logged.plannedSetId)
            assertEquals(55.0, logged.weightKg, 0.0)
            assertEquals(8, logged.reps)
        }
    }

    @Test
    fun learningOverridesWorkoutAndIgnoresKeyUpAndRepeats() {
        workout()
        withMainActivity {
            await("workout priority") { hasPriority() }
            openTestScreen(R.string.nav_settings)
            onView(withContentDescription("Map Add Rest")).perform(scrollTo(), click())
            await("listening") {
                sessions.getActiveSessions(null).any {
                    it.packageName == context.packageName &&
                        it.playbackState!!.actions and MediaButton.REWIND.actions != 0L
                }
            }
            dispatch("play")
            await("mapped") {
                LofitRepository(context).data.mediaButtons[WorkoutControl.ADD] ==
                    MediaButton.PLAY_PAUSE
            }
            onView(withContentDescription("Map Add Rest")).check(matches(withText("Play / pause")))
            val controller =
                sessions.getActiveSessions(null).single { it.packageName == context.packageName }
            await("capture ended") {
                controller.playbackState!!.actions and MediaButton.REWIND.actions == 0L
            }
            controller.dispatchMediaButtonEvent(
                KeyEvent(0, 1, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK, 1)
            )
            controller.dispatchMediaButtonEvent(
                KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HEADSETHOOK)
            )
            controller.transportControls.play()
            waitFor("one rest") {
                it.activeHoldPlannedSetId == null &&
                    it.restEndsAt - SystemClock.elapsedRealtime() in 1..15000L
            }
            onView(withText("Media controls")).perform(scrollTo(), click())
            await("disabled") { !hasPriority() }
        }
    }
}
