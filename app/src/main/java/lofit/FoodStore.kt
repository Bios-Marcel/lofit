package lofit

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.graphics.Rect
import androidx.core.database.getDoubleOrNull
import androidx.core.database.getIntOrNull
import java.time.LocalDate

internal class FoodStore(context: Context) : LofitDatabase(context) {
    private val metrics = FoodMetric.inputs
    private val goalPreferences by lazy {
        context.getSharedPreferences("food_goals", Context.MODE_PRIVATE)
    }

    // Drafts can outlive the process in Android saved state.
    fun reserveDraftId(): Long = writableDatabase.writeData { newId() }

    fun goals(): FoodGoals {
        savedGoals()?.let {
            return it
        }
        // LEGACY: Include existing preferences in database backups when goals are first read.
        initializeGoals(
            foodGoalsFromLegacy(
                goalPreferences.getInt("calories", 0),
                goalPreferences.getInt("protein", 0),
                goalPreferences.getString("salt_limit", null),
                goalPreferences.getString("sugar_limit", null),
            )
        )
        return checkNotNull(savedGoals())
    }

    private fun savedGoals(): FoodGoals? =
        rows("SELECT calories, protein, salt_limit, sugar_limit FROM food_goals WHERE id = 1") {
                FoodGoals(getIntOrNull(0), getIntOrNull(1), getDouble(2), getDouble(3))
            }
            .singleOrNull()

    fun saveGoals(goals: FoodGoals) = writeGoals(goals, SQLiteDatabase.CONFLICT_REPLACE)

    fun initializeGoals(goals: FoodGoals) = writeGoals(goals, SQLiteDatabase.CONFLICT_IGNORE)

    private fun writeGoals(goals: FoodGoals, conflict: Int) {
        writableDatabase.insertWithOnConflict(
            "food_goals",
            null,
            ContentValues().apply {
                put("id", 1)
                put("calories", goals.calories?.takeIf { it > 0 })
                put("protein", goals.protein?.takeIf { it > 0 })
                put("salt_limit", goals.saltLimit)
                put("sugar_limit", goals.sugarLimit)
            },
            conflict,
        )
    }

    private fun <T> rows(sql: String, vararg args: String, read: Cursor.() -> T): List<T> =
        readableDatabase.rawQuery(sql, args).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.read()) }
        }

    private fun Cursor.amounts(): FoodAmounts = metrics.associateWith {
        getDouble(getColumnIndexOrThrow(it.name))
    }

    private fun Cursor.mealAmounts(): FoodAmounts {
        val amounts = amounts()
        val calories = getDoubleOrNull(getColumnIndexOrThrow("manual_calories")) ?: return amounts
        return amounts + (FoodMetric.CALORIES to calories)
    }

    fun ingredients(): List<Ingredient> =
        rows("SELECT * FROM ingredients ORDER BY name COLLATE NOCASE, id") {
            Ingredient(
                getLong(0),
                getString(1),
                getString(2),
                amounts(),
                getString(getColumnIndexOrThrow("crop"))?.let(Rect::unflattenFromString),
                getDoubleOrNull(getColumnIndexOrThrow("default_portion_grams")),
            )
        }

    private fun FoodAmounts.values() =
        ContentValues().also { values ->
            metrics.forEach { values.put(it.name, getValue(it)) }
        }

    fun save(ingredient: Ingredient) {
        val values =
            ingredient.product.values().apply {
                put("id", ingredient.id)
                put("name", ingredient.name)
                put("image", ingredient.image)
                put("crop", ingredient.crop?.flattenToString())
                put("default_portion_grams", ingredient.defaultPortionGrams)
            }
        writableDatabase.writeData {
            if (updateById("ingredients", ingredient.id, values) == 0)
                insertOrThrow("ingredients", null, values)
        }
    }

    fun deleteIngredient(id: Long): String? = writableDatabase.writeData {
        val args = arrayOf(id)
        val image =
            rows("SELECT image FROM ingredients WHERE id = ?", id.toString()) { getString(0) }
                .singleOrNull()
        execSQL("DELETE FROM recipe_items WHERE ingredient = ?", args)
        execSQL("DELETE FROM ingredients WHERE id = ?", args)
        image
    }

    fun recipes(): List<FoodRecipe> {
        val items =
            rows("SELECT recipe, ingredient, grams FROM recipe_items ORDER BY rowid") {
                    getLong(0) to RecipeItem(getLong(1), getDouble(2))
                }
                .groupBy({ it.first }, { it.second })
        return rows("SELECT id, name FROM recipes ORDER BY name COLLATE NOCASE, id") {
            val id = getLong(0)
            FoodRecipe(id, getString(1), items[id].orEmpty())
        }
    }

    fun save(recipe: FoodRecipe) {
        writableDatabase.writeData {
            val values =
                ContentValues().apply {
                    put("id", recipe.id)
                    put("name", recipe.name)
                }
            if (updateById("recipes", recipe.id, values) == 0)
                insertOrThrow("recipes", null, values)
            execSQL("DELETE FROM recipe_items WHERE recipe = ?", arrayOf(recipe.id))
            recipe.items.forEach {
                execSQL(
                    "INSERT INTO recipe_items(recipe, ingredient, grams) VALUES (?, ?, ?)",
                    arrayOf<Any>(recipe.id, it.ingredientId, it.grams),
                )
            }
        }
    }

    fun deleteRecipe(id: Long) {
        writableDatabase.execSQL("DELETE FROM recipes WHERE id = ?", arrayOf(id))
    }

    fun mealChoices(): List<MealChoice> =
        rows(
            """
            WITH choices(recipe_id, item_id, name) AS (
                SELECT id, NULL, name FROM recipes
                UNION ALL
                SELECT NULL, id, name FROM ingredients
            )
            SELECT COALESCE(choices.recipe_id, choices.item_id), choices.name, latest.day,
                   choices.item_id IS NOT NULL
            FROM choices
            LEFT JOIN meals AS latest ON latest.rowid = (
                SELECT rowid FROM meals
                WHERE meals.recipe_id = choices.recipe_id OR meals.item_id = choices.item_id
                ORDER BY day DESC, rowid DESC LIMIT 1
            )
            ORDER BY latest.day DESC, latest.rowid DESC, choices.name COLLATE NOCASE,
                     choices.recipe_id, choices.item_id
            """
                .trimIndent()
        ) {
            MealChoice(
                getLong(0),
                getString(1),
                getString(2)?.let(LocalDate::parse),
                getInt(3) != 0,
            )
        }

    fun log(meal: CookedMeal) {
        writableDatabase.writeData {
            val values =
                ContentValues().apply {
                    put("id", meal.id)
                    put("name", meal.name)
                    put("day", meal.day.toString())
                    put("recipe_id", meal.recipeId)
                    put("item_id", meal.itemId)
                    put("single_item", meal.singleItem)
                    put("free_entry", meal.freeEntry)
                }
            // A restored editor can finish saving the same meal again.
            if (insertWithOnConflict("meals", null, values, SQLiteDatabase.CONFLICT_IGNORE) == -1L)
                return@writeData
            insertMealItems(meal.id, meal.items)
        }
    }

    fun updateMeal(id: Long, name: String, day: LocalDate, items: List<CookedItem>): Boolean =
        writableDatabase.writeData {
            val values =
                ContentValues().apply {
                    put("name", name)
                    put("day", day.toString())
                }
            if (updateById("meals", id, values) == 0) return@writeData false
            execSQL("DELETE FROM meal_items WHERE meal = ?", arrayOf(id))
            insertMealItems(id, items)
            true
        }

    private fun SQLiteDatabase.insertMealItems(id: Long, items: List<CookedItem>) {
        items.forEach { item ->
            insertOrThrow(
                "meal_items",
                null,
                item.amounts.values().apply {
                    put("meal", id)
                    put("name", item.name)
                    put("manual_calories", item.amounts[FoodMetric.CALORIES])
                    put("item_count", item.count)
                },
            )
        }
    }

    fun meals(id: Long? = null): List<CookedMeal> =
        if (id == null) mealRows("") else mealRows("WHERE id = ?", id.toString())

    fun mealsBetween(firstDay: LocalDate, lastDay: LocalDate): List<CookedMeal> =
        mealRows("WHERE day BETWEEN ? AND ?", firstDay.toString(), lastDay.toString())

    fun latestMealDayBefore(day: LocalDate): LocalDate? =
        rows("SELECT day FROM meals WHERE day < ? ORDER BY day DESC LIMIT 1", day.toString()) {
                LocalDate.parse(getString(0))
            }
            .firstOrNull()

    private fun mealRows(mealFilter: String, vararg args: String): List<CookedMeal> {
        val itemFilter =
            if (mealFilter.isEmpty()) "" else "WHERE meal IN (SELECT id FROM meals $mealFilter)"
        val items =
            rows("SELECT * FROM meal_items $itemFilter ORDER BY rowid", *args) {
                    getLong(0) to
                        CookedItem(
                            getString(1),
                            mealAmounts(),
                            getInt(getColumnIndexOrThrow("item_count")),
                        )
                }
                .groupBy({ it.first }, { it.second })
        return rows(
            "SELECT id, name, day, recipe_id, item_id, single_item, free_entry FROM meals $mealFilter ORDER BY day DESC, rowid DESC",
            *args,
        ) {
            val id = getLong(0)
            CookedMeal(
                id,
                getString(1),
                LocalDate.parse(getString(2)),
                items[id].orEmpty(),
                if (isNull(3)) null else getLong(3),
                if (isNull(4)) null else getLong(4),
                getInt(5) != 0,
                getInt(6) != 0,
            )
        }
    }

    fun deleteMeal(id: Long) {
        writableDatabase.execSQL("DELETE FROM meals WHERE id = ?", arrayOf(id))
    }

    fun dailyTotals(
        span: FoodSpan,
        today: LocalDate = LocalDate.now(),
    ): Map<LocalDate, FoodAmounts> = dailyTotalsBetween(span.firstDay(today), today)

    fun dailyTotals(day: LocalDate): FoodAmounts? = dailyTotalsBetween(day, day)[day]

    fun dailyTotalsBetween(start: LocalDate?, end: LocalDate): Map<LocalDate, FoodAmounts> {
        val sums = metrics.joinToString { "SUM(${it.name}) AS ${it.name}" }
        val macroCalories =
            FoodMetric.energySources.joinToString(" + ") {
                "${it.name} * ${it.kcalPerGram}"
            }
        val calories =
            "CASE WHEN COUNT(manual_calories) > 0 THEN SUM(COALESCE(manual_calories, $macroCalories)) END AS manual_calories"
        return rows(
                "SELECT day, $sums, $calories FROM meals JOIN meal_items ON meal = id WHERE day BETWEEN ? AND ? GROUP BY day ORDER BY day",
                start?.toString().orEmpty(),
                end.toString(),
            ) {
                LocalDate.parse(getString(0)) to mealAmounts()
            }
            .toMap()
    }
}

internal fun foodGoalsFromLegacy(calories: Int?, protein: Int?, salt: String?, sugar: String?) =
    FoodGoals(
        calories = calories?.takeIf { it > 0 },
        protein = protein?.takeIf { it > 0 },
        saltLimit = salt?.foodNumber()?.takeIf { it > 0 } ?: FoodGoals.DEFAULT_SALT_LIMIT,
        sugarLimit = sugar?.foodNumber()?.takeIf { it > 0 } ?: FoodGoals.DEFAULT_SUGAR_LIMIT,
    )
