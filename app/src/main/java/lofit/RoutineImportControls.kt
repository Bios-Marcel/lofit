package lofit

import android.content.Context
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import androidx.appcompat.widget.PopupMenu
import com.google.android.material.button.MaterialButton

/** Import choices embedded in the regular routine editor. */
internal class RoutineImportControls(
    private val context: Context,
    private val ui: LofitViews,
    private val sets: PlannedSetViews,
    private val draft: RoutineImport,
    private val redraw: () -> Unit,
) {
    fun addDestination(body: LinearLayout, routines: List<Routine>) {
        if (routines.isEmpty()) return
        val mode = ui.choiceGroup(listOf("Create new", "Merge"), if (draft.merging) 1 else 0)
        mode.setOnCheckedChangeListener { _, _ ->
            draft.merging = ui.selectedChoice(mode) == 1
            redraw()
        }
        body.addView(mode)
        if (!draft.merging) return
        val choices = routines.sortedByDescending { it.name == draft.incoming.name }
        val byName = choices.groupBy { it.name }
        fun label(routine: Routine): String {
            val copies = byName.getValue(routine.name)
            if (copies.size == 1) return routine.name
            val count = routine.exercises.size
            val size = if (count == 1) "1 exercise" else "$count exercises"
            return "${routine.name} (#${copies.indexOf(routine) + 1}) · $size"
        }
        val picker =
            ui.actionButton(draft.target?.let(::label) ?: "Choose routine", secondary = true) {}
                .apply {
                    setIconResource(R.drawable.ic_arrow_drop_down)
                    iconGravity = MaterialButton.ICON_GRAVITY_TEXT_END
                    iconTint = textColors
                    setOnClickListener {
                        PopupMenu(context, this).apply {
                            choices.forEach { routine ->
                                menu.add(label(routine)).setOnMenuItemClickListener {
                                    draft.select(routine)
                                    redraw()
                                    true
                                }
                            }
                            show()
                        }
                    }
                }
        body.addView(
            picker,
            LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                .apply {
                    topMargin = ui.dp(8)
                    bottomMargin = ui.dp(12)
                },
        )
    }

    fun changeFor(item: RoutineExercise) =
        if (draft.merging) draft.rows.firstOrNull { it.item === item && it.change != null }
        else null

    fun addInclusion(body: LinearLayout, row: RoutineImport.Row, movement: Exercise) {
        body.addView(
            CheckBox(context).apply {
                text = "${row.change?.label} ${movement.name}"
                setTextColor(ui.color(R.color.cream))
                buttonTintList = ui.toggleTint()
                minHeight = ui.dp(48)
                isChecked = row.accepted
                setOnCheckedChangeListener { _, checked ->
                    draft.choose(row, checked)
                    redraw()
                }
            },
            ui.insetCardLayoutParams(),
        )
    }

    /** The selected variant uses the normal editable fields at this position. */
    fun addVariant(
        body: LinearLayout,
        row: RoutineImport.Row,
        movement: Exercise,
        imported: Boolean,
    ) {
        val item = requireNotNull(if (imported) row.imported else row.saved)
        val label = if (imported) "Imported" else "Saved"
        val selected = row.accepted == imported
        body.addView(
            RadioButton(context).apply {
                text = label
                contentDescription = "$label ${movement.name}"
                setTextColor(ui.color(if (selected) R.color.cream else R.color.sage))
                buttonTintList = ui.toggleTint()
                minHeight = ui.dp(48)
                isChecked = selected
                setOnClickListener {
                    if (!selected) {
                        draft.choose(row, imported)
                        redraw()
                    }
                }
            },
            ui.insetCardLayoutParams(),
        )
        val settings = buildList {
            if (item.pauseEverySecondSet) add("Rest every second set")
            if (item.manualMeasurement) add("Manual measurement")
            item.progressionOverride?.let {
                add(
                    "Progression · ${progressionSummary(it.kind, it.rule)} · ${it.sessions} sessions"
                )
            }
            item.superset?.let { group ->
                val partner =
                    draft.rows
                        .mapNotNull { if (imported) it.imported else it.saved }
                        .firstOrNull { it.id != item.id && it.superset == group }
                partner?.let {
                    add(
                        "Superset with ${draft.catalog.getValue(it.exerciseId).name} · ${formatRestTime(group.restSeconds, true)} rest"
                    )
                }
            }
            if (!selected && item.note.isNotBlank()) add(item.note)
        }
        if (settings.isNotEmpty())
            body.addView(ui.metaText(settings.joinToString("\n")), ui.insetCardLayoutParams())
        if (selected) return
        body.addView(sets.plannedSetHeader(movement))
        item.plannedSets.forEachIndexed { index, set ->
            body.addView(sets.plannedSetEditor(movement, set, index, readOnly = true))
        }
        item.restSecondsOverride?.let {
            body.addView(
                ui.metaText("${formatRestTime(it, true)} rest"),
                ui.insetCardLayoutParams(),
            )
        }
    }
}
