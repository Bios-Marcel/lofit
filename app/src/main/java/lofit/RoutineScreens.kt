package lofit

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged

internal class RoutineScreens(
    private val activityContext: Context,
    private val ui: LofitViews,
    private val sets: PlannedSetViews,
    private val data: () -> AppData,
    private val muscleMaps: (Routine) -> View,
    private val onEdit: (Routine?, String) -> Unit,
    private val onStart: (Routine) -> Unit,
    private val onDelete: (String) -> Unit,
    private val onAddExercise: () -> Unit,
    private val onSelectExercise: (String, ExercisePlacement) -> Unit,
    private val onProgression: (Exercise, String?) -> Unit,
    private val onTagChange: (RoutineExercise, String?) -> Unit,
    private val onSave: (String?) -> Unit,
    private val onCancel: (String?) -> Unit,
) {
    fun routinesScreen(searchQuery: String = ""): View =
        ui.page("Routines", "Prescribe each movement before you train.") { body ->
            val search = ui.textField("Search routines")
            body.addView(
                ui.actionButton("Create routine") { onEdit(null, search.text.toString()) },
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply {
                        bottomMargin = ui.dp(16)
                    },
            )
            body.addView(
                search,
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply { bottomMargin = ui.dp(12) },
            )
            val appData = data()
            val exercisesById = appData.exercises.associateBy(Exercise::id)
            val empty =
                ui.emptyText(
                    if (appData.routines.isEmpty()) "No routines saved."
                    else "No matching routines."
                )
            body.addView(empty)
            empty.isVisible = appData.routines.isEmpty()
            val cards =
                appData.routines.map { routine ->
                    val card = ui.card {
                        addView(ui.titleText(routine.name))
                        addView(
                            ui.estimatedWorkoutTime(routine.estimatedWorkoutSeconds(exercisesById))
                        )
                        addView(muscleMaps(routine))
                        addView(
                            ui.horizontalActions(
                                ui.actionButton("Start") { onStart(routine) },
                                ui.actionButton("Edit", secondary = true) {
                                    onEdit(routine, search.text.toString())
                                },
                                ui.actionButton("Delete", secondary = true) {
                                    onDelete(routine.id)
                                },
                            )
                        )
                    }
                    body.addView(card)
                    routine.name to card
                }
            search.doAfterTextChanged { text ->
                val query = SearchQuery(text.toString())
                cards.forEach { (name, card) -> card.isVisible = query.matches(name) }
                empty.isVisible = cards.none { (_, card) -> card.isVisible }
            }
            if (searchQuery.isNotEmpty()) search.setText(searchQuery)
        }

    fun routineEditorScreen(draft: Routine?, originalId: String?): View {
        if (draft == null) return routinesScreen()
        return ui.page(
            if (originalId == null) "New routine" else "Edit routine",
            headerEnd = routineMenuButton(draft),
        ) { body ->
            val name =
                ui.textField("Routine name").apply {
                    setText(draft.name)
                    doAfterTextChanged { draft.name = it.toString() }
                }
            body.addView(ui.fieldLabel("Routine name"))
            body.addView(name)
            body.addView(
                ui.restInput(draft.defaultRestSeconds) { seconds ->
                    draft.defaultRestSeconds = seconds
                }
            )
            body.addView(ui.sectionTitle("Exercises"))
            val exerciseCards =
                LinearLayout(activityContext).apply { orientation = LinearLayout.VERTICAL }
            val cardViews = mutableMapOf<String, View>()
            val reorder =
                ExerciseReorderController(exerciseCards) { from, to ->
                    draft.exercises.add(to, draft.exercises.removeAt(from))
                }
            fun removeExercise(item: RoutineExercise) {
                draft.exercises.remove(item)
                cardViews.remove(item.id)?.let(reorder::remove)
                if (draft.exercises.isEmpty()) {
                    exerciseCards.addView(
                        ui.emptyText(
                            "Add exercises, then specify sets and repetitions or hold time."
                        )
                    )
                }
            }
            if (draft.exercises.isEmpty()) {
                exerciseCards.addView(
                    ui.emptyText("Add exercises, then specify sets and repetitions or hold time.")
                )
            }
            body.addView(exerciseCards)
            draft.exercises.forEach { item ->
                val movement =
                    data().exercises.firstOrNull { it.id == item.exerciseId } ?: return@forEach
                lateinit var handle: View
                val exerciseCard =
                    ui.card(horizontalPadding = 0) {
                        addView(
                            ui.exerciseHeading(
                                movement,
                                large = true,
                                tag = item.tag,
                                actions =
                                    ui.exerciseActions(
                                        exercise = movement,
                                        tag = item.tag,
                                        onTagChange = { onTagChange(item, it) },
                                        onProgression =
                                            if (data().progression.enabled)
                                                ({ onProgression(movement, item.tag) })
                                            else null,
                                        onRemove = { removeExercise(item) },
                                        onReorderHandleReady = { handle = it },
                                        onSelectExercise = { placement ->
                                            onSelectExercise(item.id, placement)
                                        },
                                        useScale =
                                            if (
                                                data().craneScale != null &&
                                                    movement.supportsLiveMeasurement
                                            )
                                                ({ !item.manualMeasurement })
                                            else null,
                                        onUseScaleChange = { item.manualMeasurement = !it },
                                        pauseEverySecondSet = { item.pauseEverySecondSet },
                                        onPauseEverySecondSetChange = {
                                            item.pauseEverySecondSet = it
                                        },
                                    ),
                            ),
                            ui.insetCardLayoutParams(),
                        )
                        addView(
                            ui.exerciseNote(item.note, movement) { item.note = it },
                            ui.insetCardLayoutParams().apply {
                                topMargin = ui.dp(8)
                                bottomMargin = ui.dp(8)
                            },
                        )
                        val setRows =
                            LinearLayout(activityContext).apply {
                                orientation = LinearLayout.VERTICAL
                            }
                        val rowViews = mutableMapOf<String, View>()
                        val updateRowIndices = mutableMapOf<String, (Int) -> Unit>()
                        val updateRowValues = mutableMapOf<String, () -> Unit>()
                        fun removeRoutineSets(fromIndex: Int, allBelow: Boolean) {
                            val endIndex = if (allBelow) item.plannedSets.size else fromIndex + 1
                            val removedSets = item.plannedSets.subList(fromIndex, endIndex).toList()
                            item.plannedSets.subList(fromIndex, endIndex).clear()
                            removedSets.forEach { removedSet ->
                                rowViews.remove(removedSet.id)?.let(setRows::removeView)
                                updateRowIndices.remove(removedSet.id)
                                updateRowValues.remove(removedSet.id)
                            }
                            item.plannedSets.forEachIndexed { setIndex, set ->
                                updateRowIndices[set.id]?.invoke(setIndex)
                            }
                        }
                        fun addRoutineSetRow(plannedSet: PlannedSet, setIndex: Int) {
                            val row =
                                sets.plannedSetEditor(
                                    movement,
                                    plannedSet,
                                    setIndex,
                                    onRemove = {
                                        item.plannedSets
                                            .indexOf(plannedSet)
                                            .takeIf { it >= 0 }
                                            ?.let { removeRoutineSets(it, false) }
                                    },
                                    onRemoveAndBelow = {
                                        item.plannedSets
                                            .indexOf(plannedSet)
                                            .takeIf { it >= 0 }
                                            ?.let { removeRoutineSets(it, true) }
                                    },
                                    onOverrideBelow = {
                                        overrideSetsBelow(item.plannedSets, plannedSet).forEach {
                                            updateRowValues[it.id]?.invoke()
                                        }
                                    },
                                    onValuesUpdaterReady = { updateRowValues[plannedSet.id] = it },
                                    onIndexUpdaterReady = { updater ->
                                        updateRowIndices[plannedSet.id] = updater
                                    },
                                )
                            rowViews[plannedSet.id] = row
                            setRows.addView(row)
                        }
                        setRows.addView(sets.plannedSetHeader(movement))
                        item.plannedSets.forEachIndexed { setIndex, plannedSet ->
                            addRoutineSetRow(plannedSet, setIndex)
                        }
                        addView(setRows)
                        addView(
                            sets.addSetButton {
                                nextPlannedSets(item.plannedSets, movement).forEach { next ->
                                    item.plannedSets.add(next)
                                    addRoutineSetRow(next, item.plannedSets.lastIndex)
                                }
                            }
                        )
                        addView(
                            ui.restOverrideInput(item.restSecondsOverride) { seconds ->
                                item.restSecondsOverride = seconds
                            },
                            ui.insetCardLayoutParams(),
                        )
                    }
                cardViews[item.id] = exerciseCard
                exerciseCard.tag = item.id
                exerciseCards.addView(exerciseCard)
                reorder.bind(handle, exerciseCard)
            }
            body.addView(
                ui.actionButton("Add Exercise") {
                    onAddExercise()
                }
            )
            body.addView(ui.divider("Routine actions separator"))
            body.addView(
                ui.actionButton("Save routine") {
                    if (draft.name.isBlank()) {
                        Toast.makeText(
                                activityContext,
                                "Give the routine a name",
                                Toast.LENGTH_SHORT,
                            )
                            .show()
                    } else {
                        onSave(originalId)
                    }
                }
            )
            body.addView(
                ui.actionButton("Cancel", secondary = true) { onCancel(originalId) },
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply {
                        topMargin = ui.dp(16)
                    },
            )
        }
    }

    private fun routineMenuButton(draft: Routine) =
        ui.smallButton("⋮") {}
            .apply {
                textSize = 20f
                minimumWidth = ui.dp(48)
                contentDescription = "Routine options"
                setOnClickListener {
                    PopupMenu(activityContext, this, Gravity.END).apply {
                        menu.add("Auto-start cardio").apply {
                            isCheckable = true
                            isChecked = draft.autoStartCardio
                            setOnMenuItemClickListener {
                                draft.autoStartCardio = !isChecked
                                true
                            }
                        }
                        show()
                    }
                }
            }
}
