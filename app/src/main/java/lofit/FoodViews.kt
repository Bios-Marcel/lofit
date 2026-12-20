package lofit

import android.content.Context
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged

internal fun LofitViews.foodSpacing() =
    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        topMargin = dp(8)
        bottomMargin = dp(4)
    }

internal fun <T> AlertDialog.Builder.showFoodPicker(
    ui: LofitViews,
    choices: List<T>,
    nameOf: (T) -> String,
    searchHint: String,
    emptyMessage: String,
    rowView: (T, View?, ViewGroup) -> View,
    select: (T) -> Unit,
) {
    val search = ui.textField(searchHint)
    val empty =
        TextView(context).apply {
            text = emptyMessage
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(ui.dp(16), ui.dp(32), ui.dp(16), ui.dp(32))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
    var matches = choices.foodSearchResults("", nameOf)
    val adapter =
        object : BaseAdapter() {
            override fun getCount() = matches.size

            override fun getItem(position: Int) = matches[position]

            override fun getItemId(position: Int) = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup) =
                rowView(getItem(position), convertView, parent)
        }
    val list = ListView(context)
    list.isStackFromBottom = true
    list.transcriptMode = AbsListView.TRANSCRIPT_MODE_ALWAYS_SCROLL
    list.adapter = adapter
    list.emptyView = empty
    search.doAfterTextChanged {
        matches = choices.foodSearchResults(it.toString(), nameOf)
        adapter.notifyDataSetChanged()
    }
    val content =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            addView(
                FrameLayout(context).apply {
                    addView(list, MATCH_PARENT, MATCH_PARENT)
                    addView(empty, MATCH_PARENT, WRAP_CONTENT)
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f),
            )
            addView(
                search,
                ui.foodSpacing().apply {
                    marginStart = ui.dp(24)
                    marginEnd = ui.dp(24)
                },
            )
            requestFocus()
        }
    val dialog = setView(content).create()
    dialog.window?.setGravity(Gravity.BOTTOM)
    list.setOnItemClickListener { _, _, position, _ ->
        val choice = adapter.getItem(position)
        dialog.dismiss()
        select(choice)
    }
    dialog.show()
}

internal class FoodAmountView(
    context: Context,
    ui: LofitViews,
    label: String,
    stacked: Boolean = false,
    compact: Boolean = false,
) : LinearLayout(context) {
    val value = ui.titleText("")

    init {
        if (stacked) {
            orientation = VERTICAL
            addView(ui.fieldLabel(label))
        } else {
            gravity = Gravity.CENTER_VERTICAL
            val caption = ui.metaText(label)
            if (compact) caption.setPadding(0, ui.dp(1), ui.dp(4), ui.dp(1))
            addView(caption, LayoutParams(0, WRAP_CONTENT, 1f))
            value.textSize = if (compact) 14f else 15f
        }
        addView(value)
    }
}

internal class FoodUnitPrices(context: Context, ui: LofitViews, stacked: Boolean = false) :
    LinearLayout(context) {
    private val proteinPrice = FoodAmountView(context, ui, "Price per 100 g protein", stacked)
    private val caloriePrice = FoodAmountView(context, ui, "Price per 100 kcal", stacked)

    init {
        orientation = VERTICAL
        addView(proteinPrice)
        addView(caloriePrice)
    }

    fun update(price: Double, protein: Double, calories: Double) {
        proteinPrice.showRate(price, protein)
        caloriePrice.showRate(price, calories)
    }

    private fun FoodAmountView.showRate(price: Double, amount: Double) {
        val cost =
            if (price > 0 && amount > 0 && amount.isFinite()) price / (amount / 100) else null
        val rate = cost?.takeIf { it.isFinite() }
        value.text = rate?.let(FoodMetric.PRICE::format).orEmpty()
        visibility = if (rate == null) GONE else VISIBLE
    }
}

internal class FoodSummary(
    context: Context,
    private val ui: LofitViews,
    metrics: List<FoodMetric> = FoodMetric.entries,
    showUnitPrices: Boolean = false,
    compact: Boolean = false,
) {
    private val values = mutableMapOf<FoodMetric, TextView>()
    private val unitPrices = if (showUnitPrices) FoodUnitPrices(context, ui) else null
    private val calories =
        if (compact && FoodMetric.CALORIES in metrics)
            ui.titleText("").apply {
                setTextColor(ui.color(R.color.coral))
                values[FoodMetric.CALORIES] = this
            }
        else null
    private val rows =
        metrics
            .filterNot { it == FoodMetric.CALORIES && calories != null }
            .map { metric ->
                FoodAmountView(context, ui, metric.label, compact = compact).also {
                    values[metric] = it.value
                }
            }
            .chunked(if (compact) 2 else 1)

    fun card() = ui.card {
        if (calories == null) addView(ui.titleText("Totals"))
        else
            addView(
                LinearLayout(context).apply {
                    addView(ui.titleText("Totals"), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    addView(calories)
                }
            )
        rows.forEach { row ->
            if (row.size == 1) addView(row.single())
            else
                addView(
                    LinearLayout(context).apply {
                        row.forEachIndexed { index, amount ->
                            addView(
                                amount,
                                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                                    if (index > 0) marginStart = ui.dp(20)
                                },
                            )
                        }
                    }
                )
        }
        unitPrices?.let { addView(it) }
    }

    fun update(amounts: FoodAmounts) {
        values.forEach { (metric, field) -> field.text = metric.format(metric.valueIn(amounts)) }
        unitPrices?.update(
            amounts.getValue(FoodMetric.PRICE),
            amounts.getValue(FoodMetric.PROTEIN),
            FoodMetric.CALORIES.valueIn(amounts),
        )
    }
}

internal fun ingredientPictures(context: Context) = ExercisePictures(context, "ingredient-pictures")

internal fun LofitViews.foodImage(
    context: Context,
    pictures: ExercisePictures,
    name: String,
    image: String?,
    size: Int,
    crop: Rect?,
) =
    ExerciseThumbnailView(context, pictures, name, image, null, dp(size), dp(size), crop).apply {
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)).apply { marginEnd = dp(12) }
    }
