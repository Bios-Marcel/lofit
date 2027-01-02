package lofit

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.SeekBar
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import androidx.core.view.ViewCompat
import java.text.DateFormat
import java.util.Date

internal class ExerciseDetailScreen(
    private val context: Context,
    private val ui: LofitViews,
    state: Bundle? = null,
) {
    private val speedRange = 4..10
    private var playing = state?.getBoolean("playing") ?: true
    private var speed = state?.getInt("speed")?.coerceIn(speedRange) ?: speedRange.last
    private var angle = state?.takeIf { it.containsKey("angle") }?.getFloat("angle")
    private var elapsed = state?.getFloat("elapsed") ?: 0f

    fun save() =
        Bundle().apply {
            putBoolean("playing", playing)
            putInt("speed", speed)
            putFloat("elapsed", elapsed)
            angle?.let { putFloat("angle", it) }
        }

    fun page(exercise: Exercise, data: AppData): View =
        with(ui) {
            val lift = LiftMotion.entries.find { it.exerciseId == exercise.id }
            val tracking =
                listOfNotNull(
                        if (exercise.cardio) "Cardio" else null,
                        exerciseTrackingLabel(exercise),
                        if (exercise.asymmetric) "Asymmetrical" else null,
                    )
                    .joinToString(" · ")
            page(exercise.name) { body ->
                val height =
                    dp(
                        (context.resources.configuration.screenHeightDp * 0.36f)
                            .toInt()
                            .coerceIn(220, 380)
                    )
                if (lift != null) {
                    addAnimation(body, lift, exercise.name, data.biologicalGender, height)
                } else {
                    val picture =
                        exerciseThumbnail(
                            exercise,
                            context.resources.displayMetrics.widthPixels,
                            height,
                        )
                    if (picture is ImageView) {
                        picture.scaleType = ImageView.ScaleType.FIT_CENTER
                        body.addView(
                            picture,
                            LayoutParams(MATCH_PARENT, height).apply { bottomMargin = dp(12) },
                        )
                    }
                }
                val primary = MuscleGroups.names(exercise.primaryMuscle)
                val secondary = MuscleGroups.names(exercise.secondaryMuscles)
                body.addView(
                    card(horizontalPadding = 14) {
                        if (primary.isNotEmpty())
                            addView(accentText("Primary: ${primary.joinToString()}"))
                        if (secondary.isNotEmpty())
                            addView(metaText("Secondary: ${secondary.joinToString()}"))
                        addView(metaText(tracking))
                    }
                )
                body.addView(
                    card(horizontalPadding = 14) {
                        addView(metaText(trainingDates(data, exercise.id, primary)))
                    }
                )
            }
        }

    private fun trainingDates(data: AppData, exerciseId: Long, primary: Set<String>): String {
        val dateFormat = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        fun date(time: Long?): String = time?.let { dateFormat.format(Date(it)) } ?: "Never"
        return buildString {
            for (muscle in primary) {
                val exerciseIds =
                    data.exercises
                        .filter {
                            MuscleGroups.names(it.primaryMuscle).any { name ->
                                name.equals(muscle, ignoreCase = true)
                            }
                        }
                        .mapTo(mutableSetOf()) { it.id }
                append(
                    "$muscle last trained as primary: ${date(data.lastLoggedSetAt(exerciseIds))}\n\n"
                )
            }
            append("Exercise last done: ${date(data.lastLoggedSetAt(setOf(exerciseId)))}")
        }
    }

    private fun addAnimation(
        body: LinearLayout,
        lift: LiftMotion,
        name: String,
        gender: BiologicalGender,
        height: Int,
    ) {
        with(ui) {
            val timeline =
                SeekBar(context).apply {
                    contentDescription = "Animation position"
                    max = lift.durationMs
                }
            val stage =
                Stage(lift, gender, timeline).apply {
                    contentDescription = "$name animation"
                }
            val rate = accentText("")
            fun scrub(position: Int) {
                playing = false
                elapsed = position.toFloat()
                stage.refresh()
            }
            timeline.onUserChange(onStart = { scrub(timeline.progress) }, change = ::scrub)
            fun SeekBar.showSpeed() {
                rate.text = "${speed / 10}.${speed % 10}×"
                stateDescription = rate.text
            }
            val speedControl =
                SeekBar(context).apply {
                    contentDescription = "Playback speed"
                    min = speedRange.first
                    max = speedRange.last
                    progress = speed
                    showSpeed()
                    onUserChange {
                        speed = it
                        showSpeed()
                    }
                }
            body.addView(stage, LayoutParams(MATCH_PARENT, height))
            body.addView(
                card(horizontalPadding = 14) {
                    fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                    addView(
                        row().apply {
                            addView(stage.playButton, LayoutParams(dp(88), WRAP_CONTENT))
                            addView(
                                timeline,
                                LayoutParams(0, dp(48), 1f).apply { marginStart = dp(8) },
                            )
                        }
                    )
                    addView(
                        row().apply {
                            addView(metaText("Speed"), LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                            addView(speedControl, LayoutParams(0, dp(48), 1f))
                            addView(rate, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                        },
                        LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) },
                    )
                }
            )
            for ((title, instruction) in lift.cues()) {
                body.addView(
                    metaText("").apply {
                        text = buildSpannedString {
                            color(ui.color(R.color.coral)) { bold { append(title) } }
                            append("  ")
                            append(instruction)
                        }
                        setTextColor(ui.color(R.color.cream))
                        setPadding(dp(4), dp(6), dp(4), dp(6))
                        setLineSpacing(dp(2).toFloat(), 1f)
                    }
                )
            }
        }
    }

    private fun SeekBar.onUserChange(onStart: () -> Unit = {}, change: (Int) -> Unit) {
        setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(view: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) change(progress)
                }

                override fun onStartTrackingTouch(view: SeekBar) = onStart()

                override fun onStopTrackingTouch(view: SeekBar) = Unit
            }
        )
    }

    private inner class Stage(
        lift: LiftMotion,
        gender: BiologicalGender,
        private val timeline: SeekBar,
    ) : FrameLayout(context), Runnable {
        private val athlete =
            if (gender == BiologicalGender.FEMALE) Athlete.FEMALE else Athlete.MALE
        private val duration = lift.durationMs
        private val animationView = LiftView(context, lift, athlete, ::rotateTo)
        private val rotationCue =
            ui.metaText("").apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
                setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, R.drawable.ic_rotate_horizontal)
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }

        init {
            addView(animationView)
            // Keep the cue clear of the plates when the bar is high.
            val edge =
                when (lift) {
                    LiftMotion.BARBELL_SQUAT,
                    LiftMotion.OVERHEAD_PRESS,
                    LiftMotion.FRONT_SQUAT,
                    LiftMotion.GOOD_MORNING,
                    LiftMotion.BENCH_PRESS -> Gravity.BOTTOM
                    else -> Gravity.TOP
                }
            addView(
                rotationCue,
                LayoutParams(WRAP_CONTENT, WRAP_CONTENT, edge or Gravity.END).apply {
                    topMargin = ui.dp(6)
                    bottomMargin = ui.dp(6)
                    marginEnd = ui.dp(8)
                },
            )
            fun cameraAction(label: String, degrees: Float) {
                ViewCompat.addAccessibilityAction(this, label) { _, _ ->
                    rotateTo(degrees)
                    true
                }
            }
            cameraAction("Front view", 0f)
            cameraAction("Side view", 90f)
            cameraAction("Reset view", lift.defaultAngle)
            rotateTo(angle ?: lift.defaultAngle)
        }

        private fun rotateTo(degrees: Float) {
            angle = degrees
            stateDescription = "${degrees.toInt()}°"
            rotationCue.text = stateDescription
            drawFrame()
        }

        private fun drawFrame() = animationView.showFrame(elapsed.toInt(), requireNotNull(angle))

        private var lastTime = 0L
        private var visible = false

        private fun playLabel() = if (playing) "Pause" else "Play"

        val playButton =
            ui.actionButton(playLabel()) {
                    playing = !playing
                    refresh()
                }
                .apply { setPadding(ui.dp(8), 0, ui.dp(8), 0) }

        fun refresh() {
            removeCallbacks(this)
            timeline.progress = elapsed.toInt()
            if (playButton.text != playLabel()) playButton.text = playLabel()
            drawFrame()
            if (visible && playing) {
                lastTime = SystemClock.uptimeMillis()
                postOnAnimation(this)
            }
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            visible = isVisible
            refresh()
        }

        override fun run() {
            if (!visible || !playing || !isAttachedToWindow) return
            val now = SystemClock.uptimeMillis()
            elapsed = (elapsed + (now - lastTime) * speed / 10f) % duration
            lastTime = now
            timeline.progress = elapsed.toInt()
            drawFrame()
            postOnAnimation(this)
        }
    }
}
