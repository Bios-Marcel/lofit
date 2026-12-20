package lofit

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.DatePicker
import android.widget.EditText
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.UiController
import androidx.test.espresso.ViewAction
import androidx.test.espresso.action.ViewActions.*
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyAbove
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyBelow
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyRightOf
import androidx.test.espresso.assertion.ViewAssertions.*
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.espresso.util.TreeIterables
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.UUID
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.startsWith
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FoodFlowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = FoodStore(context)
    private var original: org.json.JSONObject? = null
    private val suffix = UUID.randomUUID().toString().take(8)
    private val porridge = "Porridge $suffix"
    private val yogurt = "Yogurt $suffix"
    private val oats =
        Ingredient(
            "oats-$suffix",
            "Oats $suffix",
            null,
            FoodMetric.inputs.associateWith {
                when (it) {
                    FoodMetric.WEIGHT -> 500.0
                    FoodMetric.PRICE -> 2.0
                    FoodMetric.CARBS -> 50.0
                    FoodMetric.SUGAR -> 10.0
                    else -> 0.0
                }
            },
        )
    private val rice = oats.copy(id = "rice-$suffix", name = "Rice $suffix")

    @Before
    fun setup() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // A service left by a workout test can keep using its own repository snapshot.
        instrumentation.runOnMainSync { WorkoutVoiceService.stop() }
        instrumentation.waitForIdleSync()
        original = context.readRepositoryState()
        LofitRepository(context).apply {
            data.onboardingComplete = true
            data.activeWorkout = null
            data.bodyMetricsEnabled = false
            data.mcpEnabled = false
            save()
        }
        store.save(oats)
        store.save(rice)
    }

    @After
    fun restore() {
        context.writeRepositoryState(original)
        store
            .ingredients()
            .filter { it.name == yogurt || it.id == oats.id }
            .mapNotNull { it.image }
            .forEach { ingredientPictures(context).delete(it) }
        val db = store.writableDatabase
        db.delete("meals", "name = ? OR item_id = ?", arrayOf(porridge, oats.id))
        db.delete("recipes", "name = ? OR id = ?", arrayOf(porridge, "apple-$suffix"))
        db.delete("ingredients", "id IN (?, ?) OR name = ?", arrayOf(oats.id, rice.id, yogurt))
        store.close()
    }

    private fun openFood(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity {
            val root = it.findViewById<ViewGroup>(android.R.id.content)
            (root.getChildAt(0) as DrawerLayout).openDrawer(GravityCompat.START, false)
        }
        onView(
                allOf(
                    withText(R.string.nav_meal_tracking),
                    isAssignableFrom(Button::class.java),
                    not(hasSibling(withText(R.string.home_show_routines))),
                )
            )
            .perform(scrollTo(), click())
    }

    private fun selectFoodTab(label: String) = onView(withText(label)).perform(click())

    private fun openLoggedMeals() {
        onView(withContentDescription("Logged meals, page 2 of 4")).perform(click())
        onView(withText("Logged meals"))
            .perform(waitForStableLayout())
            .check(matches(isDisplayed()))
    }

    @Test
    fun homeShortcutOpensMealTracking() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val shortcut =
                onView(
                    allOf(
                        withText(R.string.nav_meal_tracking),
                        hasSibling(withText(R.string.home_show_routines)),
                    )
                )
            shortcut.perform(scrollTo(), click())
            onView(withText("Logging")).check(matches(isDisplayed()))
            pressBack()
            shortcut.check(matches(isDisplayed()))
        }
    }

    @Test
    fun itemAndRecipeShowPricePerProteinAndCalories() {
        store.save(oats.copy(product = oats.product + (FoodMetric.PROTEIN to 20.0)))
        store.save(rice.copy(product = rice.product + (FoodMetric.PRICE to 6.0)))
        store.save(
            FoodRecipe(
                "porridge-$suffix",
                porridge,
                listOf(RecipeItem(oats.id, 100.0), RecipeItem(rice.id, 200.0)),
            )
        )

        fun checkPrices(protein: Double, calories: Double, stacked: Boolean) {
            for ((label, price) in
                listOf("Price per 100 g protein" to protein, "Price per 100 kcal" to calories)) {
                val labelView = withText(label)
                onView(allOf(withText(FoodMetric.PRICE.format(price)), hasSibling(labelView)))
                    .perform(scrollTo())
                    .check(matches(isDisplayed()))
                    .check(
                        if (stacked) isCompletelyBelow(labelView)
                        else isCompletelyRightOf(labelView)
                    )
            }
        }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openFood(scenario)
            selectFoodTab("Items")
            onView(withText(oats.name)).perform(scrollTo(), click())
            checkPrices(protein = 2.0, calories = 0.14, stacked = true)
            onView(withHint("Product weight (g)")).perform(scrollTo(), replaceText("250"))
            checkPrices(protein = 4.0, calories = 0.29, stacked = true)
            pressBack()

            selectFoodTab("Recipes")
            onView(withText(porridge)).perform(scrollTo(), click())
            checkPrices(protein = 14.0, calories = 0.41, stacked = false)
            onView(withContentDescription("${rice.name} weight (g)"))
                .perform(scrollTo(), replaceText("100"))
            checkPrices(protein = 8.0, calories = 0.33, stacked = false)
        }
    }

    @Test
    fun ingredientFormSavesAndSearchFindsProduct() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openFood(scenario)
            selectFoodTab("Items")
            onView(withText("Add item")).perform(click())
            onView(withHint("Item name")).perform(replaceText(yogurt))
            chooseImageFromPicker()
            pressBack()
            onView(withText("Add image")).check(matches(isDisplayed()))
            chooseImageFromPicker()
            onView(withText("Apply crop")).perform(click())
            onView(withContentDescription("Change picture")).perform(scrollTo(), click())
            onView(withText("Crop image")).perform(click())
            onView(withText("Cancel")).perform(click())
            onView(withHint("Product weight (g)")).perform(scrollTo(), replaceText("250"))
            onView(withHint("Product price")).perform(scrollTo(), replaceText("1.5"))
            val portion = onView(withHint("Default portion size (g, optional)"))
            portion.perform(scrollTo(), replaceText(formatWeight(40.5)))
            onView(withHint("Carbs per 100 g")).perform(scrollTo(), replaceText("50"))
            onView(withHint("Of which sugars per 100 g")).perform(scrollTo(), replaceText("10"))
            onView(withText("200 kcal")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withText("Save item")).perform(scrollTo(), click())
            onView(withHint("Search items"))
                .check(isCompletelyBelow(displayedScrollView()))
                .check(matches(isCompletelyDisplayed()))
                .perform(replaceText("YOG"))
            onView(withText(yogurt)).check(matches(isDisplayed()))
            onView(withSubstring("200 kcal / 100 g")).check(matches(isDisplayed()))
            onView(withText(oats.name)).check(doesNotExist())
            val product = store.ingredients().single { it.name == yogurt }
            assertNotNull(ingredientPictures(context).thumbnail(product.image!!, 32, 32))
            assertEquals(40.5, requireNotNull(product.defaultPortionGrams), 0.0)
            assertEquals(125.0, product.portion(250.0).getValue(FoodMetric.CARBS), 0.0)
            assertEquals(25.0, product.portion(250.0).getValue(FoodMetric.SUGAR), 0.0)
            onView(withText(yogurt)).perform(click())
            onView(withContentDescription("Remove picture")).perform(scrollTo(), click())
            onView(withText("Add image")).check(matches(isDisplayed()))
            pressBack()
            assertEquals(product, store.ingredients().single { it.id == product.id })
            onView(withText(yogurt)).perform(click())
            onView(withContentDescription("Remove picture")).perform(scrollTo(), click())
            portion.check(matches(withText(formatWeight(40.5))))
            portion.perform(scrollTo(), replaceText(""))
            onView(withText("Save item")).perform(scrollTo(), click())
            val updated = store.ingredients().single { it.id == product.id }
            assertNull(updated.image)
            assertNull(updated.defaultPortionGrams)
            assertNull(ingredientPictures(context).fullPicture(requireNotNull(product.image)))
        }
    }

    private fun chooseImageFromPicker() {
        val file = File.createTempFile("ingredient", ".png", context.cacheDir)
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val monitor =
            instrumentation.addMonitor(
                IntentFilter(Intent.ACTION_GET_CONTENT).apply {
                    addDataType("image/*")
                    addCategory(Intent.CATEGORY_OPENABLE)
                },
                Instrumentation.ActivityResult(
                    Activity.RESULT_OK,
                    Intent().setData(Uri.fromFile(file)),
                ),
                true,
            )
        try {
            onView(withText("Add image")).perform(scrollTo(), click())
            onView(withText("Choose from gallery")).perform(click())
            awaitCropReady()
        } finally {
            instrumentation.removeMonitor(monitor)
            file.delete()
        }
    }

    private fun awaitCropReady() {
        onView(isRoot())
            .perform(
                waitUntil("crop editor ready") {
                    val matches = arrayListOf<android.view.View>()
                    it.findViewsWithText(
                        matches,
                        "Apply crop",
                        android.view.View.FIND_VIEWS_WITH_TEXT,
                    )
                    matches.any { it.isEnabled }
                }
            )
    }

    @Test
    fun cameraPhotoSurvivesRecreationAndCancelledRetake() {
        val outputs = mutableListOf<File>()
        val camera =
            object : Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                    if (intent.component?.className != IngredientCameraActivity::class.java.name)
                        return null
                    assertFalse(intent.getBooleanExtra(IngredientCameraActivity.SCAN_LABEL, true))
                    val output =
                        File(
                            requireNotNull(
                                intent.getStringExtra(IngredientCameraActivity.OUTPUT_PATH)
                            )
                        )
                    outputs.add(output)
                    if (outputs.size > 2)
                        return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
                    val photo = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
                    photo.eraseColor(Color.RED)
                    Canvas(photo)
                        .drawRect(160f, 0f, 320f, 240f, Paint().apply { color = Color.BLUE })
                    output.outputStream().use {
                        assertTrue(photo.compress(Bitmap.CompressFormat.JPEG, 95, it))
                    }
                    photo.recycle()
                    return Instrumentation.ActivityResult(Activity.RESULT_OK, null)
                }
            }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.addMonitor(camera)
        try {
            val intent =
                Intent(context, FoodEditorActivity::class.java).apply {
                    putExtra("section", FoodSection.INGREDIENTS.name)
                    putExtra("id", oats.id)
                }
            ActivityScenario.launch<FoodEditorActivity>(intent).use { scenario ->
                onView(withText("Add image")).perform(scrollTo(), click())
                onView(withText("Take photo")).perform(click())
                awaitCropReady()
                onView(withContentDescription("Crop size")).perform(click())
                onView(withContentDescription("Crop preview")).perform(swipeRight())
                scenario.recreate()
                onView(withText("Apply crop")).perform(waitUntilMatches(isEnabled()), click())
                assertNull(store.ingredients().single { it.id == oats.id }.crop)
                onView(withContentDescription("Change picture")).perform(scrollTo(), click())
                onView(withText("Take photo")).perform(click())
                awaitCropReady()
                onView(withText("Cancel")).perform(click())
                onView(withContentDescription("Change picture")).perform(scrollTo(), click())
                onView(withText("Take photo")).perform(click())
                onView(withText("Save item")).perform(scrollTo(), click())
                val saved = store.ingredients().single { it.id == oats.id }
                val image =
                    requireNotNull(ingredientPictures(context).thumbnail(saved.image!!, 320, 240))
                assertEquals(320, image.width)
                assertEquals(240, image.height)
                val crop = requireNotNull(saved.crop)
                assertEquals(crop.width(), crop.height())
                assertTrue(crop.width() in 119..122)
                assertEquals(320, crop.right)
                val thumbnail =
                    requireNotNull(
                        ingredientPictures(context).thumbnail(saved.image, null, 32, 32, crop)
                    )
                assertEquals(32, thumbnail.width)
                assertEquals(32, thumbnail.height)
                assertTrue(Color.blue(thumbnail.getPixel(0, 0)) > 220)
                assertEquals(3, outputs.distinct().size)
                outputs.forEach { output -> assertFalse(output.exists()) }
            }
        } finally {
            instrumentation.removeMonitor(camera)
        }
    }

    @Test
    fun capturesAndScansOnlyTheLabelFrame() {
        lateinit var output: File
        var printedSalt = "0,8"
        var printedFiber = "4 g"
        val camera =
            object : Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                    if (intent.component?.className != IngredientCameraActivity::class.java.name)
                        return null
                    assertTrue(intent.getBooleanExtra(IngredientCameraActivity.SCAN_LABEL, false))
                    output =
                        File(
                            requireNotNull(
                                intent.getStringExtra(IngredientCameraActivity.OUTPUT_PATH)
                            )
                        )
                    val bitmap = Bitmap.createBitmap(1100, 850, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    val paint =
                        Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.BLACK
                            textSize = 42f
                            typeface = Typeface.MONOSPACE
                        }
                    Canvas(bitmap).apply {
                        drawText("Fett 99 g", 220f, 80f, paint)
                        drawText("Nährwerte pro 100 ml", 220f, 195f, paint)
                        val rows =
                            listOf(
                                "Energie" to "179 kcal",
                                "Fett" to "6 g",
                                "Kohlenhydrate" to "21 g",
                                "davon Zucker" to "",
                                "Ballaststoffe" to printedFiber,
                                "Eiweiß" to "8 g",
                                "Salz" to printedSalt,
                            )
                        rows.forEachIndexed { index, (label, amount) ->
                            val y = 255f + index * 62f
                            drawText(label, 220f, y, paint)
                            drawText(amount, 680f, y, paint)
                        }
                    }
                    output.outputStream().use {
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it))
                    }
                    bitmap.recycle()
                    val frame =
                        Bundle().apply {
                            putParcelable("fraction", RectF(0.15f, 0.15f, 0.85f, 0.85f))
                            putFloat("previewAspect", 1100f / 850)
                        }
                    val data = Intent().putExtra(IngredientCameraActivity.LABEL_FRAME, frame)
                    return Instrumentation.ActivityResult(Activity.RESULT_OK, data)
                }
            }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.addMonitor(camera)
        try {
            val editor =
                Intent(context, FoodEditorActivity::class.java)
                    .putExtra("section", FoodSection.INGREDIENTS.name)
            ActivityScenario.launch<FoodEditorActivity>(editor).use { scenario ->
                onView(withText("Scan nutrition label")).perform(scrollTo(), click())
                onView(isRoot())
                    .perform(
                        waitUntil("label scan finished", timeoutMillis = 15_000) { root ->
                            TreeIterables.breadthFirstViewTraversal(root).any {
                                withText("Scan nutrition label").matches(it)
                            }
                        }
                    )
                onView(withText(startsWith("178 kcal"))).check { view, failure ->
                    if (failure != null) throw failure
                    val text = (view as TextView).text as Spanned
                    assertEquals("178 kcal (179 kcal)\u00A0✓", text.toString())
                    val start = text.indexOf('(')
                    val end = text.indexOf(')') + 1
                    val size = text.getSpans(start, end, RelativeSizeSpan::class.java).single()
                    val color = text.getSpans(start, end, ForegroundColorSpan::class.java).single()
                    assertTrue(size.sizeChange < 1f)
                    assertEquals(
                        view.context.getColor(android.R.color.darker_gray),
                        color.foregroundColor,
                    )
                }
                onView(withContentDescription(FoodMetric.FAT.ingredientLabel))
                    .check(matches(withText("6")))
                    .perform(scrollTo(), replaceText("7"))
                onView(withText("187 kcal (179 kcal)")).check(matches(isEnabled()))
                val sugars = onView(withContentDescription(FoodMetric.SUGAR.ingredientLabel))
                val salt = onView(withContentDescription(FoodMetric.SALT.ingredientLabel))
                val protein = onView(withContentDescription(FoodMetric.PROTEIN.ingredientLabel))
                val missing = hasErrorText("Value not found on label")
                val uncertain = hasErrorText("Check scanned value")
                onView(withContentDescription(FoodMetric.CARBS.ingredientLabel))
                    .check(matches(not(uncertain)))
                onView(withContentDescription(FoodMetric.FIBER.ingredientLabel))
                    .check(matches(not(uncertain)))
                protein.check(matches(uncertain))
                sugars.check(matches(allOf(withText(""), missing)))
                salt.check(matches(allOf(withText(formatWeight(0.8)), not(uncertain))))
                sugars.perform(scrollTo(), replaceText("4"))
                scenario.recreate()
                sugars.check(matches(allOf(withText("4"), not(missing))))
                protein.check(matches(uncertain))
                assertFalse(output.exists())

                // A rescan must clear stale OCR values while retaining manual corrections.
                printedSalt = ""
                printedFiber = "<0,5 g"
                onView(withText("Scan nutrition label")).perform(scrollTo(), click())
                onView(isRoot())
                    .perform(
                        waitUntil("unreadable salt cleared", timeoutMillis = 15_000) { root ->
                            TreeIterables.breadthFirstViewTraversal(root).any {
                                withContentDescription(FoodMetric.SALT.ingredientLabel)
                                    .matches(it) && withText("").matches(it)
                            }
                        }
                    )
                salt.check(matches(allOf(withText(""), missing)))
                onView(withContentDescription(FoodMetric.FIBER.ingredientLabel))
                    .check(
                        matches(
                            allOf(
                                withText(formatWeight(0.5)),
                                hasErrorText("Label says <${formatWeight(0.5)} g"),
                            )
                        )
                    )
                sugars.check(matches(withText("4")))
            }
        } finally {
            instrumentation.removeMonitor(camera)
        }
    }

    private fun saveOatsWithPhoto(portion: Double) {
        val picture = ByteArrayOutputStream()
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, picture)
        bitmap.recycle()
        val image = ingredientPictures(context).importPicture(picture.toByteArray())
        store.save(
            oats.copy(image = image, crop = Rect(2, 2, 14, 14), defaultPortionGrams = portion)
        )
    }

    private fun checkOatsPhoto() {
        onView(withContentDescription("${oats.name} illustration"))
            .perform(waitUntil("ingredient photo") { (it as ImageView).drawable != null })
            .check(matches(isDisplayed()))
    }

    @Test
    fun recipeRowsUpdateTotalsAndSave() {
        saveOatsWithPhoto(40.0)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openFood(scenario)
            selectFoodTab("Recipes")
            onView(withText("Add recipe")).perform(click())
            onView(withHint("Recipe name")).perform(replaceText(porridge))
            val addIngredient = onView(withText("Add item"))
            addIngredient.perform(scrollTo(), click())
            val search = onView(withHint("Search items")).inRoot(isDialog())
            search.perform(
                click(),
                waitUntil("item search keyboard") {
                    ViewCompat.getRootWindowInsets(it)?.isVisible(WindowInsetsCompat.Type.ime()) ==
                        true
                },
            )
            search.perform(replaceText("missing $suffix"))
            onView(withText("No matching items.")).inRoot(isDialog()).check(matches(isDisplayed()))
            search.perform(replaceText(""))
            onView(withText(oats.name)).inRoot(isDialog()).check(matches(isDisplayed()))
            search.perform(replaceText("$suffix RIC"))
            onView(withText(oats.name)).inRoot(isDialog()).check(doesNotExist())
            onView(withText(rice.name)).inRoot(isDialog()).perform(waitForStableLayout(), click())
            onView(withContentDescription("${rice.name} weight (g)")).check(matches(withText("")))
            onView(withContentDescription("Remove ${rice.name}")).perform(scrollTo(), click())
            addIngredient.perform(scrollTo(), click())
            checkOatsPhoto()
            onView(withText(oats.name)).perform(click())
            val weight = onView(withContentDescription("${oats.name} weight (g)"))
            weight.check(matches(withText("40")))
            onView(withText("80 kcal")).perform(scrollTo()).check(matches(isDisplayed()))
            weight.perform(scrollTo(), replaceText("120"))
            onView(withText("240 kcal")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withText("60 g")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withText("Save recipe")).perform(scrollTo(), click())
            onView(withText(porridge)).check(matches(isDisplayed()))
            assertEquals(
                listOf(RecipeItem(oats.id, 120.0)),
                store.recipes().single { it.name == porridge }.items,
            )
        }
    }

    @Test
    fun loggingOpensOnTodayAndShowsOlderMealsOnDemand() {
        val today = LocalDate.now()
        val recent =
            CookedMeal("recent-$suffix", "Recent meal $suffix", today.minusDays(6), emptyList())
        val older =
            CookedMeal("older-$suffix", "Older meal $suffix", today.minusDays(7), emptyList())
        val oldest =
            CookedMeal("oldest-$suffix", "Oldest meal $suffix", today.minusDays(30), emptyList())
        val meals = listOf(recent, older, oldest)
        meals.forEach(store::log)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                openFood(scenario)
                val log = onView(withText("Log"))
                log.check(isCompletelyBelow(withText("Today")))
                    .check(isCompletelyBelow(withContentDescription("Nutrition statistics")))
                onView(withContentDescription("Edit goals"))
                    .check(isCompletelyRightOf(withText("Log")))
                onView(withText("Logging")).check(isCompletelyBelow(withText("Log")))
                val loggedMeals = withContentDescription("Logged meals, page 2 of 4")
                onView(withText("Logged meals")).check(doesNotExist())
                onView(withContentDescription("Previous day")).perform(click())
                onView(withText("Today")).check(doesNotExist())
                onView(withContentDescription("Nutrition statistics")).perform(swipeLeft())
                onView(loggedMeals).check(matches(isSelected()))
                onView(withText("Logged meals"))
                    .perform(waitForStableLayout())
                    .check(matches(isCompletelyDisplayed()))
                onView(isAssignableFrom(FoodDailyTotalsView::class.java))
                    .check(matches(not(isDisplayed())))
                onView(withContentDescription("Previous day")).check(matches(not(isDisplayed())))
                onView(withText(recent.name)).perform(scrollTo()).check(matches(isDisplayed()))
                onView(withText(older.name)).check(doesNotExist())
                val more = onView(withText("Show more"))
                more.perform(scrollTo(), click())
                onView(withText(older.name)).perform(scrollTo()).check(matches(isDisplayed()))
                onView(withText(oldest.name)).check(doesNotExist())
                more.perform(scrollTo(), click())
                onView(withText(oldest.name)).perform(scrollTo()).check(matches(isDisplayed()))
                log.check(matches(isDisplayed()))
                scenario.recreate()
                onView(loggedMeals).check(matches(isSelected()))
                onView(withText(oldest.name)).perform(scrollTo()).check(matches(isDisplayed()))
                selectFoodTab("Recipes")
                onView(withText("Add recipe")).check(isCompletelyAbove(withText("Recipes")))
                selectFoodTab("Items")
                onView(withText("Add item"))
                    .check(isCompletelyBelow(withHint("Search items")))
                    .check(isCompletelyAbove(withText("Items")))
                selectFoodTab("Logging")
                onView(withText("Today")).check(matches(isDisplayed()))
                openLoggedMeals()
                onView(withText(older.name)).check(doesNotExist())
                onView(withContentDescription("Daily totals, page 1 of 4")).perform(click())
                onView(withContentDescription("Previous day")).perform(click())
                openFood(scenario)
                onView(withText("Today")).check(matches(isDisplayed()))
            }
        } finally {
            meals.forEach { store.deleteMeal(it.id) }
        }
    }

    @Test
    fun itemSearchKeepsBestMatchAtBottomWithKeyboardOpen() {
        val others =
            List(16) {
                oats.copy(id = "variant-$suffix-$it", name = "Another ${oats.name} $it")
            }
        try {
            others.forEach { store.save(it) }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                openFood(scenario)
                selectFoodTab("Items")
                val search = onView(withHint("Search items"))
                search.perform(
                    click(),
                    waitUntil("item keyboard") {
                        ViewCompat.getRootWindowInsets(it)
                            ?.isVisible(WindowInsetsCompat.Type.ime()) == true
                    },
                    replaceText(oats.name),
                )
                onView(allOf(withText(oats.name), isDescendantOfA(displayedScrollView())))
                    .check(matches(isCompletelyDisplayed()))
                    .check(isCompletelyAbove(withHint("Search items")))
                search.perform(replaceText(rice.name))
                onView(allOf(withText(rice.name), isDescendantOfA(displayedScrollView())))
                    .check(matches(isCompletelyDisplayed()))
                    .check(isCompletelyAbove(withHint("Search items")))
                    .check { label, _ ->
                        val list =
                            TreeIterables.breadthFirstViewTraversal(label.rootView).single {
                                displayedScrollView().matches(it)
                            }
                        val bounds = Rect()
                        val item = Rect()
                        list.getGlobalVisibleRect(bounds)
                        label.getGlobalVisibleRect(item)
                        assertTrue(item.centerY() > bounds.centerY())
                    }
                search.perform(closeSoftKeyboard())
                selectFoodTab("Logging")
                onView(withText("Log")).perform(click())
                val picker = onView(withHint("Search recipes and items")).inRoot(isDialog())
                picker
                    .check(matches(isCompletelyDisplayed()))
                    .check(isCompletelyAbove(withText("Free meal")))
                    .check(isCompletelyAbove(withText("Cancel")))
                picker.perform(
                    click(),
                    waitUntil("picker keyboard") {
                        ViewCompat.getRootWindowInsets(it)
                            ?.isVisible(WindowInsetsCompat.Type.ime()) == true
                    },
                    replaceText(oats.name),
                )
                onView(allOf(withId(android.R.id.text1), withText(oats.name)))
                    .inRoot(isDialog())
                    .check(matches(isCompletelyDisplayed()))
                    .check(isCompletelyAbove(withHint("Search recipes and items")))
                    .perform(waitForStableLayout(), click())
                onView(withContentDescription("${oats.name} weight (g)"))
                    .check(matches(withText("500")))
            }
        } finally {
            others.forEach { store.deleteIngredient(it.id) }
        }
    }

    @Test
    fun mealPickerShowsRecentlyLoggedRecipeAndSearchesUnusedRecipes() {
        val recent = FoodRecipe("porridge-$suffix", porridge, listOf(RecipeItem(oats.id, 200.0)))
        val unused =
            FoodRecipe("apple-$suffix", "Apple bowl $suffix", listOf(RecipeItem(rice.id, 90.0)))
        store.save(recent)
        store.save(unused)
        store.log(
            CookedMeal("picker-$suffix", recent.name, LocalDate.now(), emptyList(), recent.id)
        )

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openFood(scenario)
            onView(withText("Log")).perform(click())
            val search = onView(withHint("Search recipes and items")).inRoot(isDialog())
            search.perform(replaceText(suffix))
            onView(withText(recent.name))
                .inRoot(isDialog())
                .check(isCompletelyBelow(withText(unused.name)))
            onView(withText(startsWith("Recipe · Last logged ")))
                .inRoot(isDialog())
                .check(matches(isDisplayed()))

            search.perform(
                waitForStableLayout(),
                click(),
                waitUntil("recipe search keyboard") {
                    ViewCompat.getRootWindowInsets(it)?.isVisible(WindowInsetsCompat.Type.ime()) ==
                        true
                },
            )
            search.perform(replaceText("missing $suffix"))
            onView(withText("No matching recipes or items."))
                .inRoot(isDialog())
                .check(matches(isDisplayed()))
            search.perform(replaceText("BOWL apple"))
            onView(withText(unused.name)).inRoot(isDialog()).perform(waitForStableLayout(), click())
            onView(withContentDescription("${rice.name} weight (g)")).check(matches(withText("90")))
        }
    }

    @Test
    fun singleItemCountSetsTotalWeightFromDefaultPortionAndAllowsManualOverrides() {
        saveOatsWithPhoto(25.0)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openFood(scenario)
            onView(withText("Log")).perform(click())
            onView(withHint("Search recipes and items")).perform(replaceText(oats.name))
            onView(allOf(withId(android.R.id.text1), withText(oats.name)))
                .inRoot(isDialog())
                .perform(waitForStableLayout(), click())
            checkOatsPhoto()
            onView(withText("Totals")).check(isCompletelyAbove(withText("Count")))
            val minus = withContentDescription("Decrease count")
            val plus = withContentDescription("Increase count")
            val count = allOf(hasSibling(minus), hasSibling(plus))
            val weight = onView(withContentDescription("${oats.name} weight (g)"))
            onView(withText("Weight (g)")).check(matches(isDisplayed()))
            weight.check(matches(withText("25")))
            onView(minus).check(matches(not(isEnabled())))
            onView(count)
                .check(matches(allOf(withText("1"), not(isAssignableFrom(EditText::class.java)))))
                .check(isCompletelyRightOf(minus))
            onView(plus).check(isCompletelyRightOf(count)).perform(click(), click())
            onView(count).check(matches(withText("3")))
            onView(withText("75 g")).check(matches(isDisplayed()))
            weight
                .check(matches(withText("75")))
                .perform(
                    scrollTo(),
                    click(),
                    waitUntil("weight keyboard") {
                        ViewCompat.getRootWindowInsets(it)
                            ?.isVisible(WindowInsetsCompat.Type.ime()) == true
                    },
                )
            onView(withText("Save meal"))
                .perform(waitForStableLayout())
                .check(matches(isCompletelyDisplayed()))
            weight.perform(replaceText("120"))
            onView(withText("Totals")).check(matches(isCompletelyDisplayed()))
            onView(withText("120 g")).check(matches(isCompletelyDisplayed()))
            onView(withText("240 kcal")).check(matches(isCompletelyDisplayed()))
            weight.perform(closeSoftKeyboard())
            onView(withText("Save meal")).perform(click())
            val meal = store.meals().single { it.itemId == oats.id }
            assertEquals(CookedItem(oats.name, oats.portion(120.0), count = 3), meal.items.single())
            openLoggedMeals()
            onView(withText(oats.name)).perform(scrollTo(), click())
            onView(withText("3 × ${oats.name}  ·  120 g"))
                .inRoot(isDialog())
                .check(matches(isDisplayed()))
            onView(withText("Edit")).inRoot(isDialog()).perform(click())
            onView(count).check(matches(withText("3")))
            weight.check(matches(withText("120")))
            onView(minus).perform(click())
            weight.check(matches(withText("50")))
            onView(minus).perform(click()).check(matches(not(isEnabled())))
            weight.check(matches(withText("25")))
            onView(count).check(matches(withText("1")))
            onView(withText("Save meal")).perform(click())
            val edited = store.meals(meal.id).single().items.single()
            assertEquals(1, edited.count)
            oats.portion(25.0).forEach { (metric, amount) ->
                assertEquals(amount, edited.amounts.getValue(metric), 1e-9)
            }
        }
    }

    @Test
    fun logSingleItemScalesNutritionAndCostAndKeepsSnapshot() {
        val pizza = oats.copy(name = "Pizza $suffix", defaultPortionGrams = 125.0)
        store.save(pizza)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openFood(scenario)
            onView(withText("Log")).perform(click())
            onView(withHint("Search recipes and items")).perform(replaceText(pizza.name))
            onView(withText("Item")).inRoot(isDialog()).check(matches(isDisplayed()))
            onView(allOf(withId(android.R.id.text1), withText(pizza.name)))
                .inRoot(isDialog())
                .perform(waitForStableLayout(), click())
            val weight = onView(withContentDescription("${pizza.name} weight (g)"))
            weight.check(matches(withText("125"))).perform(replaceText("0"))
            onView(withText("Save meal")).perform(click())
            weight.check(matches(hasErrorText("Enter a weight above zero")))
            weight.perform(scrollTo(), replaceText("250"))
            onView(withText("500 kcal")).check(matches(isCompletelyDisplayed()))
            onView(withText("Save meal")).perform(click())
            openLoggedMeals()
            onView(withText(pizza.name)).check(matches(isCompletelyDisplayed()))
            store.save(
                pizza.copy(name = "New pizza", product = pizza.product + (FoodMetric.PRICE to 8.0))
            )
            val meal = store.meals().single { it.itemId == pizza.id }
            assertNull(meal.recipeId)
            assertEquals(pizza.name, meal.name)
            assertEquals(LocalDate.now(), meal.day)
            assertEquals(listOf(CookedItem(pizza.name, pizza.portion(250.0))), meal.items)
            assertEquals(
                MealChoice(pizza.id, "New pizza", meal.day, isItem = true),
                store.mealChoices().single { it.isItem && it.id == pizza.id },
            )
            onView(withText(pizza.name)).perform(scrollTo(), click())
            onView(withText("Edit")).inRoot(isDialog()).perform(click())
            weight.check(matches(withText("250"))).perform(replaceText("125"))
            onView(withText("Save meal")).perform(click())
            onView(withText(pizza.name)).check(matches(isCompletelyDisplayed()))
            assertEquals(
                meal.copy(items = listOf(CookedItem(pizza.name, pizza.portion(125.0)))),
                store.meals().single { it.itemId == pizza.id },
            )
            onView(withText("Log")).perform(click())
            onView(withHint("Search recipes and items")).perform(replaceText(rice.name))
            onView(allOf(withId(android.R.id.text1), withText(rice.name)))
                .inRoot(isDialog())
                .perform(waitForStableLayout(), click())
            onView(withContentDescription("${rice.name} weight (g)"))
                .check(matches(withText("500")))
            onView(withContentDescription("Increase count")).perform(click())
            onView(withContentDescription("${rice.name} weight (g)"))
                .check(matches(withText("1000")))
            pressBack()
        }
    }

    @Test
    fun deletingItemAndRecipeKeepsLoggedMeals() {
        val day = LocalDate.now()
        val recipe =
            FoodRecipe(
                "porridge-$suffix",
                porridge,
                listOf(RecipeItem(oats.id, 50.0), RecipeItem(rice.id, 90.0)),
            )
        val cookedOats = CookedItem(oats.name, oats.portion(50.0))
        val itemMeal =
            CookedMeal(
                "item-$suffix",
                "Breakfast $suffix",
                day,
                listOf(cookedOats),
                itemId = oats.id,
            )
        val recipeMeal =
            CookedMeal(
                "recipe-$suffix",
                "Lunch $suffix",
                day,
                listOf(cookedOats, CookedItem(rice.name, rice.portion(90.0))),
                recipeId = recipe.id,
            )
        store.save(recipe)
        store.log(itemMeal)
        store.log(recipeMeal)
        try {
            val dailyTotals = store.dailyTotals(day)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                openFood(scenario)
                selectFoodTab("Items")
                onView(withHint("Search items")).perform(replaceText("oats $suffix"))
                onView(withText(oats.name)).perform(scrollTo(), click())
                val deleteItem = onView(withText("Delete item"))
                deleteItem.perform(scrollTo(), click())
                onView(withText("Cancel")).inRoot(isDialog()).perform(click())
                assertTrue(store.ingredients().any { it.id == oats.id })
                deleteItem.perform(click())
                onView(withText("Delete")).inRoot(isDialog()).perform(click())
                onView(withText(oats.name)).check(doesNotExist())
                assertEquals(
                    recipe.copy(items = listOf(RecipeItem(rice.id, 90.0))),
                    store.recipes().single { it.id == recipe.id },
                )

                selectFoodTab("Recipes")
                onView(withText(recipe.name)).perform(scrollTo(), click())
                onView(withText("Delete recipe")).perform(scrollTo(), click())
                onView(withText("Delete")).inRoot(isDialog()).perform(click())
                onView(withText(recipe.name)).check(doesNotExist())
                assertFalse(store.mealChoices().any { it.id == recipe.id || it.id == oats.id })
                assertEquals(itemMeal.copy(itemId = null), store.meals(itemMeal.id).single())
                assertEquals(recipeMeal.copy(recipeId = null), store.meals(recipeMeal.id).single())
                assertEquals(dailyTotals, store.dailyTotals(day))

                selectFoodTab("Logging")
                openLoggedMeals()
                onView(withText(recipeMeal.name)).perform(scrollTo()).check(matches(isDisplayed()))
                onView(withText(itemMeal.name)).perform(scrollTo(), click())
                onView(withText("Edit")).inRoot(isDialog()).perform(click())
                onView(withContentDescription("${oats.name} weight (g)"))
                    .check(matches(withText("50")))
                onView(withContentDescription("Increase count")).perform(click())
                onView(withContentDescription("${oats.name} weight (g)"))
                    .check(matches(withText("100")))
                onView(withText("Add item")).check(doesNotExist())
                pressBack()
            }
        } finally {
            store.deleteMeal(itemMeal.id)
            store.deleteMeal(recipeMeal.id)
        }
    }

    @Test
    fun editLoggedMealPreservesSnapshotsAndUpdatesDailyTotals() {
        val today = LocalDate.now()
        val oldDay = today.minusDays(1)
        val oldDayTotals = store.dailyTotals(oldDay)
        val todayTotals = store.dailyTotals(today)
        val template = FoodRecipe("recipe-$suffix", porridge, listOf(RecipeItem(rice.id, 90.0)))
        store.save(template)
        val topping = CookedItem("Old topping", oats.portion(25.0))
        val original =
            CookedMeal(
                "lunch-$suffix",
                "Old meal $suffix",
                oldDay,
                listOf(topping, CookedItem("Old base", rice.portion(125.0))),
                template.id,
            )
        store.log(original)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                openFood(scenario)
                openLoggedMeals()
                fun editMeal() {
                    onView(withText(original.name)).perform(scrollTo(), click())
                    onView(withText("Edit")).inRoot(isDialog()).perform(click())
                }
                editMeal()
                val name = onView(withHint("Meal name"))
                name.check(matches(withText(original.name))).perform(replaceText(porridge))
                pressBack()
                assertEquals(original, store.meals(original.id).single())

                editMeal()
                name.check(matches(withText(original.name))).perform(replaceText(porridge))
                onView(withText("Meal date · $oldDay")).perform(scrollTo(), click())
                selectDate(today)
                onView(withContentDescription("Old topping weight (g)"))
                    .perform(scrollTo())
                    .check(matches(withText("25")))
                onView(withContentDescription("Replace Old base")).perform(scrollTo(), click())
                onView(withHint("Search items"))
                    .inRoot(isDialog())
                    .perform(replaceText("ric $suffix"))
                onView(withText(rice.name))
                    .inRoot(isDialog())
                    .perform(waitForStableLayout(), click())
                onView(withContentDescription("${rice.name} weight (g)"))
                    .check(matches(withText("125")))
                    .perform(replaceText("50"))
                onView(withText("Save meal")).perform(click())
                onView(withText(porridge)).perform(scrollTo()).check(matches(isDisplayed()))
                val items = listOf(topping, CookedItem(rice.name, rice.portion(50.0)))
                assertEquals(
                    original.copy(name = porridge, day = today, items = items),
                    store.meals().single { it.recipeId == template.id },
                )
                assertEquals(oldDayTotals, store.dailyTotals(oldDay))
                assertEquals(
                    (listOfNotNull(todayTotals) + items.map { it.amounts }).foodTotals(),
                    store.dailyTotals(today),
                )
                assertEquals(template, store.recipes().single { it.id == template.id })
            }
        } finally {
            store.deleteMeal(original.id)
        }
    }

    @Test
    fun freeMealLogsCaloriesAndCanBeEditedToCalculateThemFromMacros() {
        val today = LocalDate.now()
        val previousTotals = store.dailyTotals(today)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openFood(scenario)
            onView(withText("Log")).perform(click())
            onView(withText("Free meal")).inRoot(isDialog()).perform(click())
            onView(withHint("Meal name (optional)")).perform(replaceText(porridge))
            onView(withHint("Calories (kcal)")).perform(replaceText("320"))
            onView(withText("Save meal")).perform(click())

            val meal = store.meals().single { it.name == porridge }
            val calories = FoodMetric.CALORIES
            val amounts = meal.items.single().amounts
            assertTrue(meal.freeEntry)
            assertEquals(320.0, amounts.getValue(calories), 0.0)
            assertEquals(0.0, amounts.getValue(FoodMetric.PRICE), 0.0)
            assertEquals(
                (listOfNotNull(previousTotals) + amounts).foodTotals(),
                store.dailyTotals(today),
            )

            openLoggedMeals()
            onView(withText(porridge)).perform(scrollTo(), click())
            onView(withText("Edit")).inRoot(isDialog()).perform(click())
            onView(withHint("Calories (kcal)")).check(matches(withText("320")))
            onView(withText("Macros")).perform(click())
            listOf(
                    "Fat (g)" to "10",
                    "Carbs (g)" to "125",
                    "Of which sugars (g)" to "12",
                    "Fiber (g)" to "5",
                    "Protein (g)" to "20",
                    "Salt (g)" to "1",
                    "Price (optional)" to "3.5",
                )
                .forEach { (label, value) ->
                    onView(withHint(label)).perform(scrollTo(), replaceText(value))
                }
            onView(withText("680 kcal"))
                .check(matches(isCompletelyDisplayed()))
                .check(isCompletelyAbove(withHint("Price (optional)")))
            onView(withText("Save meal")).perform(click())

            val edited = store.meals(meal.id).single()
            val profile = edited.items.single().amounts
            assertTrue(edited.freeEntry)
            assertFalse(calories in profile)
            assertEquals(680.0, calories.valueIn(profile), 0.0)
            assertEquals(3.5, profile.getValue(FoodMetric.PRICE), 0.0)
            assertEquals(
                (listOfNotNull(previousTotals) + profile).foodTotals(),
                store.dailyTotals(today),
            )
        }
    }

    @Test
    fun dailyTotalsShowEveryMetricAndPersistGoalsAndLimits() {
        val originalGoals = store.goals()
        val weightWorkoutId = "food-goal-$suffix"
        val today = LocalDate.now()
        val loggedDays = store.meals().mapTo(mutableSetOf()) { it.day }
        val day =
            generateSequence(today) { it.minusDays(1) }
                .first {
                    it !in loggedDays && it.minusDays(1) !in loggedDays
                }
        try {
            store.saveGoals(FoodGoals(null, null))
            BodyStore(context).use {
                it.saveWeight(weightWorkoutId, BodyWeightMeasurement(Long.MAX_VALUE, 60.0))
            }
            val amounts =
                oats.portion(100.0) + mapOf(FoodMetric.PROTEIN to 50.0, FoodMetric.SALT to 4.0)
            store.log(
                CookedMeal(
                    "goal-meal-$suffix",
                    porridge,
                    day,
                    listOf(CookedItem(oats.name, amounts)),
                )
            )
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                openFood(scenario)
                if (day != today) {
                    onView(withText("Today")).perform(click())
                    selectDate(day)
                }
                onView(withContentDescription("Previous day")).perform(click())
                onView(withText("No meals logged for this day.")).check(doesNotExist())
                onView(withText("0 kcal")).check(matches(isDisplayed()))
                for (metric in FoodMetric.entries) {
                    onView(withText(metric.label)).perform(scrollTo()).check(matches(isDisplayed()))
                }
                onView(withContentDescription("Next day")).perform(click())

                val editGoals = onView(withContentDescription("Edit goals"))
                val calories =
                    onView(allOf(withHint("No goal"), hasSibling(withText("Calories (kcal)"))))
                val protein = onView(withHint("Default 120 g"))
                val defaultSalt = onView(withText("Limit 5 g"))
                val salt = onView(withHint("Default 5 g"))
                val customSalt = formatWeight(3.5)
                val defaultSugar = onView(withText("Limit 50 g"))
                val sugar = onView(withHint("Default 50 g"))
                val customSugar = formatWeight(6.25)
                val save = onView(withText("Save"))
                val noCalorieGoal =
                    onView(allOf(withText("No goal"), hasSibling(withText("Calories"))))
                noCalorieGoal.check(matches(isDisplayed()))
                onView(withText("Goal 120 g")).perform(scrollTo()).check(matches(isDisplayed()))
                defaultSalt.perform(scrollTo()).check(matches(isDisplayed()))
                onView(withText("1 g left · 80%")).check(matches(isDisplayed()))
                defaultSugar.perform(scrollTo()).check(matches(isDisplayed()))
                onView(withText("40 g left · 20%")).check(matches(isDisplayed()))
                editGoals.perform(click())
                calories.perform(replaceText("0"))
                save.perform(click())
                calories.check(matches(hasErrorText("Enter a positive whole number")))
                calories.perform(replaceText("800"))
                protein.perform(replaceText("40"))
                salt.perform(scrollTo()).check(matches(withText("5"))).perform(replaceText("0"))
                sugar.perform(scrollTo()).check(matches(withText("50"))).perform(replaceText("0"))
                save.perform(click())
                salt.check(matches(hasErrorText("Enter a positive number")))
                sugar.check(matches(hasErrorText("Enter a positive number")))
                salt.perform(scrollTo(), replaceText(customSalt))
                sugar.perform(scrollTo(), replaceText(customSugar))
                save.perform(click())
                onView(withText("50%")).check(matches(isDisplayed()))
                onView(withText("400 kcal left")).perform(scrollTo()).check(matches(isDisplayed()))
                onView(withText("10 g over")).check(matches(isDisplayed()))
                onView(withText("${formatWeight(0.5)} g over"))
                    .perform(scrollTo())
                    .check(matches(isDisplayed()))
                onView(withText("${formatWeight(3.75)} g over"))
                    .perform(scrollTo())
                    .check(matches(isDisplayed()))

                scenario.recreate()
                onView(withText("Goal 800 kcal")).perform(scrollTo()).check(matches(isDisplayed()))
                onView(withText("Goal 40 g")).check(matches(isDisplayed()))
                onView(withText("Limit $customSalt g"))
                    .perform(scrollTo())
                    .check(matches(isDisplayed()))
                onView(withText("Limit $customSugar g"))
                    .perform(scrollTo())
                    .check(matches(isDisplayed()))
                editGoals.perform(click())
                calories.check(matches(withText("800"))).perform(replaceText(""))
                protein.check(matches(withText("40"))).perform(replaceText("50"))
                salt
                    .perform(scrollTo())
                    .check(matches(withText(customSalt)))
                    .perform(replaceText(""))
                sugar
                    .perform(scrollTo())
                    .check(matches(withText(customSugar)))
                    .perform(replaceText(""))
                save.perform(click())
                noCalorieGoal.check(matches(isDisplayed()))
                onView(withText("Goal met")).check(matches(isDisplayed()))
                defaultSalt.perform(scrollTo()).check(matches(isDisplayed()))
                defaultSugar.perform(scrollTo()).check(matches(isDisplayed()))
                editGoals.perform(click())
                protein.perform(replaceText(""))
                save.perform(click())
                onView(withText("Goal 120 g")).perform(scrollTo()).check(matches(isDisplayed()))
                assertNull(store.goals().protein)
            }
        } finally {
            BodyStore(context).use {
                it.writableDatabase.delete(
                    "body_weights",
                    "workout_id = ?",
                    arrayOf(weightWorkoutId),
                )
            }
            store.saveGoals(originalGoals)
        }
    }

    @Test
    fun calorieBalanceShowsEachNutrientsShareOfTheSelectedDaysCalories() {
        val loggedDays = store.meals().mapTo(mutableSetOf()) { it.day }
        val day =
            generateSequence(LocalDate.now().minusDays(1)) { it.minusDays(1) }
                .first { it !in loggedDays }
        val amounts =
            FoodMetric.inputs.associateWith { metric ->
                when (metric) {
                    FoodMetric.PROTEIN -> 5.0
                    FoodMetric.CARBS -> 10.0
                    FoodMetric.FAT -> 4.0
                    FoodMetric.FIBER -> 2.0
                    else -> 0.0
                }
            }
        val meal =
            CookedMeal("balance-$suffix", porridge, day, listOf(CookedItem(oats.name, amounts)))
        store.log(meal)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                openFood(scenario)
                onView(withText("Today")).perform(click())
                selectDate(day)
                onView(withContentDescription("Calorie balance, page 3 of 4"))
                    .perform(click())
                    .check(matches(isSelected()))
                listOf("Protein" to "20%", "Carbs" to "40%", "Fat" to "36%", "Fiber" to "4%")
                    .forEach { (label, percent) ->
                        onView(allOf(withText(percent), hasSibling(withText(label))))
                            .perform(waitForStableLayout(), scrollTo())
                            .check(matches(isDisplayed()))
                    }
            }
        } finally {
            store.deleteMeal(meal.id)
        }
    }

    @Test
    fun mealDateAndIngredientsSaveAndStatisticsRetainFilters() {
        saveOatsWithPhoto(40.0)
        val template =
            FoodRecipe(
                "porridge-$suffix",
                porridge,
                listOf(RecipeItem(oats.id, 200.0), RecipeItem(rice.id, 100.0)),
            )
        store.save(template)
        val day = LocalDate.now().minusDays(1)
        val calories = FoodMetric.CALORIES
        val previousCalories = store.dailyTotals(day)?.let(calories::valueIn) ?: 0.0
        val expectedDailyCalories = calories.format(previousCalories + 120.0)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openFood(scenario)
            onView(withText("Log")).perform(click())
            onView(withText(porridge)).perform(click())
            checkOatsPhoto()
            onView(withText("Totals"))
                .check(isCompletelyAbove(withText("Meal date · Today")))
                .check(matches(not(isDescendantOfA(isAssignableFrom(ScrollView::class.java)))))
            onView(withText("Price")).check(isCompletelyRightOf(withText("Weight")))
            onView(withText("Sugar")).check(isCompletelyRightOf(withText("Carbs")))
            onView(withText("Add item")).perform(scrollTo())
            onView(withText("600 kcal")).check(matches(isCompletelyDisplayed()))
            val save = onView(withText("Save meal"))
            save
                .check(matches(isCompletelyDisplayed()))
                .check(matches(not(isDescendantOfA(isAssignableFrom(ScrollView::class.java)))))
            onView(withText("Meal date · Today")).perform(scrollTo(), click())
            selectDate(day)
            onView(withText("Meal date · $day")).check(matches(isDisplayed()))
            onView(withContentDescription("${oats.name} weight (g)"))
                .check(matches(withText("200")))
            val riceWeight = withContentDescription("${rice.name} weight (g)")
            onView(withContentDescription("Remove ${rice.name}"))
                .perform(scrollTo())
                .check(isCompletelyRightOf(riceWeight))
                .perform(click())
            onView(riceWeight).check(doesNotExist())
            onView(withContentDescription("Replace ${oats.name}")).perform(scrollTo(), click())
            onView(withText(rice.name)).perform(click())
            onView(withContentDescription("${oats.name} illustration")).check(doesNotExist())
            onView(riceWeight).perform(scrollTo(), replaceText("60"))
            onView(withText("Save meal")).perform(click())
            val daily = withContentDescription("Daily totals, page 1 of 4")
            onView(daily).check(matches(isSelected()))
            openLoggedMeals()
            onView(withText(porridge)).perform(scrollTo()).check(matches(isDisplayed()))
            val meal = store.meals().first { it.name == template.name }
            assertEquals(day, meal.day)
            assertEquals(template.id, meal.recipeId)
            assertEquals(rice.name, meal.items.single().name)
            assertEquals(30.0, meal.items.single().amounts.getValue(FoodMetric.CARBS), 0.0)
            assertEquals(template, store.recipes().first { it.id == template.id })
            onView(daily).perform(click())
            onView(withText("Today")).check(matches(isDisplayed()))
            onView(withContentDescription("Previous day")).perform(click())
            onView(withText(expectedDailyCalories))
                .perform(scrollTo())
                .check(matches(isDisplayed()))
            onView(withContentDescription("Trends, page 4 of 4")).perform(click())
            onView(withContentDescription("Daily food totals"))
                .perform(waitForStableLayout())
                .check(matches(isDisplayed()))
            fun metric(label: String) =
                allOf(withText(label), isAssignableFrom(CheckBox::class.java))
            onView(metric("Carbs")).check(matches(isChecked()))
            onView(metric("Price"))
                .check(matches(not(isChecked())))
                .perform(scrollTo(), click())
                .check(matches(isChecked()))
            onView(metric("Calories"))
                .check(matches(not(isChecked())))
                .perform(scrollTo(), click())
                .check(matches(isChecked()))
            listOf("7D", "2W", "1M", "3M", "All").forEach { label ->
                onView(withText(label)).perform(scrollTo()).check(matches(isDisplayed()))
            }
            onView(withContentDescription("2 weeks")).perform(click())
            scenario.recreate()
            onView(withContentDescription("2 weeks")).check(matches(isSelected()))
            onView(metric("Price")).check(matches(isChecked()))
            onView(withContentDescription("Daily food totals")).check { view, _ ->
                assertTrue("Carbs" in view.stateDescription.toString())
                assertTrue("Price" in view.stateDescription.toString())
                assertTrue(
                    "Calories" in view.stateDescription.toString() &&
                        "kcal" in view.stateDescription.toString()
                )
            }
            onView(daily).perform(click())
            onView(withText(expectedDailyCalories))
                .perform(waitForStableLayout(), scrollTo())
                .check(matches(isDisplayed()))
            onView(withContentDescription("Next day")).perform(click())
            onView(withText("Today")).check(matches(isDisplayed()))
        }
    }

    private fun selectDate(day: LocalDate) {
        onView(isAssignableFrom(DatePicker::class.java))
            .perform(
                object : ViewAction {
                    override fun getConstraints() = isAssignableFrom(DatePicker::class.java)

                    override fun getDescription() = "Choose $day"

                    override fun perform(uiController: UiController, view: View) {
                        (view as DatePicker).updateDate(
                            day.year,
                            day.monthValue - 1,
                            day.dayOfMonth,
                        )
                    }
                }
            )
        onView(withText("OK")).perform(click())
    }
}
