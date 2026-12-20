package lofit

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnPreDraw
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.tabs.TabLayout
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal class FoodScreens(
    private val context: Context,
    private val ui: LofitViews,
    private val store: FoodStore,
    private val latestBodyWeightKg: () -> Double?,
    private val launchEditor: (Intent) -> Unit,
    private val refresh: () -> Unit,
) {
    private enum class Tab(val label: String) {
        LOGGING("Logging"),
        RECIPES("Recipes"),
        ITEMS("Items"),
    }

    private enum class StatisticsCard(val label: String) {
        DAILY_TOTALS("Daily totals"),
        LOGGED_MEALS("Logged meals"),
        CALORIE_BALANCE("Calorie balance"),
        TRENDS("Trends"),
    }

    private val pictures = ingredientPictures(context)
    private var tab = Tab.LOGGING
    private var query = ""
    private var span = FoodSpan.THREE_MONTHS
    private var selected = mutableSetOf(FoodMetric.CARBS)
    private var statisticsCard = StatisticsCard.DAILY_TOTALS
    private var statisticsDay: LocalDate? = null
    private var mealHistoryStart: LocalDate? = null
    val isLogging: Boolean
        get() = tab == Tab.LOGGING

    private val defaultProteinGoal: Double?
        get() = latestBodyWeightKg()?.times(2)

    fun saveState() =
        Bundle().apply {
            putString("tab", tab.name)
            putString("query", query)
            putString("span", span.name)
            putStringArrayList("metrics", ArrayList(selected.map { it.name }))
            putString("statisticsCard", statisticsCard.name)
            putString("statisticsDay", statisticsDay?.toString())
            putString("mealHistoryStart", mealHistoryStart?.toString())
        }

    fun restoreState(state: Bundle, savedScreen: String) {
        // LEGACY: Saved navigation can still point to the old Food drawer items.
        tab =
            Tab.entries.find { it.name == state.getString("tab") }
                ?: when (savedScreen) {
                    "INGREDIENTS" -> Tab.ITEMS
                    "RECIPES" -> Tab.RECIPES
                    else -> Tab.LOGGING
                }
        query = state.getString("query").orEmpty()
        // LEGACY: Restored screens can contain a timeframe from the exercise graph.
        span = FoodSpan.entries.find { it.name == state.getString("span") } ?: FoodSpan.THREE_MONTHS
        selected = state.getStringArrayList("metrics")!!.map(FoodMetric::valueOf).toMutableSet()
        // LEGACY: The trends card used to be the second statistics page.
        statisticsCard =
            StatisticsCard.entries.find { it.name == state.getString("statisticsCard") }
                ?: if (state.getInt("statisticsPage") == 1) StatisticsCard.TRENDS
                else StatisticsCard.DAILY_TOTALS
        statisticsDay = state.getString("statisticsDay")?.let(LocalDate::parse)
        mealHistoryStart = state.getString("mealHistoryStart")?.let(LocalDate::parse)
    }

    fun enterLogging() {
        tab = Tab.LOGGING
        statisticsCard = StatisticsCard.DAILY_TOTALS
        statisticsDay = null
        mealHistoryStart = null
    }

    fun page(): View {
        val dateControls = if (isLogging) dayControls(LocalDate.now()) else null
        return column().apply {
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(4))
            addView(
                ui.titleText(context.getString(R.string.nav_meal_tracking)).apply {
                    textSize = 26f
                    isAccessibilityHeading = true
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = ui.dp(12)
                },
            )
            val content =
                when (tab) {
                    Tab.LOGGING -> logging(checkNotNull(dateControls))
                    Tab.RECIPES -> recipes()
                    Tab.ITEMS -> ingredients()
                }
            addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(bottomControls(dateControls))
        }
    }

    private fun bottomControls(dateControls: View?): View =
        ui.card(horizontalPadding = 10, cornerRadius = 18) {
                dateControls?.let {
                    addView(
                        it,
                        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                            bottomMargin = ui.dp(8)
                        },
                    )
                }
                addView(
                    when (tab) {
                        Tab.LOGGING -> loggingActions()
                        Tab.RECIPES -> dockButton("Add recipe") { edit(FoodSection.RECIPES) }
                        Tab.ITEMS -> dockButton("Add item") { edit(FoodSection.INGREDIENTS) }
                    }
                )
                addView(
                    foodTabs(),
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        topMargin = ui.dp(6)
                    },
                )
            }
            .apply {
                (layoutParams as LinearLayout.LayoutParams).apply {
                    topMargin = ui.dp(8)
                    bottomMargin = 0
                }
            }

    private fun foodTabs(): TabLayout =
        (LayoutInflater.from(context).inflate(R.layout.meal_tracking_tabs, null, false)
                as TabLayout)
            .apply {
                val accent = ui.color(R.color.coral)
                val surface = ui.color(R.color.charcoal_light)
                val selection = ColorUtils.blendARGB(surface, accent, 0.26f)
                setTabTextColors(ui.color(R.color.sage), ui.color(R.color.cream))
                tabRippleColor = ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 32))
                setSelectedTabIndicator(
                    InsetDrawable(
                        GradientDrawable().apply {
                            cornerRadius = ui.dp(12).toFloat()
                            setColor(selection)
                        },
                        ui.dp(2),
                        ui.dp(3),
                        ui.dp(2),
                        ui.dp(3),
                    )
                )
                setSelectedTabIndicatorColor(selection)
                Tab.entries.forEach { entry ->
                    addTab(newTab().setText(entry.label), entry == this@FoodScreens.tab)
                }
                addOnTabSelectedListener(
                    object : TabLayout.OnTabSelectedListener {
                        override fun onTabSelected(selected: TabLayout.Tab) {
                            val next = Tab.entries[selected.position]
                            if (next == Tab.LOGGING) enterLogging() else tab = next
                            refresh()
                        }

                        override fun onTabUnselected(unselected: TabLayout.Tab) = Unit

                        override fun onTabReselected(reselected: TabLayout.Tab) = Unit
                    }
                )
            }

    private fun loggingActions(): View =
        LinearLayout(context).apply {
            isBaselineAligned = false
            addView(
                dockButton("Log", action = ::pickMeal),
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
            addView(
                dockButton("Goals", secondary = true, action = ::editGoals).apply {
                    contentDescription = "Edit goals"
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    marginStart = ui.dp(8)
                },
            )
        }

    private fun dockButton(
        label: String,
        secondary: Boolean = false,
        action: () -> Unit,
    ): MaterialButton =
        ui.actionButton(label, secondary = secondary, action = action).apply {
            minHeight = ui.dp(50)
            cornerRadius = ui.dp(13)
            setTypeface(typeface, Typeface.BOLD)
            if (!secondary) {
                setTextColor(ui.color(R.color.charcoal))
                setIconResource(R.drawable.ic_add)
                iconTint = textColors
                iconSize = ui.dp(18)
                iconPadding = ui.dp(8)
                iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            }
        }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun scrollPage(build: (LinearLayout) -> Unit) =
        ScrollView(context).apply { addView(column().also(build)) }

    private fun edit(
        section: FoodSection,
        id: String? = null,
        mealItemId: String? = null,
        loggedMealId: String? = null,
    ) {
        launchEditor(
            Intent(context, FoodEditorActivity::class.java).apply {
                putExtra("section", section.name)
                if (id != null) putExtra("id", id)
                if (mealItemId != null) putExtra("mealItemId", mealItemId)
                if (loggedMealId != null) putExtra("loggedMealId", loggedMealId)
            }
        )
    }

    private fun ingredients() =
        column().apply {
            val items = store.ingredients()
            val results = column().apply { gravity = Gravity.BOTTOM }
            val list =
                ScrollView(context).apply {
                    isFillViewport = true
                    addView(results)
                    addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
                        if (bottom != oldBottom) scrollTo(0, results.height)
                    }
                }
            addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            val search = ui.textField("Search items").apply { setText(query) }
            addView(search, ui.foodSpacing())
            fun filter() {
                results.removeAllViews()
                val matches = items.foodSearchResults(query, Ingredient::name)
                if (matches.isEmpty())
                    results.addView(
                        ui.card(cornerRadius = 14) {
                            addView(
                                ui.emptyText(
                                    if (query.isBlank()) "No items yet." else "No matching items."
                                )
                            )
                        }
                    )
                matches.forEach { item ->
                    results.addView(
                        ui.card(horizontalPadding = 14, cornerRadius = 14) {
                                addView(
                                    LinearLayout(context).apply {
                                        gravity = Gravity.CENTER_VERTICAL
                                        addView(
                                            ui.foodImage(
                                                context,
                                                pictures,
                                                item.name,
                                                item.image,
                                                54,
                                                item.crop,
                                            )
                                        )
                                        addView(
                                            column().apply {
                                                addView(ui.titleText(item.name))
                                                addView(
                                                    ui.metaText(
                                                        foodDetails(item.product, per100g = true)
                                                    )
                                                )
                                            }
                                        )
                                    }
                                )
                            }
                            .apply { setOnClickListener { edit(FoodSection.INGREDIENTS, item.id) } }
                    )
                }
            }
            search.doAfterTextChanged {
                query = it.toString()
                filter()
                list.doOnPreDraw { list.scrollTo(0, results.height) }
            }
            filter()
        }

    private fun foodDetails(
        amounts: FoodAmounts,
        per100g: Boolean = false,
        freeEntry: Boolean = false,
    ): String {
        val energy = FoodMetric.CALORIES.format(FoodMetric.CALORIES.valueIn(amounts))
        return buildList {
                if (!freeEntry) add(FoodMetric.WEIGHT.format(amounts.getValue(FoodMetric.WEIGHT)))
                add(if (per100g) "$energy / 100 g" else energy)
                val price = amounts.getValue(FoodMetric.PRICE)
                if (!freeEntry || price > 0) add("Price ${FoodMetric.PRICE.format(price)}")
            }
            .joinToString("  ·  ")
    }

    private fun recipes() = scrollPage { body ->
        val ingredients = store.ingredients().associateBy { it.id }
        val recipes = store.recipes()
        if (recipes.isEmpty())
            body.addView(ui.card(cornerRadius = 14) { addView(ui.emptyText("No recipes yet.")) })
        recipes.forEach { recipe ->
            val totals =
                recipe.items
                    .map { ingredients.getValue(it.ingredientId).portion(it.grams) }
                    .foodTotals()
            body.addView(
                ui.card(horizontalPadding = 14, cornerRadius = 14) {
                        addView(ui.titleText(recipe.name))
                        addView(ui.metaText(foodDetails(totals)))
                    }
                    .apply { setOnClickListener { edit(FoodSection.RECIPES, recipe.id) } }
            )
        }
    }

    private fun mealHistory(today: LocalDate) =
        ui.card(horizontalPadding = 12, cornerRadius = 18) {
            addView(
                ui.titleText(StatisticsCard.LOGGED_MEALS.label).apply {
                    isAccessibilityHeading = true
                }
            )
            val rows = column()
            addView(rows)

            fun appendMeals(meals: List<CookedMeal>) {
                meals
                    .groupBy { it.day }
                    .forEach { (day, entries) ->
                        rows.addView(
                            ui.metaText(day.toString()).apply {
                                isAccessibilityHeading = true
                                setPadding(0, ui.dp(8), 0, ui.dp(5))
                            }
                        )
                        entries.forEach { meal ->
                            val totals = meal.items.map { it.amounts }.foodTotals()
                            rows.addView(
                                ui.card(horizontalPadding = 14, cornerRadius = 14) {
                                        addView(ui.titleText(meal.name))
                                        addView(
                                            ui.metaText(
                                                foodDetails(totals, freeEntry = meal.freeEntry)
                                            )
                                        )
                                    }
                                    .apply {
                                        (this as MaterialCardView).setCardBackgroundColor(
                                            ui.color(R.color.charcoal_surface_high)
                                        )
                                        setOnClickListener { showMeal(meal, totals) }
                                    }
                            )
                        }
                    }
            }

            val weekStart = today.minusDays(6)
            var firstDay = mealHistoryStart?.coerceAtMost(weekStart) ?: weekStart
            val meals = store.mealsBetween(firstDay, today)
            val empty =
                ui.emptyText("No meals logged.").apply {
                    setPadding(ui.dp(12), ui.dp(14), ui.dp(12), ui.dp(14))
                }
            if (meals.isEmpty()) rows.addView(empty) else appendMeals(meals)

            var olderDay = store.latestMealDayBefore(firstDay)
            if (olderDay != null) {
                addView(
                    ui.actionButton("Show more", secondary = true) {}
                        .apply {
                            setOnClickListener {
                                val nextStart = olderDay?.minusDays(6) ?: return@setOnClickListener
                                rows.removeView(empty)
                                appendMeals(store.mealsBetween(nextStart, firstDay.minusDays(1)))
                                firstDay = nextStart
                                mealHistoryStart = nextStart
                                olderDay = store.latestMealDayBefore(firstDay)
                                if (olderDay == null) visibility = View.GONE
                            }
                        },
                    ui.foodSpacing(),
                )
            }
        }

    private fun pickMeal() {
        val choices = store.mealChoices()
        val builder =
            AlertDialog.Builder(context)
                .setTitle("Choose recipe or item")
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Free meal") { _, _ -> edit(FoodSection.FREE_MEAL) }
        if (choices.isEmpty()) {
            builder
                .setTitle("No recipes or items yet.")
                .setItems(arrayOf("Add item", "Add recipe")) { _, choice ->
                    edit(if (choice == 0) FoodSection.INGREDIENTS else FoodSection.RECIPES)
                }
                .show()
            return
        }

        val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        builder.showFoodPicker(
            ui,
            choices,
            MealChoice::name,
            searchHint = "Search recipes and items",
            emptyMessage = "No matching recipes or items.",
            rowView = { choice, convertView, parent ->
                val row =
                    convertView
                        ?: LayoutInflater.from(context)
                            .inflate(android.R.layout.simple_list_item_2, parent, false)
                row.findViewById<TextView>(android.R.id.text1).text = choice.name
                val type = if (choice.isItem) "Item" else "Recipe"
                row.findViewById<TextView>(android.R.id.text2).text =
                    choice.lastLogged?.let { "$type · Last logged ${it.format(dateFormat)}" }
                        ?: type
                row
            },
        ) { choice ->
            if (choice.isItem) edit(FoodSection.MEALS, mealItemId = choice.id)
            else edit(FoodSection.MEALS, choice.id)
        }
    }

    private fun showMeal(meal: CookedMeal, totals: FoodAmounts) {
        val details =
            column().apply {
                setPadding(ui.dp(20), ui.dp(10), ui.dp(20), 0)
                addView(ui.metaText(meal.day.toString()))
                if (!meal.freeEntry) {
                    meal.items.forEach {
                        val count = if (it.count > 1) "${it.count} × " else ""
                        addView(
                            ui.metaText(
                                "$count${it.name}  ·  ${FoodMetric.WEIGHT.format(it.amounts.getValue(FoodMetric.WEIGHT))}"
                            )
                        )
                    }
                }
                val metrics =
                    FoodMetric.entries.filter { metric ->
                        if (!meal.freeEntry) true
                        else
                            when (metric) {
                                FoodMetric.WEIGHT -> false
                                FoodMetric.PRICE -> totals.getValue(metric) > 0
                                FoodMetric.CALORIES -> true
                                else -> FoodMetric.CALORIES !in totals
                            }
                    }
                addView(
                    FoodSummary(context, ui, metrics).apply { update(totals) }.card(),
                    ui.foodSpacing(),
                )
            }
        AlertDialog.Builder(context)
            .setTitle(meal.name)
            .setView(ScrollView(context).apply { addView(details) })
            .setPositiveButton("Done", null)
            .setNegativeButton("Edit") { _, _ ->
                edit(
                    if (meal.freeEntry) FoodSection.FREE_MEAL else FoodSection.MEALS,
                    loggedMealId = meal.id,
                )
            }
            .setNeutralButton("Delete") { _, _ ->
                AlertDialog.Builder(context)
                    .setTitle("Delete this meal?")
                    .setMessage(meal.name)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        store.deleteMeal(meal.id)
                        refresh()
                    }
                    .show()
            }
            .show()
    }

    private fun logging(dateControls: View): View =
        ui.pagedContent(
            "Nutrition statistics",
            StatisticsCard.entries.map { card ->
                card.label to
                    {
                        when (card) {
                            StatisticsCard.DAILY_TOTALS -> dailyPage()
                            StatisticsCard.LOGGED_MEALS -> loggedMealsPage()
                            StatisticsCard.CALORIE_BALANCE -> calorieBalancePage()
                            StatisticsCard.TRENDS -> trendsPage()
                        }
                    }
            },
            statisticsCard.ordinal,
        ) {
            statisticsCard = StatisticsCard.entries[it]
            dateControls.visibility =
                when (statisticsCard) {
                    StatisticsCard.DAILY_TOTALS,
                    StatisticsCard.CALORIE_BALANCE -> View.VISIBLE
                    StatisticsCard.LOGGED_MEALS,
                    StatisticsCard.TRENDS -> View.GONE
                }
        }

    private fun selectedDay(today: LocalDate) = statisticsDay?.coerceAtMost(today) ?: today

    private fun dayControls(today: LocalDate) =
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            val day = selectedDay(today)
            val title =
                if (day == today) "Today"
                else day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT))
            fun selectDay(date: LocalDate) {
                statisticsDay = date.takeUnless { it == LocalDate.now() }
                refresh()
            }
            fun addArrow(symbol: String, label: String, date: LocalDate) {
                addView(
                    ui.smallButton(symbol) { selectDay(date) }
                        .apply {
                            contentDescription = label
                            isEnabled = date <= today
                            alpha = if (isEnabled) 1f else 0.5f
                            cornerRadius = ui.dp(12)
                            textSize = 20f
                            setPadding(0, 0, 0, 0)
                        },
                    LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)),
                )
            }
            addArrow("‹", "Previous day", day.minusDays(1))
            addView(
                ui.smallButton(title) { ui.chooseDate(day, ::selectDay) }
                    .apply {
                        minHeight = ui.dp(48)
                        cornerRadius = ui.dp(12)
                    },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    marginStart = ui.dp(6)
                    marginEnd = ui.dp(6)
                },
            )
            addArrow("›", "Next day", day.plusDays(1))
        }

    private fun dailyPage() = scrollPage { body ->
        val today = LocalDate.now()
        body.addView(
            ui.card(cornerRadius = 18) {
                addView(
                    FoodDailyTotalsView(
                        context,
                        ui,
                        store.dailyTotals(selectedDay(today)),
                        store.goals(),
                        defaultProteinGoal,
                    )
                )
            }
        )
    }

    private fun loggedMealsPage() = scrollPage { it.addView(mealHistory(LocalDate.now())) }

    private fun calorieBalancePage() = scrollPage { body ->
        val day = selectedDay(LocalDate.now())
        val amounts = store.dailyTotals(day)
        body.addView(
            ui.card(cornerRadius = 18) {
                addView(ui.titleText(StatisticsCard.CALORIE_BALANCE.label))
                addView(foodCalorieBalance(context, ui, amounts), ui.foodSpacing())
            }
        )
    }

    private fun editGoals() {
        val goals = store.goals()
        val content =
            column().apply {
                setPadding(ui.dp(24), ui.dp(12), ui.dp(24), ui.dp(8))
                isFocusableInTouchMode = true
            }
        fun addTarget(label: String, field: EditText, value: String) = field.apply {
            id = View.generateViewId()
            setText(value)
            content.addView(
                column().apply {
                    addView(ui.metaText(label).apply { labelFor = field.id })
                    addView(field)
                },
                ui.foodSpacing(),
            )
        }
        val calories =
            addTarget(
                "Calories (kcal)",
                ui.numberField("No goal"),
                goals.calories?.toString().orEmpty(),
            )
        val protein =
            addTarget(
                "Protein (g)",
                ui.numberField(
                    defaultProteinGoal?.let { "Default ${FoodMetric.PROTEIN.format(it)}" }
                        ?: "No goal"
                ),
                goals.protein?.toString().orEmpty(),
            )
        fun addLimit(metric: FoodMetric, value: Double, default: Double) =
            addTarget(
                "${metric.label} limit (g)",
                ui.decimalField("Default ${formatWeight(default)} g"),
                formatWeight(value),
            )
        val salt = addLimit(FoodMetric.SALT, goals.saltLimit, FoodGoals.DEFAULT_SALT_LIMIT)
        val sugar = addLimit(FoodMetric.SUGAR, goals.sugarLimit, FoodGoals.DEFAULT_SUGAR_LIMIT)
        content.requestFocus()

        fun readGoal(field: EditText): Int? {
            val input = field.text.toString().trim()
            val goal = input.toIntOrNull()?.takeIf { it > 0 }
            field.error =
                if (input.isNotEmpty() && goal == null) "Enter a positive whole number" else null
            return goal
        }

        fun readLimit(field: EditText, default: Double): Double? {
            val input = field.text.toString().trim()
            val limit = if (input.isEmpty()) default else input.foodNumber()?.takeIf { it > 0 }
            field.error = if (limit == null) "Enter a positive number" else null
            return limit
        }

        val dialog =
            AlertDialog.Builder(context)
                .setTitle("Daily goals and limits")
                .setView(ScrollView(context).apply { addView(content) })
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null)
                .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val calorieGoal = readGoal(calories)
            val proteinGoal = readGoal(protein)
            val saltLimit = readLimit(salt, FoodGoals.DEFAULT_SALT_LIMIT)
            val sugarLimit = readLimit(sugar, FoodGoals.DEFAULT_SUGAR_LIMIT)
            if (
                calories.error != null ||
                    protein.error != null ||
                    saltLimit == null ||
                    sugarLimit == null
            )
                return@setOnClickListener
            store.saveGoals(
                FoodGoals(
                    calories = calorieGoal,
                    protein = proteinGoal,
                    saltLimit = saltLimit,
                    sugarLimit = sugarLimit,
                )
            )
            dialog.dismiss()
            refresh()
        }
    }

    private fun trendsPage() = scrollPage { body ->
        body.addView(
            ui.card(cornerRadius = 18) {
                val today = LocalDate.now()
                val totals = store.dailyTotals(span, today)
                val start = span.firstDay(today) ?: totals.keys.firstOrNull() ?: today
                addView(ui.titleText("Trends"))
                addView(
                    ui.trendSpanSelector(FoodSpan.entries, span) {
                        span = it
                        refresh()
                    }
                )
                val plot = column()
                addView(plot)
                fun draw() {
                    plot.removeAllViews()
                    plot.addView(
                        when {
                            selected.isEmpty() -> ui.emptyText("Select a value to graph.")
                            totals.isEmpty() -> ui.emptyText("No meals in this span.")
                            else -> FoodGraphView(context, totals, start, today, selected.toSet())
                        }
                    )
                }
                FoodMetric.entries.chunked(2).forEach { pair ->
                    addView(
                        LinearLayout(context).apply {
                            for (metric in pair) {
                                addView(
                                    CheckBox(context).apply {
                                        text = metric.label
                                        setTextColor(ui.color(R.color.cream))
                                        buttonTintList = ColorStateList.valueOf(metric.graphColor)
                                        minHeight = ui.dp(48)
                                        isChecked = metric in selected
                                        setOnCheckedChangeListener { _, checked ->
                                            if (checked) selected.add(metric)
                                            else selected.remove(metric)
                                            draw()
                                        }
                                    },
                                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                                )
                            }
                        }
                    )
                }
                draw()
            }
        )
    }
}
