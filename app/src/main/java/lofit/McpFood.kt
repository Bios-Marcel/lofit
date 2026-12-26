package lofit

import org.json.JSONObject
import org.json.JSONStringer

internal val FoodMetric.mcpField: String
    get() =
        when (this) {
            FoodMetric.WEIGHT -> "weightGrams"
            FoodMetric.PRICE -> "price"
            else -> name.lowercase() + "Per100g"
        }

internal fun JSONStringer.ingredientFields(item: Ingredient) {
    key("id").value(item.id)
    key("name").value(item.name)
    key("defaultPortionGrams").value(item.defaultPortionGrams)
    FoodMetric.inputs.forEach { key(it.mcpField).value(item.product.getValue(it)) }
}

internal fun JSONStringer.recipeFields(recipe: FoodRecipe) {
    key("id").value(recipe.id)
    key("name").value(recipe.name)
    key("items").arrayValue {
        recipe.items.forEach {
            objectValue {
                key("itemId").value(it.ingredientId)
                key("grams").value(it.grams)
            }
        }
    }
}

private fun JSONObject.positive(key: String) =
    number(key).also {
        require(it > 0) { "$key must be positive" }
    }

internal fun FoodStore.writeItem(args: JSONObject, edit: Boolean): McpResult {
    val fields = FoodMetric.inputs.map { it.mcpField } + listOf("name", "defaultPortionGrams")
    args.only(*(if (edit) fields + "itemId" else fields).toTypedArray())
    val old =
        if (edit) {
            val id = args.id("itemId")
            requireNotNull(ingredients().find { it.id == id }) { "Unknown itemId: $id" }
        } else null
    val product =
        FoodMetric.inputs.associateWith { metric ->
            val key = metric.mcpField
            val value = if (args.has(key)) args.number(key) else old?.product?.get(metric) ?: 0.0
            require(metric.validInput(value)) { "Invalid $key" }
            value
        }
    require(product.getValue(FoodMetric.SUGAR) <= product.getValue(FoodMetric.CARBS)) {
        "Sugars cannot exceed total carbs"
    }
    val portion =
        when {
            !args.has("defaultPortionGrams") -> old?.defaultPortionGrams
            args.isNull("defaultPortionGrams") -> null
            else -> args.positive("defaultPortionGrams")
        }
    val item =
        Ingredient(
            old?.id ?: newId(),
            args.title(old?.name),
            old?.image,
            product,
            old?.crop,
            portion,
        )
    save(item)
    return { key("item").objectValue { ingredientFields(item) } }
}

internal fun FoodStore.writeRecipe(args: JSONObject, edit: Boolean): McpResult {
    val old =
        if (edit) {
            args.only("recipeId", "name", "items")
            val id = args.id("recipeId")
            requireNotNull(recipes().find { it.id == id }) { "Unknown recipeId: $id" }
        } else {
            args.only("name", "items")
            null
        }
    val items =
        if (old != null && !args.has("items")) old.items
        else {
            val known = ingredients().map { it.id }.toSet()
            val rows = args.array("items", 1, 200)
            List(rows.length()) { index ->
                val row = rows.row(index)
                row.only("itemId", "grams")
                val id = row.id("itemId")
                require(id in known) { "Unknown itemId: $id" }
                RecipeItem(id, row.positive("grams"))
            }
        }
    val recipe = FoodRecipe(old?.id ?: newId(), args.title(old?.name), items)
    save(recipe)
    return { key("recipe").objectValue { recipeFields(recipe) } }
}
