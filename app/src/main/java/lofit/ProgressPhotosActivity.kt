package lofit

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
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

internal class ProgressPhotosActivity : AppCompatActivity() {
    private val ui by lazy { LofitViews(this, ExercisePictures(this)) { BiologicalGender.MALE } }
    private val date =
        DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm").withZone(ZoneId.systemDefault())
    private var pose = PhotoPose.FRONT
    private var photos = emptyList<ProgressPhoto>()
    private var fps = 2
    private var playing = false
    private var display: Job? = null
    private val picture by lazy {
        ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    }
    private val empty by lazy { ui.emptyText("") }
    private val caption by lazy { ui.metaText("").apply { gravity = Gravity.CENTER } }
    private val timeline by lazy { SeekBar(this).apply { contentDescription = "Timelapse frame" } }
    private val delete by lazy { ui.smallButton("Delete") { confirmDelete() } }
    private val play by lazy {
        ui.smallButton(getString(R.string.play_timelapse)) {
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
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (it.resultCode == RESULT_OK) load()
        }
    private val createVideo =
        registerForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) {
            it?.let(::exportVideo)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        pose = PhotoPose.entries[savedInstanceState?.getInt("pose") ?: 0]
        fps = savedInstanceState?.getInt("fps") ?: 2
        updateSpeed()
        val page =
            ui.page(getString(R.string.progress_photos), scrollable = false) { body ->
                val choices = ui.choiceGroup(PhotoPose.entries.map { it.label }, pose.ordinal)
                choices.setOnCheckedChangeListener { group, _ ->
                    pose = PhotoPose.entries[ui.selectedChoice(group)]
                    load()
                }
                body.addView(choices)
                body.addView(
                    FrameLayout(this).apply {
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
                                Intent(this, ProgressCameraActivity::class.java)
                                    .putExtra(ProgressCameraActivity.POSE, pose.name)
                                    .putExtra(
                                        ProgressCameraActivity.CHIME,
                                        intent.getBooleanExtra(ProgressCameraActivity.CHIME, true),
                                    )
                            )
                        },
                    )
                )
                body.addView(ui.metaText("Manual backups include progress photos."))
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
        setInsetContent(FrameLayout(this).apply { addView(page) })
        load(savedInstanceState?.getInt("index"))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("pose", pose.ordinal)
        outState.putInt("index", timeline.progress)
        outState.putInt("fps", fps)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        pause()
        super.onPause()
    }

    override fun onDestroy() {
        exportDialog?.dismiss()
        super.onDestroy()
    }

    private fun updateSpeed() {
        speed.text = getString(R.string.timelapse_fps, fps)
    }

    private fun load(index: Int? = null) {
        display?.cancel()
        playing = false
        photos = ProgressPhotos(this, pose).list()
        picture.setImageDrawable(null)
        picture.contentDescription = null
        caption.text = ""
        empty.text = getString(R.string.timelapse_empty, pose.label.lowercase())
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
        display = lifecycleScope.launch {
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
                    getString(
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
        AlertDialog.Builder(this)
            .setTitle("Delete photo?")
            .setMessage("${pose.label} · ${date.format(Instant.ofEpochMilli(photo.time))}")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                if (photo.file.delete()) load(index)
                else Toast.makeText(this, "Could not delete photo", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun exportVideo(uri: Uri) {
        val frames = photos
        val rate = fps
        exportDialog =
            AlertDialog.Builder(this).setTitle("Exporting timelapse…").setCancelable(false).show()
        lifecycleScope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    runCatching {
                        val video = File.createTempFile("timelapse-", ".mp4", cacheDir)
                        try {
                            Timelapse.write(video, frames, rate)
                            checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { output
                                ->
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
                    this@ProgressPhotosActivity,
                    if (result.isSuccess) "Timelapse saved" else "Export failed",
                    Toast.LENGTH_SHORT,
                )
                .show()
        }
    }
}
