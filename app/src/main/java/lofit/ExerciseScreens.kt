package lofit

import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged

internal class ExerciseScreens(
    private val activityContext: Context,
    private val ui: LofitViews,
    private val data: () -> AppData,
    private val save: () -> Unit,
    private val onDetails: (Long) -> Unit,
    private val onHistory: (Long) -> Unit,
    private val onEdit: (Long?) -> Unit,
    private val onDelete: (Long) -> Unit,
    private val onChoosePicture: () -> Unit,
    private val onDeletePicture: (String) -> Unit,
    private val onSaved: () -> Unit,
    private val onCancel: () -> Unit,
) {
    private var updatePicturePreview: (() -> Unit)? = null
    private var query = ""
    private var filterIndex = 0

    fun restoreSearch(state: Bundle? = null) {
        query = state?.getString("exerciseQuery").orEmpty()
        filterIndex = state?.getInt("exerciseFilter") ?: 0
    }

    fun saveSearch(state: Bundle) {
        state.putString("exerciseQuery", query)
        state.putInt("exerciseFilter", filterIndex)
    }

    fun clearPicturePreview() {
        updatePicturePreview = null
    }

    fun refreshPicturePreview() {
        updatePicturePreview?.invoke()
    }

    fun createDraft(exerciseId: Long?): Bundle {
        val existing = data().exercises.firstOrNull { it.id == exerciseId }
        return Bundle().apply {
            exerciseId?.let { putLong("exerciseId", it) }
            putString("name", existing?.name.orEmpty())
            putString("primary", existing?.primaryMuscle.orEmpty())
            putString("secondary", existing?.secondaryMuscles.orEmpty())
            putInt("type", existing?.type?.ordinal ?: 0)
            putInt("weight", if (existing?.weighted == true) 1 else 0)
            putBoolean("liveMeasurement", existing?.supportsLiveMeasurement == true)
            putBoolean("cardio", existing?.cardio == true)
            putInt("tracking", if (existing?.asymmetric == true) 1 else 0)
            putString("imageFile", existing?.imageFile)
        }
    }

    fun exercisesScreen(): View =
        ui.page(activityContext.getString(R.string.nav_exercises)) { body ->
            body.addView(
                ui.actionButton("Create custom exercise") {
                    onEdit(null)
                },
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply {
                        bottomMargin = ui.dp(16)
                    },
            )
            val search = ui.textField("Search name or muscle").apply { setText(query) }
            val filters = ui.choiceGroup(listOf("Recent", "Custom", "All"), filterIndex)
            val results = SearchResultRows(activityContext, Exercise::id)
            val expandedNote = ui.metaText("No matches in Recent. Searching all exercises.")
            val empty = ui.emptyText("No matching exercises.")
            val resultLabel = ui.metaText("")
            val searchTerms = data().exercises.associate { it.id to exerciseSearchTerms(it) }
            val lastUsedAt = data().exerciseLastUsedAt()
            val recent = data().exercisesByRecency(includeUnused = false, lastUsedAt = lastUsedAt)
            val all = data().exercises.filter { !it.retired }
            fun updateResults() {
                query = search.text.toString()
                filterIndex = ui.selectedChoice(filters)
                val exercises =
                    when (filterIndex) {
                        0 -> recent
                        1 -> data().exercises.filter { it.custom }
                        else -> all
                    }
                val filteredMatches = exercises.searchExercises(query, searchTerms, lastUsedAt)
                val expanded = filterIndex == 0 && query.isNotBlank() && filteredMatches.isEmpty()
                expandedNote.visibility = if (expanded) View.VISIBLE else View.GONE
                val allMatches =
                    if (expanded) all.searchExercises(query, searchTerms, lastUsedAt)
                    else filteredMatches
                val matches = allMatches.take(40)
                empty.visibility = if (matches.isEmpty()) View.VISIBLE else View.GONE
                resultLabel.text = "Showing 40 of ${allMatches.size}. Search to narrow the list."
                resultLabel.visibility =
                    if (allMatches.size > matches.size) View.VISIBLE else View.GONE
                results.update(matches) { movement ->
                    ui.card {
                            val history =
                                ui.iconButton(
                                    "View ${movement.name} set history",
                                    R.drawable.ic_history,
                                ) {
                                    onHistory(movement.id)
                                }
                            addView(ui.exerciseHeading(movement, large = true, actions = history))
                            addView(
                                ui.metaText(
                                    listOf(
                                            exerciseTrackingLabel(movement),
                                            if (movement.asymmetric) "Asymmetrical" else null,
                                        )
                                        .filterNotNull()
                                        .joinToString(" · ")
                                )
                            )
                            if (movement.secondaryMuscles.isNotBlank())
                                addView(ui.metaText("Secondary: ${movement.secondaryMuscles}"))
                            recordFor(movement)?.let { addView(ui.accentText(it)) }
                            if (movement.custom)
                                addView(
                                    ui.horizontalActions(
                                        ui.actionButton("Edit", secondary = true) {
                                            onEdit(movement.id)
                                        },
                                        ui.actionButton("Delete", secondary = true) {
                                            onDelete(movement.id)
                                        },
                                    )
                                )
                        }
                        .apply {
                            contentDescription = "View ${movement.name} details"
                            setOnClickListener { onDetails(movement.id) }
                        }
                }
            }
            search.doAfterTextChanged { updateResults() }
            filters.setOnCheckedChangeListener { _, _ -> updateResults() }
            body.addView(search)
            body.addView(
                filters,
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply { bottomMargin = ui.dp(12) },
            )
            body.addView(expandedNote)
            body.addView(empty)
            body.addView(resultLabel)
            body.addView(results)
            updateResults()
        }

    fun exerciseEditorScreen(exerciseId: Long?, draft: Bundle): View {
        val existing = data().exercises.firstOrNull { it.id == exerciseId }
        return ui.page(
            if (existing == null) "New exercise" else "Edit exercise",
            "Define how this movement is tracked.",
        ) { body ->
            val name = ui.textField("Exercise name").apply { setText(draft.getString("name")) }
            val primary =
                ui.muscleGroupField("Search primary muscles", draft.getString("primary").orEmpty())
            val secondary =
                ui.muscleGroupField(
                    "Search secondary muscles",
                    draft.getString("secondary").orEmpty(),
                )
            val typeGroup =
                ui.choiceGroup(ExerciseType.entries.map { it.label }, draft.getInt("type"))
            fun exerciseOption(label: String, checked: Boolean): CheckBox =
                CheckBox(activityContext).apply {
                    text = label
                    textSize = 15f
                    setTextColor(ui.color(R.color.cream))
                    buttonTintList = ui.toggleTint()
                    buttonDrawable = ui.sizedButtonDrawable(buttonDrawable, 30)
                    isChecked = checked
                    minHeight = ui.dp(48)
                    setPadding(ui.dp(4), ui.dp(4), ui.dp(10), ui.dp(4))
                }
            val weighted = exerciseOption("Weighted", draft.getInt("weight") == 1)
            val liveMeasurement =
                exerciseOption("Use crane scale", draft.getBoolean("liveMeasurement"))
            var enablingLiveMeasurement = false
            liveMeasurement.setOnCheckedChangeListener { _, checked ->
                if (checked) {
                    enablingLiveMeasurement = true
                    weighted.isChecked = true
                    typeGroup.check(ExerciseType.TIMED.ordinal + 1)
                    enablingLiveMeasurement = false
                }
                draft.putBoolean("liveMeasurement", checked)
            }
            val asymmetric = exerciseOption("Asymmetrical", draft.getInt("tracking") == 1)
            val cardio = exerciseOption("Cardio", draft.getBoolean("cardio"))
            val primaryLabel =
                ui.fieldLabel(
                    if (cardio.isChecked) "Primary muscles (optional)" else "Primary muscles"
                )
            cardio.setOnCheckedChangeListener { _, checked ->
                draft.putBoolean("cardio", checked)
                primaryLabel.text = if (checked) "Primary muscles (optional)" else "Primary muscles"
            }
            name.doAfterTextChanged { draft.putString("name", it.toString()) }
            primary.doAfterTextChanged { draft.putString("primary", it.toString()) }
            secondary.doAfterTextChanged { draft.putString("secondary", it.toString()) }
            typeGroup.setOnCheckedChangeListener { _, _ ->
                draft.putInt("type", ui.selectedChoice(typeGroup))
                if (
                    !enablingLiveMeasurement &&
                        !ExerciseType.entries[ui.selectedChoice(typeGroup)].tracksDuration
                )
                    liveMeasurement.isChecked = false
            }
            weighted.setOnCheckedChangeListener { _, checked ->
                draft.putInt("weight", if (checked) 1 else 0)
                if (!checked) liveMeasurement.isChecked = false
            }
            asymmetric.setOnCheckedChangeListener { _, checked ->
                draft.putInt("tracking", if (checked) 1 else 0)
            }
            val preview = FrameLayout(activityContext)
            val choosePicture =
                ui.actionButton("Add picture", secondary = true) {
                    onChoosePicture()
                }
            updatePicturePreview = {
                val picture = draft.getString("imageFile")
                val loading = draft.containsKey("pendingPicture")
                preview.removeAllViews()
                if (picture != null) {
                    val movement =
                        (existing
                                ?: Exercise(
                                    0L,
                                    "Exercise",
                                    ExerciseType.REPETITIONS,
                                    false,
                                    "",
                                    "",
                                ))
                            .copy(imageFile = picture)
                    preview.addView(
                        ui.exerciseThumbnail(movement, ui.dp(180), ui.dp(128)),
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ),
                    )
                    preview.addView(
                        ui.pictureActions(!loading, onChoosePicture) {
                            draft.getString("imageFile")?.let(onDeletePicture)
                            draft.remove("imageFile")
                            updatePicturePreview?.invoke()
                        }
                    )
                }
                preview.visibility = if (picture == null) View.GONE else View.VISIBLE
                choosePicture.visibility = if (picture == null) View.VISIBLE else View.GONE
                choosePicture.text = if (loading) "Loading picture…" else "Add picture"
                choosePicture.contentDescription = choosePicture.text
                choosePicture.isEnabled = !loading
            }
            body.addView(
                preview,
                LinearLayout.LayoutParams(ui.dp(180), ui.dp(128)).apply {
                    bottomMargin = ui.dp(16)
                },
            )
            body.addView(
                choosePicture,
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply { bottomMargin = ui.dp(16) },
            )
            updatePicturePreview?.invoke()
            body.addView(ui.fieldLabel("Exercise name"))
            body.addView(name)
            body.addView(ui.fieldLabel("Exercise type"))
            body.addView(typeGroup)
            body.addView(ui.fieldLabel("Modifiers"))
            body.addView(
                LinearLayout(activityContext).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(
                        weighted,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ),
                    )
                    addView(
                        asymmetric,
                        LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                            .apply { marginStart = ui.dp(16) },
                    )
                }
            )
            body.addView(
                LinearLayout(activityContext).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(
                        liveMeasurement,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ),
                    )
                    addView(
                        cardio,
                        LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                            .apply { marginStart = ui.dp(16) },
                    )
                }
            )
            body.addView(primaryLabel)
            body.addView(primary)
            body.addView(ui.fieldLabel("Secondary muscles"))
            body.addView(secondary)
            body.addView(
                ui.actionButton("Save exercise") {
                    if (draft.containsKey("pendingPicture")) {
                        Toast.makeText(
                                activityContext,
                                "Wait for picture to load",
                                Toast.LENGTH_SHORT,
                            )
                            .show()
                        return@actionButton
                    }
                    val primaryMuscle =
                        MuscleGroups.canonicalPrimary(primary.text.toString(), cardio.isChecked)
                    val secondaryMuscles = MuscleGroups.canonicalList(secondary.text.toString())
                    if (name.text.isBlank() || primaryMuscle == null) {
                        Toast.makeText(
                                activityContext,
                                if (name.text.isBlank()) "Add a name"
                                else "Choose primary muscles from the list",
                                Toast.LENGTH_SHORT,
                            )
                            .show()
                        return@actionButton
                    }
                    if (secondaryMuscles == null) {
                        Toast.makeText(
                                activityContext,
                                "Choose secondary muscles from the list",
                                Toast.LENGTH_SHORT,
                            )
                            .show()
                        return@actionButton
                    }
                    val movement =
                        existing
                            ?: Exercise(
                                id = newId(),
                                name = name.text.toString().trim(),
                                type = ExerciseType.REPETITIONS,
                                asymmetric = false,
                                primaryMuscle = primaryMuscle,
                                secondaryMuscles = secondaryMuscles,
                                custom = true,
                            )
                    movement.name = name.text.toString().trim()
                    movement.type = ExerciseType.entries[ui.selectedChoice(typeGroup)]
                    movement.weighted = weighted.isChecked
                    movement.liveMeasurement = liveMeasurement.isChecked
                    movement.asymmetric = asymmetric.isChecked
                    movement.cardio = cardio.isChecked
                    if (movement.cardio) data().exerciseRecords.remove(movement.id)
                    movement.primaryMuscle = primaryMuscle
                    movement.secondaryMuscles = secondaryMuscles
                    val oldPicture = movement.imageFile
                    movement.imageFile = draft.getString("imageFile")
                    if (existing == null) data().exercises.add(movement)
                    save()
                    oldPicture?.takeIf { it != movement.imageFile }?.let(onDeletePicture)
                    restoreSearch()
                    onSaved()
                },
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply {
                        topMargin = ui.dp(16)
                    },
            )
            body.addView(
                ui.actionButton("Cancel", secondary = true) { onCancel() },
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

    private fun recordFor(exercise: Exercise): String? {
        if (exercise.cardio) return null
        val set = data().exerciseRecords[exercise.id]?.lastOrNull()?.set ?: return null
        return when {
            exercise.type.tracksDuration && exercise.weighted ->
                "Best: ${formatExerciseTime(set.holdSeconds, showSecondsUnit = true)} hold · ${formatWeight(set.weightKg)} kg"
            exercise.type.tracksDuration ->
                "Best: ${formatExerciseTime(set.holdSeconds, showSecondsUnit = true)} hold"
            exercise.weighted -> "Best: ${formatWeight(set.weightKg)} kg · ${set.reps} reps"
            else -> "Best: ${set.reps} reps"
        }
    }
}
