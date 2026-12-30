package lofit

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView

/** Selection belongs to the picker across searches and recycling. Replacement has no checkboxes. */
internal class ExercisePickerAdapter(
    private val ui: LofitViews,
    private val selectedIds: MutableSet<Long>?,
    private val onSelectionChanged: () -> Unit,
    private val actionLabel: (Exercise) -> String,
    private val onPick: (Exercise) -> Unit,
) : RecyclerView.Adapter<ExercisePickerAdapter.Row>() {
    class Row(card: View, val bind: (Exercise) -> Unit) : RecyclerView.ViewHolder(card)

    private var results = emptyList<Exercise>()

    init {
        setHasStableIds(true)
    }

    fun submit(matches: List<Exercise>) {
        if (matches == results) return
        results = matches
        notifyDataSetChanged()
    }

    override fun getItemCount() = results.size

    override fun getItemId(position: Int) = results[position].id

    override fun onBindViewHolder(holder: Row, position: Int) = holder.bind(results[position])

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Row {
        val heading = FrameLayout(parent.context)
        val tracking = ui.metaText("")
        val secondary = ui.metaText("")
        val select = selectedIds?.let { ui.largeCheckBox() }
        var bound: Exercise? = null
        val action = ui.actionButton("") { bound?.let(onPick) }
        val card = ui.card {
            addView(heading)
            addView(tracking)
            addView(secondary)
            addView(
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, ui.dp(8), 0, 0)
                    if (select != null)
                        addView(
                            select,
                            LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)).apply {
                                marginEnd = ui.dp(12)
                            },
                        )
                    addView(
                        action,
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                    )
                }
            )
        }
        return Row(card) { exercise ->
            if (bound !== exercise) {
                bound = exercise
                heading.removeAllViews()
                heading.addView(ui.exerciseHeading(exercise, large = true))
                tracking.text =
                    exerciseTrackingLabel(exercise) +
                        if (exercise.asymmetric) " · Asymmetrical" else ""
                secondary.visibility =
                    if (exercise.secondaryMuscles.isBlank()) View.GONE else View.VISIBLE
                secondary.text = "Secondary: ${exercise.secondaryMuscles}"
                action.text = actionLabel(exercise)
                action.contentDescription =
                    "${if (select == null) "Replace with" else "Add"} ${exercise.name}"
            }
            if (select != null) {
                select.contentDescription = "Select ${exercise.name}"
                select.setOnCheckedChangeListener(null)
                select.isChecked = exercise.id in selectedIds
                select.setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedIds.add(exercise.id) else selectedIds.remove(exercise.id)
                    onSelectionChanged()
                }
            }
        }
    }
}
