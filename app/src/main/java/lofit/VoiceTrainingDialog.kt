package lofit

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle

internal class VoiceTrainingDialog(private val activity: AppCompatActivity) {
    private val store by lazy { VoiceProfileStore(activity) }
    private var active: AlertDialog? = null
    private var pendingStart: (() -> Unit)? = null
    private val permission =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                if (activity.lifecycle.currentState == Lifecycle.State.RESUMED) resume()
            } else {
                pendingStart = null
                message("Allow microphone access in app settings to train your voice.")
            }
        }

    private fun message(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    fun hasProfile() = store.exists()

    fun show(forWorkout: Boolean = false, onComplete: () -> Unit) {
        if (hasProfile()) return onComplete()
        val dialog =
            AlertDialog.Builder(activity)
                .setTitle("Voice training")
                .setMessage(
                    "Say each command five times with your usual microphone. Backups include your voice profile. Audio is discarded. Other voices may still get through." +
                        if (forWorkout) "\n\nSkip to allow any voice for this workout." else ""
                )
                .setPositiveButton("Start") { _, _ ->
                    if (
                        activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                    )
                        start(onComplete)
                    else {
                        pendingStart = { start(onComplete) }
                        permission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
                .setNegativeButton("Cancel", null)
        if (forWorkout) dialog.setNeutralButton("Skip") { _, _ -> onComplete() }
        dialog.show()
    }

    fun removeProfile(onRemoved: () -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle("Delete voice profile?")
            .setMessage("When voice commands are on, anyone can use them.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                runCatching { store.delete() }
                    .onSuccess {
                        WorkoutVoiceService.current?.resetVoice()
                        onRemoved()
                        message("Voice profile deleted")
                    }
                    .onFailure { message("Could not delete voice profile") }
            }
            .show()
    }

    fun resume() {
        val start = pendingStart ?: return
        if (
            activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
        )
            return
        pendingStart = null
        start()
    }

    fun cancel() {
        active?.dismiss()
    }

    private fun start(onComplete: () -> Unit) {
        val service = WorkoutVoiceService.current
        val training = VoiceTraining()
        val dialog =
            AlertDialog.Builder(activity)
                .setTitle("Voice training")
                .setMessage("Preparing microphone…")
                .setNegativeButton("Cancel", null)
                .show()
        active = dialog
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val handler = Handler(Looper.getMainLooper())
        val timeout = Runnable {
            dialog.dismiss()
            message("Voice training timed out. Check your microphone and try again.")
        }
        handler.postDelayed(timeout, 45_000)
        fun prompt(retry: Boolean) {
            if (!retry) {
                handler.removeCallbacks(timeout)
                handler.postDelayed(timeout, 45_000)
            }
            val word =
                when (training.command) {
                    VoiceCommand.TIME -> "time"
                    VoiceCommand.DONE -> "done"
                    VoiceCommand.SKIP -> "skip"
                    null -> return
                }
            dialog.setTitle("Say “$word”")
            val progress = "${training.repetition} of ${VoiceTraining.REPETITIONS}"
            dialog.setMessage(if (retry) "Try again · $progress" else "Listening · $progress")
        }
        val listener =
            object : VoiceTrainingListener {
                override fun ready() {
                    if (dialog.isShowing) prompt(false)
                }

                override fun sample(sample: VoiceSample) {
                    if (!dialog.isShowing) return
                    val accepted = training.add(sample)
                    val profile = training.profile ?: return prompt(!accepted)
                    runCatching { store.save(profile) }
                        .onSuccess {
                            onComplete()
                            message(
                                if (service?.runtime?.session?.enabled == true) "Voice filter on"
                                else "Voice profile saved"
                            )
                        }
                        .onFailure { message("Could not save voice profile") }
                    dialog.dismiss()
                }

                override fun failed() {
                    dialog.dismiss()
                    message("Voice training unavailable. Check your microphone and try again.")
                }
            }
        // Settings can train without an active workout or a foreground service.
        val standalone =
            if (service == null)
                OfflineTimerVoice(activity.applicationContext, { _, _ -> }, listener::failed)
            else null
        dialog.setOnDismissListener {
            active = null
            handler.removeCallbacks(timeout)
            standalone?.close()
            service?.resetVoice()
        }
        standalone?.train(listener) ?: service?.startTraining(listener)
    }
}
