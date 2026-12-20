package lofit

import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout

/** Suggestions change only the editable goals. A hold's measured time stays independent. */
internal class ProgressionView(
    context: Context,
    ui: LofitViews,
    data: AppData,
    private val item: WorkoutExercise,
    private val exercise: Exercise,
    private val onApplied: (List<PlannedSet>) -> Unit,
) : LinearLayout(context) {
    private val progression = ExerciseProgression(data, exercise, item, System.currentTimeMillis())
    private val timed = exercise.type.tracksDuration
    private val title = ui.accentText("")
    private val detail = ui.metaText("")
    private val action = ui.actionButton("Apply") { applyOrUndo() }
    private val original = currentTargets()
    private var applied = false

    init {
        gravity = Gravity.CENTER_VERTICAL
        val labels =
            LinearLayout(context).apply {
                orientation = VERTICAL
                addView(title)
                addView(detail)
            }
        addView(labels, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(
            action,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply {
                    marginStart = ui.dp(8)
                },
        )
    }

    private fun currentTargets() =
        item.workingSets().map {
            SetTarget(
                if (timed) it.holdSeconds else it.reps,
                if (exercise.weighted) it.weightKg else 0.0,
            )
        }

    private fun describe(sets: List<SetTarget>): String {
        fun amount(target: SetTarget) =
            if (timed) formatExerciseTime(target.amount, true) else target.amount.toString()
        if (!exercise.weighted) {
            return sets.joinToString("/") { amount(it) } + if (timed) "" else " reps"
        }
        return buildString {
            sets.forEachIndexed { index, target ->
                if (sets.getOrNull(index - 1)?.weightKg == target.weightKg) append("/")
                else {
                    if (index > 0) append(" · ")
                    append("${formatWeight(target.weightKg)} kg × ")
                }
                append(amount(target))
            }
        }
    }

    fun refresh() {
        val wasHidden = visibility == GONE
        visibility = if (showAdvice()) VISIBLE else GONE
        if (wasHidden && visibility == VISIBLE && isAttachedToWindow) {
            alpha = 0f
            animate().alpha(1f).setDuration(180).start()
        }
    }

    private fun showAdvice(): Boolean {
        if (!progression.matches(item)) return false
        val sets = item.workingSets()
        if (sets.isEmpty()) return false
        val started = item.sets.any { it.type != SetType.WARMUP }
        val advice = if (started) progression.nextAfter(item) else progression.advice
        when (advice) {
            null -> return false
            is ProgressionAdvice.Deload -> {
                val muscle = exercise.primaryMuscle
                val multiple = MuscleGroups.names(muscle).size > 1
                val subject =
                    when {
                        muscle.isBlank() -> "this exercise"
                        multiple -> "these muscle groups"
                        else -> "this muscle group"
                    }
                val possessive = if (multiple) "their" else "its"
                val whenToRest = if (started) "next time" else "today"
                title.text = "Deload · ${muscle.ifBlank { exercise.name }}"
                detail.text =
                    "${advice.reason}. Skip $subject $whenToRest or cut $possessive sets by two thirds."
                action.visibility = GONE
                detail.visibility = VISIBLE
            }
            is ProgressionAdvice.Increase -> {
                if (started) {
                    title.text = "Next time · ${describe(advice.targets)}"
                    action.visibility = GONE
                    detail.visibility = GONE
                } else {
                    if (sets.any { it.actualHoldSeconds != null }) return false
                    val expected = if (applied) advice.targets else original
                    if (currentTargets() != expected || original == advice.targets) return false
                    title.text = (if (applied) "Applied · " else "Try ") + describe(advice.targets)
                    detail.text = "Last time · ${describe(checkNotNull(progression.last))}"
                    detail.visibility = VISIBLE
                    action.text = if (applied) "Undo" else "Apply"
                    action.visibility = VISIBLE
                }
            }
        }
        return true
    }

    private fun applyOrUndo() {
        val advice = progression.advice as? ProgressionAdvice.Increase ?: return
        refresh()
        if (visibility != VISIBLE || action.visibility != VISIBLE) return
        val sets = item.workingSets()
        val targets = if (applied) original else advice.targets
        sets.forEachIndexed { index, set ->
            val target = targets[index]
            if (exercise.weighted) set.weightKg = target.weightKg
            if (timed) set.holdSeconds = target.amount else set.reps = target.amount
        }
        applied = !applied
        onApplied(sets)
        refresh()
    }
}
