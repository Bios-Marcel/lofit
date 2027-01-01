package lofit

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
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
    private val accentColor: Int? = null,
    private val period: InsightsPeriod? = null,
) : View(context) {
    private val points = points.sortedBy { it.measuredAt }
    private val paired = labels.size == 2
    private var selected = this.points.lastIndex
    private var pointLocations = emptyList<Pair<Float, Float>>()
    private var tap: Pair<Float, Float>? = null

    fun onPointSelected(select: (MeasurementPoint) -> Unit) {
        setOnClickListener {
            if (points.isEmpty()) return@setOnClickListener
            val location = tap
            selected =
                if (location == null) (selected + 1) % points.size
                else
                    pointLocations.indices.minByOrNull {
                        val (x, y) = pointLocations[it]
                        (x - location.first) * (x - location.first) +
                            (y - location.second) * (y - location.second)
                    } ?: selected
            tap = null
            select(points[selected])
            invalidate()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isClickable)
            tap = if (event.actionMasked == MotionEvent.ACTION_UP) event.x to event.y else null
        return super.onTouchEvent(event)
    }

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
        val first = period?.startTime ?: points.first().measuredAt
        val last = period?.endExclusive?.minus(1) ?: points.last().measuredAt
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
        if (accentColor != null) {
            pointLocations = points.map { x(it.measuredAt) to y(it.value) }
        }
        labels.indices.forEach { series ->
            val seriesPoints = points.filter { it.series == series }
            if (seriesPoints.isEmpty()) return@forEach
            paint.color = if (series == 1) sage else accentColor ?: coral
            paint.strokeWidth = dp(2.5f)
            paint.style = Paint.Style.STROKE
            val line = Path()
            seriesPoints.forEachIndexed { index, point ->
                if (index == 0) line.moveTo(x(point.measuredAt), y(point.value))
                else line.lineTo(x(point.measuredAt), y(point.value))
            }
            if (accentColor != null && seriesPoints.size > 1) {
                val area =
                    Path(line).apply {
                        lineTo(x(seriesPoints.last().measuredAt), bottom)
                        lineTo(x(seriesPoints.first().measuredAt), bottom)
                        close()
                    }
                paint.style = Paint.Style.FILL
                paint.shader =
                    LinearGradient(
                        0f,
                        top,
                        0f,
                        bottom,
                        ColorUtils.setAlphaComponent(accentColor, 80),
                        ColorUtils.setAlphaComponent(accentColor, 0),
                        Shader.TileMode.CLAMP,
                    )
                canvas.drawPath(area, paint)
                paint.shader = null
                paint.style = Paint.Style.STROKE
                paint.strokeJoin = Paint.Join.ROUND
            }
            canvas.drawPath(line, paint)
            paint.style = Paint.Style.FILL
            val radius =
                if (accentColor == null) dp(4) else if (points.size > 40) dp(1.5) else dp(3)
            seriesPoints.forEach { canvas.drawCircle(x(it.measuredAt), y(it.value), radius, paint) }
            if (accentColor != null) {
                val (px, py) = pointLocations[selected]
                paint.alpha = 60
                canvas.drawCircle(px, py, dp(10), paint)
                paint.alpha = 255
                canvas.drawCircle(px, py, dp(5), paint)
                paint.color = ContextCompat.getColor(context, R.color.charcoal_light)
                canvas.drawCircle(px, py, dp(2), paint)
            }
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
