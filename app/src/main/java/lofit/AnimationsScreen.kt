package lofit

import android.content.Context
import android.graphics.Canvas
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.SeekBar
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.text.color

internal class AnimationsScreen(private val context: Context, private val ui: LofitViews) {
    private var lift = LiftMotion.ROMANIAN_DEADLIFT
    private var playing = true
    private val speedRange = 4..10
    private var speed = speedRange.last
    private var elapsed = 0f

    fun save() =
        Bundle().apply {
            putString("lift", lift.name)
            putBoolean("playing", playing)
            putInt("speed", speed)
            putFloat("elapsed", elapsed)
        }

    fun restore(state: Bundle) {
        lift = LiftMotion.valueOf(requireNotNull(state.getString("lift")))
        playing = state.getBoolean("playing")
        speed = state.getInt("speed", speedRange.last).coerceIn(speedRange)
        elapsed = state.getFloat("elapsed")
    }

    fun page(gender: BiologicalGender): View =
        with(ui) {
            page(context.getString(R.string.nav_animations)) { body ->
                val timeline =
                    SeekBar(context).apply {
                        contentDescription = "Animation position"
                        max = LiftMotion.DURATION_MS
                    }
                val stage = Stage(gender, timeline)
                val rate = accentText("")
                val cues = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

                fun showLift() {
                    stage.contentDescription = "${lift.title} animation"
                    cues.removeAllViews()
                    for ((title, instruction) in lift.cues()) {
                        cues.addView(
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
                    stage.refresh()
                }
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
                body.addView(
                    tabs(LiftMotion.entries.map { it.title }, lift.ordinal) {
                        lift = LiftMotion.entries[it]
                        elapsed = 0f
                        showLift()
                    }
                )
                val stageHeight =
                    (context.resources.configuration.screenHeightDp * 0.39f)
                        .toInt()
                        .coerceIn(220, 380)
                body.addView(stage, LayoutParams(MATCH_PARENT, dp(stageHeight)))
                body.addView(
                    card(horizontalPadding = 14) {
                        fun row() =
                            LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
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
                body.addView(cues)
                showLift()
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

    private inner class Stage(gender: BiologicalGender, private val timeline: SeekBar) :
        View(context), Runnable {
        private val athlete =
            if (gender == BiologicalGender.FEMALE) Athlete.FEMALE else Athlete.MALE
        private val illustration = LiftIllustration(athlete)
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
            invalidate()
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
            elapsed = (elapsed + (now - lastTime) * speed / 10f) % LiftMotion.DURATION_MS
            lastTime = now
            timeline.progress = elapsed.toInt()
            invalidate()
            postOnAnimation(this)
        }

        override fun onDraw(canvas: Canvas) {
            val scale = minOf(width / lift.view.width, height / 206f)
            canvas.translate(width / 2f - lift.view.centreX * scale, height / 2f + 90 * scale)
            canvas.scale(scale, scale)
            illustration.draw(canvas, lift.pose(elapsed.toInt(), athlete), lift.view)
        }
    }
}

private fun LiftMotion.cues() =
    when (this) {
        LiftMotion.ROMANIAN_DEADLIFT ->
            listOf(
                "Set up" to
                    "Stand hip-width apart, bar at your thighs. Brace your trunk and soften your knees.",
                "Hinge" to
                    "Push your hips back. Keep your arms straight and the bar close to your legs. Stop at a hamstring stretch, before your back rounds.",
                "Stand tall" to "Drive your hips forward. Finish upright without leaning back.",
            )
        LiftMotion.BARBELL_SQUAT ->
            listOf(
                "Set up" to
                    "Rest the bar on your upper traps, clear of your neck. Stand shoulder-width apart, toes slightly out.",
                "Lower" to
                    "Brace and bend your hips and knees together. Track knees over toes. Keep your heels down and spine steady.",
                "Drive up" to
                    "Press through your whole foot. Raise hips and chest together, bar over midfoot.",
            )
    }
