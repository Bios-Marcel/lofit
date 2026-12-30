package lofit

import android.content.Context
import android.view.Gravity
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged

internal class RoutineScreens(
    private val activityContext: Context,
    private val ui: LofitViews,
    private val sets: PlannedSetViews,
    private val data: () -> AppData,
    private val redraw: () -> Unit,
    private val focusExercise: (Long) -> Unit,
    private val muscleMaps: (Routine) -> View,
    private val onEdit: (Routine?, RoutineSearch) -> Unit,
    private val onStart: (Routine) -> Unit,
    private val onShare: (Routine) -> Unit,
    private val onOpenFile: () -> Unit,
    private val onDelete: (Long) -> Unit,
    private val onAddExercise: () -> Unit,
    private val onSelectExercise: (Long, ExercisePlacement) -> Unit,
    private val onProgression: (Exercise, RoutineExercise) -> Unit,
    private val onTagChange: (RoutineExercise, String?) -> Unit,
    private val onSave: (Long?) -> Unit,
    private val onCancel: (Long?) -> Unit,
) {
    private val selectedRounds = mutableMapOf<Long, Int>()

    fun routinesScreen(initial: RoutineSearch = RoutineSearch()): View =
        ui.page("Routines") { body ->
            val search = ui.textField("Search routines").apply { setText(initial.query) }
            val filters = ui.choiceGroup(listOf("Recent", "All"), if (initial.recentOnly) 0 else 1)
            fun currentSearch() =
                RoutineSearch(search.text.toString(), ui.selectedChoice(filters) == 0)
            body.addView(
                ui.horizontalActions(
                    ui.actionButton("Create routine") { onEdit(null, currentSearch()) },
                    ui.actionButton(
                        "Open ${WorkoutPlanFile.ROUTINE_EXTENSION} file",
                        secondary = true,
                        action = onOpenFile,
                    ),
                ),
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply {
                        bottomMargin = ui.dp(16)
                    },
            )
            body.addView(search)
            body.addView(
                filters,
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply { bottomMargin = ui.dp(12) },
            )
            val appData = data()
            val exercisesById = appData.exercises.associateBy(Exercise::id)
            val lastUsedAt = appData.routineLastUsedAt()
            val expandedNote = ui.metaText("")
            body.addView(expandedNote)
            val empty = ui.emptyText("")
            body.addView(empty)
            val cards = SearchResultRows(activityContext, Routine::id)
            body.addView(cards)
            fun updateResults() {
                val selection = currentSearch()
                val results = selection.results(appData.routines, lastUsedAt)
                expandedNote.isVisible = results.expanded
                expandedNote.text =
                    if (selection.query.isBlank()) "No recent routines. Showing all routines."
                    else "No matches in Recent. Searching all routines."
                empty.isVisible = results.routines.isEmpty()
                empty.text =
                    if (appData.routines.isEmpty()) "No routines saved."
                    else "No matching routines."
                cards.update(results.routines) { routine ->
                    ui.card {
                        addView(
                            routineHeader(
                                routine,
                                routine.estimatedWorkoutSeconds(exercisesById),
                                ::updateResults,
                            )
                        )
                        addView(muscleMaps(routine))
                        addView(
                            ui.horizontalActions(
                                ui.actionButton("Start") { onStart(routine) },
                                ui.actionButton("Edit", secondary = true) {
                                    onEdit(routine, currentSearch())
                                },
                            )
                        )
                    }
                }
            }
            search.doAfterTextChanged { updateResults() }
            filters.setOnCheckedChangeListener { _, _ -> updateResults() }
            updateResults()
        }

    private fun routineHeader(routine: Routine, estimatedSeconds: Long, refresh: () -> Unit): View =
        LinearLayout(activityContext).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(
                LinearLayout(activityContext).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(ui.titleText(routine.name))
                    addView(ui.estimatedWorkoutTime(estimatedSeconds))
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(
                routineMenuButton("Options for ${routine.name}") {
                    add("Share").setOnMenuItemClickListener {
                        onShare(routine)
                        true
                    }
                    add("Delete").setOnMenuItemClickListener {
                        AlertDialog.Builder(activityContext)
                            .setTitle("Delete routine?")
                            .setMessage(
                                "“${routine.name}” will be removed. Workout history is unaffected."
                            )
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete routine") { _, _ ->
                                onDelete(routine.id)
                                refresh()
                            }
                            .show()
                        true
                    }
                },
                LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)).apply { marginStart = ui.dp(12) },
            )
        }

    fun routineEditorScreen(
        draft: Routine?,
        originalId: Long?,
        importing: RoutineImport? = null,
    ): View {
        if (draft == null) return routinesScreen()
        val options = importing?.let {
            RoutineImportControls(activityContext, ui, sets, it, selectedRounds, redraw)
        }
        val needsTarget = importing?.canSave == false
        return ui.page(
            draft.name,
            headerEnd = if (needsTarget) null else editorMenuButton(draft),
            titleEditor =
                if (needsTarget) null
                else TitleEditor("Routine name", "New routine") { draft.name = it },
        ) { body ->
            options?.addDestination(body, data().routines)
            if (needsTarget) {
                body.addView(ui.actionButton("Cancel", secondary = true) { onCancel(originalId) })
                return@page
            }
            body.addView(
                ui.restInput(draft.defaultRestSeconds) { seconds ->
                    draft.defaultRestSeconds = seconds
                }
            )
            body.addView(ui.sectionTitle("Exercises"))
            val exerciseCards =
                LinearLayout(activityContext).apply { orientation = LinearLayout.VERTICAL }
            val cardViews = mutableMapOf<Long, View>()
            val reorder =
                ReorderController(exerciseCards, ui) { from, to ->
                    draft.exercises.moveBlock(from, to)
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
            val catalog = importing?.catalog ?: data().exercises.associateBy { it.id }
            fun createSuperset(item: RoutineExercise) {
                SupersetPicker(
                        activityContext,
                        ui,
                        if (importing == null) data()
                        else data().copy(exercises = catalog.values.toMutableList()),
                        draft.exercises,
                        item,
                        libraryPlan = { movement ->
                            RoutineExercise(
                                exerciseId = movement.id,
                                plannedSets =
                                    data().lastKnownSets(movement.id, includePreviousHold = false)
                                        ?: MutableList(3) {
                                            PlannedSet(holdSeconds = movement.minimumHoldSeconds)
                                        },
                            )
                        },
                        onCreated = focusExercise,
                    )
                    .show()
            }
            draft.exercises.exerciseBlocks().forEach { block ->
                if (block.any { it.exerciseId !in catalog }) return@forEach
                lateinit var handle: View
                fun editor(
                    item: RoutineExercise,
                    group: SupersetCard<RoutineExercise>?,
                ): ViewGroup {
                    val movement = catalog.getValue(item.exerciseId)
                    val change = options?.changeFor(item)
                    return ui.card(horizontalPadding = 0) {
                        if (group == null)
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
                                                    ({ onProgression(movement, item) })
                                                else null,
                                            onRemove = { removeExercise(item) },
                                            onSuperset = { createSuperset(item) },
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
                        if (change != null) {
                            if (change.change == RoutineImport.Change.EDIT) {
                                options.addVariant(this, change, movement, imported = false)
                                if (change.accepted)
                                    options.addVariant(this, change, movement, imported = true)
                            } else {
                                options.addInclusion(this, change, movement)
                                if (!change.included) return@card
                            }
                        }
                        if (group == null || item.note.isNotBlank())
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
                        val rowViews = mutableMapOf<Long, View>()
                        val updateRowIndices = mutableMapOf<Long, (Int) -> Unit>()
                        val updateRowValues = mutableMapOf<Long, () -> Unit>()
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
                                    onWeightReady = {
                                        options?.bindField(it, plannedSet, weight = true)
                                    },
                                    onAmountReady = {
                                        options?.bindField(it, plannedSet, weight = false)
                                    },
                                    onRemove =
                                        if (group != null) null
                                        else
                                            ({
                                                item.plannedSets
                                                    .indexOf(plannedSet)
                                                    .takeIf { it >= 0 }
                                                    ?.let { removeRoutineSets(it, false) }
                                            }),
                                    onRemoveAndBelow =
                                        if (group != null) null
                                        else
                                            ({
                                                item.plannedSets
                                                    .indexOf(plannedSet)
                                                    .takeIf { it >= 0 }
                                                    ?.let { removeRoutineSets(it, true) }
                                            }),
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
                            group?.register(setIndex, row)
                            setRows.addView(row)
                        }
                        setRows.addView(sets.plannedSetHeader(movement))
                        item.plannedSets.forEachIndexed { setIndex, plannedSet ->
                            addRoutineSetRow(plannedSet, setIndex)
                        }
                        addView(setRows)
                        if (group == null) {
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
                        if (change?.change == RoutineImport.Change.EDIT && !change.accepted)
                            options.addVariant(this, change, movement, imported = true)
                    }
                }
                if (block.size == 2) {
                    val group =
                        SupersetCard(
                            activityContext,
                            ui,
                            draft.exercises,
                            block,
                            catalog::getValue,
                            {},
                            redraw,
                            selectedRounds,
                        )
                    group.attach(exerciseCards, reorder) { editor(it, group) }
                    return@forEach
                }
                val item = block.first()
                val exerciseCard = editor(item, null)
                cardViews[item.id] = exerciseCard
                exerciseCard.tag = item.id
                exerciseCards.addView(exerciseCard)
                reorder.bind(handle, exerciseCard) {
                    ui.compactExercises(listOf(catalog.getValue(item.exerciseId)))
                }
            }
            body.addView(
                ui.actionButton("Add Exercise") {
                    onAddExercise()
                }
            )
            body.addView(ui.divider("Routine actions separator"))
            body.addView(
                ui.actionButton("Save routine") {
                    if (hasName(draft)) onSave(originalId)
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

    private fun hasName(draft: Routine): Boolean {
        if (draft.name.isNotBlank()) return true
        Toast.makeText(activityContext, "Give the routine a name", Toast.LENGTH_SHORT).show()
        return false
    }

    private fun editorMenuButton(draft: Routine) =
        routineMenuButton("Routine options") {
            add("Auto-start cardio").apply {
                isCheckable = true
                isChecked = draft.autoStartCardio
                setOnMenuItemClickListener {
                    draft.autoStartCardio = !isChecked
                    true
                }
            }
        }

    private fun routineMenuButton(description: String, buildMenu: Menu.() -> Unit) =
        ui.smallButton("⋮") {}
            .apply {
                textSize = 20f
                minimumWidth = ui.dp(48)
                contentDescription = description
                setOnClickListener {
                    PopupMenu(activityContext, this, Gravity.END).apply {
                        menu.buildMenu()
                        show()
                    }
                }
            }
}
