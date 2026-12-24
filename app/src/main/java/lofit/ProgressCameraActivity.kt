package lofit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.os.Bundle
import android.os.CountDownTimer
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.Toast
import androidx.appcompat.widget.AppCompatImageView
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ProgressCameraActivity : CameraActivity(), SensorEventListener {
    companion object {
        const val POSE = "pose"
        const val CHIME = "poseChime"
        private const val HINTS = "poseHints"
    }

    private val pose by lazy { PhotoPose.valueOf(requireNotNull(intent.getStringExtra(POSE))) }
    private val photos by lazy { ProgressPhotos(this, pose) }
    private val anchor by lazy { photos.list().firstOrNull() }
    private val sensors by lazy { getSystemService(SensorManager::class.java)!! }
    private var angle: PhoneAngle? = null
    private val level by lazy { ui.metaText("").apply { gravity = Gravity.CENTER } }
    private val tracker by lazy { PhotoPoseTracker(applicationContext, pose) }
    private var referenceFrame: BodyFrame? = null
    private var alignment = PoseAlignment()
    private var tracking = false
    private var capturing = false
    private val autoCapture by lazy {
        ui.smallButton("Auto capture") { setAutoCapture(!alignment.armed) }
            .apply {
                isEnabled = false
            }
    }
    override val frameAnalyzer = ImageAnalysis.Analyzer(::analyzeFrame)
    private val poseStatus by lazy { ui.metaText("").apply { gravity = Gravity.CENTER } }
    private val chime by lazy { soundSwitch("Pose chime") }
    private val voiceHints by lazy { soundSwitch("Voice hints") }
    private lateinit var sounds: PoseSounds

    private fun soundSwitch(label: String) =
        Switch(this).apply {
            text = label
            textSize = 14f
            setTextColor(ui.color(R.color.cream))
            switchPadding = ui.dp(8)
            minHeight = ui.dp(48)
        }

    private val counter by lazy {
        ui.titleText("").apply {
            gravity = Gravity.TOP or Gravity.END
            setPadding(0, 0, ui.dp(16), 0)
            textSize = 64f
            setShadowLayer(10f, 0f, 0f, Color.BLACK)
        }
    }
    private var delay = 0
    private var countdown: CountDownTimer? = null
    private val timer by lazy {
        ui.smallButton("") {
            delay = (delay + 5) % 15
            updateTimer()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        delay = savedInstanceState?.getInt("delay") ?: 0
        chime.isChecked =
            savedInstanceState?.getBoolean(CHIME) ?: intent.getBooleanExtra(CHIME, true)
        volumeControlStream = AudioManager.STREAM_MUSIC
        voiceHints.isChecked =
            savedInstanceState?.getBoolean(HINTS) ?: intent.getBooleanExtra(CHIME, true)
        sounds = PoseSounds(applicationContext)
        chime.setOnCheckedChangeListener { _, enabled -> if (enabled) sounds.playChime() }
        voiceHints.setOnCheckedChangeListener { _, enabled -> if (!enabled) sounds.stopHints() }
        updateTimer()
        val guide = framingGuide()
        val overlay = ui.smallButton("Hide overlay") {}
        overlay.setOnClickListener {
            guide.isVisible = !guide.isVisible
            overlay.text = if (guide.isVisible) "Hide overlay" else "Show overlay"
        }
        // Keep CameraX's viewport and the timelapse at the same aspect on every screen.
        val frame =
            object : FrameLayout(this) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        val unit =
                            minOf(
                                MeasureSpec.getSize(widthMeasureSpec) / 3,
                                MeasureSpec.getSize(heightMeasureSpec) / 4,
                            )
                        super.onMeasure(
                            MeasureSpec.makeMeasureSpec(unit * 3, MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(unit * 4, MeasureSpec.EXACTLY),
                        )
                    }
                }
                .apply {
                    addView(preview)
                    addView(guide)
                    addView(counter)
                }
        val layout =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(
                    ui.titleText("${pose.label} · Progress photo").apply {
                        gravity = Gravity.CENTER
                    }
                )
                addView(ui.horizontalActions(level, chime))
                addView(
                    FrameLayout(context).apply {
                        addView(frame, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
                    },
                    LinearLayout.LayoutParams(-1, 0, 1f),
                )
                addView(ui.horizontalActions(poseStatus, voiceHints))
                addView(ui.horizontalActions(switchCamera, overlay, timer))
                addView(
                    ui.horizontalActions(shutter, autoCapture),
                    LinearLayout.LayoutParams(-1, -2).apply {
                        setMargins(ui.dp(6), ui.dp(4), ui.dp(6), ui.dp(8))
                    },
                )
            }
        installCamera(
            layout,
            savedInstanceState,
            preferFront = anchor?.frontCamera ?: true,
            zoom = false,
        )
        preview.previewStreamState.observe(this) { state ->
            if (state != PreviewView.StreamState.STREAMING && alignment.armed) setAutoCapture(false)
            else updateAutoButton()
        }
    }

    private fun framingGuide(): View {
        val reference = anchor
        val guide =
            object : AppCompatImageView(this) {
                    private val line =
                        Paint().apply {
                            color = Color.WHITE
                            strokeWidth = ui.dp(1).toFloat()
                            setShadowLayer(3f, 0f, 0f, Color.BLACK)
                        }

                    override fun onDraw(canvas: Canvas) {
                        if (drawable != null) {
                            super.onDraw(canvas)
                            return
                        }
                        // Keep the framing margins independent of the chosen crop.
                        canvas.drawLine(width * .5f, 0f, width * .5f, height.toFloat(), line)
                        canvas.drawLine(0f, height * .08f, width.toFloat(), height * .08f, line)
                        canvas.drawLine(0f, height * .92f, width.toFloat(), height * .92f, line)
                    }
                }
                .apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    alpha = .35f
                    contentDescription = "Framing guide"
                }
        if (reference == null) prepareTracking(null)
        else {
            lifecycleScope.launch {
                val bitmap =
                    withContext(Dispatchers.IO) {
                        runCatching { reference.decode(1440) }.getOrNull()
                    }
                if (bitmap == null)
                    Toast.makeText(
                            this@ProgressCameraActivity,
                            "Could not load overlay",
                            Toast.LENGTH_SHORT,
                        )
                        .show()
                else {
                    guide.setImageBitmap(bitmap)
                    guide.contentDescription = "First ${pose.label.lowercase()} photo overlay"
                }
                prepareTracking(bitmap)
            }
        }
        return guide
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("delay", delay)
        outState.putBoolean(CHIME, chime.isChecked)
        outState.putBoolean(HINTS, voiceHints.isChecked)
        super.onSaveInstanceState(outState)
    }

    private fun prepareTracking(overlay: Bitmap?) {
        tracker.prepare(overlay) { result ->
            if (isDestroyed || isFinishing || !chime.isEnabled) return@prepare
            referenceFrame = result.getOrElse {
                return@prepare trackingUnavailable()
            }
            tracking = true
            updateAutoButton()
            showAlignment()
        }
    }

    override fun onLensReady(camera: LifecycleCameraController) {
        sounds.stopHints()
        alignment = PoseAlignment()
        if (!camera.isImageAnalysisEnabled) trackingUnavailable() else if (tracking) showAlignment()
    }

    private fun trackingUnavailable() {
        tracking = false
        if (alignment.armed) setAutoCapture(false) else updateAutoButton()
        voiceHints.isChecked = false
        voiceHints.isEnabled = false
        chime.isChecked = false
        chime.isEnabled = false
        poseStatus.text = "Pose detection unavailable"
        controller?.clearImageAnalysisAnalyzer()
    }

    private fun analyzeFrame(image: ImageProxy) {
        if (
            !tracking ||
                capturing ||
                isFinishing ||
                !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        ) {
            image.close()
            return
        }
        val current = alignment
        tracker.analyze(image, useFront) { result ->
            if (current !== alignment || isFinishing || isDestroyed || !tracking) return@analyze
            val frame = result.getOrElse {
                return@analyze trackingUnavailable()
            }
            val feedback = frame?.feedback(pose, referenceFrame, mirrored = useFront)
            val matched = feedback?.let { it == PoseFeedback.MATCH }
            val now = SystemClock.elapsedRealtime()
            val before = current.aligned
            val action = current.update(matched, now)
            if (voiceHints.isChecked) sounds.guide(feedback, now)
            if (before != current.aligned) showAlignment()
            if (action == PoseAlignment.Action.NONE) return@analyze
            if (chime.isChecked) sounds.playChime() else sounds.stopHints()
            if (action == PoseAlignment.Action.CAPTURE) shoot()
        }
    }

    private fun setAutoCapture(armed: Boolean) {
        // Discard any match or in-flight frame from before the tap.
        sounds.stopHints()
        alignment = PoseAlignment(autoCapture = armed)
        timer.isEnabled = !armed
        if (armed) setBusy(true, "Waiting for pose…") else setBusy(false)
        updateAutoButton()
        if (tracking) showAlignment()
    }

    private fun updateAutoButton() {
        autoCapture.text = if (alignment.armed) "Cancel auto" else "Auto capture"
        autoCapture.isEnabled =
            tracking &&
                !capturing &&
                countdown == null &&
                preview.previewStreamState.value == PreviewView.StreamState.STREAMING
    }

    private fun showAlignment() {
        poseStatus.setTextColor(
            ui.color(if (alignment.aligned) R.color.target_green else R.color.sage)
        )
        poseStatus.text =
            when {
                alignment.aligned -> "Pose matched"
                referenceFrame != null -> "Match first photo"
                else -> "Center torso"
            }
    }

    private fun updateTimer() {
        timer.text = if (delay == 0) "Timer off" else "Timer ${delay}s"
    }

    override fun onResume() {
        super.onResume()
        val sensor =
            sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sensor != null) sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    override fun onPause() {
        sensors.unregisterListener(this)
        countdown?.cancel()
        if (!capturing) {
            countdown = null
            counter.text = ""
            setAutoCapture(false)
        }
        super.onPause()
    }

    override fun onDestroy() {
        controller?.clearImageAnalysisAnalyzer()
        tracker.close()
        sounds.close()
        super.onDestroy()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = event.values
        val current = PhoneAngle.fromGravity(x, y, z)
        if (current == angle) return
        angle = current
        val target = anchor?.angle ?: PhoneAngle(0, 0)
        val tilt = current.tilt - target.tilt
        val roll = current.roll - target.roll
        val aligned = abs(tilt) <= 2 && abs(roll) <= 2
        level.setTextColor(ui.color(if (aligned) R.color.target_green else R.color.cream))
        level.text =
            when {
                aligned -> if (anchor?.angle == null) "Phone level" else "Angle matched"
                else -> "Tilt %+d°   ·   Roll %+d°".format(tilt, roll)
            }
    }

    override fun takePhoto() {
        timer.isEnabled = false
        autoCapture.isEnabled = false
        if (delay == 0) return shoot()
        setBusy(true, "Hold still…")
        countdown =
            object : CountDownTimer(delay * 1000L, 100) {
                    override fun onTick(remaining: Long) {
                        counter.text = ui.formatInteger(((remaining + 999) / 1000).toInt())
                    }

                    override fun onFinish() {
                        countdown = null
                        counter.text = ""
                        shoot()
                    }
                }
                .start()
    }

    private fun shoot() {
        sounds.stopHints()
        capturing = true
        alignment = PoseAlignment()
        updateAutoButton()
        setBusy(true, "Taking photo…")
        val capturedAngle = angle
        capture(cacheDir) { file ->
            if (isFinishing || isDestroyed) {
                file?.delete()
            } else if (file != null && photos.save(file, useFront, capturedAngle)) {
                setResult(RESULT_OK)
                finish()
            } else {
                file?.delete()
                timer.isEnabled = true
                capturing = false
                updateAutoButton()
                if (tracking) showAlignment()
                setBusy(false)
                Toast.makeText(this, "Could not save photo", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
