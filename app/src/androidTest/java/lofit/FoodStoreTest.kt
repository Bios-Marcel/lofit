package lofit

import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.graphics.Rect
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class FoodStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.cacheDir, "food-test-${newId()}.db")
    private val isolated =
        object : ContextWrapper(context) {
            override fun getDatabasePath(name: String): File =
                if (name == LofitDatabase.DATABASE_NAME) file
                else File(file.parentFile, "${file.name}-$name")
        }

    @After
    fun cleanUp() {
        SQLiteDatabase.deleteDatabase(file)
    }

    @Test
    fun savedIngredientCanBeReframedAcrossReloads() {
        val rice =
            Ingredient(
                1L,
                "Rice",
                "rice.webp",
                FoodMetric.inputs.associateWith { 1.0 },
            )
        val region = Rect(7, 9, 39, 41)
        FoodStore(isolated).use { store -> store.save(rice) }
        FoodStore(isolated).use { store ->
            val saved = store.ingredients().single()
            assertEquals(rice, saved)
            store.save(saved.copy(crop = region))
        }
        FoodStore(isolated).use { store ->
            assertEquals(rice.copy(crop = region), store.ingredients().single())
        }
    }

    @Test
    fun olderSchemaIsRejectedWithoutChangingStoredMeals() {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE meals (id TEXT PRIMARY KEY, name TEXT NOT NULL, day TEXT NOT NULL)"
            )
            db.execSQL("INSERT INTO meals VALUES ('old-soup', 'Soup', '2026-03-30')")
            db.version = 3
        }
        FoodStore(isolated).use { store ->
            val failure = assertThrows(IllegalStateException::class.java) { store.meals() }
            assertEquals("Unsupported food database schema: 3", failure.message)
        }
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertEquals(3, db.version)
            db.rawQuery("SELECT id, name, day FROM meals", null).use { meals ->
                assertTrue(meals.moveToFirst())
                assertEquals("old-soup", meals.getString(0))
                assertEquals("Soup", meals.getString(1))
                assertEquals("2026-03-30", meals.getString(2))
                assertFalse(meals.moveToNext())
            }
        }
    }

    @Test
    fun versionFiveMealsKeepSingleItemModeWhenSourceIsDeleted() {
        val day = LocalDate.of(2026, 3, 31)
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val columns = FoodMetric.inputs.joinToString { "${it.name} REAL NOT NULL DEFAULT 0" }
            db.execSQL(
                "CREATE TABLE ingredients (id TEXT PRIMARY KEY, name TEXT, image TEXT, $columns, crop TEXT, default_portion_grams REAL)"
            )
            db.execSQL("CREATE TABLE recipes (id TEXT PRIMARY KEY, name TEXT)")
            db.execSQL("INSERT INTO recipes VALUES ('bowl', 'Bowl')")
            db.execSQL(
                "CREATE TABLE meals (id TEXT PRIMARY KEY, name TEXT NOT NULL, day TEXT NOT NULL, recipe_id TEXT, item_id TEXT REFERENCES ingredients(id) ON DELETE SET NULL)"
            )
            db.execSQL("CREATE TABLE meal_items (meal TEXT, name TEXT, $columns)")
            db.execSQL("INSERT INTO ingredients (id,name) VALUES ('rice','Rice')")
            db.execSQL("INSERT INTO meals VALUES ('lunch', 'Rice', '$day', NULL, 'rice')")
            db.execSQL("INSERT INTO meals VALUES ('dinner', 'Bowl', '$day', 'bowl', NULL)")
            db.version = 5
        }
        FoodStore(isolated).use { store ->
            val lunch = store.meals().single { it.name == "Rice" }.id
            val dinner = store.meals().single { it.name == "Bowl" }.id
            store.deleteIngredient(store.ingredients().single().id)
            assertEquals(
                CookedMeal(lunch, "Rice", day, emptyList(), singleItem = true),
                store.meals(lunch).single(),
            )
            assertEquals(
                CookedMeal(
                    dinner,
                    "Bowl",
                    day,
                    emptyList(),
                    recipeId = store.recipes().single().id,
                ),
                store.meals(dinner).single(),
            )
        }
    }

    @Test
    fun calorieOnlyMealTotalsIncludeMacrosFromVersionSixMeals() {
        val day = LocalDate.of(2026, 3, 31)
        val legacyAmounts = FoodMetric.inputs.associateWith { 10.0 }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val columns = FoodMetric.inputs.joinToString { "${it.name} REAL NOT NULL" }
            db.execSQL(
                "CREATE TABLE meals (id TEXT PRIMARY KEY, name TEXT NOT NULL, day TEXT NOT NULL, recipe_id TEXT, item_id TEXT, single_item INTEGER NOT NULL DEFAULT 0)"
            )
            db.execSQL(
                "CREATE TABLE meal_items (meal TEXT NOT NULL REFERENCES meals(id), name TEXT NOT NULL, $columns)"
            )
            db.execSQL("INSERT INTO meals (id, name, day) VALUES ('lunch', 'Lunch', '$day')")
            val nutrients = legacyAmounts.values.joinToString()
            db.execSQL("INSERT INTO meal_items VALUES ('lunch', 'Rice', $nutrients)")
            db.version = 6
        }
        val calories = FoodMetric.CALORIES
        val manualAmounts = FoodMetric.inputs.associateWith { 0.0 } + (calories to 300.0)
        val manualMeal =
            CookedMeal(
                newId(),
                "Dinner",
                day,
                listOf(CookedItem("Dinner", manualAmounts)),
                freeEntry = true,
            )
        FoodStore(isolated).use { store ->
            assertEquals(
                CookedMeal(
                    store.meals().single().id,
                    "Lunch",
                    day,
                    listOf(CookedItem("Rice", legacyAmounts)),
                ),
                store.meals().single(),
            )
            assertEquals(legacyAmounts, store.dailyTotals(day))
            store.log(manualMeal)
        }
        FoodStore(isolated).use { store ->
            assertEquals(manualMeal, store.meals(manualMeal.id).single())
            val totals = store.dailyTotals(day)!!
            assertEquals(490.0, calories.valueIn(totals), 0.0)
            assertEquals(listOf(legacyAmounts, manualAmounts).foodTotals(), totals)
        }
    }

    @Test
    fun versionEightMealsKeepTheirWeightAsOnePortion() {
        val day = LocalDate.of(2026, 3, 31)
        val rice = Ingredient(1L, "Rice", null, FoodMetric.inputs.associateWith { 10.0 })
        val meal =
            CookedMeal(
                5L,
                rice.name,
                day,
                listOf(CookedItem(rice.name, rice.portion(50.0))),
                itemId = rice.id,
            )
        FoodStore(isolated).use { store ->
            store.save(rice)
            store.log(meal)
            store.writableDatabase.apply {
                execSQL("ALTER TABLE meal_items DROP COLUMN item_count")
                version = 8
            }
        }
        FoodStore(isolated).use { store ->
            assertEquals(meal, store.meals().single())
            assertEquals(rice.portion(50.0), store.dailyTotals(day))
        }
    }

    @Test
    fun mealRecencyFollowsRecipeIdAndLatestMealDate() {
        val today = LocalDate.of(2026, 3, 31)
        val soup = FoodRecipe(2L, "Soup", emptyList())
        val bowl = FoodRecipe(3L, "Bowl", emptyList())
        FoodStore(isolated).use { store ->
            store.save(soup)
            store.save(bowl)
            store.log(CookedMeal(5L, soup.name, today, emptyList(), soup.id))
            store.log(CookedMeal(6L, bowl.name, today, emptyList(), bowl.id))
            store.log(
                CookedMeal(
                    4L,
                    soup.name,
                    today.minusDays(1),
                    emptyList(),
                    soup.id,
                )
            )
            store.save(soup.copy(name = "Tomato soup"))
            assertEquals(
                listOf(
                    MealChoice(bowl.id, bowl.name, today, isItem = false),
                    MealChoice(soup.id, "Tomato soup", today, isItem = false),
                ),
                store.mealChoices(),
            )
            store.deleteMeal(5L)
            assertEquals(today.minusDays(1), store.mealChoices().last().lastLogged)
        }
    }

    @Test
    fun sumsCookedQuantitiesByDayAndFiltersSpanAcrossReloads() {
        val today = LocalDate.of(2026, 3, 31)
        val start = today.minusMonths(1)
        fun meal(id: Long, date: LocalDate, quantity: Double) =
            CookedMeal(
                id,
                "Bowl",
                date,
                listOf(CookedItem("Rice", FoodMetric.inputs.associateWith { quantity })),
            )
        FoodStore(isolated).use {
            it.log(meal(1L, start.minusDays(1), 50.0))
            it.log(meal(2L, start, 10.0))
            for (daysAgo in listOf(6L, 7L, 13L, 14L)) {
                it.log(meal(10L + daysAgo, today.minusDays(daysAgo), 10.0))
            }
            repeat(2) { _ -> it.log(meal(5L, today, 30.0)) }
            it.log(meal(6L, today, 20.0))
        }
        FoodStore(isolated).use {
            val month = it.dailyTotals(FoodSpan.MONTH, today)
            assertEquals(
                listOf(start) + listOf(14L, 13L, 7L, 6L, 0L).map(today::minusDays),
                month.keys.toList(),
            )
            assertEquals(
                listOf(today.minusDays(6), today),
                it.dailyTotals(FoodSpan.SEVEN_DAYS, today).keys.toList(),
            )
            assertEquals(
                listOf(13L, 7L, 6L, 0L).map(today::minusDays),
                it.dailyTotals(FoodSpan.TWO_WEEKS, today).keys.toList(),
            )
            assertTrue(month.getValue(today).values.all { amount -> amount == 50.0 })
            assertEquals(7, it.dailyTotals(FoodSpan.ALL, today).size)
            it.deleteMeal(6L)
            assertEquals(
                30.0,
                it.dailyTotals(FoodSpan.MONTH, today).getValue(today).getValue(FoodMetric.CARBS),
                0.0,
            )
        }
    }
}
