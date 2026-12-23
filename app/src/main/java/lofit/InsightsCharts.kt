package lofit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min

internal abstract class InsightsPlot(
    context: Context,
    private val values: List<Double>,
    private val labels: List<Pair<Float, String>>,
) : View(context) {
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val coral = ContextCompat.getColor(context, R.color.coral)
    protected val grid = ContextCompat.getColor(context, R.color.charcoal_surface_high)
    private val muted = ContextCompat.getColor(context, R.color.sage)
    private val plot = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.textSize =
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                11f,
                resources.displayMetrics,
            )
        paint.style = Paint.Style.FILL
        paint.strokeWidth = dp(1f)
        val tickLabels = values.map(::formatWeight)
        val tickWidth = tickLabels.maxOfOrNull { paint.measureText(it) } ?: 0f
        val textHeight = paint.descent() - paint.ascent()
        plot.set(
            tickWidth + dp(10f),
            textHeight / 2 + dp(4f),
            width - dp(6f),
            height - textHeight - dp(10f),
        )
        if (plot.width() <= 0f || plot.height() <= 0f) return

        if (values.isEmpty()) {
            paint.color = grid
            for (y in floatArrayOf(plot.top, plot.centerY(), plot.bottom)) {
                canvas.drawLine(plot.left, y, plot.right, y, paint)
            }
        }
        paint.textAlign = Paint.Align.RIGHT
        values.forEachIndexed { index, value ->
            val y = yFor(value, plot)
            paint.color = grid
            canvas.drawLine(plot.left, y, plot.right, y, paint)
            paint.color = muted
            canvas.drawText(
                tickLabels[index],
                plot.left - dp(5f),
                y - (paint.ascent() + paint.descent()) / 2,
                paint,
            )
        }

        paint.color = muted
        paint.textAlign = Paint.Align.LEFT
        fun labelLeft(fraction: Float, labelWidth: Float): Float =
            (plot.left + fraction * plot.width() - labelWidth / 2).coerceIn(
                0f,
                (width - labelWidth).coerceAtLeast(0f),
            )
        val (lastFraction, lastLabel) = labels.last()
        val lastLabelLeft = labelLeft(lastFraction, paint.measureText(lastLabel))
        var previousRight = 0f
        labels.forEachIndexed { index, (fraction, label) ->
            val labelWidth = paint.measureText(label)
            val left = labelLeft(fraction, labelWidth)
            val right = left + labelWidth
            if (
                left >= previousRight &&
                    (index == labels.lastIndex || right + dp(3f) < lastLabelLeft)
            ) {
                canvas.drawText(label, left, height - paint.descent() - dp(4f), paint)
                previousRight = right + dp(3f)
            }
        }
        if (values.isNotEmpty()) drawSeries(canvas, plot)
    }

    protected fun yFor(value: Double, plot: RectF): Float =
        plot.bottom -
            ((value - values.first()) / (values.last() - values.first())).toFloat() * plot.height()

    protected fun dp(value: Float): Float = value * resources.displayMetrics.density

    protected abstract fun drawSeries(canvas: Canvas, plot: RectF)
}

internal class InsightsActivityChart(
    context: Context,
    period: InsightsPeriod,
    private val buckets: List<TrainingBucket>,
    strengthDays: Boolean = false,
) : InsightsPlot(context, activityScale(period, buckets), activityLabels(period, buckets)) {
    init {
        contentDescription = if (strengthDays) "Strength activity" else "Workout activity"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        val dates = period.dateFormat()
        val unit = if (strengthDays) "strength day" else "workout"
        stateDescription =
            buckets.joinToString(". ") { bucket ->
                val end = minOf(period.end, bucket.start.plusDays(period.daysPerBucket - 1L))
                val label =
                    bucket.start.format(dates) +
                        if (bucket.start == end) "" else " – ${end.format(dates)}"
                "$label, ${bucket.count} $unit${if (bucket.count == 1) "" else "s"}"
            }
    }

    override fun drawSeries(canvas: Canvas, plot: RectF) {
        val step = plot.width() / buckets.size
        val halfWidth = min(dp(15f), step * .32f)
        buckets.forEachIndexed { index, bucket ->
            paint.color = if (bucket.count == 0) grid else coral
            val center = plot.left + step * (index + .5f)
            val top = min(yFor(bucket.count.toDouble(), plot), plot.bottom - dp(2f))
            canvas.drawRoundRect(
                center - halfWidth,
                top,
                center + halfWidth,
                plot.bottom,
                dp(3f),
                dp(3f),
                paint,
            )
        }
    }
}

internal class CardioZoneChart(
    context: Context,
    private val averages: Map<Int, Double>,
    private val goals: Map<Int, Int>,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val maximum = maxOf(averages.values.max(), goals.values.maxOrNull()?.toDouble() ?: 0.0)

    init {
        // The labels below the columns announce both values for each zone.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        val step = width / 5f
        val barWidth = min(18 * density, step * .30f)
        val offset = (barWidth + 3 * density) / 2
        val bottom = height - density
        paint.color = context.getColor(R.color.charcoal_surface_high)
        paint.strokeWidth = density
        for (line in 0..4) {
            val y = bottom * line / 4
            canvas.drawLine(0f, y, width.toFloat(), y, paint)
        }
        if (maximum == 0.0) return

        fun bar(center: Float, minutes: Double, color: Int) {
            if (minutes <= 0.0) return
            val top = bottom - (bottom * minutes / maximum).toFloat().coerceAtLeast(density)
            paint.color = context.getColor(color)
            canvas.drawRoundRect(
                center - barWidth / 2,
                top,
                center + barWidth / 2,
                bottom,
                3 * density,
                3 * density,
                paint,
            )
        }
        val shift = if (goals.isEmpty()) 0f else offset
        for (zone in 1..5) {
            val center =
                step * (if (layoutDirection == LAYOUT_DIRECTION_RTL) 5.5f - zone else zone - .5f)
            val goal = goals[zone]
            bar(center - shift, averages.getValue(zone), R.color.coral)
            if (goal != null) bar(center + shift, goal.toDouble(), R.color.sage)
        }
    }
}

internal class InsightsWeightChart(
    context: Context,
    private val period: InsightsPeriod,
    private val readings: List<BodyWeightMeasurement>,
) : InsightsPlot(context, weightScale(readings), weightLabels(period)) {
    private val path = Path()

    init {
        contentDescription = "Body weight trend"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        val date = DateTimeFormatter.ofPattern("d MMM")
        stateDescription =
            readings
                .joinToString(". ") {
                    "${period.day(it.time).format(date)}, ${formatBodyWeight(it.kilograms)} kg"
                }
                .ifEmpty { "No readings" }
    }

    override fun drawSeries(canvas: Canvas, plot: RectF) {
        val radius = dp(3f)
        val duration = (period.endExclusive - period.startTime).toDouble()
        fun x(time: Long) =
            plot.left +
                radius +
                ((time - period.startTime) / duration).toFloat() * (plot.width() - 2 * radius)

        path.reset()
        readings.forEachIndexed { index, reading ->
            val x = x(reading.time)
            val y = yFor(reading.kilograms, plot)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        paint.color = coral
        paint.strokeWidth = dp(2f)
        paint.strokeJoin = Paint.Join.ROUND
        paint.style = Paint.Style.STROKE
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        readings.forEach { canvas.drawCircle(x(it.time), yFor(it.kilograms, plot), radius, paint) }
    }
}

private fun activityScale(period: InsightsPeriod, buckets: List<TrainingBucket>): List<Double> {
    val largest = buckets.maxOf { it.count }
    val upper = (ceil(largest / 2.0) * 2).coerceAtLeast(if (period.daysPerBucket == 1) 2.0 else 4.0)
    return listOf(0.0, upper / 2, upper)
}

private fun activityLabels(
    period: InsightsPeriod,
    buckets: List<TrainingBucket>,
): List<Pair<Float, String>> {
    val date =
        if (period.daysPerBucket == 1) DateTimeFormatter.ofPattern("EEE") else period.dateFormat()
    return buckets.mapIndexedNotNull { index, bucket ->
        if (buckets.size == 12 && index % 3 != 0 && index != buckets.lastIndex) null
        else (index + .5f) / buckets.size to bucket.start.format(date)
    }
}

private fun weightScale(readings: List<BodyWeightMeasurement>): List<Double> {
    if (readings.isEmpty()) return emptyList()
    val minimum = floor(readings.minOf { it.kilograms } - .15).coerceAtLeast(0.0)
    val maximum = ceil(readings.maxOf { it.kilograms } + .15)
    return listOf(minimum, (minimum + maximum) / 2, maximum)
}

private fun InsightsPeriod.dateFormat() =
    DateTimeFormatter.ofPattern(if (start.year == end.year) "d MMM" else "d MMM yy")

private fun weightLabels(period: InsightsPeriod): List<Pair<Float, String>> {
    val date = period.dateFormat()
    if (period.start == period.end) return listOf(.5f to period.start.format(date))
    return listOf(0f to period.start.format(date), 1f to period.end.format(date))
}
