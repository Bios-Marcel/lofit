package lofit

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnPreDraw
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

internal fun WeightTrendSelection.save(state: Bundle) {
    state.putString("weightStatistic", statistic.name)
    state.putString("muscleModel", muscleModel.name)
    state.putString("weightRange", range.name)
    custom?.let {
        state.putString("weightStart", it.start.toString())
        state.putString("weightEnd", it.endInclusive.toString())
    }
}

internal fun WeightTrendSelection.restore(state: Bundle) {
    state.getString("weightStatistic")?.let { statistic = WeightStatistic.valueOf(it) }
    state.getString("muscleModel")?.let { muscleModel = MuscleModel.valueOf(it) }
    // LEGACY: Saved screens may still refer to the removed 7-day preset.
    val savedRange = state.getString("weightRange")
    range = WeightRange.entries.firstOrNull { it.name == savedRange } ?: WeightRange.MONTH
    val start = state.getString("weightStart")?.let(LocalDate::parse)
    val end = state.getString("weightEnd")?.let(LocalDate::parse)
    if (start != null && end != null && start <= end) custom = start..end
}

internal fun LofitViews.metricIcon(context: Context, icon: Int, tint: Int): View =
    ImageView(context).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(color(tint))
        background =
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ColorUtils.setAlphaComponent(color(tint), 30))
            }
        setPadding(dp(7), dp(7), dp(7), dp(7))
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(9) }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

/** Changes only the chart so selecting a statistic never interrupts the live scan. */
internal class WeightTrendPanel(
    private val context: Context,
    private val ui: LofitViews,
    private val data: AppData,
    private val history: List<HealthMeasurement>,
    private val selection: WeightTrendSelection,
    measurements: List<BodyMeasurement>,
) {
    private val zone = ZoneId.systemDefault()
    private val circumferences = CircumferenceHistory(measurements, zone)
    private val male = data.biologicalGender == BiologicalGender.MALE
    private val models = MuscleModel.options(male)
    private val date = DateTimeFormatter.ofPattern("d MMM yyyy")
    private val chart = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun view(): View {
        render()
        return chart
    }

    private fun showStatistic(stat: WeightStatistic, reveal: Boolean = false) {
        selection.statistic = stat
        if (reveal && stat == WeightStatistic.MUSCLE) selection.muscleModel = MuscleModel.STANDARD
        render()
        if (reveal)
            chart.doOnPreDraw {
                val scroll =
                    generateSequence(chart.parent) { it.parent }
                        .filterIsInstance<ScrollView>()
                        .firstOrNull() ?: return@doOnPreDraw
                val rect = Rect()
                chart.getDrawingRect(rect)
                scroll.offsetDescendantRectToMyCoords(chart, rect)
                scroll.smoothScrollTo(0, rect.top - ui.dp(20))
            }
    }

    private fun chooseStatistic() {
        val list =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(16), ui.dp(8), ui.dp(16), 0)
            }
        val dialog =
            AlertDialog.Builder(context)
                .setTitle("Graph statistic")
                .setView(ScrollView(context).apply { addView(list) })
                .setNegativeButton("Cancel", null)
                .create()
        for (stat in WeightStatistic.entries) {
            list.addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = ui.dp(52)
                    addView(ui.metricIcon(context, stat.icon, stat.color))
                    addView(
                        ui.titleText(stat.label).apply { textSize = 16f },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                    if (stat.unit.isNotEmpty()) addView(ui.metaText(stat.unit))
                    isSelected = selection.statistic == stat
                    isFocusable = true
                    if (isSelected) background = ui.roundedBackground(R.color.charcoal_surface_high)
                    setPadding(ui.dp(8), 0, ui.dp(8), 0)
                    setOnClickListener {
                        dialog.dismiss()
                        showStatistic(stat)
                    }
                }
            )
        }
        dialog.show()
    }

    private fun muscleRequirements(): String {
        val age = "${MUSCLE_AGE_RANGE.first}–${MUSCLE_AGE_RANGE.last}"
        val parts = selection.muscleModel.parts(male).joinToString(" + ") { it.label }
        val profile =
            if (male && selection.muscleModel == MuscleModel.STANDARD) "birth date"
            else "birth date and height"
        return "For ages $age, set your $profile in Profile and log $parts in Circumference on or before the weigh-in."
    }

    private fun muscleWarning(day: LocalDate, model: MuscleModel): String? {
        for (part in model.parts(male)) {
            val tape = circumferences.latest(part, day) ?: continue
            val invalid = tape.invalid ?: continue
            val value = formatWeight(invalid.centimeters)
            return "Skeletal muscle unavailable. Check $value cm on ${date.format(tape.day)} in Circumference → ${part.label}."
        }
        return null
    }

    private fun muscleSources(day: LocalDate): String {
        val model = selection.muscleModel
        val inputs =
            model.parts(male).joinToString("\n") { part ->
                val reading = checkNotNull(circumferences.latest(part, day))
                val site =
                    when (part) {
                        BodyPart.UPPER_ARM -> "Mid-upper arm"
                        BodyPart.THIGH -> "Mid-thigh"
                        BodyPart.CALF -> "Widest calf"
                        else -> part.label
                    }
                "$site %.1f cm · ${date.format(reading.day)}".format(reading.centimeters)
            }
        if (model != MuscleModel.STANDARD)
            return "$inputs\nAl-Gindan estimate · No separate validation in study"
        val error = "%.1f".format(if (male) 2.7 else 2.1)
        return "$inputs\nAl-Gindan estimate · Study standard error $error kg"
    }

    private fun render() {
        chart.removeAllViews()
        val stat = selection.statistic
        val period = selection.period(LocalDate.now(zone), zone)
        if (selection.muscleModel !in models) selection.muscleModel = MuscleModel.STANDARD
        val points = stat.points(history, data, period, zone, circumferences, selection.muscleModel)
        val tint = ui.color(stat.color)
        chart.addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ui.titleText("Trend"), LinearLayout.LayoutParams(0, -2, 1f))
                addView(
                    ui.smallButton("${stat.label}  ▾") { chooseStatistic() }
                        .apply {
                            contentDescription = "Graph statistic"
                            stateDescription = stat.label
                            setIconResource(stat.icon)
                            iconTint = ColorStateList.valueOf(tint)
                            iconSize = ui.dp(20)
                            setTextColor(ui.color(R.color.cream))
                            setPadding(ui.dp(12), 0, ui.dp(12), 0)
                        }
                )
            }
        )
        chart.addView(
            ui.trendSpanSelector(WeightRange.entries, selection.range, stat.color) { range ->
                if (range == WeightRange.CUSTOM && selection.custom == null) {
                    val today = LocalDate.now(zone)
                    selection.custom = (period?.start ?: today.minusDays(29))..today
                }
                selection.range = range
                render()
            }
        )
        if (period != null && selection.range == WeightRange.CUSTOM) {
            fun picker(
                label: String,
                day: LocalDate,
                update: (LocalDate) -> ClosedRange<LocalDate>,
            ) =
                ui.smallButton("$label\n${date.format(day)}") {
                        ui.chooseDate(day) {
                            selection.custom = update(it)
                            render()
                        }
                    }
                    .apply {
                        contentDescription = "$label date"
                        stateDescription = date.format(day)
                    }
            chart.addView(
                ui.horizontalActions(
                    picker("Start", period.start) { it..maxOf(it, period.end) },
                    picker("End", period.end) { minOf(it, period.start)..it },
                )
            )
        }
        if (stat == WeightStatistic.MUSCLE) {
            chart.addView(
                ui.trendSpanSelector(models, selection.muscleModel, stat.color) { model ->
                    selection.muscleModel = model
                    render()
                }
            )
        }
        if (stat == WeightStatistic.MUSCLE || stat == WeightStatistic.WEIGHT) {
            val readings = history.filter {
                period == null || it.measuredAt in period.startTime until period.endExclusive
            }
            val muscle = stat == WeightStatistic.MUSCLE
            val model = if (muscle) selection.muscleModel else MuscleModel.STANDARD
            val warning =
                readings
                    .maxOfOrNull { it.measuredAt }
                    ?.let {
                        muscleWarning(Instant.ofEpochMilli(it).atZone(zone).toLocalDate(), model)
                    }
            if (warning != null) {
                chart.addView(ui.metaText(warning))
                if (muscle && points.isEmpty()) return
            }
            if (muscle && points.size < readings.size) {
                if (points.isEmpty()) {
                    chart.addView(ui.emptyText(muscleRequirements()))
                    return
                }
                chart.addView(
                    ui.metaText(
                        "Estimates available for ${points.size} of ${readings.size} weigh-ins."
                    )
                )
            }
        }
        if (points.isEmpty()) {
            chart.addView(
                ui.emptyText(
                    when {
                        history.isEmpty() -> "No measurements yet."
                        else -> "No ${stat.label.lowercase()} readings in this range."
                    }
                )
            )
            return
        }
        val value =
            ui.titleText("").apply {
                textSize = 26f
                setTextColor(tint)
                contentDescription = "Selected ${stat.label} value"
            }
        val whenTaken = ui.metaText("")
        val sources = if (stat == WeightStatistic.MUSCLE) ui.metaText("") else null
        val reference = ui.metaText("").apply { gravity = Gravity.END }
        val stamp = DateTimeFormatter.ofPattern("d MMM · HH:mm")
        val days =
            points
                .groupingBy { Instant.ofEpochMilli(it.measuredAt).atZone(zone).toLocalDate() }
                .eachCount()
        fun timestamp(point: MeasurementPoint): String {
            val instant = Instant.ofEpochMilli(point.measuredAt).atZone(zone)
            return if (days.getValue(instant.toLocalDate()) > 1) stamp.format(instant)
            else date.format(instant)
        }
        val change =
            ui.titleText("").apply {
                textSize = 16f
                gravity = Gravity.END
            }
        fun highlight(point: MeasurementPoint) {
            value.text = stat.format(point.value)
            value.stateDescription = value.text
            whenTaken.text = timestamp(point)
            sources?.text =
                muscleSources(Instant.ofEpochMilli(point.measuredAt).atZone(zone).toLocalDate())
            reference.text =
                if (point == points.first()) "" else "Since ${timestamp(points.first())}"
            val diff = point.value - points.first().value
            change.text =
                when {
                    points.size == 1 -> "One reading"
                    point == points.first() -> "First reading"
                    stat.format(abs(diff)) == stat.format(0.0) -> "No change"
                    else -> (if (diff > 0) "+" else "−") + stat.format(abs(diff), change = true)
                }
        }
        highlight(points.last())
        chart.addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(value, LinearLayout.LayoutParams(0, -2, 1f))
                addView(change)
            }
        )
        chart.addView(
            LinearLayout(context).apply {
                addView(whenTaken, LinearLayout.LayoutParams(0, -2, 1f))
                addView(reference, LinearLayout.LayoutParams(0, -2, 1f))
            }
        )
        val graph =
            MeasurementGraphView(context, listOf(stat.label), points, tint, period).apply {
                contentDescription =
                    "${stat.label} measurements graph" +
                        if (stat.unit.isEmpty()) "" else " in ${stat.unit}"
                stateDescription =
                    points.joinToString("; ") {
                        "${timestamp(it)}, ${stat.format(it.value)}"
                    }
                onPointSelected(::highlight)
            }
        chart.addView(graph, LinearLayout.LayoutParams(-1, ui.dp(200)))
        if (sources != null) chart.addView(sources)
    }

    fun details(body: LinearLayout, kg: Double, ohms: Int?, day: LocalDate) {
        val estimates = data.weightEstimates(kg, ohms, day, circumferences)
        if (ohms != null) {
            body.addView(
                ui.accentText("Impedance · $ohms Ω").apply {
                    setTextColor(ui.color(WeightStatistic.IMPEDANCE.color))
                    setCompoundDrawablesRelativeWithIntrinsicBounds(
                        R.drawable.ic_impedance,
                        0,
                        0,
                        0,
                    )
                    compoundDrawableTintList = ColorStateList.valueOf(currentTextColor)
                    compoundDrawablePadding = ui.dp(6)
                    minimumHeight = ui.dp(48)
                    gravity = Gravity.CENTER_VERTICAL
                    setOnClickListener { showStatistic(WeightStatistic.IMPEDANCE, reveal = true) }
                }
            )
            if (estimates?.composition == null) {
                body.addView(
                    ui.metaText(
                        "Check height and birth date in Settings → Profile for body composition."
                    )
                )
            }
        }
        if (estimates == null) return
        body.addView(ui.fieldLabel("Estimates"))
        val values =
            WeightStatistic.entries.mapNotNull { stat ->
                if (stat == WeightStatistic.WEIGHT || stat == WeightStatistic.IMPEDANCE) null
                else stat.value(kg, ohms, estimates)?.let { stat to stat.format(it) }
            }
        for (row in values.chunked(2)) {
            val tiles = row.map { (stat, value) ->
                LinearLayout(context).apply {
                    minimumHeight = ui.dp(54)
                    gravity = Gravity.CENTER_VERTICAL
                    addView(ui.metricIcon(context, stat.icon, stat.color))
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(
                                ui.metaText(stat.label).apply {
                                    textSize = 13f
                                    setPadding(0, 0, 0, 0)
                                }
                            )
                            addView(ui.titleText(value).apply { textSize = 16f })
                        }
                    )
                    isFocusable = true
                    contentDescription = "Show ${stat.label} trend"
                    stateDescription = value
                    setOnClickListener { showStatistic(stat, reveal = true) }
                }
            }
            body.addView(ui.horizontalActions(*tiles.toTypedArray()))
        }
    }
}
