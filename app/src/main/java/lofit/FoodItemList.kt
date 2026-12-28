package lofit

import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import androidx.core.text.bold
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import com.google.android.material.button.MaterialButton

internal enum class ItemDetail(val metric: FoodMetric, val label: String = metric.ingredientLabel) {
    CALORIES(FoodMetric.CALORIES, "Calories per 100 g"),
    PROTEIN_PRICE(FoodMetric.PRICE, "Price per 100 g protein"),
    CALORIE_PRICE(FoodMetric.PRICE, "Price per 100 kcal"),
    PRICE(FoodMetric.PRICE),
    WEIGHT(FoodMetric.WEIGHT, "Product weight"),
    PROTEIN(FoodMetric.PROTEIN),
    CARBS(FoodMetric.CARBS),
    SUGAR(FoodMetric.SUGAR, "Sugar per 100 g"),
    FAT(FoodMetric.FAT),
    FIBER(FoodMetric.FIBER),
    SALT(FoodMetric.SALT);

    fun value(item: Ingredient): Double? =
        when (this) {
            PROTEIN_PRICE -> item.pricePer100Of(FoodMetric.PROTEIN)
            CALORIE_PRICE -> item.pricePer100Of(FoodMetric.CALORIES)
            else -> metric.valueIn(item.product)
        }

    fun sorted(items: List<Ingredient>, highestFirst: Boolean): List<Ingredient> {
        val order = if (highestFirst) reverseOrder<Double>() else naturalOrder<Double>()
        return items.sortedWith(compareBy(nullsLast(order), ::value))
    }
}

internal class FoodItemList(
    private val context: Context,
    private val ui: LofitViews,
    private val refresh: () -> Unit,
) {
    private val preferences = context.getSharedPreferences("food_item_list", Context.MODE_PRIVATE)
    private val defaultDetails = setOf(ItemDetail.CALORIES.name, ItemDetail.PROTEIN_PRICE.name)
    private val selected = preferences.getStringSet("details", defaultDetails).orEmpty()
    private val details = ItemDetail.entries.filter { it.name in selected }
    private val sortOptions =
        listOf(null, ItemDetail.CALORIES, ItemDetail.PROTEIN_PRICE, ItemDetail.CALORIE_PRICE)
    private val sortBy = sortOptions.find { it?.name == preferences.getString("sort", null) }
    private val highestFirst = preferences.getBoolean("highestFirst", false)
    val startAtBottom = sortBy == null

    fun results(items: List<Ingredient>, query: String): List<Ingredient> {
        val matches = items.foodSearchResults(query, Ingredient::name)
        // Name search is bottom-up. Numeric sorts read top-down, including tied matches.
        return sortBy?.sorted(matches.asReversed(), highestFirst) ?: matches
    }

    fun addControls(header: LinearLayout) {
        fun button(icon: Int, label: String, active: Boolean, action: () -> Unit) =
            ui.smallButton("", action).apply {
                contentDescription = label
                tooltipText = label
                setIconResource(icon)
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
                iconPadding = 0
                iconSize = ui.dp(22)
                iconTint =
                    ColorStateList.valueOf(ui.color(if (active) R.color.coral else R.color.cream))
                layoutParams =
                    LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)).apply {
                        marginStart = ui.dp(8)
                    }
            }

        header.addView(
            button(R.drawable.ic_info, "Item details", selected != defaultDetails, ::chooseDetails)
        )
        header.addView(
            button(R.drawable.ic_sort, "Sort items", sortBy != null, ::chooseSort).apply {
                stateDescription =
                    sortBy?.let {
                        it.label + if (highestFirst) ", highest first" else ", lowest first"
                    } ?: "Name"
            }
        )
    }

    private fun chooseDetails() {
        val choices = ItemDetail.entries
        val checked = BooleanArray(choices.size) { choices[it] in details }
        AlertDialog.Builder(context)
            .setTitle("Item details")
            .setMultiChoiceItems(choices.map { it.label }.toTypedArray(), checked) { _, i, enabled
                ->
                checked[i] = enabled
            }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Apply") { _, _ ->
                val names = choices.filterIndexed { i, _ -> checked[i] }.map { it.name }.toSet()
                preferences.edit { putStringSet("details", names) }
                refresh()
            }
            .show()
    }

    private fun chooseSort() {
        val group =
            ui.choiceGroup(sortOptions.map { it?.label ?: "Name" }, sortOptions.indexOf(sortBy))
        val highest =
            CheckBox(context).apply {
                text = "Highest first"
                buttonTintList = ui.toggleTint()
                setTextColor(ui.color(R.color.cream))
                minHeight = ui.dp(48)
                isChecked = highestFirst
                visibility = if (sortBy == null) View.GONE else View.VISIBLE
            }
        group.setOnCheckedChangeListener { _, _ ->
            highest.visibility = if (ui.selectedChoice(group) == 0) View.GONE else View.VISIBLE
        }
        val controls =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(20), ui.dp(12), ui.dp(20), 0)
                addView(group)
                addView(highest)
            }
        AlertDialog.Builder(context)
            .setTitle("Sort items")
            .setView(ScrollView(context).apply { addView(controls) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Apply") { _, _ ->
                preferences.edit {
                    putString("sort", sortOptions[ui.selectedChoice(group)]?.name)
                    putBoolean("highestFirst", highest.isChecked)
                }
                refresh()
            }
            .show()
    }

    fun detailsView(item: Ingredient): TextView? {
        val content = buildSpannedString {
            for (detail in details) {
                val value = detail.value(item) ?: continue
                if (isNotEmpty()) append('\n')
                val amount = detail.metric.format(value)
                when (detail) {
                    ItemDetail.PROTEIN_PRICE,
                    ItemDetail.CALORIE_PRICE -> {
                        color(ui.color(R.color.coral)) { bold { append(amount) } }
                        append(
                            if (detail == ItemDetail.PROTEIN_PRICE) " per 100 g protein"
                            else " per 100 kcal"
                        )
                    }
                    ItemDetail.PRICE,
                    ItemDetail.WEIGHT -> {
                        append(detail.metric.label + " ")
                        bold { append(amount) }
                    }
                    else -> {
                        if (detail != ItemDetail.CALORIES) append(detail.metric.label + " ")
                        bold { append(amount) }
                        append(" / 100 g")
                    }
                }
            }
        }
        if (content.isEmpty()) return null
        return TextView(context).apply {
            textSize = 16f
            setTextColor(ui.color(R.color.cream))
            setPadding(0, ui.dp(3), 0, 0)
            setLineSpacing(ui.dp(3).toFloat(), 1f)
            text = content
        }
    }
}
