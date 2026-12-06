package lofit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region as HitRegion
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.PathParser
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONObject

enum class MuscleMapSide {
    FRONT,
    BACK,
}

/** Native, scalable anatomy. Artwork attribution: assets/MUSCLE_MAP_NOTICE.txt. */
class MuscleMapView
private constructor(
    context: Context,
    private val side: MuscleMapSide,
    val biologicalGender: BiologicalGender,
) : View(context) {
    constructor(
        context: Context,
        side: MuscleMapSide,
        workload: MuscleWorkload,
        biologicalGender: BiologicalGender = BiologicalGender.MALE,
    ) : this(context, side, biologicalGender) {
        bind(workload)
    }

    internal constructor(
        context: Context,
        side: MuscleMapSide,
        gender: BiologicalGender,
        available: Set<String>,
        onSelect: (List<String>) -> Unit,
    ) : this(context, side, gender) {
        selection = Selection(available, onSelect)
        isClickable = true
        // The checkboxes expose the same choices individually to assistive technology.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val anatomy = anatomy(context, side, biologicalGender)
    private val viewport = anatomy.viewport
    private val surface = ContextCompat.getColor(context, R.color.charcoal_light)
    private val sage = ContextCompat.getColor(context, R.color.sage)
    private val coral = ContextCompat.getColor(context, R.color.coral)
    private val cream = ContextCompat.getColor(context, R.color.cream)
    private val bodyPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.blendARGB(surface, sage, 0.10f)
        }
    private val outlinePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.blendARGB(surface, sage, 0.45f)
            strokeWidth = 2f
            style = Paint.Style.STROKE
        }
    private val separationPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = surface
            strokeWidth = 1.4f
            strokeJoin = Paint.Join.ROUND
            style = Paint.Style.STROKE
        }
    // Geometry is shared; shading is rebound when a history map is reused.
    private var muscles = emptyList<ShadedPath>()
    private var selection: Selection? = null

    init {
        contentDescription =
            if (side == MuscleMapSide.FRONT) "Front muscle map" else "Back muscle map"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun bind(workload: MuscleWorkload) {
        muscles =
            anatomy.regions.flatMap { region ->
                val saturation = workload.saturationFor(groupsFor(region.name, side))
                val inactive = ColorUtils.blendARGB(surface, sage, 0.48f)
                val base = ColorUtils.blendARGB(inactive, coral, saturation)
                val light =
                    ColorUtils.blendARGB(
                        ColorUtils.blendARGB(inactive, sage, 0.20f),
                        ColorUtils.blendARGB(coral, cream, 0.20f),
                        saturation,
                    )
                val shadow = ColorUtils.blendARGB(base, surface, 0.28f)
                region.paths.map { path ->
                    val bounds = RectF().also { path.computeBounds(it, true) }
                    ShadedPath(
                        path,
                        Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            shader =
                                LinearGradient(
                                    bounds.left,
                                    bounds.top,
                                    bounds.right,
                                    bounds.bottom,
                                    intArrayOf(shadow, light, base, shadow),
                                    floatArrayOf(0f, 0.35f, 0.7f, 1f),
                                    Shader.TileMode.CLAMP,
                                )
                        },
                    )
                }
            }

        val visibleGroups = anatomy.regions.flatMap { groupsFor(it.name, side) }.toSet()
        val highlighted =
            visibleGroups.sorted().mapNotNull { group ->
                val saturation = workload.saturationFor(setOf(group))
                if (saturation > 0f) "$group ${(saturation * 100).roundToInt()}%" else null
            }
        stateDescription =
            "${biologicalGender.label}. " +
                (highlighted.takeIf { it.isNotEmpty() }?.joinToString(", ")
                    ?: "No highlighted muscles")
        invalidate()
    }

    internal fun bindSelection(selected: Set<String>) {
        checkNotNull(selection).selected = selected.toSet()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(dp(148), widthMeasureSpec),
            resolveSize(dp(264), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = mapScale()
        if (scale <= 0f) return
        canvas.save()
        canvas.translate(mapLeft(scale), mapTop(scale))
        canvas.scale(scale, scale)
        canvas.translate(-viewport.left, -viewport.top)
        canvas.drawPath(anatomy.outline, bodyPaint)
        canvas.drawPath(anatomy.outline, outlinePaint)
        val activeSelection = selection
        if (activeSelection == null) {
            muscles.forEach { muscle -> drawMuscle(canvas, muscle.path, muscle.paint) }
        } else {
            activeSelection.draw(canvas)
        }
        canvas.restore()
    }

    private fun drawMuscle(canvas: Canvas, path: Path, paint: Paint) {
        canvas.drawPath(path, paint)
        canvas.drawPath(path, separationPaint)
    }

    private fun mapScale() =
        min(
            (width - paddingLeft - paddingRight) / viewport.width(),
            (height - paddingTop - paddingBottom) / viewport.height(),
        )

    private fun mapLeft(scale: Float) =
        paddingLeft + (width - paddingLeft - paddingRight - viewport.width() * scale) / 2f

    private fun mapTop(scale: Float) =
        paddingTop + (height - paddingTop - paddingBottom - viewport.height() * scale) / 2f

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val picker = selection ?: return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                picker.pressed =
                    picker.targetAt(event.x, event.y)?.takeIf { it.groups.isNotEmpty() }
                return picker.pressed != null
            }
            MotionEvent.ACTION_UP -> {
                val target = picker.pressed
                picker.pressed = null
                if (target != null && target === picker.targetAt(event.x, event.y)) {
                    performClick()
                    picker.onSelect(target.groups)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                picker.pressed = null
                return true
            }
        }
        return picker.pressed != null
    }

    override fun performClick(): Boolean = super.performClick() || selection != null

    private data class SelectionTarget(
        val paths: List<Path>,
        val groups: List<String>,
        val area: HitRegion,
    )

    private inner class Selection(available: Set<String>, val onSelect: (List<String>) -> Unit) {
        private val unavailablePaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.blendARGB(surface, Color.GRAY, 0.6f)
            }
        private val availablePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = sage }
        private val selectedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = coral }
        private val targets: List<SelectionTarget>
        var selected = emptySet<String>()
        var pressed: SelectionTarget? = null

        init {
            val clip =
                HitRegion(
                    viewport.left.toInt(),
                    viewport.top.toInt(),
                    viewport.right.toInt(),
                    viewport.bottom.toInt(),
                )
            targets =
                anatomy.regions.map { region ->
                    val area = HitRegion()
                    val pathArea = HitRegion()
                    region.paths.forEach { path ->
                        pathArea.setPath(path, clip)
                        area.op(pathArea, HitRegion.Op.UNION)
                    }
                    // Give abs their own tap target when available. Core is also mapped to the
                    // obliques and lower back.
                    val groups =
                        if (region.name == "abs" && "Abdominals" in available) listOf("Abdominals")
                        else groupsFor(region.name, side).filter { it in available }.sorted()
                    SelectionTarget(
                        region.paths,
                        groups,
                        area,
                    )
                }
        }

        fun draw(canvas: Canvas) {
            targets.forEach { target ->
                val paint =
                    when {
                        target.groups.isEmpty() -> unavailablePaint
                        target.groups.any { it in selected } -> selectedPaint
                        else -> availablePaint
                    }
                target.paths.forEach { drawMuscle(canvas, it, paint) }
            }
        }

        fun targetAt(x: Float, y: Float): SelectionTarget? {
            val scale = mapScale()
            if (scale <= 0f) return null
            val modelX = floor((x - mapLeft(scale)) / scale + viewport.left).toInt()
            val modelY = floor((y - mapTop(scale)) / scale + viewport.top).toInt()
            return targets.lastOrNull { it.area.contains(modelX, modelY) }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    internal data class Region(val name: String, val paths: List<Path>)

    internal data class Anatomy(val viewport: RectF, val outline: Path, val regions: List<Region>)

    private data class ShadedPath(val path: Path, val paint: Paint)

    internal companion object {
        private val cache = mutableMapOf<Pair<BiologicalGender, MuscleMapSide>, Anatomy>()

        @Synchronized
        fun anatomy(context: Context, side: MuscleMapSide, gender: BiologicalGender): Anatomy =
            cache.getOrPut(gender to side) {
                val resource =
                    when (gender) {
                        BiologicalGender.MALE ->
                            if (side == MuscleMapSide.FRONT) R.raw.muscle_map_front
                            else R.raw.muscle_map_back
                        BiologicalGender.FEMALE ->
                            if (side == MuscleMapSide.FRONT) R.raw.muscle_map_female_front
                            else R.raw.muscle_map_female_back
                    }
                val json =
                    context.resources.openRawResource(resource).bufferedReader().use {
                        JSONObject(it.readText())
                    }
                val viewport = json.getJSONArray("viewport")
                val x = viewport.getDouble(0).toFloat()
                val y = viewport.getDouble(1).toFloat()
                val regions = json.getJSONArray("regions")
                Anatomy(
                    RectF(
                        x,
                        y,
                        x + viewport.getDouble(2).toFloat(),
                        y + viewport.getDouble(3).toFloat(),
                    ),
                    requireNotNull(PathParser.createPathFromPathData(json.getString("outline"))),
                    List(regions.length()) { index ->
                        val region = regions.getJSONObject(index)
                        val paths = region.getJSONArray("paths")
                        Region(
                            region.getString("name"),
                            List(paths.length()) { pathIndex ->
                                requireNotNull(
                                    PathParser.createPathFromPathData(paths.getString(pathIndex))
                                )
                            },
                        )
                    },
                )
            }

        fun groupsFor(region: String, side: MuscleMapSide): Set<String> =
            when (region) {
                "chest" -> setOf("Chest", "Upper chest")
                "abs" -> setOf("Abdominals", "Core")
                "obliques" -> setOf("Obliques", "Core", "Serratus anterior")
                "biceps" -> setOf("Biceps", "Brachialis")
                "triceps" -> setOf("Triceps")
                "neck" -> setOf("Neck")
                "trapezius" -> setOf("Traps", "Upper back", "Back")
                "deltoids" ->
                    setOf(
                        "Shoulders",
                        "Lateral deltoids",
                        "Rotator cuff",
                        if (side == MuscleMapSide.FRONT) "Front deltoids" else "Rear deltoids",
                    )
                "upper-back" -> setOf("Back", "Upper back", "Middle back", "Lats", "Rhomboids")
                "lower-back" ->
                    setOf("Back", "Lower back", "Erector spinae", "Core", "Posterior chain")
                "forearm" -> setOf("Forearms", "Brachioradialis", "Grip")
                "hands" -> setOf("Grip")
                "gluteal" -> setOf("Glutes", "Abductors", "Posterior chain")
                "adductors" ->
                    if (side == MuscleMapSide.FRONT) setOf("Adductors", "Hip flexors")
                    else setOf("Adductors")
                "quadriceps" -> setOf("Quadriceps")
                "hamstring" -> setOf("Hamstrings", "Posterior chain")
                "tibialis" -> setOf("Tibialis anterior")
                "calves" -> setOf("Calves", "Gastrocnemius", "Soleus", "Posterior chain")
                "feet" -> setOf("Feet")
                else -> emptySet()
            }
    }
}
