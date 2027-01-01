package lofit

import android.content.Context
import android.os.Bundle
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs

internal class InsightsScreen(
    private val context: Context,
    private val ui: LofitViews,
    private val repository: LofitRepository,
    private val food: FoodStore,
    private val refresh: () -> Unit,
) {
    private var range = InsightsRange.FOUR_WEEKS
    private var customDates: ClosedRange<LocalDate>? = null
    private val wholeNumber = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 0 }

    fun saveState(state: Bundle) {
        state.putString("insightsRange", range.name)
        customDates?.let {
            state.putString("insightsStart", it.start.toString())
            state.putString("insightsEnd", it.endInclusive.toString())
        }
    }

    fun restoreState(state: Bundle) {
        val start = state.getString("insightsStart")?.let(LocalDate::parse)
        val end = state.getString("insightsEnd")?.let(LocalDate::parse)
        if (start != null && end != null && start <= end) customDates = start..end
        range =
            InsightsRange.entries.firstOrNull {
                it.name == state.getString("insightsRange") &&
                    (it != InsightsRange.CUSTOM || customDates != null)
            } ?: InsightsRange.FOUR_WEEKS
    }

    fun addOverview(body: LinearLayout, trainingStats: TrainingStatsView) {
        val cards = InsightCard.entries - repository.data.hiddenInsightCards
        if (cards.isEmpty()) {
            body.addView(ui.metaText("Choose cards in Settings → Insight cards."))
            return
        }
        val zone = ZoneId.systemDefault()
        val period =
            if (range == InsightsRange.CUSTOM) {
                val dates = requireNotNull(customDates)
                InsightsPeriod(dates.start, dates.endInclusive, zone)
            } else InsightsPeriod(range, LocalDate.now(zone), zone)
        body.addView(
            ui.trendSpanSelector(
                InsightsRange.entries,
                range,
            ) { selected ->
                if (range != selected) {
                    if (selected == InsightsRange.CUSTOM && customDates == null) {
                        customDates = period.start..period.end
                    }
                    range = selected
                    refresh()
                }
            }
        )
        val dates =
            if (range == InsightsRange.CUSTOM) datePickers(period)
            else ui.metaText(dateRange(period))
        body.addView(dates, withBottomMargin(10))
        for (card in cards) {
            body.addView(
                when (card) {
                    InsightCard.TRAINING -> trainingCard(period)
                    InsightCard.STRENGTH_PROGRESS -> strengthProgressCard(period)
                    InsightCard.MUSCLE_BALANCE -> muscleBalanceCard(period)
                    InsightCard.CARDIO -> cardioCard(period)
                    InsightCard.STRENGTH_RHYTHM ->
                        if (range == InsightsRange.CUSTOM) customStrengthCard(period)
                        else trainingStats.strengthRhythmCard()
                    InsightCard.NUTRITION -> nutritionCard(period)
                    InsightCard.WEIGHT_TREND -> weightCard(period)
                    InsightCard.HEALTH -> healthCard(period)
                }
            )
        }
    }

    private fun datePickers(period: InsightsPeriod): View {
        val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        fun picker(label: String, date: LocalDate, select: (LocalDate) -> Unit) =
            ui.smallButton("$label\n${date.format(format)}") {
                    ui.chooseDate(date) {
                        select(it)
                        refresh()
                    }
                }
                .apply {
                    contentDescription = "$label date"
                    stateDescription = date.format(format)
                }
        return row(
            listOf(
                picker("Start", period.start) { customDates = it..maxOf(it, period.end) },
                picker("End", period.end) { customDates = minOf(period.start, it)..it },
            )
        )
    }

    private fun trainingCard(period: InsightsPeriod): View =
        insightCard(InsightCard.TRAINING.label) {
            val training = period.training(repository.data.history)
            addView(
                row(
                    listOf(
                        metric("Workouts", wholeNumber.format(training.workouts), accent = true),
                        metric("Active days", wholeNumber.format(training.activeDays)),
                    )
                ),
                withBottomMargin(8),
            )
            addView(ui.metaText("Workouts per ${period.bucketUnit()}"))
            addView(InsightsActivityChart(context, period, training.buckets), chartSize())
        }

    private fun InsightsPeriod.bucketUnit() =
        when (daysPerBucket) {
            1 -> "day"
            7 -> "week"
            else -> "${daysPerBucket / 7} weeks"
        }

    private val StrengthChange.color: Int
        get() =
            when (this) {
                StrengthChange.IMPROVING -> R.color.target_green
                StrengthChange.STALLED -> R.color.sage
                StrengthChange.DECLINING -> R.color.coral
                StrengthChange.UNCHANGED -> R.color.insights_blue
            }

    private fun strengthProgressCard(period: InsightsPeriod): View {
        val groups = period.strengthProgress(repository.data).groupBy { it.change }
        val details =
            ui.actionButton("Details", secondary = true) {
                    showStrengthProgress(groups)
                }
                .apply {
                    contentDescription = "Strength progress details"
                    isEnabled = groups.isNotEmpty()
                }
        return insightCard(InsightCard.STRENGTH_PROGRESS.label, details) {
            addView(
                ui.metaText(
                    if (groups.isEmpty()) "Need two workouts per exercise"
                    else "Top sets · First vs latest workout"
                )
            )
            val bar = LinearLayout(context)
            val metrics =
                StrengthChange.entries
                    .filter { it != StrengthChange.UNCHANGED }
                    .map { change ->
                        val count = groups[change].orEmpty().size
                        if (count > 0) {
                            bar.addView(
                                View(context).apply { setBackgroundColor(ui.color(change.color)) },
                                LinearLayout.LayoutParams(0, MATCH_PARENT, count.toFloat()).apply {
                                    if (bar.childCount > 0) marginStart = ui.dp(2)
                                },
                            )
                        }
                        metric(change.label, wholeNumber.format(count), valueColor = change.color)
                    }
            addView(row(metrics), withBottomMargin(8))
            bar.setBackgroundColor(ui.color(R.color.charcoal_surface_high))
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(6)))
            groups[StrengthChange.UNCHANGED]?.let { items ->
                addView(
                    ui.metaText("${items.size} unchanged · Stalled after $STALL_SESSIONS sessions")
                )
            }
        }
    }

    private fun showStrengthProgress(groups: Map<StrengthChange, List<StrengthProgress>>) {
        val content =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(24), ui.dp(12), ui.dp(24), 0)
                addView(
                    ui.metaText(
                        "First → latest workout. Heaviest working set, then most reps or longest hold."
                    )
                )
                for (change in StrengthChange.entries) {
                    val items = groups[change] ?: continue
                    addView(
                        ui.sectionTitle(change.label).apply {
                            setTextColor(ui.color(change.color))
                            isAccessibilityHeading = true
                        }
                    )
                    for (item in items) {
                        val name = listOfNotNull(item.exercise.name, item.tag).joinToString(" · ")
                        addView(ui.metaText(name).apply { setTextColor(ui.color(R.color.cream)) })
                        if (change == StrengthChange.STALLED) {
                            val span =
                                when (val days = item.elapsedDays) {
                                    0L -> "same day"
                                    1L -> "1 day"
                                    else -> "$days days"
                                }
                            addView(ui.metaText("${item.sessions} sessions · $span"))
                        }
                        addView(
                            ui.metaText(
                                "${item.describe(item.first)} → ${item.describe(item.latest)}"
                            ),
                            withBottomMargin(6),
                        )
                    }
                }
            }
        AlertDialog.Builder(context)
            .setTitle(InsightCard.STRENGTH_PROGRESS.label)
            .setView(ScrollView(context).apply { addView(content) })
            .setPositiveButton("Close", null)
            .show()
    }

    private fun StrengthProgress.describe(set: LoggedSet) = buildString {
        if (set.side != Side.BOTH) append("${set.side.marker} ")
        if (exercise.weighted) append("${formatWeight(set.weightKg)} kg × ")
        if (exercise.type.tracksDuration) append(formatExerciseTime(set.holdSeconds, true))
        else append(if (set.reps == 1) "1 rep" else "${set.reps} reps")
    }

    private fun customStrengthCard(period: InsightsPeriod): View =
        insightCard(InsightCard.STRENGTH_RHYTHM.label) {
            val buckets = period.strengthDays(repository.data)
            val days = buckets.sumOf { it.count }
            val format = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
            addView(
                row(
                    listOf(
                        metric("Strength days", wholeNumber.format(days), accent = true),
                        metric("Days per week", format.format(days / period.weeks)),
                    )
                ),
                withBottomMargin(8),
            )
            addView(ui.metaText("Strength days per ${period.bucketUnit()}"))
            addView(
                InsightsActivityChart(context, period, buckets, strengthDays = true),
                chartSize(),
            )
        }

    private fun muscleBalanceCard(period: InsightsPeriod): View =
        insightCard(InsightCard.MUSCLE_BALANCE.label) {
            val percentages =
                repository.data
                    .recentMuscleWorkload(period.days.toLong(), period.end, period.zone)
                    .regionPercentages()
            percentages.forEach { (name, percentage) ->
                addView(
                    LinearLayout(context).apply {
                        contentDescription = "$name, $percentage% of credited sets"
                        addView(
                            ui.metaText(name).apply { setTextColor(ui.color(R.color.cream)) },
                            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                        )
                        addView(ui.metaText("$percentage%"))
                    }
                )
                addView(progressBar(percentage, 100, R.color.coral), withBottomMargin(7))
            }
        }

    private fun cardioCard(period: InsightsPeriod): View =
        ui.card(horizontalPadding = 14, cornerRadius = 12) {
            val goals = repository.data.weeklyCardioGoals
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(
                        LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(
                                ui.titleText(InsightCard.CARDIO.label).apply {
                                    isAccessibilityHeading = true
                                }
                            )
                            if (goals.isNotEmpty()) addView(ui.metaText("Minutes per week"))
                        },
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                    )
                    addView(
                        ui.actionButton("Goals", secondary = true, action = ::editCardioGoals)
                            .apply {
                                contentDescription = "Edit cardio goals"
                            }
                    )
                },
                withBottomMargin(6),
            )
            if (goals.isEmpty()) return@card
            val zones =
                period.weeklyCardioMinutes(repository.data).mapNotNull { (zone, average) ->
                    goals[zone]?.let { CardioZoneProgress(zone, average, it) }
                }
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER
                    addView(
                        ui.metaText("■ Average").apply { setTextColor(ui.color(R.color.coral)) }
                    )
                    addView(
                        ui.metaText("■ Goal"),
                        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                            marginStart = ui.dp(16)
                        },
                    )
                },
                withBottomMargin(6),
            )
            addView(CardioZoneChart(context, zones), chartSize())
            val format = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
            val labels = LinearLayout(context)
            for ((zone, average, goalMinutes) in zones) {
                val value =
                    if (average > 0 && average < 0.1) "<${format.format(0.1)}"
                    else format.format(average)
                val goal = wholeNumber.format(goalMinutes)
                labels.addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        contentDescription = "Zone $zone, $value min per week, goal $goal min"
                        addView(
                            ui.metaText("Zone $zone").apply {
                                setTextColor(ui.color(R.color.cream))
                            }
                        )
                        addView(ui.metaText(value).apply { setTextColor(ui.color(R.color.coral)) })
                        addView(ui.metaText(goal))
                    },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                )
            }
            addView(labels)
        }

    private fun editCardioGoals() {
        val content =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(24), ui.dp(12), ui.dp(24), 0)
                isFocusableInTouchMode = true
            }
        val fields =
            (1..5).associateWith { zone ->
                val field =
                    ui.numberField("No goal").apply {
                        id = View.generateViewId()
                        setText(repository.data.weeklyCardioGoals[zone]?.toString().orEmpty())
                    }
                content.addView(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            ui.metaText("Zone $zone").apply { labelFor = field.id },
                            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                        )
                        addView(field, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.5f))
                    },
                    withBottomMargin(8),
                )
                field
            }
        content.requestFocus()
        val dialog =
            AlertDialog.Builder(context)
                .setTitle("Weekly cardio goals (min)")
                .setView(ScrollView(context).apply { addView(content) })
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null)
                .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val goals = mutableMapOf<Int, Int>()
            for ((zone, field) in fields) {
                val text = field.text.toString().trim()
                if (text.isEmpty()) continue
                val minutes = text.toIntOrNull()
                if (minutes == null || minutes <= 0) {
                    field.error = "Enter a positive whole number"
                    field.requestFocus()
                    return@setOnClickListener
                }
                goals[zone] = minutes
            }
            repository.data.weeklyCardioGoals = goals
            repository.save()
            dialog.dismiss()
            refresh()
        }
    }

    private fun nutritionCard(period: InsightsPeriod): View =
        insightCard(InsightCard.NUTRITION.label) {
            val nutrition = period.nutrition(food.dailyTotalsBetween(period.start, period.end))
            addView(ui.metaText("Daily averages on logged days"))
            val configuration = context.resources.configuration
            val columns =
                if (configuration.screenWidthDp >= 360 && configuration.fontScale <= 1.2f) 3 else 2
            val nutrients = NutritionInsights.metrics.toMutableList()
            nutrients.remove(FoodMetric.SUGAR)
            nutrients.add(nutrients.indexOf(FoodMetric.CARBS) + columns, FoodMetric.SUGAR)
            nutrients.chunked(columns).forEach { metrics ->
                val tiles = metrics.map { nutrient ->
                    val average = nutrition.averages[nutrient]?.let { wholeNumber.format(it) }
                    val unit = if (nutrient == FoodMetric.CALORIES) "kcal" else "g"
                    metric(nutrient.label, average ?: "—", unit)
                }
                addView(row(tiles), withBottomMargin(6))
            }
            val coverage =
                "${nutrition.loggedDays} of ${period.days} ${if (period.days == 1) "day" else "days"}"
            addView(
                LinearLayout(context).apply {
                    addView(
                        ui.metaText("Logging coverage"),
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                    )
                    addView(ui.metaText(coverage))
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = ui.dp(8)
                },
            )
            addView(
                progressBar(nutrition.loggedDays, period.days, R.color.sage),
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = ui.dp(4)
                },
            )
        }

    private fun progressBar(value: Int, total: Int, color: Int) =
        LinearProgressIndicator(context).apply {
            max = total
            progress = value
            setIndicatorColor(ui.color(color))
            trackColor = ui.color(R.color.charcoal_surface_high)
            trackThickness = ui.dp(5)
            trackCornerRadius = ui.dp(3)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    private fun healthCard(period: InsightsPeriod): View {
        val history = period.health(repository.data, repository.healthMeasurements())
        val latest = history.lastOrNull()
        val details =
            ui.actionButton("Scoring", secondary = true) {
                AlertDialog.Builder(context)
                    .setTitle("Health scoring")
                    .setMessage(
                        """
                        LoFit's five levels are playful wellness estimates. They haven't been clinically validated and can't diagnose illness.

                        Each point averages the days you logged in the seven days ending on that date. It can include readings before the chart starts. All three scores count equally. The result can be at most one level above the lowest score.

                        Blood pressure · A home average of 135 systolic or 85 diastolic or higher caps the score at Poor. Any reading of 180 systolic or 120 diastolic or higher caps it at the lowest level.

                        Resting heart rate · 50–65 bpm scores highest, as can a usual rate in the 40s. A rise of 10 bpm above your prior four weeks costs one point when at least seven days were logged. Training and medication can affect pulse.

                        Body fat · Requires a scale reading with impedance, height and birth date. If the week has no estimate, LoFit uses the last available estimate before that week. The reference range depends on age and sex and covers ages 20–79.

                        Sources · ESC 2024 home blood pressure guidelines, American Heart Association, Zhang et al. (CMAJ, 2016), Gallagher et al. (AJCN, 2000). LoFit chose the points and limits.
                        """
                            .trimIndent()
                    )
                    .setPositiveButton("Close", null)
                    .show()
            }
        return insightCard(InsightCard.HEALTH.label, details) {
            val level = latest?.level
            addView(
                ui.titleText(level?.label ?: "Insufficient data").apply {
                    textSize = 23f
                    setTextColor(ui.color(level?.color ?: R.color.sage))
                }
            )
            if (latest != null) {
                val date = latest.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
                addView(ui.metaText("7-day estimate · $date"), withBottomMargin(6))
                if (latest.severePressure) {
                    addView(
                        ui.metaText(
                                "Very high reading · At least 180 systolic or 120 diastolic in these 7 days."
                            )
                            .apply {
                                setTextColor(ui.color(R.color.heart_rate_red))
                            }
                    )
                }
            }
            fun reading(label: String, value: String?, score: Int?) {
                addView(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(ui.metaText(label), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                        addView(
                            ui.metaText(value ?: "—").apply {
                                setTextColor(ui.color(R.color.cream))
                            }
                        )
                        addView(
                            ui.metaText(if (score == null) "—/5" else "$score/5").apply {
                                if (score != null)
                                    setTextColor(ui.color(HealthLevel.entries[score - 1].color))
                            },
                            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                                marginStart = ui.dp(14)
                            },
                        )
                    }
                )
            }
            reading(
                "Resting heart rate",
                latest?.pulse?.let { "${wholeNumber.format(it)} bpm" },
                latest?.pulseScore,
            )
            val pressure =
                if (latest?.systolic != null && latest.diastolic != null)
                    "${wholeNumber.format(latest.systolic)}/${wholeNumber.format(latest.diastolic)} mmHg"
                else null
            reading("Blood pressure", pressure, latest?.pressureScore)
            reading(
                latest?.fatFallbackDate?.let {
                    "Body fat · ${it.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))}"
                } ?: "Body fat",
                latest?.fat?.let { WeightStatistic.FAT.format(it) },
                latest?.fatScore,
            )
            addView(
                HealthChart(context, period, history),
                LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(154)).apply { topMargin = ui.dp(10) },
            )
        }
    }

    private fun weightCard(period: InsightsPeriod): View =
        insightCard(InsightCard.WEIGHT_TREND.label) {
            val readings =
                repository.bodyWeightsBetween(period.startTime, period.endExclusive).filter {
                    it.kilograms.isFinite() && it.kilograms > 0
                }
            val latest = readings.lastOrNull()?.kilograms
            addView(
                row(
                    listOf(
                        metric(
                            "Latest weight",
                            latest?.let { formatBodyWeight(it) } ?: "—",
                            "kg",
                            accent = true,
                        ),
                        ui.metaText(weightChange(readings)),
                    )
                )
            )
            addView(InsightsWeightChart(context, period, readings), chartSize())
        }

    private fun weightChange(readings: List<BodyWeightMeasurement>): String {
        if (readings.isEmpty()) return "No readings"
        if (readings.size == 1) return "One reading"
        val change = roundBodyWeight(readings.last().kilograms - readings.first().kilograms)
        if (change == 0.0) return "No change"
        return "${if (change < 0) "−" else "+"}${formatBodyWeight(abs(change))} kg in this range"
    }

    private fun insightCard(
        title: String,
        action: View? = null,
        build: LinearLayout.() -> Unit,
    ): View =
        ui.card(horizontalPadding = 14, cornerRadius = 12) {
            val heading = ui.titleText(title).apply { isAccessibilityHeading = true }
            if (action == null) addView(heading, withBottomMargin(5))
            else
                addView(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            heading,
                            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                                marginEnd = ui.dp(8)
                            },
                        )
                        addView(action)
                    },
                    withBottomMargin(5),
                )
            build()
        }

    private fun metric(
        label: String,
        value: String,
        unit: String? = null,
        accent: Boolean = false,
        valueColor: Int = if (accent) R.color.coral else R.color.cream,
    ): View =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(ui.metaText(label))
            addView(
                ui.titleText(value).apply {
                    textSize = if (accent) 25f else 20f
                    setTextColor(ui.color(valueColor))
                }
            )
            if (unit != null) addView(ui.metaText(unit))
        }

    private fun row(views: List<View>): View =
        LinearLayout(context).apply {
            views.forEachIndexed { index, view ->
                addView(
                    view,
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        if (index > 0) marginStart = ui.dp(6)
                    },
                )
            }
        }

    private fun dateRange(period: InsightsPeriod): String =
        DateUtils.formatDateRange(
            context,
            period.startTime,
            period.endExclusive - 1,
            DateUtils.FORMAT_SHOW_DATE or
                DateUtils.FORMAT_SHOW_YEAR or
                DateUtils.FORMAT_ABBREV_MONTH,
        )

    private fun withBottomMargin(dp: Int) =
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = ui.dp(dp) }

    private fun chartSize() =
        LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(116)).apply { topMargin = ui.dp(4) }
}
