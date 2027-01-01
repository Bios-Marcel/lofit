package lofit

import android.content.Context
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal class HealthMeasurementsTab(
    private val context: Context,
    private val ui: LofitViews,
    private val repository: LofitRepository,
    private val monitor: HeartRateSettings,
    private val scale: BodyScaleScreens,
    private val refresh: () -> Unit,
    private val open: (HealthTracker) -> Unit,
) {
    private val zone
        get() = ZoneId.systemDefault()

    private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy")
    private val drafts = mutableMapOf<HealthMetric, String>()
    private val dates = mutableMapOf<HealthTracker, LocalDate>()

    private val weightTrend = WeightTrendSelection()

    fun saveDraft(state: Bundle) {
        weightTrend.save(state)
        drafts.forEach { (metric, text) -> state.putString(metric.name, text) }
        dates.forEach { (tracker, date) ->
            state.putString("date_${tracker.name}", date.toString())
        }
    }

    fun restoreDraft(state: Bundle) {
        weightTrend.restore(state)
        HealthMetric.entries.forEach { metric ->
            state.getString(metric.name)?.let { drafts[metric] = it }
        }
        HealthTracker.entries.forEach { tracker ->
            state.getString("date_${tracker.name}")?.let { dates[tracker] = LocalDate.parse(it) }
        }
    }

    private fun date(reading: HealthMeasurement) =
        Instant.ofEpochMilli(reading.measuredAt).atZone(zone).toLocalDate()

    private fun LocalDate.startMillis() = atStartOfDay(zone).toInstant().toEpochMilli()

    // LEGACY: Earlier readings have times. Order same-day entries by save order,
    // so a new date-only reading can still be the latest one.
    private fun readings() =
        repository
            .healthMeasurements()
            .sortedWith(
                compareByDescending<HealthMeasurement> { date(it) }.thenByDescending { it.id }
            )

    fun build(body: LinearLayout) {
        val readings = readings()
        for (tracker in HealthTracker.entries) {
            val history = readings.filter { it.metric in tracker.metrics }
            val latest = latestSummary(tracker, history)
            body.addView(
                card {
                    minimumHeight = ui.dp(72)
                    gravity = Gravity.CENTER_VERTICAL
                    val (icon, tint) =
                        when (tracker) {
                            HealthTracker.WEIGHT -> R.drawable.ic_body_scale to R.color.coral
                            HealthTracker.BLOOD_PRESSURE ->
                                R.drawable.ic_pressure to R.color.insights_blue
                            HealthTracker.RESTING_HEART_RATE ->
                                R.drawable.ic_cardio to R.color.heart_rate_red
                        }
                    addView(
                        LinearLayout(context).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            addView(ui.metricIcon(context, icon, tint))
                            addView(
                                LinearLayout(context).apply {
                                    orientation = LinearLayout.VERTICAL
                                    addView(ui.titleText(tracker.label))
                                    addView(ui.metaText(latest))
                                },
                                LinearLayout.LayoutParams(0, -2, 1f),
                            )
                            addView(
                                ImageView(context).apply {
                                    setImageResource(R.drawable.ic_chevron_right)
                                    setColorFilter(ui.color(R.color.sage))
                                }
                            )
                        }
                    )
                    if (history.isNotEmpty())
                        addView(graph(tracker, history), LinearLayout.LayoutParams(-1, ui.dp(170)))
                }
                    .apply {
                        contentDescription = "Track ${tracker.label}"
                        stateDescription = latest
                        isFocusable = true
                        setOnClickListener { open(tracker) }
                    }
            )
        }
    }

    private fun latestSummary(tracker: HealthTracker, history: List<HealthMeasurement>): String {
        if (history.isEmpty()) return "—"
        val latest =
            tracker.metrics.mapNotNull { metric -> history.firstOrNull { it.metric == metric } }
        return latest.joinToString("\n", transform = ::title)
    }

    private fun title(reading: HealthMeasurement) =
        if (reading.metric !in HealthTracker.BLOOD_PRESSURE.metrics) reading.summary
        else "${reading.metric.label} · ${reading.summary}"

    private fun card(build: LinearLayout.() -> Unit) =
        ui.card(horizontalPadding = 14, cornerRadius = 12, build = build)

    private fun graph(tracker: HealthTracker, history: List<HealthMeasurement>) =
        MeasurementGraphView(
                context,
                tracker.metrics.map { it.label },
                history.asReversed().map {
                    MeasurementPoint(
                        if (tracker == HealthTracker.WEIGHT) it.measuredAt
                        else date(it).startMillis(),
                        it.amount,
                        tracker.metrics.indexOf(it.metric),
                    )
                },
            )
            .apply {
                contentDescription = "${tracker.label} measurements graph in ${tracker.unit}"
                stateDescription =
                    history.asReversed().joinToString("; ") {
                        "${dateFormat.format(date(it))}, ${title(it)}"
                    }
            }

    fun detail(tracker: HealthTracker): View =
        ui.page(tracker.label) { body ->
            val history = readings().filter { it.metric in tracker.metrics }
            val trends =
                if (tracker == HealthTracker.WEIGHT)
                    WeightTrendPanel(
                        context,
                        ui,
                        repository.data,
                        history,
                        weightTrend,
                        repository.bodyMeasurements(),
                    )
                else null
            body.addView(
                card {
                    var impedanceOhms: Int? = null
                    val preview =
                        if (tracker == HealthTracker.WEIGHT)
                            LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                        else null
                    val fields =
                        tracker.metrics.associateWith { metric ->
                            field(metric, drafts[metric].orEmpty()).apply {
                                doAfterTextChanged { drafts[metric] = it.toString() }
                            }
                        }
                    fun updatePreview() {
                        if (preview == null) return
                        preview.removeAllViews()
                        val weight = fields[HealthMetric.WEIGHT] ?: return
                        val raw = parseHealthWeight(weight.text.toString()) ?: return
                        trends?.details(
                            preview,
                            raw / 100.0,
                            impedanceOhms,
                            dates[tracker] ?: LocalDate.now(),
                        )
                    }
                    if (tracker == HealthTracker.BLOOD_PRESSURE) {
                        addView(
                            ui.horizontalActions(
                                *fields
                                    .map { (metric, input) ->
                                        LinearLayout(context).apply {
                                            orientation = LinearLayout.VERTICAL
                                            addView(ui.fieldLabel("${metric.label} (mmHg)"))
                                            addView(input)
                                        }
                                    }
                                    .toTypedArray()
                            )
                        )
                    } else if (tracker == HealthTracker.WEIGHT) {
                        val weight = fields.getValue(HealthMetric.WEIGHT)
                        var filling = false
                        weight.doAfterTextChanged {
                            if (!filling) {
                                impedanceOhms = null
                                updatePreview()
                            }
                        }
                        addView(
                            scale.liveView { reading ->
                                if (drafts[HealthMetric.WEIGHT].isNullOrBlank()) {
                                    filling = true
                                    weight.setText(formatBodyWeight(reading.kilograms))
                                    drafts.remove(HealthMetric.WEIGHT)
                                    filling = false
                                    impedanceOhms = reading.impedanceOhms
                                    updatePreview()
                                }
                            }
                        )
                        updatePreview()
                        addView(
                            ui.horizontalActions(
                                ui.fieldLabel("Weight (kg)"),
                                ui.fieldLabel("Date"),
                            )
                        )
                        addView(
                            ui.horizontalActions(
                                weight,
                                dateButton(dates[tracker] ?: LocalDate.now()) {
                                        dates[tracker] = it
                                        updatePreview()
                                    }
                                    .apply {
                                        iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                                        setIconResource(R.drawable.ic_calendar)
                                        iconSize = ui.dp(18)
                                        iconTint = ColorStateList.valueOf(ui.color(R.color.sage))
                                    },
                            )
                        )
                    } else {
                        val pulse = fields.getValue(HealthMetric.RESTING_HEART_RATE)
                        val sensor = repository.data.heartRateSensor
                        val measure =
                            if (sensor == null) monitor.pairButton()
                            else
                                ui.actionButton("Measure", secondary = true) {
                                    monitor.measure(sensor, pulse)
                                }
                        addView(ui.horizontalActions(pulse, measure))
                    }
                    if (tracker != HealthTracker.WEIGHT)
                        addView(
                            dateButton(dates[tracker] ?: LocalDate.now()) { dates[tracker] = it },
                            LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) },
                        )
                    addView(
                        ui.actionButton("Save measurement") {
                            save(tracker, fields, impedanceOhms)
                        },
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) },
                    )
                    if (preview != null) addView(preview)
                }
            )
            if (trends != null) {
                body.addView(card { addView(trends.view()) })
                if (history.isNotEmpty())
                    body.addView(
                        ui.sectionTitle("History").apply {
                            setPadding(0, ui.dp(8), 0, ui.dp(10))
                        }
                    )
            } else
                body.addView(
                    card {
                        addView(ui.titleText("History · ${tracker.unit}"))
                        if (history.isEmpty()) addView(ui.emptyText("No measurements yet."))
                        else addView(graph(tracker, history))
                    }
                )
            for (reading in history) {
                val whenTaken = dateFormat.format(date(reading))
                body.addView(
                    card {
                        if (trends != null) {
                            addView(
                                LinearLayout(context).apply {
                                    gravity = Gravity.CENTER_VERTICAL
                                    addView(
                                        ui.metricIcon(
                                            context,
                                            R.drawable.ic_body_scale,
                                            R.color.coral,
                                        )
                                    )
                                    addView(
                                        ui.titleText(title(reading)),
                                        LinearLayout.LayoutParams(0, -2, 1f),
                                    )
                                    addView(ui.metaText(whenTaken))
                                }
                            )
                            trends.details(
                                this,
                                reading.amount,
                                reading.impedanceOhms,
                                date(reading),
                            )
                        } else {
                            addView(ui.titleText(title(reading)))
                            addView(ui.metaText(whenTaken))
                        }
                        addView(
                            ui.horizontalActions(
                                ui.smallButton("Edit") { edit(reading) }
                                    .apply {
                                        contentDescription = "Edit measurement ${reading.id}"
                                        iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                                        setIconResource(R.drawable.ic_edit)
                                        iconSize = ui.dp(16)
                                        iconTint = ColorStateList.valueOf(ui.color(R.color.sage))
                                    },
                                ui.smallButton("Delete") {
                                        AlertDialog.Builder(context)
                                            .setTitle("Delete measurement?")
                                            .setMessage("${title(reading)}\n$whenTaken")
                                            .setNegativeButton("Cancel", null)
                                            .setPositiveButton("Delete") { _, _ ->
                                                repository.deleteHealthMeasurement(reading.id)
                                                refresh()
                                            }
                                            .show()
                                    }
                                    .apply {
                                        contentDescription = "Delete measurement ${reading.id}"
                                        iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                                        setIconResource(R.drawable.ic_delete)
                                        iconSize = ui.dp(18)
                                        iconTint = ColorStateList.valueOf(ui.color(R.color.coral))
                                    },
                            )
                        )
                    }
                )
            }
        }

    private fun field(metric: HealthMetric, text: String) =
        (if (metric == HealthMetric.WEIGHT) ui.measurementField(metric.unit)
            else ui.numberField(metric.unit))
            .apply {
                contentDescription = metric.label
                setText(text)
            }

    private fun positiveValue(metric: HealthMetric, field: EditText): Int? {
        if (metric == HealthMetric.WEIGHT) {
            val value = parseHealthWeight(field.text.toString())
            if (value == null) field.error = "Enter a positive weight"
            return value
        }
        val value = field.text.toString().toIntOrNull()?.takeIf { it > 0 }
        if (value == null) field.error = "Enter a positive whole number"
        return value
    }

    private fun save(
        tracker: HealthTracker,
        fields: Map<HealthMetric, EditText>,
        impedanceOhms: Int?,
    ) {
        val values = mutableMapOf<HealthMetric, Int>()
        for ((metric, field) in fields) {
            field.error = null
            if (field.text.isNotBlank()) values[metric] = positiveValue(metric, field) ?: return
        }
        if (values.isEmpty()) {
            fields.values.first().error = "Enter a measurement"
            return
        }
        val upper = values[HealthMetric.SYSTOLIC]
        val lower = values[HealthMetric.DIASTOLIC]
        if (upper != null && lower != null && upper <= lower) {
            fields.getValue(HealthMetric.SYSTOLIC).error = "Systolic must be higher than diastolic"
            return
        }
        val date = dates[tracker] ?: LocalDate.now()
        val measuredAt =
            if (tracker == HealthTracker.WEIGHT && date == LocalDate.now())
                System.currentTimeMillis()
            else date.startMillis()
        repository.saveHealthMeasurements(
            values.map { (metric, value) ->
                HealthMeasurement(metric, value, measuredAt, impedanceOhms = impedanceOhms)
            }
        )
        tracker.metrics.forEach { drafts.remove(it) }
        dates.remove(tracker)
        refresh()
    }

    private fun dateButton(initial: LocalDate, onDate: (LocalDate) -> Unit): MaterialButton {
        var selected = initial
        return ui.smallButton(dateFormat.format(initial)) {}
            .apply {
                contentDescription = "Measurement date"
                setOnClickListener {
                    ui.chooseDate(selected) {
                        selected = it
                        text = dateFormat.format(it)
                        onDate(it)
                    }
                }
            }
    }

    private fun edit(reading: HealthMeasurement) {
        val field = field(reading.metric, reading.displayValue)
        val original = date(reading)
        var selected = original
        val content =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(24), ui.dp(12), ui.dp(24), ui.dp(12))
                addView(field)
                addView(
                    dateButton(original) { selected = it },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) },
                )
            }
        val dialog =
            AlertDialog.Builder(context)
                .setTitle("Edit ${reading.metric.label} (${reading.metric.unit})")
                .setView(content)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null)
                .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = positiveValue(reading.metric, field) ?: return@setOnClickListener
            repository.saveHealthMeasurements(
                listOf(
                    reading.copy(
                        value = value,
                        measuredAt =
                            if (selected == original) reading.measuredAt
                            else selected.startMillis(),
                    )
                )
            )
            dialog.dismiss()
            refresh()
        }
    }
}
