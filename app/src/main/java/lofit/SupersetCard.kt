package lofit

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import java.util.Collections

/** Both editors stay attached, including running timers, while the selected round changes. */
internal class SupersetCard<T : ExercisePlan>(
    private val context: Context,
    private val ui: LofitViews,
    private val plans: MutableList<T>,
    private val pair: List<T>,
    private val exercise: (String) -> Exercise,
    private val save: () -> Unit,
    private val redraw: () -> Unit,
    private val selections: MutableMap<String, Int>,
    private val isRunning: (String) -> Boolean = { false },
    private val onSelection: () -> Unit = {},
) {
    private val rows = mutableListOf<Pair<Int, View>>()
    private val statuses = mutableListOf<TextView>()
    private val tabs = mutableListOf<MaterialButton>()
    private val scroll = HorizontalScrollView(context)
    private val key = pair.first().id
    private var selected =
        runningRound()
            ?: selections[key]?.takeIf { it in 0 until pair.roundCount && !pair.roundComplete(it) }
            ?: pair.nextRound()
            ?: (pair.roundCount - 1).coerceAtLeast(0)

    private fun runningRound() = pair.firstNotNullOfOrNull { item ->
        item.plannedSets.indexOfFirst { isRunning(it.id) }.takeIf { it >= 0 }
    }

    fun register(index: Int, row: View) {
        rows.add(index to row)
        row.isVisible = index == selected
    }

    fun logged(index: Int) {
        selected =
            if (pair.roundComplete(index)) runningRound() ?: pair.nextRound() ?: index else index
        selections[key] = selected
        refresh()
    }

    private fun refresh() {
        rows.forEach { (index, row) -> row.isVisible = index == selected }
        tabs.forEachIndexed { index, button ->
            val done = pair.roundComplete(index)
            val active = index == selected
            button.text =
                context.getString(
                    if (done) R.string.superset_round_done else R.string.superset_round,
                    index + 1,
                )
            button.isSelected = active
            button.backgroundTintList =
                ColorStateList.valueOf(
                    ui.color(
                        when {
                            active -> R.color.coral
                            done -> R.color.done_green
                            else -> R.color.charcoal_surface_high
                        }
                    )
                )
            button.setTextColor(ui.color(if (active) R.color.charcoal else R.color.cream))
            if (active)
                button.doOnLayout {
                    scroll.scrollTo(
                        (button.left - (scroll.width - button.width) / 2).coerceAtLeast(0),
                        0,
                    )
                }
        }
        var first = true
        statuses.forEachIndexed { index, status ->
            val item = pair[index]
            val set = item.plannedSets.getOrNull(selected)
            val text =
                when {
                    set == null -> "No set"
                    item !is WorkoutExercise -> ""
                    item.logged(set) -> "✓ Done"
                    first -> {
                        first = false
                        "Now"
                    }
                    else -> "Next"
                }
            status.text = text
            status.isVisible = text.isNotEmpty()
            status.setTextColor(ui.color(if (text == "Now") R.color.coral else R.color.sage))
        }
    }

    private fun menu(anchor: View) {
        PopupMenu(context, anchor, Gravity.END).apply {
            menu.add("Swap order").setOnMenuItemClickListener {
                Collections.swap(plans, plans.indexOf(pair.first()), plans.indexOf(pair.last()))
                save()
                redraw()
                true
            }
            if (
                pair.roundCount > 1 &&
                    pair.all { member ->
                        val set = member.plannedSets.getOrNull(selected)
                        set == null ||
                            (!isRunning(set.id) &&
                                (member !is WorkoutExercise || !member.logged(set)))
                    }
            ) {
                menu.add("Remove round").setOnMenuItemClickListener {
                    pair.forEach {
                        if (selected in it.plannedSets.indices) it.plannedSets.removeAt(selected)
                    }
                    save()
                    redraw()
                    true
                }
            }
            menu.add("Unlink exercises").setOnMenuItemClickListener {
                selections.remove(key)
                pair.forEach { it.superset = null }
                save()
                redraw()
                true
            }
            show()
        }
    }

    fun attach(cards: LinearLayout, reorder: ExerciseReorderController, editor: (T) -> View): View {
        val handle =
            ImageView(context).apply {
                setImageResource(R.drawable.ic_drag_handle)
                imageTintList = ColorStateList.valueOf(ui.color(R.color.cream))
                contentDescription = "Reorder superset"
                scaleType = ImageView.ScaleType.CENTER
                isFocusable = true
            }
        val card =
            ui.card(horizontalPadding = 0) {
                addView(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            ui.titleText("Superset").apply {
                                setCompoundDrawablesWithIntrinsicBounds(
                                    R.drawable.ic_superset,
                                    0,
                                    0,
                                    0,
                                )
                                compoundDrawablePadding = ui.dp(8)
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                        )
                        addView(handle, ui.dp(48), ui.dp(48))
                        addView(
                            ui.smallButton("⋮") {}
                                .apply {
                                    textSize = 20f
                                    contentDescription = "Superset options"
                                    setOnClickListener { menu(it) }
                                },
                            ui.dp(48),
                            ui.dp(48),
                        )
                    },
                    ui.insetCardLayoutParams(),
                )
                val strip = LinearLayout(context)
                repeat(pair.roundCount) { index ->
                    val label = context.getString(R.string.superset_round, index + 1)
                    val tab =
                        ui.smallButton(label) {
                                clearFocus()
                                selected = index
                                selections[key] = index
                                refresh()
                                onSelection()
                            }
                            .apply { contentDescription = label }
                    tabs.add(tab)
                    strip.addView(
                        tab,
                        LinearLayout.LayoutParams(ui.dp(102), ui.dp(46)).apply {
                            marginEnd = ui.dp(6)
                        },
                    )
                }
                scroll.addView(strip)
                addView(
                    scroll,
                    ui.insetCardLayoutParams().apply {
                        topMargin = ui.dp(10)
                        bottomMargin = ui.dp(8)
                    },
                )
                pair.forEachIndexed { index, item ->
                    val movement = exercise(item.exerciseId)
                    addView(
                        LinearLayout(context).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            addView(
                                ui.accentText(if (index == 0) "A" else "B").apply {
                                    gravity = Gravity.CENTER
                                    setPadding(0, 0, 0, 0)
                                    background = ui.roundedBackground(R.color.charcoal_surface_high)
                                },
                                LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)).apply {
                                    marginEnd = ui.dp(9)
                                },
                            )
                            addView(
                                ui.exerciseHeading(
                                    movement,
                                    large = false,
                                    showMuscle = false,
                                    tag = item.tag,
                                ),
                                LinearLayout.LayoutParams(
                                    0,
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    1f,
                                ),
                            )
                            val status = ui.metaText("")
                            statuses.add(status)
                            addView(status)
                        },
                        ui.insetCardLayoutParams(),
                    )
                    addView(editor(item))
                }
                addView(
                    ui.restInput(
                        requireNotNull(pair.first().superset).restSeconds,
                        "Rest after round",
                    ) { seconds ->
                        pair.forEach { it.superset = it.superset?.copy(restSeconds = seconds) }
                        save()
                    },
                    ui.insetCardLayoutParams(),
                )
                addView(
                    ui.actionButton("Add round", secondary = true) {
                        val count = pair.roundCount + 1
                        pair.forEach { it.extendRounds(count, exercise(it.exerciseId)) }
                        selections[key] = count - 1
                        save()
                        redraw()
                    },
                    ui.insetCardLayoutParams(),
                )
            }
        card.tag = pair.first().id
        cards.addView(card)
        reorder.bind(handle, card)
        refresh()
        return card
    }
}
