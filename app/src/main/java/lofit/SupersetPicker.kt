package lofit

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/** Keep library additions and reordering local to the sheet until Create is pressed. */
internal class SupersetPicker<T : ExercisePlan>(
    private val context: Context,
    private val ui: LofitViews,
    private val data: AppData,
    private val plans: MutableList<T>,
    private val anchor: T,
    private val libraryPlan: (Exercise) -> T,
    private val onCreated: (String) -> Unit,
) {
    private val catalog = data.exercises.associateBy { it.id }
    private val dialog = BottomSheetDialog(context)
    private val choices =
        plans
            .exerciseBlocks()
            .filter { it.size == 1 }
            .map { it.first() }
            .filter { it !== anchor && it.exerciseId in catalog }
    private var library = choices.isEmpty()
    private var swap = false
    private var rest = 90
    private var query = ""
    private val lastUsed by lazy { data.exerciseLastUsedAt() }
    private val movements by lazy {
        data.exercisesByRecency(lastUsedAt = lastUsed).filter { it.id != anchor.exerciseId }
    }
    private val searchTerms by lazy { movements.associate { it.id to exerciseSearchTerms(it) } }

    private fun column() =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

    private fun row() =
        LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
        }

    private fun stretch() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun panel() =
        column().apply {
            setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(18))
            setBackgroundColor(ui.color(R.color.charcoal_light))
            addView(
                row().apply {
                    addView(ui.titleText("Create superset"), stretch())
                    addView(
                        ui.smallButton("×") { dialog.dismiss() }
                            .apply {
                                contentDescription = "Close superset"
                                textSize = 23f
                            },
                        ui.dp(46),
                        ui.dp(46),
                    )
                }
            )
        }

    private fun present(body: View) {
        dialog.setContentView(body)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        if (!dialog.isShowing) dialog.show()
    }

    private fun heading(exercise: Exercise, plan: T? = null, letter: String? = null): View =
        row().apply {
            setPadding(0, ui.dp(8), 0, ui.dp(8))
            if (letter != null)
                addView(ui.accentText(letter), ui.dp(26), ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(ui.exerciseThumbnail(exercise, 64, 48), ui.dp(64), ui.dp(48))
            addView(
                column().apply {
                    setPadding(ui.dp(10), 0, 0, 0)
                    val name = listOfNotNull(exercise.name, plan?.tag).joinToString(" · ")
                    addView(ui.titleText(name).apply { textSize = 16f })
                    val detail =
                        if (plan == null) exercise.primaryMuscle
                        else
                            buildList {
                                    val count = plan.plannedSets.size
                                    add(if (count == 1) "1 set" else "$count sets")
                                    plan.plannedSets.firstOrNull()?.let { set ->
                                        val amount =
                                            if (exercise.type.tracksDuration)
                                                formatExerciseTime(set.holdSeconds, true)
                                            else "${set.reps} reps"
                                        add(
                                            if (exercise.weighted)
                                                "${formatWeight(set.weightKg)} kg × $amount"
                                            else amount
                                        )
                                    }
                                }
                                .joinToString(" · ")
                    if (detail.isNotEmpty()) addView(ui.metaText(detail))
                },
                stretch(),
            )
        }

    fun show() {
        val body = panel()
        body.addView(heading(catalog.getValue(anchor.exerciseId), anchor, "A"))
        body.addView(ui.sectionTitle("Pair with"))
        val tab = if (anchor is RoutineExercise) "This routine" else "This workout"
        body.addView(
            ui.horizontalActions(
                *listOf(tab, "Library")
                    .mapIndexed { index, text ->
                        ui.actionButton(text, secondary = library != (index == 1)) {
                                library = index == 1
                                show()
                            }
                            .apply { setPadding(ui.dp(4), 0, ui.dp(4), 0) }
                    }
                    .toTypedArray()
            )
        )
        if (!library && choices.isEmpty()) {
            body.addView(ui.emptyText("No other unpaired exercises"))
            present(body)
            return
        }
        var results =
            if (library) movements.searchExercises(query, searchTerms, lastUsed)
            else choices.map { catalog.getValue(it.exerciseId) }
        val adapter =
            object : BaseAdapter() {
                override fun getCount() = results.size

                override fun getItem(position: Int) = results[position]

                override fun getItemId(position: Int) = position.toLong()

                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    heading(getItem(position), if (library) null else choices[position])
            }
        if (library) {
            body.addView(
                ui.textField("Search name or muscle").apply {
                    contentDescription = "Search superset exercises"
                    setText(query)
                    doAfterTextChanged {
                        query = it.toString()
                        results = movements.searchExercises(query, searchTerms, lastUsed)
                        adapter.notifyDataSetChanged()
                    }
                }
            )
        }
        val list =
            ListView(context).apply {
                this.adapter = adapter
                setOnItemClickListener { _, _, index, _ ->
                    val partner = if (library) libraryPlan(results[index]) else choices[index]
                    review(partner)
                }
            }
        body.addView(
            list,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ui.dp(if (library) 288 else minOf(choices.size, 4) * 68),
            ),
        )
        if (library) {
            val empty = ui.emptyText("No matching exercises")
            body.addView(empty)
            list.emptyView = empty
        }
        present(body)
    }

    private fun review(partner: T) {
        val pair = if (swap) listOf(partner, anchor) else listOf(anchor, partner)
        val count = pair.roundCount.coerceAtLeast(1)
        val body = panel()
        body.addView(
            row().apply {
                addView(
                    column().apply {
                        pair.forEachIndexed { index, item ->
                            addView(
                                heading(
                                    catalog.getValue(item.exerciseId),
                                    item,
                                    if (index == 0) "A" else "B",
                                )
                            )
                        }
                    },
                    stretch(),
                )
                addView(
                    ui.smallButton("⇅") {
                            swap = !swap
                            review(partner)
                        }
                        .apply {
                            contentDescription = "Swap exercises"
                            textSize = 20f
                        },
                    ui.dp(46),
                    ui.dp(46),
                )
            }
        )
        body.addView(
            row().apply {
                addView(ui.sectionTitle(if (count == 1) "1 round" else "$count rounds"), stretch())
                addView(ui.smallButton("Change exercise") { show() })
            }
        )
        pair.forEach { item ->
            val extra = count - item.plannedSets.size
            if (extra > 0)
                body.addView(
                    ui.metaText(
                        "Adds $extra ${if(extra == 1) "set" else "sets"} to ${catalog.getValue(item.exerciseId).name}"
                    )
                )
        }
        body.addView(ui.sectionTitle("Rest after round"))
        val value = ui.titleText(formatRestTime(rest, true)).apply { gravity = Gravity.CENTER }
        fun adjust(delta: Int) {
            rest = (rest + delta).coerceIn(0, 3600)
            value.text = formatRestTime(rest, true)
        }
        body.addView(
            ui.horizontalActions(
                ui.smallButton("−15 s") { adjust(-15) },
                value,
                ui.smallButton("+15 s") { adjust(15) },
            )
        )
        body.addView(
            ui.actionButton("Create superset") {
                if (anchor in plans && (library || partner in plans)) {
                    plans.pairExercises(anchor, partner, swap, rest, catalog::getValue)
                    if (library)
                        data.exerciseLastSelectedAt[partner.exerciseId] = System.currentTimeMillis()
                    dialog.dismiss()
                    onCreated(pair.first().id)
                } else dialog.dismiss()
            },
            LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                .apply { topMargin = ui.dp(10) },
        )
        present(ScrollView(context).apply { addView(body) })
    }
}
