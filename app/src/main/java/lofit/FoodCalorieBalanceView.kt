package lofit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import java.text.NumberFormat

internal fun foodCalorieBalance(context: Context, ui: LofitViews, amounts: FoodAmounts?): View {
    val calories = amounts?.let(FoodMetric.CALORIES::valueIn) ?: 0.0
    if (amounts == null || calories <= 0.0) return ui.emptyText("No calories logged for this day.")

    val nutrients = listOf(FoodMetric.PROTEIN, FoodMetric.CARBS, FoodMetric.FAT, FoodMetric.FIBER)
    val shares = buildMap {
        nutrients.forEach { put(it, it.valueIn(amounts) * it.kcalPerGram / calories) }
        if (FoodMetric.CALORIES in amounts) {
            val unspecified = calories - FoodMetric.caloriesFromMacros(amounts)
            if (unspecified > 0) put(FoodMetric.CALORIES, unspecified / calories)
        }
    }
    val percent = NumberFormat.getPercentInstance().apply { maximumFractionDigits = 1 }
    return LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(
            CaloriePie(context, shares),
            LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(220), 1f),
        )
        shares.forEach { (metric, share) ->
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = ui.dp(30)
                    addView(
                        View(context).apply {
                            background =
                                GradientDrawable().apply {
                                    shape = GradientDrawable.OVAL
                                    setColor(metric.graphColor)
                                }
                        },
                        LinearLayout.LayoutParams(ui.dp(10), ui.dp(10)).apply {
                            marginEnd = ui.dp(10)
                        },
                    )
                    addView(
                        ui.metaText(
                            if (metric == FoodMetric.CALORIES) "Calories only" else metric.label
                        ),
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                    )
                    addView(ui.metaText(percent.format(share)))
                }
            )
        }
    }
}

private class CaloriePie(context: Context, private val shares: Map<FoodMetric, Double>) :
    View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val x = width / 2f
        val y = height / 2f
        val radius = minOf(x, y) * 0.94f
        var angle = -90f
        shares.forEach { (metric, share) ->
            val sweep = (360 * share).toFloat()
            paint.color = metric.graphColor
            canvas.drawArc(
                x - radius,
                y - radius,
                x + radius,
                y + radius,
                angle,
                sweep,
                true,
                paint,
            )
            angle += sweep
        }
    }
}
