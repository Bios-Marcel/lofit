package lofit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.View
import java.time.format.DateTimeFormatter

internal class HealthChart(
    context: Context,
    private val period: InsightsPeriod,
    private val history: List<HealthSnapshot>,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val plot = RectF()
    private val density = resources.displayMetrics.density
    private val date =
        DateTimeFormatter.ofPattern(
            if (period.start.year == period.end.year) "d MMM" else "d MMM yy"
        )
    private val first = period.start.format(date)
    private val last = period.end.format(date)

    init {
        contentDescription = "Health trend"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        stateDescription =
            history
                .mapNotNull { point ->
                    point.level?.let { "${point.date.format(date)}, ${it.label}" }
                }
                .joinToString(". ")
                .ifEmpty { "Insufficient data" }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.textSize =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
        val labelWidth = HealthLevel.entries.maxOf { paint.measureText(it.label) }
        val textHeight = paint.descent() - paint.ascent()
        plot.set(labelWidth + 8 * density, 0f, width.toFloat(), height - textHeight - 6 * density)
        if (plot.width() <= 0 || plot.height() <= 0) return
        val band = plot.height() / HealthLevel.entries.size
        fun y(score: Double) = plot.bottom - (score.toFloat() - .5f) * band

        paint.textAlign = Paint.Align.RIGHT
        HealthLevel.entries.forEachIndexed { index, level ->
            val center = y(index + 1.0)
            paint.color = context.getColor(level.color)
            canvas.drawText(
                level.label,
                labelWidth,
                center - (paint.ascent() + paint.descent()) / 2,
                paint,
            )
            paint.alpha = 62
            canvas.drawRect(plot.left, center - band / 2, plot.right, center + band / 2, paint)
        }

        paint.color = context.getColor(R.color.sage)
        val baseline = height - paint.descent()
        if (period.days == 1) {
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(first, plot.centerX(), baseline, paint)
        } else {
            canvas.drawText(last, plot.right, baseline, paint)
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText(
                first,
                minOf(
                    plot.left,
                    plot.right - paint.measureText(last) - paint.measureText(first) - 6 * density,
                ),
                baseline,
                paint,
            )
        }

        val radius = 3 * density
        paint.strokeWidth = 2 * density
        paint.color = context.getColor(R.color.cream)
        var previous: HealthSnapshot? = null
        var previousX = 0f
        var previousY = 0f
        for (point in history) {
            if (point.score == null) {
                previous = null
                continue
            }
            val fraction =
                if (period.days == 1) .5f
                else
                    (point.date.toEpochDay() - period.start.toEpochDay()).toFloat() /
                        (period.days - 1)
            val x = plot.left + radius + fraction * (plot.width() - 2 * radius)
            val y = y(point.score)
            if (previous != null && point.date <= previous.date.plusDays(7)) {
                canvas.drawLine(previousX, previousY, x, y, paint)
            }
            canvas.drawCircle(x, y, radius, paint)
            previous = point
            previousX = x
            previousY = y
        }
    }
}
