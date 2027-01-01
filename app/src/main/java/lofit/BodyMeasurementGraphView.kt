package lofit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import androidx.core.content.ContextCompat
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.max

internal class BodyMeasurementGraphView(
    context: Context,
    val bodyPart: BodyPart,
    measurements: List<BodyMeasurement>,
) :
    MeasurementGraphView(
        context,
        bodyPart.sides.map { it.label },
        measurements.forBodyPart(bodyPart).map {
            MeasurementPoint(it.measuredAt, it.centimeters, bodyPart.sides.indexOf(it.side))
        },
    ) {
    val measurements = measurements.forBodyPart(bodyPart)

    init {
        contentDescription = "${bodyPart.label} measurements graph in centimeters"
        stateDescription =
            this.measurements.joinToString("; ") {
                "${date.format(Instant.ofEpochMilli(it.measuredAt))}, ${if (bodyPart.paired) "${it.side.label}: " else ""}${formatWeight(it.centimeters)} cm"
            }
    }
}

internal data class MeasurementPoint(val measuredAt: Long, val value: Double, val series: Int)

internal open class MeasurementGraphView(
    context: Context,
    private val labels: List<String>,
    points: List<MeasurementPoint>,
) : View(context) {
    private val points = points.sortedBy { it.measuredAt }
    private val paired = labels.size == 2
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val date = DateTimeFormatter.ofPattern("d MMM yy").withZone(ZoneId.systemDefault())
    private val sage = ContextCompat.getColor(context, R.color.sage)
    private val coral = ContextCompat.getColor(context, R.color.coral)
    private val tickFormat = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(dp(320).toInt(), widthMeasureSpec),
            resolveSize(dp(250).toInt(), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (points.isEmpty()) return
        val first = points.first().measuredAt
        val last = points.last().measuredAt
        val timePadding = max((last - first) / 20, 1L)
        val start = first - timePadding
        val end = last + timePadding
        val low = points.minOf { it.value }
        val high = points.maxOf { it.value }
        val valuePadding = max((high - low) * .15, 1.0)
        val minimum = max(0.0, low - valuePadding)
        val maximum = high + valuePadding
        paint.textSize = dp(11)
        val ticks = (0..4).map { minimum + (maximum - minimum) * it / 4 }
        val left = ticks.maxOf { paint.measureText(tickFormat.format(it)) } + dp(12)
        val right = width - dp(12)
        val top = dp(16)
        val bottom = height - dp(if (paired) 60 else 34)
        if (right <= left || bottom <= top) return
        fun x(time: Long) =
            left + ((time - start).toDouble() / (end - start)).toFloat() * (right - left)
        fun y(value: Double) =
            bottom - ((value - minimum) / (maximum - minimum)).toFloat() * (bottom - top)
        paint.style = Paint.Style.FILL
        ticks.forEach { value ->
            paint.color = sage
            paint.alpha = 45
            paint.strokeWidth = dp(1)
            canvas.drawLine(left, y(value), right, y(value), paint)
            paint.alpha = 255
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(tickFormat.format(value), left - dp(8), y(value) + dp(4), paint)
        }
        listOf(first, last)
            .map { date.format(Instant.ofEpochMilli(it)) }
            .distinct()
            .forEachIndexed { index, label ->
                paint.textAlign = if (index == 0) Paint.Align.LEFT else Paint.Align.RIGHT
                canvas.drawText(
                    label,
                    if (index == 0) left else right,
                    bottom + dp(24),
                    paint,
                )
            }
        labels.indices.forEach { series ->
            val seriesPoints = points.filter { it.series == series }
            if (seriesPoints.isEmpty()) return@forEach
            paint.color = if (series == 1) sage else coral
            paint.strokeWidth = dp(2.5f)
            paint.style = Paint.Style.STROKE
            val line = Path()
            seriesPoints.forEachIndexed { index, point ->
                if (index == 0) line.moveTo(x(point.measuredAt), y(point.value))
                else line.lineTo(x(point.measuredAt), y(point.value))
            }
            canvas.drawPath(line, paint)
            paint.style = Paint.Style.FILL
            seriesPoints.forEach { canvas.drawCircle(x(it.measuredAt), y(it.value), dp(4), paint) }
        }
        if (paired) {
            labels.forEachIndexed { index, label ->
                val position = left + index * (right - left) / 2
                paint.color = if (index == 1) sage else coral
                canvas.drawCircle(position + dp(4), height - dp(10), dp(4), paint)
                paint.textAlign = Paint.Align.LEFT
                canvas.drawText(label, position + dp(15), height - dp(6), paint)
            }
        }
    }

    private fun dp(value: Number) = value.toFloat() * resources.displayMetrics.density
}
