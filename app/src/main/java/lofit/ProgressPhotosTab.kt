package lofit

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnAttach
import androidx.core.view.doOnDetach
import androidx.core.view.isVisible
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ProgressPhotosTab(
    private val activity: AppCompatActivity,
    private val ui: LofitViews,
    private val chime: () -> Boolean,
) : DefaultLifecycleObserver {
    init {
        activity.lifecycle.addObserver(this)
    }

    private var index: Int? = null
    private val date =
        DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm").withZone(ZoneId.systemDefault())
    private var pose = PhotoPose.FRONT
    private var photos = emptyList<ProgressPhoto>()
    private var fps = 2
    private var playing = false
    private var display: Job? = null
    private val picture by lazy {
        ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    }
    private val empty by lazy { ui.emptyText("") }
    private val caption by lazy { ui.metaText("").apply { gravity = Gravity.CENTER } }
    private val timeline by lazy {
        SeekBar(activity).apply { contentDescription = "Timelapse frame" }
    }
    private val delete by lazy { ui.smallButton("Delete") { confirmDelete() } }
    private val play by lazy {
        ui.smallButton(activity.getString(R.string.play_timelapse)) {
            if (playing) pause()
            else
                showPhoto(if (timeline.progress == photos.lastIndex) 0 else timeline.progress, true)
        }
    }
    private val speed by lazy {
        ui.smallButton("") {
            fps = if (fps == 8) 1 else fps * 2
            updateSpeed()
        }
    }
    private val export by lazy {
        ui.smallButton("Export MP4") {
            pause()
            createVideo.launch("lofit-${pose.label.lowercase()}-timelapse.mp4")
        }
    }
    private var exportDialog: AlertDialog? = null
    private val camera =
        activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == Activity.RESULT_OK) load()
        }
    private val createVideo =
        activity.registerForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) {
            it?.let(::exportVideo)
        }

    fun restore(state: Bundle) {
        pose = PhotoPose.entries[state.getInt("pose")]
        fps = state.getInt("fps", 2)
        index = state.getInt("index", -1).takeIf { it >= 0 }
    }

    fun save(state: Bundle) {
        state.putInt("pose", pose.ordinal)
        state.putInt("index", if (photos.isEmpty()) index ?: -1 else timeline.progress)
        state.putInt("fps", fps)
    }

    fun content(): View {
        (panel.parent as? ViewGroup)?.removeView(panel)
        panel.doOnAttach {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            panel.doOnDetach {
                display?.cancel()
                playing = false
                if (photos.isNotEmpty()) index = timeline.progress
                photos = emptyList()
                picture.setImageDrawable(null)
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            updateSpeed()
            load(index)
        }
        return panel
    }

    private val panel by lazy {
        val page =
            LinearLayout(activity).also { body ->
                body.orientation = LinearLayout.VERTICAL
                val choices = ui.choiceGroup(PhotoPose.entries.map { it.label }, pose.ordinal)
                choices.setOnCheckedChangeListener { group, _ ->
                    pose = PhotoPose.entries[ui.selectedChoice(group)]
                    load()
                }
                body.addView(choices)
                body.addView(
                    FrameLayout(activity).apply {
                        addView(picture)
                        addView(empty, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
                    },
                    LinearLayout.LayoutParams(-1, 0, 1f),
                )
                body.addView(caption)
                body.addView(timeline, LinearLayout.LayoutParams(-1, ui.dp(44)))
                body.addView(ui.horizontalActions(play, speed, export))
                body.addView(
                    ui.horizontalActions(
                        delete,
                        ui.actionButton("Add photo") {
                            pause()
                            camera.launch(
                                Intent(activity, ProgressCameraActivity::class.java)
                                    .putExtra(ProgressCameraActivity.POSE, pose.name)
                                    .putExtra(
                                        ProgressCameraActivity.CHIME,
                                        chime(),
                                    )
                            )
                        },
                    )
                )
            }
        timeline.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) = pause()

                override fun onStopTrackingTouch(bar: SeekBar) = Unit

                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) showPhoto(progress)
                }
            }
        )
        page
    }

    override fun onPause(owner: LifecycleOwner) = pause()

    override fun onDestroy(owner: LifecycleOwner) {
        exportDialog?.dismiss()
    }

    private fun updateSpeed() {
        speed.text = activity.getString(R.string.timelapse_fps, fps)
    }

    private fun load(index: Int? = null) {
        display?.cancel()
        playing = false
        this.index = null
        photos = ProgressPhotos(activity, pose).list()
        picture.setImageDrawable(null)
        picture.contentDescription = null
        caption.text = ""
        empty.text = activity.getString(R.string.timelapse_empty, pose.label.lowercase())
        empty.isVisible = photos.isEmpty()
        delete.isVisible = photos.isNotEmpty()
        timeline.max = photos.lastIndex.coerceAtLeast(0)
        listOf(timeline, play, speed, export).forEach { it.isVisible = photos.size >= 2 }
        if (photos.isNotEmpty()) showPhoto(minOf(index ?: photos.lastIndex, photos.lastIndex))
    }

    private fun showPhoto(index: Int, loop: Boolean = false) {
        display?.cancel()
        playing = loop
        play.setText(if (loop) R.string.pause_timelapse else R.string.play_timelapse)
        timeline.progress = index
        delete.isEnabled = false
        display =
            activity.lifecycleScope.launch {
                var next = index
                do {
                    val start = SystemClock.uptimeMillis()
                    val photo = photos[next]
                    val bitmap =
                        withContext(Dispatchers.IO) {
                            runCatching { photo.decode(if (loop) 960 else 1440) }.getOrNull()
                        }
                    picture.setImageBitmap(bitmap)
                    empty.isVisible = bitmap == null
                    if (bitmap == null) empty.setText(R.string.unreadable_photo)
                    timeline.progress = next
                    caption.text =
                        activity.getString(
                            R.string.timelapse_frame,
                            date.format(Instant.ofEpochMilli(photo.time)),
                            next + 1,
                            photos.size,
                        )
                    picture.contentDescription = "${pose.label} photo ${next + 1}"
                    if (!loop || bitmap == null) {
                        playing = false
                        play.setText(R.string.play_timelapse)
                        delete.isEnabled = true
                        break
                    }
                    next = (next + 1) % photos.size
                    delay(start + 1000 / fps - SystemClock.uptimeMillis())
                } while (playing)
            }
    }

    private fun pause() {
        if (playing) showPhoto(timeline.progress)
    }

    private fun confirmDelete() {
        val index = timeline.progress
        val photo = photos[index]
        AlertDialog.Builder(activity)
            .setTitle("Delete photo?")
            .setMessage("${pose.label} · ${date.format(Instant.ofEpochMilli(photo.time))}")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                if (photo.file.delete()) load(index)
                else Toast.makeText(activity, "Could not delete photo", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun exportVideo(uri: Uri) {
        val frames = photos
        val rate = fps
        exportDialog =
            AlertDialog.Builder(activity)
                .setTitle("Exporting timelapse…")
                .setCancelable(false)
                .show()
        activity.lifecycleScope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    runCatching {
                        val video = File.createTempFile("timelapse-", ".mp4", activity.cacheDir)
                        try {
                            Timelapse.write(video, frames, rate)
                            checkNotNull(activity.contentResolver.openOutputStream(uri, "wt"))
                                .use { output ->
                                    video.inputStream().use { it.copyTo(output) }
                                }
                        } finally {
                            video.delete()
                        }
                    }
                }
            exportDialog?.dismiss()
            exportDialog = null
            Toast.makeText(
                    activity,
                    if (result.isSuccess) "Timelapse saved" else "Export failed",
                    Toast.LENGTH_SHORT,
                )
                .show()
        }
    }
}
