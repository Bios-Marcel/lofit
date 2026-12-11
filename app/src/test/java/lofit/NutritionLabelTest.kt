package lofit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NutritionLabelTest {
    @Test
    fun parsesThePer100GramColumnEvenWhenItIsSecond() {
        val label =
            NutritionLabelParser.parse(
                row(0, 5 to "Nährwerte", 240 to "pro Portion", 405 to "pro 100 g") +
                    row(35, 5 to "Brennwert", 212 to "700 kJ", 385 to "1400 kJ") +
                    row(60, 204 to "168 kcal", 375 to "336 kcal") +
                    row(85, 5 to "Fett", 227 to "2,4 g", 395 to "4,8 g", 500 to "7 %") +
                    row(110, 5 to "davon gesättigte Fettsäuren", 230 to "1 g", 401 to "2 g") +
                    row(135, 5 to "Kohlenhydrate", 218 to "29 g", 395 to "58 g") +
                    row(160, 5 to "davon Zucker", 228 to "3 g", 399 to "6 g") +
                    row(185, 5 to "Ballaststoffe", 228 to "4 g", 399 to "8 g") +
                    row(210, 5 to "Eiweiß", 221 to "6 g", 395 to "12 g") +
                    row(235, 5 to "Salz", 215 to "0,13 g", 380 to "0,26 g")
            )
        assertEquals(
            mapOf(
                FoodMetric.CALORIES to 336.0,
                FoodMetric.FAT to 4.8,
                FoodMetric.CARBS to 58.0,
                FoodMetric.SUGAR to 6.0,
                FoodMetric.FIBER to 8.0,
                FoodMetric.PROTEIN to 12.0,
                FoodMetric.SALT to 0.26,
            ),
            label.amounts,
        )
    }

    @Test
    fun usesThePerHundredLimitAndLeavesMissingGramCellsBlank() {
        val label =
            NutritionLabelParser.parse(
                row(0, 230 to "je 100g", 405 to "pro Portion") +
                    row(30, 5 to "Fett", 400 to "2 g") +
                    row(60, 5 to "Zucker", 217 to "< 0,1 g", 402 to "0 g") +
                    row(90, 5 to "Eiweiß", 235 to "9 g", 402 to "3 g")
            )
        assertEquals(mapOf(FoodMetric.PROTEIN to 9.0), label.amounts)
        assertEquals(0.1, label.entryValue(FoodMetric.SUGAR))
        assertNull(label.entryValue(FoodMetric.FAT))
    }

    @Test
    fun appliesThresholdInGramsOnlyToUpperBounds() {
        fun scan(text: String) =
            NutritionLabelParser.parse(row(0, 400 to "100 g") + row(30, 5 to "Salz", 400 to text))
        for (text in listOf("<0.01 g", "< 0,001 g", "≤10 mg")) {
            assertNull(scan(text).entryValue(FoodMetric.SALT))
        }
        assertEquals(0.01, scan("0,01 g").entryValue(FoodMetric.SALT))
        assertEquals(0.005, scan("5 mg").entryValue(FoodMetric.SALT))
        assertEquals(0.011, scan("<11 mg").entryValue(FoodMetric.SALT))
        assertEquals(0.02, scan("≤0,02 g").entryValue(FoodMetric.SALT))
        val merged = NutritionLabelScanner.merge(listOf(scan("0,1 g"), scan("<0,1 g")))
        assertEquals(0.1, merged.entryValue(FoodMetric.SALT))
        assertEquals(
            "<${formatWeight(0.1)} g",
            merged.limits.getValue(FoodMetric.SALT).format(FoodMetric.SALT),
        )
        assertFalse(FoodMetric.SALT in merged.amounts)
    }

    @Test
    fun readsCaloriesWhenOneRowHasAnExtraNumber() {
        val label =
            NutritionLabelParser.parse(
                row(0, 510 to "pro 100 g") +
                    row(30, 5 to "Energie", 550 to "179 kcal") +
                    row(60, 5 to "Fett", 550 to "6 g") +
                    row(90, 5 to "Salz", 550 to "0,8", 605 to "8")
            )
        assertEquals(179.0, label.amounts[FoodMetric.CALORIES] ?: Double.NaN, 0.0)
    }

    @Test
    fun flagsLowConfidenceWithinTheSelectedValue() {
        val words =
            row(0, 400 to "pro 100 g") +
                row(30, 5 to "Fett", 400 to "1 , 5 g") +
                row(60, 5 to "Eiweiß", 400 to "2 g")
        val scored = words.map { word ->
            val confidence =
                when (word.text) {
                    ",",
                    "Eiweiß" -> 0.4f
                    "2" -> 0.5f
                    else -> 0.9f
                }
            word.copy(confidence = confidence)
        }
        val label = NutritionLabelParser.parse(scored)
        assertEquals(mapOf(FoodMetric.FAT to 1.5, FoodMetric.PROTEIN to 2.0), label.amounts)
        assertEquals(setOf(FoodMetric.FAT), label.lowConfidenceReadings)
    }

    @Test
    fun readsDecimalWhenTheLeadingZeroIsMissingOrLooksLikeTheLetterO() {
        val label =
            NutritionLabelParser.parse(
                row(0, 400 to "pro 100 g") +
                    row(30, 5 to "Zucker", 400 to ",5 g") +
                    row(60, 5 to "Salz", 400 to "O , 81 g")
            )
        assertEquals(mapOf(FoodMetric.SUGAR to 0.5, FoodMetric.SALT to 0.81), label.amounts)
    }

    @Test
    fun infersADecimalInsideACellAndKeepsSeparateColumnsApart() {
        val label =
            NutritionLabelParser.parse(
                row(0, 230 to "pro 100 g", 425 to "pro Portion") +
                    row(30, 5 to "Fett", 230 to "1 9 g", 425 to "4 g") +
                    row(60, 5 to "Kohlenhydrate", 230 to "3", 425 to "8 g")
            )
        assertEquals(mapOf(FoodMetric.FAT to 1.9, FoodMetric.CARBS to 3.0), label.amounts)
        assertEquals(setOf(FoodMetric.FAT), label.lowConfidenceReadings)
    }

    @Test
    fun preservesTrailingZerosWhenComparingDecimalReadings() {
        val heading = row(0, 400 to "pro 100 g")
        val missingComma = NutritionLabelParser.parse(heading + row(30, 5 to "Salz", 400 to "40 g"))
        val inferred = NutritionLabelParser.parse(heading + row(30, 5 to "Salz", 400 to "0 40 g"))
        val explicit = NutritionLabelParser.parse(heading + row(30, 5 to "Salz", 400 to "0,40 g"))
        assertEquals(explicit, NutritionLabelScanner.merge(listOf(missingComma, explicit)))
        assertEquals(explicit, NutritionLabelScanner.merge(listOf(explicit, missingComma)))
        assertEquals(setOf(FoodMetric.SALT), inferred.lowConfidenceReadings)
        assertEquals(explicit, NutritionLabelScanner.merge(listOf(inferred, explicit)))
    }

    @Test
    fun readsPer100MillilitresTheSameAsPer100Grams() {
        val values =
            row(30, 5 to "Zucker", 230 to "4,8 g", 420 to "9,5 g") +
                row(60, 5 to "Salz", 230 to "0,1 g", 420 to "0,2 g")
        for (unit in listOf("g", "ml")) {
            val headings = row(0, 230 to "pro Portion", 420 to "100 $unit")
            val label = NutritionLabelParser.parse(headings + values)
            assertEquals(mapOf(FoodMetric.SUGAR to 9.5, FoodMetric.SALT to 0.2), label.amounts)
            assertFalse(label.basisUnconfirmed)
        }
    }

    @Test
    fun readsTiltedTableWithSeparatedColumnsAndMisreadGramUnits() {
        val words =
            row(0, 5 to "Nährwertinformation", 360 to "1 Portion") +
                row(24, 5 to "100g enthalten:") +
                row(54, 5 to "Brennwert kJ/kcal", 180 to "1390/332", 345 to "695/166") +
                row(80, 5 to "Fett", 200 to "12 q", 380 to "6 g") +
                row(106, 5 to "Kohlenhydrate", 205 to "42g", 375 to "21g") +
                row(132, 5 to "- davon Zucker", 185 to "12 9", 365 to "6g") +
                row(158, 5 to "Ballaststoffe", 192 to "7,39", 365 to "3,65g") +
                row(184, 5 to "Eiweiß", 198 to "18g", 375 to "9g")
        val label = NutritionLabelParser.parse(tilt(words, 0.15), slope = 0.15)
        assertEquals(
            mapOf(
                FoodMetric.CALORIES to 332.0,
                FoodMetric.FAT to 12.0,
                FoodMetric.CARBS to 42.0,
                FoodMetric.SUGAR to 12.0,
                FoodMetric.FIBER to 7.39,
                FoodMetric.PROTEIN to 18.0,
            ),
            label.amounts,
        )
        assertEquals(setOf(FoodMetric.FIBER), label.weakReadings)
    }

    @Test
    fun recoversThePer100GramColumnWhenOcrMissesTheTableTilt() {
        val words =
            row(0, 390 to "pro Portion", 520 to "pro 100 g") +
                row(45, 5 to "Fett", 390 to "3 g", 520 to "6 g") +
                row(90, 5 to "Kohlenhydrate", 382 to "10,5 g", 513 to "21 g") +
                row(135, 5 to "Eiweiß", 390 to "4 g", 520 to "8 g")
        for (slope in listOf(-0.035, 0.035)) {
            val label = NutritionLabelParser.parse(tilt(words, slope))
            assertEquals(
                mapOf(FoodMetric.FAT to 6.0, FoodMetric.CARBS to 21.0, FoodMetric.PROTEIN to 8.0),
                label.amounts,
            )
        }
    }

    @Test
    fun doesNotRecoverTiltedValuesFromAPortionOnlyTable() {
        val words =
            row(0, 520 to "pro Portion") +
                row(45, 5 to "Fett", 520 to "6 g") +
                row(90, 5 to "Kohlenhydrate", 513 to "21 g") +
                row(135, 5 to "Eiweiß", 520 to "8 g")
        val label = NutritionLabelParser.parse(tilt(words, 0.035))
        assertTrue(label.amounts.isEmpty())
    }

    @Test
    fun checksCaloriesWithinOneAndRequiresTheMainMacros() {
        val amounts =
            mapOf(
                FoodMetric.CALORIES to 100.0,
                FoodMetric.PROTEIN to 10.0,
                FoodMetric.CARBS to 10.0,
                FoodMetric.FAT to 2.0,
            )
        val label = NutritionLabel(amounts)
        assertEquals(true, label.caloriesMatch(99.0))
        assertEquals(true, label.caloriesMatch(101.0))
        assertEquals(false, label.caloriesMatch(98.99))
        assertEquals(false, label.caloriesMatch(101.01))
        assertNull(NutritionLabel(amounts - FoodMetric.FAT).caloriesMatch(100.0))
        assertNull(NutritionLabel(amounts - FoodMetric.CALORIES).caloriesMatch(100.0))
    }

    @Test
    fun keepsAmbiguousFinalNineUntilAnotherPassReadsTheUnit() {
        val heading = row(0, 400 to "100 g")
        fun sugar(value: String) =
            NutritionLabelParser.parse(heading + row(30, 5 to "Zucker", 400 to value))
        for (value in listOf("19", "1,9", "0,49")) {
            val label = sugar(value)
            assertEquals(value.replace(',', '.').toDouble(), label.amounts[FoodMetric.SUGAR])
            assertTrue(FoodMetric.SUGAR in label.lowConfidenceReadings)
        }
        assertEquals(
            sugar("19 g"),
            NutritionLabelScanner.merge(listOf(sugar("1,9"), sugar("19 g"))),
        )
        assertEquals(sugar("1 g"), NutritionLabelScanner.merge(listOf(sugar("19"), sugar("1 g"))))
    }

    @Test
    fun resolvesAttachedGramWithoutLosingRealNines() {
        val words =
            row(0, 400 to "100 g") +
                row(30, 5 to "Kohlenhydrate", 400 to "4,29") +
                row(60, 5 to "Ballaststoffe", 400 to "29,99") +
                row(90, 5 to "Fett", 400 to "19 g") +
                row(120, 5 to "Eiweiß", 400 to "199") +
                row(150, 5 to "Salz", 400 to "<0,019")
        val unitShapes = words.map { it.copy(trailingGram = it.text.endsWith('9')) }
        val label =
            NutritionLabelScanner.merge(
                listOf(
                    NutritionLabelParser.parse(words),
                    NutritionLabelParser.parse(unitShapes),
                )
            )
        assertEquals(
            mapOf(
                FoodMetric.CARBS to 4.2,
                FoodMetric.FIBER to 29.9,
                FoodMetric.FAT to 19.0,
                FoodMetric.PROTEIN to 19.0,
            ),
            label.amounts,
        )
        assertEquals(NutrientLimit("<", 0.01), label.limits[FoodMetric.SALT])
    }

    @Test
    fun acceptsDisplacedProteinOnlyWhenPrintedEnergyConfirmsTheRow() {
        val words =
            row(0, 230 to "100 g", 420 to "Portion") +
                row(30, 5 to "BrennwertkJkcal", 200 to "1847/447", 400 to "277/67") +
                row(60, 5 to "Fett", 225 to "30,6 g", 420 to "4,6 g") +
                row(90, 5 to "Kohlenhydrate", 230 to "4,2 g", 420 to "0,6 g") +
                row(120, 5 to "Zucker", 230 to "0,6 g", 420 to "<0,1 g") +
                row(150, 5 to "Ballaststoffe", 225 to "29,9 g", 420 to "4,5 g") +
                row(180, 5 to "Salz", 225 to "23,8 g", 420 to "3,6 g") +
                row(210, 220 to "<0,01 g", 410 to "<0,01 g")
        fun scan(input: List<LabelWord>) =
            NutritionLabelScanner.merge(listOf(NutritionLabelParser.parse(input)))
        val label = scan(words)
        assertEquals(23.8, label.amounts[FoodMetric.PROTEIN])
        assertTrue(FoodMetric.PROTEIN in label.lowConfidenceReadings)
        assertFalse(FoodMetric.SALT in label.amounts)
        assertEquals(NutrientLimit("<", 0.01), label.limits[FoodMetric.SALT])
        val wrongEnergy =
            scan(words.map { if (it.text == "1847/447") it.copy(text = "900/215") else it })
        assertFalse(FoodMetric.PROTEIN in wrongEnergy.amounts)
        assertFalse(FoodMetric.SALT in wrongEnergy.amounts)
    }

    @Test
    fun rejectsSaltReadFromTheProteinRowAcrossResizedPasses() {
        val protein =
            NutritionLabelParser.parse(
                row(0, 400 to "100 g") + row(150, 5 to "Eiweiß", 400 to "23,8 g"),
                imageHeight = 240,
            )
        fun salt(y: Int, value: String) =
            NutritionLabelParser.parse(
                row(0, 400 to "100 g") + row(y, 5 to "Salz", 400 to "$value g"),
                imageHeight = 480,
            )
        val shifted = salt(309, "23,8")
        val merged = NutritionLabelScanner.merge(listOf(shifted, protein, shifted))
        assertEquals(mapOf(FoodMetric.PROTEIN to 23.8), merged.amounts)
        val recovered =
            NutritionLabelScanner.merge(
                listOf(protein, shifted, salt(307, "23,9"), salt(365, "0,1"))
            )
        assertEquals(0.1, recovered.amounts[FoodMetric.SALT])
        val withLimit =
            NutritionLabelScanner.merge(
                listOf(
                    protein,
                    shifted.copy(afterFiber = UnlabeledRows(23.8, NutrientLimit("<", 0.01))),
                )
            )
        assertEquals(NutrientLimit("<", 0.01), withLimit.limits[FoodMetric.SALT])
        assertFalse(FoodMetric.SALT in withLimit.amounts)
    }

    @Test
    fun equalProteinAndSaltAreValidWhenPrintedOnSeparateRows() {
        val label =
            NutritionLabelParser.parse(
                row(0, 400 to "100 g") +
                    row(30, 5 to "Protein", 400 to "0,5 g") +
                    row(56, 5 to "Salt", 400 to "0,5 g"),
                imageHeight = 100,
            )
        assertEquals(
            mapOf(FoodMetric.PROTEIN to 0.5, FoodMetric.SALT to 0.5),
            NutritionLabelScanner.merge(listOf(label)).amounts,
        )
        val protein = NutritionLabel(mapOf(FoodMetric.PROTEIN to 23.8))
        val misplaced = NutritionLabel(mapOf(FoodMetric.SALT to 23.8))
        assertEquals(protein, NutritionLabelScanner.merge(listOf(protein, misplaced)))
    }

    @Test
    fun votesOnDisputedValuesAndWarnsOnTies() {
        fun salt(value: Double, low: Boolean = false) =
            NutritionLabel(
                mapOf(FoodMetric.SALT to value),
                lowConfidenceReadings = if (low) setOf(FoodMetric.SALT) else emptySet(),
            )
        assertEquals(
            salt(0.3),
            NutritionLabelScanner.merge(listOf(salt(0.8), salt(0.3), salt(0.3))),
        )
        assertEquals(salt(0.3), NutritionLabelScanner.merge(listOf(salt(0.8, true), salt(0.3))))
        assertEquals(salt(0.8, true), NutritionLabelScanner.merge(listOf(salt(0.8), salt(0.3))))
    }

    @Test
    fun neverVotesAcrossServingAndPerHundredColumns() {
        val confirmed = NutritionLabel(mapOf(FoodMetric.FAT to 12.0))
        val unknown =
            NutritionLabel(
                mapOf(FoodMetric.FAT to 6.0, FoodMetric.SALT to 0.1),
                basisUnconfirmed = true,
            )
        assertEquals(confirmed, NutritionLabelScanner.merge(listOf(unknown, confirmed, unknown)))
    }

    @Test
    fun readsDamagedNamesBesideOtherPackagingTextAndKeepsPerHundredValues() {
        val label =
            NutritionLabelParser.parse(
                row(0, 400 to "pro", 510 to "Portion", 650 to "Portion") +
                    row(30, 30 to "olliert", 400 to "1009", 510 to "(15 g)", 650 to "(15 g)") +
                    row(
                        60,
                        120 to "Brennwert kJ(kcal",
                        375 to "1847/447",
                        515 to "277/67",
                        650 to "3%",
                    ) +
                    row(
                        90,
                        30 to "cher",
                        120 to "Fett",
                        390 to "30,6 g",
                        520 to "4,6 g",
                        650 to "7%",
                    ) +
                    row(120, 120 to "KonHenhydrate", 400 to "4,2 g", 520 to "0,6 g", 650 to "<1%") +
                    row(
                        150,
                        5 to "Quellvermögen",
                        120 to "-Zucker",
                        400 to "0,6 g",
                        520 to "<0,1 g",
                    ) +
                    row(
                        180,
                        120 to "Baleststoffe",
                        390 to "29,9 g",
                        520 to "4,5 g",
                        720 to "Angebote",
                    ) +
                    row(210, 120 to "Elweiß", 390 to "23,8 g", 520 to "3,6 g") +
                    row(240, 120 to "Salz", 380 to "<0,01 g", 510 to "<0,01 g")
            )
        assertFalse(label.basisUnconfirmed)
        assertEquals(
            mapOf(
                FoodMetric.CALORIES to 447.0,
                FoodMetric.FAT to 30.6,
                FoodMetric.CARBS to 4.2,
                FoodMetric.SUGAR to 0.6,
                FoodMetric.FIBER to 29.9,
                FoodMetric.PROTEIN to 23.8,
            ),
            label.amounts,
        )
        assertEquals(NutrientLimit("<", 0.01), label.limits[FoodMetric.SALT])
        val droppedSign = NutritionLabel(mapOf(FoodMetric.SALT to 0.01))
        assertEquals(label, NutritionLabelScanner.merge(listOf(droppedSign, label)))
    }

    @Test
    fun separatesMisreadGramSymbolsFromRealNumbersInTheNextColumn() {
        val label =
            NutritionLabelParser.parse(
                row(0, 230 to "100 g", 420 to "Portion") +
                    row(30, 5 to "Kohlenhydrate", 230 to "21 8", 420 to "8 g") +
                    row(60, 5 to "Fett", 230 to "6", 420 to "8") +
                    row(90, 5 to "Zucker", 230 to "19 g", 420 to "9 g")
            )
        assertEquals(
            mapOf(FoodMetric.CARBS to 21.0, FoodMetric.FAT to 6.0, FoodMetric.SUGAR to 19.0),
            label.amounts,
        )
        assertTrue(FoodMetric.CARBS in label.lowConfidenceReadings)
    }

    private fun tilt(words: List<LabelWord>, slope: Double) = words.map { word ->
        val shift = (word.centerX * slope).toInt()
        word.copy(top = word.top + shift, bottom = word.bottom + shift)
    }

    private fun row(top: Int, vararg cells: Pair<Int, String>): List<LabelWord> =
        cells.flatMap { (left, text) ->
            var x = left
            text.split(' ').map { word ->
                val next = x + word.length * 7
                LabelWord(word, x, top, next, top + 16).also { x = next + 5 }
            }
        }
}
