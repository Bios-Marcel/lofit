package lofit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.ceil
import kotlin.math.max

internal class HeartRateGraphView(
    context: Context,
    private val points: List<HeartRatePoint>,
    private val durationMillis: Long,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val sage = context.getColor(R.color.sage)
    private val coral = context.getColor(R.color.coral)
    private val low = points.minOf { it.bpm }
    private val high = points.maxOf { it.bpm }
    private val minimum = max(0, (low - 3) / 5 * 5)
    private val step = ceil((high + 3 - minimum) / 20.0).toInt() * 5
    private val ticks = (0..4).map { (minimum + it * step).toString() }

    init {
        contentDescription = "Heart rate graph"
        stateDescription = "Minimum $low bpm, maximum $high bpm"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.style = Paint.Style.FILL
        paint.textSize = dp(12)
        val left = ticks.maxOf { paint.measureText(it) } + dp(8)
        val right = width - dp(5)
        val top = dp(32)
        val bottom = height - dp(30)
        if (right <= left || bottom <= top) return
        fun x(elapsed: Long) = left + (right - left) * elapsed / durationMillis
        fun y(bpm: Int) = bottom - (bottom - top) * (bpm - minimum) / (4 * step)

        paint.color = sage
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText("Min $low · Max $high bpm", right, dp(13), paint)
        paint.strokeWidth = dp(1)
        ticks.forEachIndexed { index, label ->
            val at = y(minimum + index * step)
            paint.alpha = 50
            canvas.drawLine(left, at, right, at, paint)
            paint.alpha = 255
            canvas.drawText(label, left - dp(8), at + dp(4), paint)
        }
        for (index in 0..2) {
            val elapsed = durationMillis * index / 2
            paint.textAlign =
                when (index) {
                    0 -> Paint.Align.LEFT
                    1 -> Paint.Align.CENTER
                    else -> Paint.Align.RIGHT
                }
            val label =
                if (durationMillis < 2000) "$elapsed ms" else formatWorkoutTime(elapsed / 1000)
            canvas.drawText(label, x(elapsed), bottom + dp(21), paint)
        }

        path.rewind()
        paint.color = coral
        points.forEachIndexed { index, point ->
            val px = x(point.elapsedMillis)
            val py = y(point.bpm)
            if (point.startsSegment) {
                path.moveTo(px, py)
                if (points.getOrNull(index + 1)?.startsSegment != false)
                    canvas.drawCircle(px, py, dp(2.5f), paint)
            } else path.lineTo(px, py)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2)
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(path, paint)
    }

    private fun dp(value: Number) = value.toFloat() * resources.displayMetrics.density
}
