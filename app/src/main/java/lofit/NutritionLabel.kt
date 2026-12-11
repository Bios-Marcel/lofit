package lofit

import kotlin.math.abs

internal data class LabelWord(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val confidence: Float? = null,
    val trailingGram: Boolean = false,
) {
    val centerX
        get() = (left + right) / 2.0

    val centerY
        get() = (top + bottom) / 2.0

    val height
        get() = bottom - top
}

// All passes use the same crop, with different pixel sizes.
internal data class LabelRow(val center: Double, val height: Double) {
    fun overlaps(other: LabelRow) = abs(center - other.center) <= 0.6 * maxOf(height, other.height)
}

internal data class NutrientLimit(val sign: String, val value: Double) {
    fun format(metric: FoodMetric): String =
        "$sign${formatWeight(value)} " + if (metric == FoodMetric.CALORIES) "kcal" else "g"
}

internal data class UnlabeledRows(val grams: Double, val limit: NutrientLimit)

internal data class NutritionLabel(
    val amounts: FoodAmounts,
    val basisUnconfirmed: Boolean = false,
    val weakReadings: Set<FoodMetric> = emptySet(),
    val lowConfidenceReadings: Set<FoodMetric> = emptySet(),
    val valuesWithoutDecimal: FoodAmounts = emptyMap(),
    val limits: Map<FoodMetric, NutrientLimit> = emptyMap(),
    val afterFiber: UnlabeledRows? = null,
    val sourceRows: Map<FoodMetric, LabelRow> = emptyMap(),
) {
    // Keep bounds separate from exact OCR readings for voting and calorie checks.
    fun entryValue(metric: FoodMetric): Double? =
        amounts[metric]
            ?: limits[metric]?.value?.takeIf { metric != FoodMetric.CALORIES && it > 0.01 }

    fun caloriesMatch(estimated: Double): Boolean? {
        val scanned = amounts[FoodMetric.CALORIES] ?: return null
        if (FoodMetric.energySources.any { it != FoodMetric.FIBER && it !in amounts }) return null
        return abs(scanned - estimated) <= 1.0 + 1e-9
    }
}

internal object NutritionLabelParser {
    private const val rowTolerance = 0.65
    private const val minimumConfidence = 0.5f
    private val ignoreCase = RegexOption.IGNORE_CASE
    private val hundred =
        Regex("""(?<!\d)[1Il][0O]{2}\s*(?:m[lI1]|g(?:r)?|9)(?!\p{L})""", ignoreCase)
    private val serving = Regex("""\b(?:portion|serving|stück)\b""", ignoreCase)
    private val amount =
        Regex(
            """(?<![\d.,])([<≤−-]\s*)?(\d+(?:\s*[,.]\s*\d+)?|(?<!\p{L})(?:o\s*)?[,.]\s*\d+)(?:\s*(kca[lI1]|kj|mg|g|q|%)(?![\d\p{L}]))?""",
            ignoreCase,
        )
    private val splitDecimal =
        Regex("""(?<![\d.,])(\d{1,2})\s+(\d{1,3})\s*(?:mg|g)(?![\d\p{L}])""", ignoreCase)
    private val marker = Regex("""^[*·•−–—-]+\s*""")
    private val saturated = Regex("""(?:gesättigt|saturat|saturé)""", ignoreCase)
    private val pairedEnergyUnits = Regex("""[kh]j\s*[/\(]?\s*kca[lI1]\b""", ignoreCase)
    private val pairedEnergyValues = Regex("""\d[\d .]*\s*/\s*(\d+(?:[,.]\d+)?)(?![\d.,])""")
    private val nutrients =
        listOf(
                FoodMetric.CALORIES to """[eé]nergie(?:gehalt)?|brennwert|energy|calories""",
                FoodMetric.FAT to """fett|fat|matières?\s+grasses?|grassi""",
                FoodMetric.CARBS to """kohlenhydrate[n]?|carbohydrates?|glucides?|carboidrati""",
                FoodMetric.SUGAR to
                    """(?:(?:davon|of which|dont|di cui):?\s+)?(?:zucker|sugars?|sucres?|zuccheri)""",
                FoodMetric.FIBER to """ballast\s*stoffe|fib(?:res?|er)""",
                FoodMetric.PROTEIN to """ei\s*wei(?:l?[ßẞ]|ss?)|prot[eé]ines?""",
                FoodMetric.SALT to """sa[li]z(?:gehalt)?|salt|sel|sale""",
            )
            .map { (metric, name) ->
                metric to Regex("""(?<!\p{L})(?:$name)(?!\p{L})""", ignoreCase)
            }

    fun parse(
        words: List<LabelWord>,
        slope: Double = 0.0,
        imageHeight: Int? = null,
    ): NutritionLabel {
        val rows = groupRows(words, slope)
        // LEGACY: Keep the OCR angle when it already yields nutrients.
        val label = parseRows(rows, imageHeight)
        if (label.amounts.keys.any { it != FoodMetric.CALORIES }) return label

        val correctedSlope = estimateTableSlope(rows, slope) ?: return label
        val recovered = parseRows(groupRows(words, correctedSlope), imageHeight)
        val reliableNutrients =
            recovered.amounts.keys.count {
                it != FoodMetric.CALORIES && it !in recovered.weakReadings
            }
        return if (!recovered.basisUnconfirmed && reliableNutrients >= 2) recovered else label
    }

    private fun parseRows(rows: List<Row>, imageHeight: Int?): NutritionLabel {
        val candidates = rows.mapNotNull { readRow(it) }
        val firstValue = candidates.firstOrNull()?.source
        val headers = rows.takeWhile { it !== firstValue }
        val bases = headers.flatMap { row ->
            hundred.findAll(row.text).map { row.rightAt(it.range.last) }.toList()
        }
        val basis = bases.firstOrNull()
        val portions = headers.flatMap { row ->
            serving.findAll(row.text).map { row.rightAt(it.range.last) }.toList()
        }
        if (basis == null && portions.isNotEmpty()) return NutritionLabel(emptyMap())

        // Real values can be right-aligned well past the text in a wide column heading.
        val columns = valueColumns(candidates)
        val target =
            when {
                columns.isEmpty() -> basis
                basis == null -> columns.first()
                else -> columns.minByOrNull { abs(it - basis) }
            }
        val otherColumns = columns.filter { it != target } + bases.drop(1) + portions
        fun select(row: NutrientRow): Cell? =
            if (target == null) {
                row.cells.singleOrNull()
            } else {
                row.cells
                    .minByOrNull { abs(it.right - target) }
                    ?.takeIf { selected ->
                        val distance = abs(selected.right - target)
                        otherColumns.none { abs(selected.right - it) < distance }
                    }
            }
        val selectedCells = candidates.mapNotNull { row ->
            select(row)?.let { row.metric to it }
        }
        val readings =
            selectedCells
                .filter { it.second.value != null }
                .groupBy({ it.first }, { it.second })
                .mapNotNull { (metric, cells) ->
                    val reliable = cells.filter { it.hasUnit }.ifEmpty { cells }
                    reliable.distinctBy { it.value }.singleOrNull()?.let { metric to it }
                }
                .toMap()
        val label =
            NutritionLabel(
                readings.mapValues { (_, cell) -> requireNotNull(cell.value) },
                limits =
                    selectedCells
                        .mapNotNull { (metric, cell) ->
                            cell.limit?.takeIf { metric !in readings }?.let { metric to it }
                        }
                        .toMap(),
                basisUnconfirmed = basis == null,
                sourceRows =
                    if (imageHeight == null) emptyMap()
                    else
                        readings.mapValues { (_, cell) ->
                            val word = cell.numberWord
                            LabelRow(
                                word.centerY / imageHeight,
                                word.height.toDouble() / imageHeight,
                            )
                        },
                weakReadings =
                    readings.filterValues { !it.hasUnit }.keys +
                        selectedCells
                            .filter { (_, cell) -> cell.limit != null && !cell.hasUnit }
                            .map { it.first },
                lowConfidenceReadings = readings.filterValues { it.lowConfidence }.keys,
                valuesWithoutDecimal =
                    readings
                        .mapNotNull { (metric, cell) ->
                            cell.withoutDecimal?.let { metric to it }
                        }
                        .toMap(),
            )
        // On a tilted table a blurred salt label can land on the preceding protein value.
        // Require two aligned rows after fibre and verify the printed grams against energy.
        if (
            basis == null ||
                FoodMetric.PROTEIN in readings ||
                FoodMetric.FIBER !in readings ||
                FoodMetric.SUGAR !in readings ||
                columns.size < 2
        )
            return label
        val fibre = candidates.singleOrNull { it.metric == FoodMetric.FIBER } ?: return label
        val index = rows.indexOf(fibre.source)
        fun following(offset: Int): Cell? {
            val source = rows.getOrNull(index + offset) ?: return null
            val name = nutrientName(source.text)?.first
            if (name != null && name != FoodMetric.SALT) return null
            val row = readRow(source, unnamedGrams = true) ?: return null
            if (row.cells.size != columns.size) return null
            return select(row)?.takeIf {
                it.hasUnit &&
                    abs(it.right - readings.getValue(FoodMetric.FIBER).right) <=
                        source.wordAt(0).height
            }
        }
        val grams = following(1)?.value ?: return label
        val limit = following(2)?.limit ?: return label
        return label.copy(afterFiber = UnlabeledRows(grams, limit))
    }

    private fun estimateTableSlope(rows: List<Row>, slope: Double): Double? {
        val names = rows.mapNotNull { row ->
            val (metric, end) =
                nutrientName(row.text.substring(row.nameStart)) ?: return@mapNotNull null
            if (
                metric == FoodMetric.CALORIES ||
                    (metric == FoodMetric.FAT && saturated.containsMatchIn(row.text))
            )
                return@mapNotNull null
            metric to row.wordAt(row.nameStart + end - 1)
        }
        if (names.size < 2) return null

        fun y(word: LabelWord) = word.centerY - word.centerX * slope

        // OCR can return each column as separate, nearly horizontal text fragments.
        val adjustments =
            rows
                .flatMap { row ->
                    amount
                        .findAll(row.text)
                        .mapNotNull { match ->
                            val unit = match.groupValues[3].lowercase()
                            if (match.groupValues[1].isNotEmpty() || (unit != "g" && unit != "mg"))
                                return@mapNotNull null
                            val value = row.wordAt(match.range.first)
                            val leftNames = names.filter { (_, name) -> name.right < value.left }
                            val nearest =
                                leftNames.minByOrNull { (_, name) -> abs(y(value) - y(name)) }
                                    ?: return@mapNotNull null
                            val (metric, name) = nearest
                            val offset = y(value) - y(name)
                            val distance = abs(offset)
                            val width = value.centerX - name.centerX
                            val height = maxOf(value.height, name.height)
                            if (
                                distance <= rowTolerance * height ||
                                    distance > 1.25 * height ||
                                    width <= 2 * height
                            )
                                return@mapNotNull null
                            // A neighboring row can be closer when the shift approaches half a row.
                            if (
                                leftNames.any {
                                    it !== nearest &&
                                        abs(y(value) - y(it.second)) <= distance + height / 4.0
                                }
                            )
                                return@mapNotNull null

                            metric to offset / width
                        }
                        .toList()
                }
                .sortedBy { it.second }
        val adjustment = adjustments.getOrNull(adjustments.size / 2)?.second ?: return null
        val agreeingMetrics =
            adjustments
                .filter { (_, candidate) -> abs(candidate - adjustment) <= abs(adjustment) * 0.3 }
                .map { it.first }
                .toSet()
        return (slope + adjustment).takeIf { agreeingMetrics.size >= 2 }
    }

    private val printedNames =
        mapOf(
            "kohlenhydrate" to FoodMetric.CARBS,
            "carbohydrates" to FoodMetric.CARBS,
            "ballaststoffe" to FoodMetric.FIBER,
            "eiweiß" to FoodMetric.PROTEIN,
            "protein" to FoodMetric.PROTEIN,
            "zucker" to FoodMetric.SUGAR,
            "brennwert" to FoodMetric.CALORIES,
        )
    private val nameWord = Regex("""\p{L}{5,}""")

    // Allow one damaged letter, or two on long names. Short names like Fett must match.
    private fun resembles(word: String, name: String): Boolean {
        val limit = if (name.length >= 10) 2 else 1
        if (abs(word.length - name.length) > limit) return false
        val costs = IntArray(name.length + 1) { it }
        for (i in word.indices) {
            var diagonal = costs[0]
            costs[0] = i + 1
            for (j in name.indices) {
                val above = costs[j + 1]
                costs[j + 1] =
                    minOf(above + 1, costs[j] + 1, diagonal + if (word[i] == name[j]) 0 else 1)
                diagonal = above
            }
        }
        return costs.last() <= limit
    }

    private fun nutrientName(text: String): Pair<FoodMetric, Int>? =
        nutrients
            .mapNotNull { (metric, name) ->
                name.find(text)?.let { metric to (it.range.last + 1) }
            }
            .minByOrNull { it.second }
            ?: nameWord.findAll(text).firstNotNullOfOrNull { match ->
                val word = match.value.lowercase()
                printedNames.entries
                    .firstOrNull { resembles(word, it.key) }
                    ?.let {
                        it.value to (match.range.last + 1)
                    }
            }

    private fun readRow(row: Row, unnamedGrams: Boolean = false): NutrientRow? {
        val start = row.nameStart
        val text = row.text.substring(start)
        val named =
            if (unnamedGrams) FoodMetric.PROTEIN to 0
            else if (pairedEnergyUnits.containsMatchIn(text)) FoodMetric.CALORIES to 0
            else nutrientName(text)
        val metric =
            named?.first
                ?: FoodMetric.CALORIES.takeIf { text.firstOrNull()?.isDigit() == true }
                ?: return null
        val searchStart = start + (named?.second ?: 0)
        val originalMatches = amount.findAll(row.text, searchStart).toList()
        val separators =
            if (metric == FoodMetric.CALORIES) emptyList()
            else row.inferredDecimalSeparators(searchStart, originalMatches)
        val matches =
            if (separators.isEmpty()) originalMatches
            else {
                val corrected = StringBuilder(row.text)
                for (separator in separators) corrected.setCharAt(separator, ',')
                amount.findAll(corrected, searchStart).toList()
            }
        if (
            metric == FoodMetric.FAT &&
                saturated.containsMatchIn(
                    row.text.substring(0, matches.firstOrNull()?.range?.first ?: row.text.length)
                )
        )
            return null
        val cells = matches.mapIndexedNotNull { index, match ->
            if (index > 0 && row.isGramSymbol(matches[index - 1], match))
                return@mapIndexedNotNull null
            val gram = matches.getOrNull(index + 1)?.takeIf { row.isGramSymbol(match, it) }
            val unit = gram?.value ?: match.groupValues[3].lowercase()
            val kcal = unit.startsWith("kca")
            if (metric == FoodMetric.CALORIES && !kcal) return@mapIndexedNotNull null
            if (metric != FoodMetric.CALORIES && unit !in listOf("", "g", "mg", "q", "8", "9"))
                return@mapIndexedNotNull null
            val rawDigits =
                match.groupValues[2]
                    .filterNot(Char::isWhitespace)
                    .replace('o', '0', ignoreCase = true)
            val attachedGram =
                unit.isEmpty() &&
                    rawDigits.endsWith('9') &&
                    row.wordAt(match.range.last).trailingGram
            val digits = if (attachedGram) rawDigits.dropLast(1) else rawDigits
            // LEGACY: Keep ambiguous final digits unless the printed shape supports a unit.
            val ambiguousUnit =
                unit == "8" || (unit.isEmpty() && !attachedGram && digits.endsWith('9'))
            val divisor = if (unit == "mg") 1000.0 else 1.0
            val number = digits.foodNumber()?.div(divisor) ?: return@mapIndexedNotNull null
            val valid = if (kcal) number in 0.0..900.0 else metric.validInput(number)
            if (!valid) return@mapIndexedNotNull null
            val right = row.rightAt((gram ?: match).range.last)
            val inferred = separators.any { it in match.range }
            Cell(
                number.takeIf { match.groupValues[1].isEmpty() },
                right,
                numberWord = row.wordAt(requireNotNull(match.groups[2]).range.first),
                limit =
                    match.groupValues[1]
                        .trim()
                        .takeIf { it == "<" || it == "≤" }
                        ?.let { NutrientLimit(it, number) },
                hasUnit = attachedGram || unit.isNotEmpty(),
                lowConfidence = ambiguousUnit || inferred || row.hasLowConfidence(match.range),
                withoutDecimal = digits.withoutDecimal()?.div(divisor)?.takeUnless { inferred },
            )
        }
        val values =
            if (
                cells.isEmpty() &&
                    metric == FoodMetric.CALORIES &&
                    pairedEnergyUnits.containsMatchIn(text)
            ) {
                pairedEnergyValues
                    .findAll(row.text, searchStart)
                    .mapNotNull { match ->
                        val kcal = requireNotNull(match.groups[1])
                        kcal.value
                            .foodNumber()
                            ?.takeIf { it in 0.0..900.0 }
                            ?.let {
                                Cell(
                                    it,
                                    row.rightAt(kcal.range.last),
                                    numberWord = row.wordAt(kcal.range.first),
                                    hasUnit = true,
                                    lowConfidence = row.hasLowConfidence(kcal.range),
                                    withoutDecimal = kcal.value.withoutDecimal(),
                                )
                            }
                    }
                    .toList()
            } else cells
        return NutrientRow(row, metric, values).takeIf { values.isNotEmpty() }
    }

    private fun valueColumns(rows: List<NutrientRow>): List<Int> {
        val multiColumnRows = rows.filter { it.cells.size > 1 }.groupBy { it.cells.size }
        val consistentRows = multiColumnRows.values.maxByOrNull { it.size } ?: return emptyList()
        // An OCR error in a single row should not create a second value column.
        if (consistentRows.size < 2) return emptyList()
        return consistentRows.first().cells.indices.map { column ->
            val positions = consistentRows.map { it.cells[column].right }.sorted()
            positions[positions.size / 2]
        }
    }

    private fun groupRows(words: List<LabelWord>, slope: Double): List<Row> {
        val groups = mutableListOf<MutableList<LabelWord>>()
        fun y(word: LabelWord) = word.centerY - word.centerX * slope
        words.sortedBy(::y).forEach { word ->
            val row = groups.lastOrNull()
            val anchor = row?.get(row.size / 2)
            if (
                anchor != null &&
                    abs(y(word) - y(anchor)) <= rowTolerance * maxOf(word.height, anchor.height)
            ) {
                row.add(word)
            } else {
                groups.add(mutableListOf(word))
            }
        }
        return groups.map { Row(it.sortedBy(LabelWord::left)) }
    }

    private fun String.withoutDecimal(): Double? = takeIf {
        '.' in it || ',' in it
    }
        ?.filter(Char::isDigit)
        ?.toDoubleOrNull()

    private data class Cell(
        val value: Double?,
        val right: Int,
        val numberWord: LabelWord,
        val hasUnit: Boolean,
        val lowConfidence: Boolean,
        val withoutDecimal: Double?,
        val limit: NutrientLimit? = null,
    )

    private data class NutrientRow(val source: Row, val metric: FoodMetric, val cells: List<Cell>)

    private class Row(private val words: List<LabelWord>) {
        private val ends = mutableListOf<Int>()
        val text = buildString {
            words.forEach {
                if (isNotEmpty()) append(' ')
                append(it.text)
                ends.add(lastIndex)
            }
        }

        val nameStart
            get() = marker.find(text)?.range?.last?.plus(1) ?: 0

        fun wordAt(index: Int): LabelWord = words[ends.indexOfFirst { it >= index }]

        fun rightAt(index: Int): Int = wordAt(index).right

        // A separate 8 or 9 is often a blurred g. Never absorb a neighboring column.
        fun isGramSymbol(number: MatchResult, next: MatchResult): Boolean {
            if (number.groupValues[3].isNotEmpty() || (next.value != "8" && next.value != "9"))
                return false
            if (text.substring(number.range.last + 1, next.range.first).isNotBlank()) return false
            val before = wordAt(number.range.last)
            val after = wordAt(next.range.first)
            return before === after || after.left - before.right <= before.height
        }

        fun inferredDecimalSeparators(start: Int, matches: List<MatchResult>): List<Int> =
            splitDecimal
                .findAll(text, start)
                .mapNotNull { candidate ->
                    val whole = requireNotNull(candidate.groups[1])
                    val fractional = requireNotNull(candidate.groups[2])
                    if (fractional.value.length == 3 && whole.value != "0") return@mapNotNull null
                    val original =
                        matches.firstOrNull { it.groups[2]?.range == whole.range }
                            ?: return@mapNotNull null
                    if (original.groupValues[3].isNotEmpty()) return@mapNotNull null

                    val before = wordAt(whole.range.last)
                    val after = wordAt(fractional.range.first)
                    val digitWidth = (before.right - before.left).toDouble() / before.text.length
                    val gap = (after.left - before.right).toDouble()
                    // A split within one print cell is at most about one digit wide.
                    (whole.range.last + 1).takeIf {
                        before === after || (gap > digitWidth / 4 && gap <= digitWidth)
                    }
                }
                .toList()

        fun hasLowConfidence(range: IntRange): Boolean =
            words.indices.any { index ->
                val word = words[index]
                val confidence = word.confidence ?: return@any false
                val end = ends[index]
                val start = end - word.text.length + 1
                confidence < minimumConfidence && end >= range.first && start <= range.last
            }
    }
}
