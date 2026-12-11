package lofit

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs
import kotlin.math.roundToInt

internal object NutritionLabelScanner {
    // ML Kit and image preparation run on the caller's worker thread.
    fun scan(bitmap: Bitmap): NutritionLabel {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            fun read(image: Bitmap): NutritionLabel =
                parse(Tasks.await(recognizer.process(InputImage.fromBitmap(image, 0))), image)

            val original = read(bitmap)
            val readings = mutableListOf(original)
            fun retry(prepare: () -> Bitmap) {
                val result = runCatching {
                    val image = prepare()
                    try {
                        read(image)
                    } finally {
                        if (image !== bitmap) image.recycle()
                    }
                }
                    .getOrNull()
                if (result != null) readings.add(result)
            }

            retry { enhance(bitmap, highContrast = false) }
            if (readings.last().amounts != original.amounts || needsRetry(merge(readings))) {
                // Compact type often merges the last digit with g or a vertical table line.
                retry { widen(bitmap) }
            }
            var best = merge(readings)
            if (needsRetry(best)) {
                retry { enhance(bitmap, highContrast = true) }
                best = merge(readings)
            }
            if (
                FoodMetric.PROTEIN !in best.amounts ||
                    FoodMetric.CARBS !in best.amounts ||
                    (FoodMetric.SALT !in best.amounts && FoodMetric.SALT !in best.limits)
            ) {
                retry { enhance(bitmap, highContrast = false, sharpen = true) }
                best = merge(readings)
            }
            return discardImpossibleValues(best)
        } finally {
            recognizer.close()
        }
    }

    private fun needsRetry(label: NutritionLabel): Boolean =
        label.basisUnconfirmed ||
            !commonFields.all { it in label.amounts || it in label.limits } ||
            label.weakReadings.isNotEmpty() ||
            label.lowConfidenceReadings.isNotEmpty() ||
            label.sugarExceedsCarbs() ||
            label.amounts[FoodMetric.SALT]?.let { it > 0.0 && it % 1.0 == 0.0 } == true ||
            label.energyGap() > 1.0

    internal fun merge(readings: List<NutritionLabel>): NutritionLabel {
        val nonEmpty = readings.filter { it.amounts.isNotEmpty() || it.limits.isNotEmpty() }
        // Never fill gaps in a confirmed per-100 column with possible serving values.
        val labels = nonEmpty.filterNot { it.basisUnconfirmed }.ifEmpty { nonEmpty }
        if (labels.isEmpty()) return NutritionLabel(emptyMap())

        val amounts = mutableMapOf<FoodMetric, Double>()
        val weak = mutableSetOf<FoodMetric>()
        val uncertain = mutableSetOf<FoodMetric>()
        val decimals = mutableMapOf<FoodMetric, Double>()
        val ordered = labels.sortedBy { it.energyGap() > 1.0 }
        // Resolve protein first so a shifted salt row cannot reuse its printed value.
        var proteinSource: NutritionLabel? = null
        val metrics =
            ordered.flatMap { it.amounts.keys }.distinct().sortedBy { it == FoodMetric.SALT }
        for (metric in metrics) {
            val candidates = ordered.filter {
                metric in it.amounts &&
                    (metric != FoodMetric.SALT || !it.reusesProtein(proteinSource))
            }
            if (candidates.isEmpty()) continue
            val withUnits =
                candidates.filterNot { metric in it.weakReadings }.ifEmpty { candidates }
            val reliable =
                withUnits.filterNot { metric in it.lowConfidenceReadings }.ifEmpty { withUnits }
            // LEGACY: Preserve a printed decimal if an equally reliable pass lost its separator.
            val plausible = reliable.filterNot { whole ->
                reliable.any { retainsDecimal(it, whole, metric) }
            }
            val votes = plausible.groupBy { it.amounts.getValue(metric) }
            val winner = votes.maxBy { it.value.size }
            val chosen = winner.value.first()
            if (metric == FoodMetric.PROTEIN) proteinSource = chosen
            amounts[metric] = winner.key
            if (metric in chosen.weakReadings) weak.add(metric)
            if (
                metric in chosen.lowConfidenceReadings ||
                    votes.any { (value, group) ->
                        value != winner.key && group.size == winner.value.size
                    }
            )
                uncertain.add(metric)
            chosen.valuesWithoutDecimal[metric]?.let { decimals[metric] = it }
        }
        val limits =
            ordered
                .flatMap { it.limits.keys }
                .distinct()
                .associateWith { metric ->
                    val candidates = ordered.filter { metric in it.limits }
                    val withUnits = candidates.filterNot { metric in it.weakReadings }
                    withUnits
                        .ifEmpty { candidates }
                        .groupingBy { it.limits.getValue(metric) }
                        .eachCount()
                        .maxBy { it.value }
                        .key
                }
        // A missing inequality sign in another pass must not turn a bound into an exact value.
        val bounded = limits.keys
        val label =
            NutritionLabel(
                amounts - bounded,
                labels.first().basisUnconfirmed,
                weak - bounded,
                uncertain - bounded,
                decimals - bounded,
                limits,
            )
        val rows = labels.mapNotNull { it.afterFiber }.distinct().singleOrNull() ?: return label
        val salt = label.amounts[FoodMetric.SALT]
        val protein = label.amounts[FoodMetric.PROTEIN]
        if (protein != null) {
            // Another pass can resolve the protein name while this pass reads the limit below.
            return if (protein == rows.grams && salt == null && FoodMetric.SALT !in label.limits)
                label.copy(limits = label.limits + (FoodMetric.SALT to rows.limit))
            else label
        }
        if (salt != null && salt != rows.grams) return label
        // Do not assign a displaced salt label to the protein row. Require the printed
        // calories and all other macros to corroborate the candidate, then flag it for review.
        val proposed =
            label.copy(
                amounts = label.amounts - FoodMetric.SALT + (FoodMetric.PROTEIN to rows.grams),
                weakReadings = label.weakReadings - FoodMetric.SALT,
                lowConfidenceReadings =
                    label.lowConfidenceReadings - FoodMetric.SALT + FoodMetric.PROTEIN,
                valuesWithoutDecimal = label.valuesWithoutDecimal - FoodMetric.SALT,
                limits = label.limits + (FoodMetric.SALT to rows.limit),
            )
        return if (proposed.energyGap() <= 1.0) proposed else label.without(setOf(FoodMetric.SALT))
    }

    private fun NutritionLabel.reusesProtein(proteinSource: NutritionLabel?): Boolean {
        val protein = proteinSource?.amounts?.get(FoodMetric.PROTEIN) ?: return false
        val proteinRow = proteinSource.sourceRows[FoodMetric.PROTEIN]
        val saltRow = sourceRows[FoodMetric.SALT]
        if (proteinRow != null && saltRow != null) return proteinRow.overlaps(saltRow)
        // Without coordinates, require a pass that saw both rows before accepting a duplicate.
        return protein > 0 && amounts[FoodMetric.SALT] == protein && FoodMetric.PROTEIN !in amounts
    }

    private fun retainsDecimal(
        decimal: NutritionLabel,
        whole: NutritionLabel,
        metric: FoodMetric,
    ): Boolean {
        val withoutDecimal = decimal.valuesWithoutDecimal[metric] ?: return false
        return metric !in whole.valuesWithoutDecimal && withoutDecimal == whole.amounts[metric]
    }

    private fun discardImpossibleValues(label: NutritionLabel): NutritionLabel {
        val amounts = label.amounts
        val invalid = mutableSetOf<FoodMetric>()
        if (label.sugarExceedsCarbs()) invalid.add(FoodMetric.SUGAR)

        val kcal = amounts[FoodMetric.CALORIES]
        if (kcal != null) {
            // A lost comma can make one nutrient exceed the entire label's energy on its own.
            val limit = kcal + maxOf(12.0, kcal * 0.2)
            for (metric in listOf(FoodMetric.FAT, FoodMetric.PROTEIN)) {
                if ((amounts[metric] ?: 0.0) * metric.kcalPerGram > limit) invalid.add(metric)
            }
        }
        return label.without(invalid)
    }

    private fun NutritionLabel.without(invalid: Set<FoodMetric>) =
        copy(
            amounts = amounts - invalid,
            weakReadings = weakReadings - invalid,
            lowConfidenceReadings = lowConfidenceReadings - invalid,
            valuesWithoutDecimal = valuesWithoutDecimal - invalid,
        )

    private fun NutritionLabel.sugarExceedsCarbs(): Boolean {
        val sugar = amounts[FoodMetric.SUGAR] ?: return false
        val carbs = amounts[FoodMetric.CARBS] ?: return false
        return sugar > carbs
    }

    private fun NutritionLabel.energyGap(): Double {
        val energy = FoodMetric.CALORIES
        val scanned = amounts[energy] ?: return Double.POSITIVE_INFINITY
        val macros =
            FoodMetric.energySources.associateWith { metric ->
                amounts[metric]
                    ?: if (metric == FoodMetric.FIBER) 0.0 else return Double.POSITIVE_INFINITY
            }
        return abs(scanned - energy.valueIn(macros))
    }

    private val commonFields =
        setOf(
            FoodMetric.CALORIES,
            FoodMetric.FAT,
            FoodMetric.CARBS,
            FoodMetric.SUGAR,
            FoodMetric.PROTEIN,
            FoodMetric.SALT,
        )

    private fun Bitmap.strokeRows(bounds: Rect): IntRange? {
        val box = Rect(bounds)
        if (!box.intersect(0, 0, width, height) || box.width() < 4 || box.height() < 10) return null
        val pixels = IntArray(box.width() * box.height())
        getPixels(pixels, 0, box.width(), box.left, box.top, box.width(), box.height())
        return NutritionLabelImage.strokeRows(pixels, box.width())
    }

    private fun looksLikeGram(element: Text.Element, image: Bitmap, units: List<Rect>): Boolean {
        val text = element.text
        if (text.length < 2 || !text.endsWith('9') || !text[text.lastIndex - 1].isDigit())
            return false
        val symbols = element.symbols
        if (symbols.size != text.length) return false
        val previous = symbols[symbols.lastIndex - 1].boundingBox ?: return false
        val last = symbols.last().boundingBox ?: return false
        // Table lines can obscure the descender. Check for a gap followed by a character
        // in the same position as the gram symbols of two other rows.
        val gap = last.left - previous.right
        if (
            gap >= previous.width() * 0.18 &&
                units.count {
                    abs(it.right - last.right) <= last.height() * 0.32 &&
                        abs(it.centerY() - last.centerY()) > last.height() * 0.75
                } >= 2
        )
            return true
        val digit = image.strokeRows(previous) ?: return false
        val suffix = image.strokeRows(last) ?: return false
        return NutritionLabelImage.isLowercaseGram(digit, suffix)
    }

    private fun parse(text: Text, image: Bitmap): NutritionLabel {
        val lines = text.textBlocks.flatMap { it.lines }
        val slopes =
            lines
                .mapNotNull { line ->
                    val corners = line.cornerPoints ?: return@mapNotNull null
                    if (corners.size < 2 || line.text.length < 4) return@mapNotNull null
                    val dx = corners[1].x - corners[0].x
                    val dy = corners[1].y - corners[0].y
                    if (dx <= 0 || abs(dy) > dx * 0.5) null else dy.toDouble() / dx
                }
                .sorted()
        val slope = slopes.getOrNull(slopes.size / 2) ?: 0.0
        val units = lines.flatMap { line ->
            line.elements.mapNotNull { element ->
                val token = element.text
                element.boundingBox?.takeIf {
                    token == "g" ||
                        (token.endsWith('g') &&
                            token.getOrNull(token.lastIndex - 1)?.isDigit() == true)
                }
            }
        }
        val words = lines.flatMap { line ->
            line.elements.mapNotNull { element ->
                element.boundingBox?.let {
                    LabelWord(
                        element.text,
                        it.left,
                        it.top,
                        it.right,
                        it.bottom,
                        element.confidence.takeIf { confidence -> confidence in 0f..1f },
                        looksLikeGram(element, image, units),
                    )
                }
            }
        }
        return NutritionLabelParser.parse(words, slope, image.height)
    }

    private fun widen(source: Bitmap): Bitmap {
        val scale = minOf(3.0, 2100.0 / maxOf(source.width.toDouble(), source.height / 1.35))
        val width = (source.width * scale).roundToInt().coerceAtLeast(1)
        val height = (source.height * scale / 1.35).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, width, height, true)
    }

    private fun enhance(source: Bitmap, highContrast: Boolean, sharpen: Boolean = false): Bitmap {
        val longSide = maxOf(source.width, source.height)
        val target =
            when {
                sharpen -> 1600
                highContrast -> 2100
                else -> 2048
            }
        val factor = (target.toDouble() / longSide).coerceAtMost(3.0)
        val width = (source.width * factor).roundToInt().coerceAtLeast(1)

        val stretch =
            when {
                sharpen -> 1.28
                highContrast -> 2.0
                else -> 1.0
            }
        val height = (source.height * factor / stretch).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(source, width, height, true)
        val pixels = IntArray(width * height)
        scaled.getPixels(pixels, 0, width, 0, 0, width, height)
        if (scaled !== source) scaled.recycle()
        if (sharpen) NutritionLabelImage.sharpen(pixels, width)
        else NutritionLabelImage.enhance(pixels, width, highContrast)

        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}
