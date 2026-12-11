package lofit

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.CountDownTimer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ProgressCameraActivity : CameraActivity(), SensorEventListener {
    companion object {
        const val POSE = "pose"
    }

    private val pose by lazy { PhotoPose.valueOf(requireNotNull(intent.getStringExtra(POSE))) }
    private val photos by lazy { ProgressPhotos(this, pose) }
    private val anchor by lazy { photos.list().firstOrNull() }
    private val sensors by lazy { getSystemService(SensorManager::class.java)!! }
    private var angle: PhoneAngle? = null
    private val level by lazy { ui.metaText("").apply { gravity = Gravity.CENTER } }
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
                addView(level, LinearLayout.LayoutParams(-1, ui.dp(36)))
                addView(
                    FrameLayout(context).apply {
                        addView(frame, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
                    },
                    LinearLayout.LayoutParams(-1, 0, 1f),
                )
                addView(ui.horizontalActions(switchCamera, overlay, timer))
                addView(
                    shutter,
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
                        // Give the first frame a center line and room above the head and below the
                        // feet.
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
        if (reference != null) {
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
            }
        }
        return guide
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("delay", delay)
        super.onSaveInstanceState(outState)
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
        if (countdown != null) {
            countdown = null
            counter.text = ""
            timer.isEnabled = true
            setBusy(false)
        }
        super.onPause()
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
                setBusy(false)
                Toast.makeText(this, "Could not save photo", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
