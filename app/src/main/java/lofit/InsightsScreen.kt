package lofit

import android.content.Context
import android.text.format.DateUtils
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

internal class InsightsScreen(
    private val context: Context,
    private val ui: LofitViews,
    private val repository: LofitRepository,
    private val food: FoodStore,
    private val onRangeChanged: () -> Unit,
) {
    var range = InsightsRange.FOUR_WEEKS
    private val wholeNumber = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 0 }

    fun addOverview(body: LinearLayout) {
        val zone = ZoneId.systemDefault()
        val period = InsightsPeriod(range, LocalDate.now(zone), zone)
        val training = period.training(repository.data.history)
        val nutrition = period.nutrition(food.dailyTotalsBetween(period.start, period.end))
        val readings =
            repository.bodyWeightsBetween(period.startTime, period.endExclusive).filter {
                it.kilograms.isFinite() && it.kilograms > 0
            }
        body.addView(
            ui.trendSpanSelector(
                InsightsRange.entries,
                range,
            ) { selected ->
                if (range != selected) {
                    range = selected
                    onRangeChanged()
                }
            }
        )
        body.addView(ui.metaText(dateRange(period)), withBottomMargin(10))
        body.addView(trainingCard(period, training))
        body.addView(muscleBalanceCard(period))
        body.addView(nutritionCard(period, nutrition))
        body.addView(weightCard(period, readings))
    }

    private fun trainingCard(period: InsightsPeriod, training: TrainingInsights): View =
        insightCard("Training") {
            addView(
                row(
                    listOf(
                        metric("Workouts", wholeNumber.format(training.workouts), accent = true),
                        metric("Active days", wholeNumber.format(training.activeDays)),
                    )
                ),
                withBottomMargin(8),
            )
            if (training.workouts == 0) {
                addView(emptyMessage("No workouts in this range"))
            } else {
                val unit =
                    if (period.daysPerBucket == 1) "Workouts per day" else "Workouts per week"
                addView(ui.metaText(unit))
                addView(InsightsActivityChart(context, period, training.buckets), chartSize())
            }
        }

    private fun muscleBalanceCard(period: InsightsPeriod): View =
        insightCard("Muscle balance") {
            val percentages =
                repository.data
                    .recentMuscleWorkload(period.range.days.toLong(), period.end, period.zone)
                    .regionPercentages()
            if (percentages.values.all { it == 0 }) {
                addView(emptyMessage("No sets in this range"))
                return@insightCard
            }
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

    private fun nutritionCard(period: InsightsPeriod, nutrition: NutritionInsights): View =
        insightCard("Nutrition") {
            if (nutrition.loggedDays == 0) {
                addView(emptyMessage("No nutrition logged in this range"))
            } else {
                addView(ui.metaText("Daily averages on logged days"))
                val configuration = context.resources.configuration
                val columns =
                    if (configuration.screenWidthDp >= 360 && configuration.fontScale <= 1.2f) 4
                    else 2
                NutritionInsights.metrics.chunked(columns).forEach { metrics ->
                    val tiles = metrics.map { nutrient ->
                        val average = nutrition.averages.getValue(nutrient)
                        val unit = if (nutrient == FoodMetric.CALORIES) "kcal" else "g"
                        metric(nutrient.label, wholeNumber.format(average), unit)
                    }
                    addView(row(tiles), withBottomMargin(6))
                }
            }
            val coverage = "${nutrition.loggedDays} of ${period.range.days} days"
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
                progressBar(nutrition.loggedDays, period.range.days, R.color.sage),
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

    private fun weightCard(period: InsightsPeriod, readings: List<BodyWeightMeasurement>): View =
        insightCard("Weight trend") {
            if (readings.isEmpty()) {
                addView(emptyMessage("No weight readings in this range"))
            } else {
                val latest = readings.last().kilograms
                val change = roundBodyWeight(latest - readings.first().kilograms)
                val difference =
                    when {
                        readings.size == 1 -> "One reading"
                        change == 0.0 -> "No change"
                        else ->
                            "${if (change < 0) "−" else "+"}${formatBodyWeight(abs(change))} kg in this range"
                    }
                addView(
                    row(
                        listOf(
                            metric("Latest weight", formatBodyWeight(latest), "kg", accent = true),
                            ui.metaText(difference),
                        )
                    )
                )
                addView(InsightsWeightChart(context, period, readings), chartSize())
            }
        }

    private fun insightCard(title: String, build: LinearLayout.() -> Unit): View =
        (ui.card(horizontalPadding = 14) {
                addView(
                    ui.titleText(title).apply { isAccessibilityHeading = true },
                    withBottomMargin(5),
                )
                build()
            } as MaterialCardView)
            .apply {
                radius = ui.dp(12).toFloat()
            }

    private fun metric(
        label: String,
        value: String,
        unit: String? = null,
        accent: Boolean = false,
    ): View =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(ui.metaText(label))
            addView(
                ui.titleText(value).apply {
                    textSize = if (accent) 25f else 20f
                    if (accent) setTextColor(ui.color(R.color.coral))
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

    private fun emptyMessage(message: String): View =
        ui.metaText(message).apply { setPadding(0, ui.dp(5), 0, ui.dp(6)) }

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
