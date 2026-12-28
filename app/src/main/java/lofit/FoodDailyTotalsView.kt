package lofit

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.math.RoundingMode
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.roundToInt

internal class FoodDailyTotalsView(
    context: Context,
    private val ui: LofitViews,
    totals: FoodAmounts?,
    goals: FoodGoals,
    defaultProteinGoal: Double?,
) : LinearLayout(context) {
    private val surface = ui.color(R.color.charcoal_light)
    private val percent =
        NumberFormat.getPercentInstance().apply { roundingMode = RoundingMode.DOWN }

    init {
        orientation = VERTICAL
        val calories = FoodMetric.CALORIES
        val protein = FoodMetric.PROTEIN
        val salt = FoodMetric.SALT
        val sugar = FoodMetric.SUGAR
        val amounts = totals ?: emptyList<FoodAmounts>().foodTotals()
        addTileRow(
            listOf(
                goalTile(calories, calories.valueIn(amounts), goals.calories?.toDouble()),
                goalTile(
                    protein,
                    protein.valueIn(amounts),
                    goals.protein?.toDouble() ?: defaultProteinGoal,
                ),
            )
        )
        addTileRow(
            listOf(
                limitGauge(salt, salt.valueIn(amounts), goals.saltLimit),
                limitGauge(sugar, sugar.valueIn(amounts), goals.sugarLimit),
            )
        )
        addView(
            ui.titleText("Other totals").apply {
                textSize = 14f
                isAccessibilityHeading = true
                setPadding(0, ui.dp(3), 0, ui.dp(5))
            }
        )
        val configuration = resources.configuration
        val columns =
            if (configuration.screenWidthDp >= 320 && configuration.fontScale <= 1.2f) 3 else 2
        FoodMetric.entries
            .filter { it != calories && it != protein && it != salt && it != sugar }
            .chunked(columns)
            .forEach { row ->
                addTileRow(
                    row.map { metric ->
                        tile(metric).apply {
                            addView(metricLabel(metric))
                            addView(amountText(metric, metric.valueIn(amounts), 17f))
                        }
                    }
                )
            }
    }

    private fun addTileRow(tiles: List<View>) {
        addView(
            LinearLayout(context).apply {
                isBaselineAligned = false
                tiles.forEachIndexed { index, tile ->
                    addView(
                        tile,
                        LayoutParams(0, MATCH_PARENT, 1f).apply {
                            if (index > 0) marginStart = ui.dp(8)
                        },
                    )
                }
            },
            LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f).apply { bottomMargin = ui.dp(6) },
        )
    }

    private fun tile(metric: FoodMetric) =
        LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            background =
                GradientDrawable().apply {
                    cornerRadius = ui.dp(16).toFloat()
                    setColor(ColorUtils.blendARGB(surface, metric.graphColor, 0.10f))
                }
            setPadding(ui.dp(10), ui.dp(7), ui.dp(10), ui.dp(7))
        }

    private fun caption(text: String) =
        ui.metaText(text).apply {
            includeFontPadding = false
            setPadding(0, 0, 0, 0)
        }

    private fun metricLabel(metric: FoodMetric) =
        caption(metric.label).apply { setTextColor(metric.graphColor) }

    private fun amountText(metric: FoodMetric, amount: Double, size: Float) =
        ui.titleText(metric.format(amount)).apply {
            textSize = size
            includeFontPadding = false
        }

    private fun trackColor(metric: FoodMetric) =
        ColorUtils.blendARGB(surface, metric.graphColor, 0.28f)

    private fun goalTile(metric: FoodMetric, amount: Double, goal: Double?) =
        tile(metric).apply {
            addView(metricLabel(metric))
            addView(amountText(metric, amount, 22f))
            if (goal != null) {
                val fraction = amount / goal
                addView(progressBar(metric, fraction, metric.graphColor))
                addView(
                    LinearLayout(context).apply {
                        isBaselineAligned = false
                        addView(
                            caption("Goal ${metric.format(goal)}"),
                            LayoutParams(0, WRAP_CONTENT, 1f),
                        )
                        addView(
                            caption(percent.format(fraction)).apply {
                                setTextColor(metric.graphColor)
                                setPadding(ui.dp(4), paddingTop, paddingRight, paddingBottom)
                            }
                        )
                    }
                )
                addView(caption(metric.balanceText(goal - amount, "Goal met")))
            } else {
                addView(caption("No goal"))
            }
        }

    private fun progressBar(metric: FoodMetric, fraction: Double, accent: Int) =
        LinearProgressIndicator(context).apply {
            isIndeterminate = false
            trackThickness = ui.dp(4)
            trackCornerRadius = ui.dp(2)
            trackColor = trackColor(metric)
            setIndicatorColor(accent)
            max = 1000
            progress = (fraction.coerceIn(0.0, 1.0) * max).roundToInt()
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams =
                LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = ui.dp(4)
                    bottomMargin = ui.dp(4)
                }
        }

    private fun FoodMetric.balanceText(remaining: Double, atTarget: String): String {
        if (remaining == 0.0) return atTarget
        val amount = format(abs(remaining))
        val quantity =
            if (amount == format(0.0)) "<${format(if (this == FoodMetric.CALORIES) 1.0 else 0.01)}"
            else amount
        return if (remaining > 0) "$quantity left" else "$quantity over"
    }

    private fun limitGauge(metric: FoodMetric, amount: Double, limit: Double): View {
        val fraction = amount / limit
        val over = amount > limit
        val accent = if (over) ui.color(R.color.coral) else metric.graphColor
        val balance = metric.balanceText(limit - amount, "At limit")
        return tile(metric).apply {
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    isBaselineAligned = false
                    addView(
                        metricLabel(metric),
                        LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) },
                    )
                    addView(amountText(metric, amount, 17f))
                }
            )
            addView(progressBar(metric, fraction, accent))
            addView(caption("Limit ${formatWeight(limit)} g"))
            addView(
                caption(if (over) balance else "$balance · ${percent.format(fraction)}").apply {
                    setTextColor(accent)
                }
            )
        }
    }
}
