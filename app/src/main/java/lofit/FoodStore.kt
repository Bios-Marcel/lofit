package lofit

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Rect
import androidx.core.content.edit
import androidx.core.database.getDoubleOrNull
import androidx.core.database.sqlite.transaction
import java.time.LocalDate

/** Food history is independent of the frequently saved workout state. */
internal class FoodStore(context: Context) : SQLiteOpenHelper(context, "food.db", null, 7) {
    private val metrics = FoodMetric.inputs
    private val amountColumns = metrics.joinToString { "${it.name} REAL NOT NULL" }
    private val mealRecipeColumn = "recipe_id TEXT REFERENCES recipes(id) ON DELETE SET NULL"
    private val mealRecipeIndex = "CREATE INDEX meal_recipe_day ON meals(recipe_id, day)"
    private val mealItemColumn = "item_id TEXT REFERENCES ingredients(id) ON DELETE SET NULL"
    private val mealItemIndex = "CREATE INDEX meal_item_day ON meals(item_id, day)"
    private val singleItemColumn = "single_item INTEGER NOT NULL DEFAULT 0"
    private val freeEntryColumn = "free_entry INTEGER NOT NULL DEFAULT 0"
    private val manualCaloriesColumn = "manual_calories REAL"
    private val goalPreferences by lazy {
        context.getSharedPreferences("food_goals", Context.MODE_PRIVATE)
    }

    fun goals() =
        FoodGoals(
            calories = goalPreferences.getInt("calories", 0).takeIf { it > 0 },
            protein = goalPreferences.getInt("protein", 0).takeIf { it > 0 },
            saltLimit = readLimit("salt_limit", FoodGoals.DEFAULT_SALT_LIMIT),
            sugarLimit = readLimit("sugar_limit", FoodGoals.DEFAULT_SUGAR_LIMIT),
        )

    private fun readLimit(key: String, default: Double): Double =
        goalPreferences.getString(key, null)?.foodNumber()?.takeIf { it > 0 } ?: default

    fun saveGoals(goals: FoodGoals) {
        goalPreferences.edit {
            putInt("calories", goals.calories ?: 0)
            putInt("protein", goals.protein ?: 0)
            putString("salt_limit", goals.saltLimit.toString())
            putString("sugar_limit", goals.sugarLimit.toString())
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE ingredients (id TEXT PRIMARY KEY, name TEXT NOT NULL, image TEXT, $amountColumns, crop TEXT, default_portion_grams REAL)"
        )
        db.execSQL("CREATE TABLE recipes (id TEXT PRIMARY KEY, name TEXT NOT NULL)")
        db.execSQL(
            "CREATE TABLE recipe_items (recipe TEXT NOT NULL REFERENCES recipes(id) ON DELETE CASCADE, ingredient TEXT NOT NULL REFERENCES ingredients(id), grams REAL NOT NULL)"
        )
        db.execSQL("CREATE INDEX recipe_item_parent ON recipe_items(recipe)")
        db.execSQL(
            "CREATE TABLE meals (id TEXT PRIMARY KEY, name TEXT NOT NULL, day TEXT NOT NULL, $mealRecipeColumn, $mealItemColumn, $singleItemColumn, $freeEntryColumn)"
        )
        // Store the actual quantities and cost at cooking time, including substitutions.
        db.execSQL(
            "CREATE TABLE meal_items (meal TEXT NOT NULL REFERENCES meals(id) ON DELETE CASCADE, name TEXT NOT NULL, $amountColumns, $manualCaloriesColumn)"
        )
        db.execSQL("CREATE INDEX meal_item_parent ON meal_items(meal)")
        db.execSQL("CREATE INDEX meal_day ON meals(day)")
        db.execSQL(mealRecipeIndex)
        db.execSQL(mealItemIndex)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 5..6) { "Unsupported food database schema: $oldVersion" }
        if (oldVersion == 5) {
            // LEGACY: Version 5 identified single-item meals by their source item alone.
            db.execSQL("ALTER TABLE meals ADD COLUMN $singleItemColumn")
            db.execSQL("UPDATE meals SET single_item = 1 WHERE item_id IS NOT NULL")
        }
        // LEGACY: Earlier schemas calculate every meal's calories from its item macros.
        db.execSQL("ALTER TABLE meals ADD COLUMN $freeEntryColumn")
        db.execSQL("ALTER TABLE meal_items ADD COLUMN $manualCaloriesColumn")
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
                getString(0),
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
        writableDatabase.transaction {
            if (update("ingredients", values, "id = ?", arrayOf(ingredient.id)) == 0)
                insertOrThrow("ingredients", null, values)
        }
    }

    fun deleteIngredient(id: String): String? = writableDatabase.transaction {
        val args = arrayOf(id)
        val image =
            rows("SELECT image FROM ingredients WHERE id = ?", id) { getString(0) }.singleOrNull()
        delete("recipe_items", "ingredient = ?", args)
        delete("ingredients", "id = ?", args)
        image
    }

    fun recipes(): List<FoodRecipe> {
        val items =
            rows("SELECT recipe, ingredient, grams FROM recipe_items ORDER BY rowid") {
                    getString(0) to RecipeItem(getString(1), getDouble(2))
                }
                .groupBy({ it.first }, { it.second })
        return rows("SELECT id, name FROM recipes ORDER BY name COLLATE NOCASE, id") {
            FoodRecipe(getString(0), getString(1), items[getString(0)].orEmpty())
        }
    }

    fun save(recipe: FoodRecipe) {
        writableDatabase.transaction {
            val values =
                ContentValues().apply {
                    put("id", recipe.id)
                    put("name", recipe.name)
                }
            if (update("recipes", values, "id = ?", arrayOf(recipe.id)) == 0)
                insertOrThrow("recipes", null, values)
            delete("recipe_items", "recipe = ?", arrayOf(recipe.id))
            recipe.items.forEach {
                execSQL(
                    "INSERT INTO recipe_items(recipe, ingredient, grams) VALUES (?, ?, ?)",
                    arrayOf<Any>(recipe.id, it.ingredientId, it.grams),
                )
            }
        }
    }

    fun deleteRecipe(id: String) {
        writableDatabase.delete("recipes", "id = ?", arrayOf(id))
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
                getString(0),
                getString(1),
                getString(2)?.let(LocalDate::parse),
                getInt(3) != 0,
            )
        }

    fun log(meal: CookedMeal) {
        writableDatabase.transaction {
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
                return@transaction
            insertMealItems(meal.id, meal.items)
        }
    }

    fun updateMeal(id: String, name: String, day: LocalDate, items: List<CookedItem>): Boolean =
        writableDatabase.transaction {
            val values =
                ContentValues().apply {
                    put("name", name)
                    put("day", day.toString())
                }
            if (update("meals", values, "id = ?", arrayOf(id)) == 0) return@transaction false
            delete("meal_items", "meal = ?", arrayOf(id))
            insertMealItems(id, items)
            true
        }

    private fun SQLiteDatabase.insertMealItems(id: String, items: List<CookedItem>) {
        items.forEach { item ->
            insertOrThrow(
                "meal_items",
                null,
                item.amounts.values().apply {
                    put("meal", id)
                    put("name", item.name)
                    put("manual_calories", item.amounts[FoodMetric.CALORIES])
                },
            )
        }
    }

    fun meals(id: String? = null): List<CookedMeal> =
        mealRows(if (id == null) "" else "WHERE id = ?", *listOfNotNull(id).toTypedArray())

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
                    getString(0) to CookedItem(getString(1), mealAmounts())
                }
                .groupBy({ it.first }, { it.second })
        return rows(
            "SELECT id, name, day, recipe_id, item_id, single_item, free_entry FROM meals $mealFilter ORDER BY day DESC, rowid DESC",
            *args,
        ) {
            CookedMeal(
                getString(0),
                getString(1),
                LocalDate.parse(getString(2)),
                items[getString(0)].orEmpty(),
                getString(3),
                getString(4),
                getInt(5) != 0,
                getInt(6) != 0,
            )
        }
    }

    fun deleteMeal(id: String) {
        writableDatabase.delete("meals", "id = ?", arrayOf(id))
    }

    fun dailyTotals(
        span: FoodSpan,
        today: LocalDate = LocalDate.now(),
    ): Map<LocalDate, FoodAmounts> = dailyTotalsBetween(span.firstDay(today), today)

    fun dailyTotals(day: LocalDate): FoodAmounts? = dailyTotalsBetween(day, day)[day]

    private fun dailyTotalsBetween(start: LocalDate?, end: LocalDate): Map<LocalDate, FoodAmounts> {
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
