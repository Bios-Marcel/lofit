package lofit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FoodTest {
    @Test
    fun sortKeepsUnavailablePricesLastAndPreservesSearchRankForTies() {
        fun item(id: Long, price: Double, protein: Double) =
            Ingredient(
                id,
                "Item $id",
                null,
                FoodMetric.inputs.associateWith {
                    when (it) {
                        FoodMetric.WEIGHT -> 250.0
                        FoodMetric.PRICE -> price
                        FoodMetric.PROTEIN -> protein
                        FoodMetric.CARBS -> 20.0
                        else -> 0.0
                    }
                },
            )
        val cheap = item(1, 2.0, 20.0)
        val dear = item(2, 1.5, 10.0)
        val unknown = item(3, 0.0, 12.0)
        val tie = item(4, 1.0, 10.0)
        val items = listOf(cheap, dear, unknown, tie)
        val noProtein = item(5, 0.1, 0.0)
        val proteinItems = listOf(noProtein) + items
        assertEquals(0.5, requireNotNull(ItemDetail.CALORIE_PRICE.value(dear)), 0.00001)
        assertEquals(
            listOf(cheap, tie, dear, noProtein, unknown),
            ItemDetail.PROTEIN_PRICE.sorted(proteinItems, highestFirst = false),
        )
        assertEquals(
            listOf(dear, cheap, tie, noProtein, unknown),
            ItemDetail.PROTEIN_PRICE.sorted(proteinItems, highestFirst = true),
        )
        assertEquals(
            listOf(tie, cheap, dear, unknown),
            ItemDetail.CALORIE_PRICE.sorted(items, highestFirst = false),
        )
        assertEquals(
            listOf(dear, tie, unknown, cheap),
            ItemDetail.CALORIES.sorted(items, highestFirst = false),
        )
    }

    @Test
    fun proteinPriceUsesTheWholePackRegardlessOfDefaultPortion() {
        val product =
            mapOf(
                FoodMetric.WEIGHT to 250.0,
                FoodMetric.PRICE to 3.0,
                FoodMetric.PROTEIN to 20.0,
            )
        val item = Ingredient(newId(), "Yogurt", null, product, defaultPortionGrams = 75.0)
        assertEquals(6.0, requireNotNull(item.pricePer100Of(FoodMetric.PROTEIN)), 0.0)
        assertNull(
            item
                .copy(product = product + (FoodMetric.PROTEIN to 0.0))
                .pricePer100Of(FoodMetric.PROTEIN)
        )
        assertNull(
            item
                .copy(product = product + (FoodMetric.PRICE to 0.0))
                .pricePer100Of(FoodMetric.PROTEIN)
        )
    }

    @Test
    fun portionsScalePriceByPackAndEachNutrientByProductWeight() {
        val label =
            mapOf(
                FoodMetric.WEIGHT to 500.0,
                FoodMetric.PRICE to 4.0,
                FoodMetric.PROTEIN to 20.0,
                FoodMetric.CARBS to 50.0,
                FoodMetric.SUGAR to 10.0,
                FoodMetric.FAT to 2.0,
                FoodMetric.SALT to 0.25,
                FoodMetric.FIBER to 8.0,
            )
        val ingredient = Ingredient(newId(), "Oats", null, label)
        val amounts = listOf(ingredient.portion(25.0), ingredient.portion(100.0)).foodTotals()
        assertEquals(314.0, FoodMetric.CALORIES.valueIn(label), 0.0)
        assertEquals(392.5, FoodMetric.CALORIES.valueIn(amounts), 0.0)
        assertEquals(
            mapOf(
                FoodMetric.WEIGHT to 125.0,
                FoodMetric.PRICE to 1.0,
                FoodMetric.PROTEIN to 25.0,
                FoodMetric.CARBS to 62.5,
                FoodMetric.SUGAR to 12.5,
                FoodMetric.FAT to 2.5,
                FoodMetric.SALT to 0.3125,
                FoodMetric.FIBER to 10.0,
            ),
            amounts,
        )
    }
}
