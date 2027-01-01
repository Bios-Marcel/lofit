package lofit

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.doOnAttach
import androidx.core.view.doOnDetach
import androidx.core.view.doOnPreDraw
import androidx.core.widget.doAfterTextChanged
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val SUGGESTED_WORKOUTS_DESCRIPTION =
    "Save your workout location and Wi-Fi name to suggest exercises you’ve done there."
private const val PROGRESSION_DESCRIPTION =
    "Use recent workouts to suggest when to push harder or ease off."

internal class SettingsScreen(
    private val activityContext: Context,
    private val mediaButtons: WorkoutMediaButtons,
    private val ui: LofitViews,
    private val data: () -> AppData,
    private val save: () -> Unit,
    private val hevySettings: HevySettings,
    private val onSuggestedWorkoutsChanged: (Boolean) -> Unit,
    private val onHealthChanged: (Boolean) -> Unit,
    private val voiceTraining: VoiceTrainingDialog,
    private val mcpSecurity: McpSecurityActions,
    private val onMcpChanged: () -> Unit,
    private val onMcpPortChange: (Int, () -> Unit) -> Unit,
    private val heartRateSettings: () -> View,
    private val craneScaleSettings: () -> View,
    private val bodyScaleSettings: () -> View,
    private val onCreateBackup: () -> Unit,
    private val onRestoreBackup: () -> Unit,
    private val onRefresh: () -> Unit,
) {
    fun genderChoice(
        selected: BiologicalGender,
        onChange: (BiologicalGender) -> Unit,
    ): View = ui.card {
        addView(ui.titleText("Biological gender"))
        addView(ui.metaText("Used for exercise illustrations, muscle maps and body composition."))
        addView(
            ui.choiceGroup(BiologicalGender.entries.map { it.label }, selected.ordinal).apply {
                setOnCheckedChangeListener { group, _ ->
                    onChange(BiologicalGender.entries[ui.selectedChoice(group)])
                }
            }
        )
    }

    fun birthDateChoice(selected: LocalDate?, onChange: (LocalDate?) -> Unit): View = ui.card {
        var date = selected
        val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        fun label() = date?.format(format) ?: "Set birth date"
        addView(ui.titleText("Birth date"))
        addView(ui.metaText("Used to estimate maximum heart rate and body composition."))
        val button = ui.smallButton(label()) {}
        fun select(value: LocalDate?) {
            date = value
            button.text = label()
            onChange(value)
        }
        button.setOnClickListener {
            ui.chooseDate(
                date ?: LocalDate.now().minusYears(30),
                "Clear",
                { select(null) },
                ::select,
            )
        }
        addView(
            button,
            LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                .apply { topMargin = ui.dp(8) },
        )
    }

    fun heightChoice(initial: String, onChange: (String) -> Unit): View = ui.card {
        addView(ui.titleText("Height (cm)"))
        val height =
            ui.measurementField("cm").apply {
                contentDescription = "Height"
                setText(initial)
                doAfterTextChanged {
                    val text = it.toString()
                    error =
                        if (text.isNotBlank() && parseHeightCm(text) == null) "Enter 30–300 cm"
                        else null
                    onChange(text)
                }
            }
        addView(height, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) })
    }

    fun healthIntegrationChoice(enabled: Boolean, onChange: (Boolean) -> Unit): View = ui.card {
        addHealthConnectToggle(enabled, onChange)
    }

    private fun LinearLayout.addToggle(
        title: String,
        checked: Boolean,
        secondary: Boolean = false,
        onChange: (Boolean) -> Unit,
    ) {
        addView(
            Switch(activityContext).apply {
                if (secondary) ui.metaText(title, this) else ui.titleText(title, this)
                contentDescription = title
                switchPadding = ui.dp(12)
                minHeight = ui.dp(48)
                isChecked = checked
                setOnCheckedChangeListener { _, enabled -> onChange(enabled) }
            },
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

    private fun LinearLayout.addHealthConnectToggle(enabled: Boolean, onChange: (Boolean) -> Unit) {
        addToggle("Health Connect integration", enabled, onChange = onChange)
        addView(ui.metaText("Save weight and heart rate data with workouts."))
    }

    fun soundChoice(enabled: Boolean, onChange: (Boolean) -> Unit): View = ui.card {
        addToggle("Sound", enabled, onChange = onChange)
        addView(ui.metaText("Play sounds for sets, timers and new records."))
    }

    fun suggestedWorkoutsChoice(enabled: Boolean, onChange: (Boolean) -> Unit): View = ui.card {
        addToggle("Suggested workouts", enabled, onChange = onChange)
        addView(ui.metaText(SUGGESTED_WORKOUTS_DESCRIPTION))
    }

    fun progressionChoice(enabled: Boolean, onChange: (Boolean) -> Unit): View = ui.card {
        addToggle("Progression", enabled, onChange = onChange)
        addView(ui.metaText(PROGRESSION_DESCRIPTION))
    }

    private fun profileSettings() =
        settingsSection("Profile") {
            fun automaticHint() =
                data().estimatedHeartRateMaximum(LocalDate.now())?.let { "Automatic · $it bpm" }
                    ?: "Automatic"
            val maximum = ui.numberField(automaticHint())
            addView(
                genderChoice(data().biologicalGender) {
                    data().biologicalGender = it
                    save()
                }
            )
            addView(
                birthDateChoice(data().birthDate) {
                    data().birthDate = it
                    maximum.hint = automaticHint()
                    save()
                }
            )
            addView(
                heightChoice(data().heightCm?.let { formatWeight(it) }.orEmpty()) { text ->
                    val cm = parseHeightCm(text)
                    if ((text.isBlank() || cm != null) && data().heightCm != cm) {
                        data().heightCm = cm
                        save()
                    }
                }
            )
            addView(
                ui.card {
                    addView(ui.titleText("Maximum heart rate (bpm)"))
                    maximum.contentDescription = "Maximum heart rate"
                    maximum.setText(data().maximumHeartRateBpm?.toString().orEmpty())
                    maximum.doAfterTextChanged {
                        val bpm = it.toString().toIntOrNull()
                        if (!it.isNullOrEmpty() && bpm !in MAXIMUM_HEART_RATE_RANGE) {
                            maximum.error =
                                "Enter ${MAXIMUM_HEART_RATE_RANGE.first}–${MAXIMUM_HEART_RATE_RANGE.last} bpm"
                            return@doAfterTextChanged
                        }
                        maximum.error = null
                        if (bpm != data().maximumHeartRateBpm) {
                            data().maximumHeartRateBpm = bpm
                            save()
                        }
                    }
                    addView(
                        maximum,
                        LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            )
                            .apply { topMargin = ui.dp(8) },
                    )
                    addView(ui.metaText("Clear to estimate from your birth date."))
                }
            )
        }

    fun settingsScreen(): View =
        ui.page("Settings") { body ->
            body.addView(profileSettings())
            body.addView(
                settingsSection("Workouts") {
                    addView(workoutCuesCard())
                    addView(voiceControlsCard())
                    addView(mediaControlsCard())
                    addView(lockScreenCard())
                    addView(suggestedWorkoutsCard())
                    addView(progressionCard())
                }
            )
            body.addView(
                settingsSection("Home screen") {
                    addView(homeTilesCard())
                }
            )
            body.addView(
                settingsSection("Insight cards") {
                    addView(insightCards())
                }
            )
            body.addView(
                settingsSection("Integrations") {
                    addView(craneScaleSettings())
                    addView(bodyScaleSettings())
                    addView(heartRateSettings())
                    addView(healthConnectSettingsCard())
                    addView(hevySettingsCard())
                }
            )
            body.addView(
                settingsSection("Data") {
                    addView(backupSettingsCard())
                }
            )
            fun anchorToBottom() {
                val scroll = body.parent as ScrollView
                scroll.doOnPreDraw { scroll.scrollTo(0, body.height) }
            }
            var tapsRemaining = 7
            lateinit var debugCard: View
            debugCard = ui.card {
                addToggle("Debug mode", data().debugMode) { enabled ->
                    if (!(body.parent as ScrollView).canScrollVertically(1)) anchorToBottom()
                    data().debugMode = enabled
                    if (!enabled && tapsRemaining > 0) debugCard.visibility = View.GONE
                    save()
                }
            }
            if (!data().debugMode) debugCard.visibility = View.GONE
            body.addView(
                settingsSection("Advanced") {
                    addView(mcpSettings())
                    addView(debugCard)
                }
            )
            body.addView(
                ui.metaText("v${BuildConfig.VERSION_NAME}").apply {
                    gravity = Gravity.CENTER
                    minHeight = ui.dp(48)
                    setOnClickListener {
                        if (debugCard.visibility == View.VISIBLE) return@setOnClickListener
                        if (--tapsRemaining == 0) {
                            debugCard.visibility = View.VISIBLE
                            anchorToBottom()
                            isClickable = false
                        }
                    }
                }
            )
        }

    private fun settingsSection(title: String, build: LinearLayout.() -> Unit): View =
        LinearLayout(activityContext).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                ui.accentText(title).apply {
                    isAccessibilityHeading = true
                    setPadding(ui.dp(2), ui.dp(16), 0, ui.dp(8))
                }
            )
            build()
        }

    private fun homeTilesCard(): View = ui.card {
        val title = ui.titleText("").apply { isAccessibilityHeading = true }
        addView(title)
        val selected = LinearLayout(activityContext).apply { orientation = LinearLayout.VERTICAL }
        val available = LinearLayout(activityContext).apply { orientation = LinearLayout.VERTICAL }
        addView(selected)
        addView(available)
        val reorder =
            ReorderController(selected, ui) { from, to ->
                data().homeTiles =
                    data().homeTiles.toMutableList().apply { add(to, removeAt(from)) }
                save()
            }
        val switches = mutableListOf<Switch>()
        fun updateLimit() {
            val count = data().homeTiles.size
            title.text = "Tiles ($count of ${HomeTile.LIMIT})"
            switches.forEach { toggle ->
                toggle.isEnabled = toggle.isChecked || count < HomeTile.LIMIT
                toggle.alpha = if (toggle.isEnabled) 1f else 0.45f
            }
        }
        val tiles = data().homeTiles
        (tiles + HomeTile.entries).distinct().forEach { tile ->
            val row = LinearLayout(activityContext).apply { gravity = Gravity.CENTER_VERTICAL }
            val handle = ui.reorderHandle(activityContext.getString(tile.label))
            row.addView(handle, ui.dp(48), ui.dp(48))
            val toggle =
                Switch(activityContext).apply {
                    setText(tile.label)
                    setTextColor(ui.color(R.color.cream))
                    textSize = 16f
                    minHeight = ui.dp(48)
                    switchPadding = ui.dp(12)
                    setCompoundDrawablesRelativeWithIntrinsicBounds(tile.icon, 0, 0, 0)
                    compoundDrawableTintList = ColorStateList.valueOf(ui.color(tile.accent))
                    compoundDrawablePadding = ui.dp(12)
                    isChecked = tile in tiles
                }
            switches.add(toggle)
            row.addView(
                toggle,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            fun placeRow(checked: Boolean) {
                handle.visibility = if (checked) View.VISIBLE else View.INVISIBLE
                if (checked) {
                    selected.addView(row)
                    reorder.bind(handle, row)
                } else {
                    available.addView(row)
                }
            }
            placeRow(toggle.isChecked)
            toggle.setOnCheckedChangeListener { _, checked ->
                val current = data().homeTiles
                data().homeTiles = if (checked) current + tile else current - tile
                if (checked) available.removeView(row) else reorder.remove(row)
                placeRow(checked)
                updateLimit()
                save()
            }
        }
        updateLimit()
    }

    private fun insightCards(): View = ui.card {
        for (card in InsightCard.entries) {
            addToggle(card.label, card !in data().hiddenInsightCards) { visible ->
                val hidden = data().hiddenInsightCards
                data().hiddenInsightCards = if (visible) hidden - card else hidden + card
                save()
            }
        }
    }

    private fun workoutCuesCard(): View = ui.card {
        addView(ui.titleText("Workout cues").apply { isAccessibilityHeading = true })
        addView(
            ui.metaText(
                "Get alerts when you finish a set, a timer ends or you break a record. " +
                    "Record popups still appear with both cues off."
            )
        )
        addToggle("Vibration", data().vibrationCuesEnabled, secondary = true) { enabled ->
            data().vibrationCuesEnabled = enabled
            save()
        }
        addToggle("Sound", data().soundCuesEnabled, secondary = true) { enabled ->
            data().soundCuesEnabled = enabled
            save()
        }
    }

    private fun voiceControlsCard(): View {
        val trained = voiceTraining.hasProfile()
        return twoActionCard(
            "Voice controls",
            ui.smallButton("Start training") { voiceTraining.show(onComplete = onRefresh) }
                .apply { isEnabled = !trained },
            ui.smallButton("Remove profile") { voiceTraining.removeProfile(onRefresh) }
                .apply { isEnabled = trained },
        )
    }

    private fun healthConnectSettingsCard(): View = ui.card {
        addHealthConnectToggle(data().bodyMetricsEnabled == true, onHealthChanged)
        addView(
            ui.actionButton("Manage health access", secondary = true) {
                try {
                    activityContext.startActivity(
                        Intent("android.health.connect.action.HEALTH_HOME_SETTINGS")
                    )
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(
                            activityContext,
                            "Health Connect unavailable",
                            Toast.LENGTH_SHORT,
                        )
                        .show()
                } catch (_: SecurityException) {
                    Toast.makeText(
                            activityContext,
                            "Health Connect unavailable",
                            Toast.LENGTH_SHORT,
                        )
                        .show()
                }
            },
            LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                .apply { topMargin = ui.dp(10) },
        )
        addView(
            ui.actionButton("Health data privacy", secondary = true) {
                activityContext.startActivity(
                    Intent(activityContext, HealthPrivacyActivity::class.java)
                )
            },
            LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                .apply { topMargin = ui.dp(8) },
        )
    }

    private fun backupSettingsCard(): View =
        twoActionCard(
            "Backups",
            ui.smallButton("Create", onCreateBackup),
            ui.smallButton("Restore", onRestoreBackup),
        )

    private fun twoActionCard(title: String, first: View, second: View): View = ui.card {
        addView(ui.titleText(title).apply { isAccessibilityHeading = true })
        addView(
            LinearLayout(activityContext).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(first, LinearLayout.LayoutParams(0, -2, 1f))
                addView(
                    second,
                    LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(8) },
                )
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) },
        )
    }

    private fun toggleCardWithOptions(
        title: String,
        description: String,
        enabled: Boolean,
        onChange: (Boolean) -> Unit,
        buildOptions: LinearLayout.() -> Unit,
    ) = ui.card {
        val options =
            LinearLayout(activityContext).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (enabled) View.VISIBLE else View.GONE
                buildOptions()
            }
        addToggle(title, enabled) { checked ->
            options.visibility = if (checked) View.VISIBLE else View.GONE
            onChange(checked)
        }
        addView(ui.metaText(description))
        addView(options)
    }

    private var mediaDialog: AlertDialog? = null

    fun cancelMediaCapture() {
        mediaDialog?.dismiss()
    }

    private fun mediaControlsCard() =
        toggleCardWithOptions(
            "Media controls",
            "During workouts, headset buttons control Lofit. Music keeps playing.",
            data().mediaControlsEnabled,
            onChange = { enabled ->
                data().mediaControlsEnabled = enabled
                mediaButtons.refresh()
                save()
            },
        ) {
            val buttons =
                WorkoutControl.entries.associateWith { control ->
                    ui.smallButton("") {}
                        .apply {
                            contentDescription = "Map ${control.mediaLabel.lowercase()}"
                        }
                }
            fun updateLabels() {
                buttons.forEach { (control, button) ->
                    button.text = data().mediaButtons[control]?.label ?: "Map"
                }
            }
            updateLabels()
            for ((control, button) in buttons) {
                val row =
                    LinearLayout(activityContext).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            ui.titleText(control.mediaLabel),
                            LinearLayout.LayoutParams(0, -2, 1f),
                        )
                        addView(
                            button,
                            LinearLayout.LayoutParams(ui.dp(112), -2).apply {
                                marginStart = ui.dp(8)
                            },
                        )
                    }
                fun map() = captureMediaButton(control, ::updateLabels)
                button.setOnClickListener { map() }
                row.setOnClickListener { map() }
                addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) })
            }
        }

    private fun captureMediaButton(control: WorkoutControl, updateLabels: () -> Unit) {
        fun assign(button: MediaButton?) {
            val removed = data().mapMediaButton(control, button)
            save()
            updateLabels()
            if (removed.isNotEmpty()) {
                Toast.makeText(
                        activityContext,
                        "Removed from ${removed.joinToString(" and ") { it.mediaLabel.lowercase() }}",
                        Toast.LENGTH_SHORT,
                    )
                    .show()
            }
        }
        val builder =
            AlertDialog.Builder(activityContext)
                .setTitle(control.mediaLabel)
                .setMessage("Use a headset gesture or press a media button now.")
                .setNegativeButton("Cancel", null)
                .setOnKeyListener { _, _, event -> mediaButtons.dispatch(event) }
                .setOnDismissListener {
                    mediaButtons.listen(null)
                    mediaDialog = null
                }
        if (control in data().mediaButtons) {
            builder.setNeutralButton("Clear") { _, _ -> assign(null) }
        }
        val dialog = builder.show()
        mediaDialog = dialog
        mediaButtons.listen { button ->
            if (dialog.isShowing) {
                assign(button)
                dialog.dismiss()
            }
        }
    }

    private fun lockScreenCard() =
        toggleCardWithOptions(
            "Lock screen controls",
            "Complete sets and adjust rest timers without unlocking your phone.",
            data().lockScreenControlsEnabled,
            onChange = { enabled ->
                data().lockScreenControlsEnabled = enabled
                save()
            },
        ) {
            fun dropdown(
                title: String,
                labels: List<String>,
                selected: Int,
                select: (Int) -> Unit,
            ) {
                var current = selected
                val picker =
                    Spinner(activityContext, Spinner.MODE_DROPDOWN).apply {
                        id = View.generateViewId()
                        minimumHeight = ui.dp(48)
                        setPopupBackgroundResource(R.drawable.lofit_popup_surface)
                        adapter =
                            ArrayAdapter(context, android.R.layout.simple_spinner_item, labels)
                                .apply {
                                    setDropDownViewResource(
                                        android.R.layout.simple_spinner_dropdown_item
                                    )
                                }
                        setSelection(selected)
                        onItemSelectedListener =
                            object : AdapterView.OnItemSelectedListener {
                                override fun onItemSelected(
                                    parent: AdapterView<*>,
                                    view: View?,
                                    position: Int,
                                    id: Long,
                                ) {
                                    if (position == current) return
                                    current = position
                                    select(position)
                                    save()
                                }

                                override fun onNothingSelected(parent: AdapterView<*>) = Unit
                            }
                    }
                addView(
                    LinearLayout(activityContext).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            ui.metaText(title).apply { labelFor = picker.id },
                            LinearLayout.LayoutParams(0, -2, 1f),
                        )
                        addView(
                            picker,
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(8) },
                        )
                    }
                )
            }
            dropdown(
                "Screen sleep",
                LockScreenSleep.entries.map { it.label },
                data().lockScreenSleep.ordinal,
            ) {
                data().lockScreenSleep = LockScreenSleep.entries[it]
            }
            dropdown(
                "Screen dimming",
                LockScreenDimming.entries.map { it.label },
                data().lockScreenDimming.ordinal,
            ) {
                data().lockScreenDimming = LockScreenDimming.entries[it]
            }
            fun Switch.bindOption(title: String, checked: Boolean) {
                ui.metaText(title, this)
                switchPadding = ui.dp(12)
                minHeight = ui.dp(48)
                isChecked = checked
            }
            addView(
                Switch(activityContext).apply {
                    bindOption("Swipe up to dismiss", data().lockScreenSwipeEnabled)
                    setOnCheckedChangeListener { _, checked ->
                        data().lockScreenSwipeEnabled = checked
                        save()
                    }
                }
            )
            addView(
                object : Switch(activityContext) {
                        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
                            super.onWindowFocusChanged(hasWindowFocus)
                            if (hasWindowFocus) isChecked = Settings.canDrawOverlays(context)
                        }
                    }
                    .apply {
                        bindOption("Show from other apps", Settings.canDrawOverlays(context))
                        setOnCheckedChangeListener { _, checked ->
                            // Only Android can change this grant.
                            val granted = Settings.canDrawOverlays(context)
                            if (checked == granted) return@setOnCheckedChangeListener
                            isChecked = granted
                            val permission =
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}"),
                                )
                            try {
                                context.startActivity(permission)
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(
                                        context,
                                        "Appear on top unavailable",
                                        Toast.LENGTH_LONG,
                                    )
                                    .show()
                            }
                        }
                    }
            )
        }

    private fun progressionCard() =
        toggleCardWithOptions(
            "Progression",
            PROGRESSION_DESCRIPTION,
            data().progression.enabled,
            onChange = { enabled ->
                data().progression = data().progression.copy(enabled = enabled)
                save()
            },
        ) {
            addView(ui.fieldLabel("Sessions before increasing"))
            addView(
                ui.numberField("Sessions").apply {
                    contentDescription = "Sessions before increasing"
                    setText(data().progression.sessions.toString())
                    doAfterTextChanged {
                        val count = it.toString().toIntOrNull()
                        if (count == null || count <= 0) {
                            error = "Enter a positive whole number"
                        } else {
                            error = null
                            if (count != data().progression.sessions) {
                                data().progression = data().progression.copy(sessions = count)
                                save()
                            }
                        }
                    }
                }
            )
            addView(
                ui.metaText(
                    "Repeat the same result with at most 14 days between sessions. Each tag counts separately."
                )
            )
            for (kind in ProgressionKind.entries) {
                fun summary() =
                    "${kind.label}\n${progressionSummary(kind, data().progression.rule(kind))}"
                val button = ui.actionButton(summary(), secondary = true) {}
                button.setOnClickListener {
                    editProgressionRule(kind) { button.text = summary() }
                }
                addView(
                    button,
                    LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        .apply { topMargin = ui.dp(8) },
                )
            }
        }

    fun editExerciseProgression(
        exercise: Exercise,
        tag: String?,
        routineItem: RoutineExercise? = null,
        onSaved: () -> Unit = {},
    ) {
        editProgressionRule(
            ProgressionKind.forExercise(exercise),
            ProgressionKey(exercise.id, tag),
            listOfNotNull(exercise.name, tag).joinToString(" · "),
            routineItem,
            onSaved,
        )
    }

    private class ProgressionForm(val view: LinearLayout, val commit: () -> Boolean)

    private fun editProgressionRule(
        kind: ProgressionKind,
        key: ProgressionKey? = null,
        title: String = kind.label,
        routineItem: RoutineExercise? = null,
        onSaved: () -> Unit,
    ) {
        val body =
            LinearLayout(activityContext).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(24), 0, ui.dp(24), ui.dp(8))
            }
        var form = progressionForm(kind, key, routineItem)
        if (routineItem != null) {
            val routineForm = form
            val exerciseForm by lazy { progressionForm(kind, key, null) }
            val scope =
                ui.choiceGroup(listOf("Routine", "Exercise"), 0).apply {
                    isBaselineAligned = false
                    gravity = Gravity.CENTER_VERTICAL
                }
            body.addView(scope)
            scope.setOnCheckedChangeListener { group, _ ->
                body.removeView(form.view)
                form = if (ui.selectedChoice(group) == 0) routineForm else exerciseForm
                body.addView(form.view)
            }
        }
        body.addView(form.view)
        val dialog =
            AlertDialog.Builder(activityContext)
                .setTitle(title)
                .setView(ScrollView(activityContext).apply { addView(body) })
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null)
                .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (form.commit()) {
                save()
                dialog.dismiss()
                onSaved()
            }
        }
    }

    private fun progressionForm(
        kind: ProgressionKind,
        key: ProgressionKey?,
        routineItem: RoutineExercise?,
    ): ProgressionForm {
        val settings = data().progression
        val exerciseOverride = key?.let { settings.overrideFor(it, kind) }
        val inherited = exerciseOverride.takeIf { routineItem != null }
        val custom =
            if (routineItem == null) exerciseOverride
            else routineItem.progressionOverride?.takeIf { it.kind == kind }
        val defaultRule = inherited?.rule ?: settings.rule(kind)
        val defaultSessions = inherited?.sessions ?: settings.sessions
        val rule = custom?.rule ?: defaultRule
        val body = LinearLayout(activityContext).apply { orientation = LinearLayout.VERTICAL }
        val fields =
            LinearLayout(activityContext).apply {
                orientation = LinearLayout.VERTICAL
            }
        var useDefaults = key != null && custom == null
        if (key != null) {
            val summary =
                ui.metaText(
                    progressionSummary(kind, defaultRule) +
                        "\nSessions before increasing · $defaultSessions"
                )
            fun showDefaults(enabled: Boolean) {
                useDefaults = enabled
                summary.visibility = if (enabled) View.VISIBLE else View.GONE
                fields.visibility = if (enabled) View.GONE else View.VISIBLE
            }
            val label = if (inherited == null) "Use global defaults" else "Use exercise defaults"
            body.addToggle(label, useDefaults, onChange = ::showDefaults)
            body.addView(summary)
            showDefaults(useDefaults)
        }
        body.addView(fields)
        fun field(label: String, value: String, decimal: Boolean = false) =
            (if (decimal) ui.decimalField(label) else ui.numberField(label)).apply {
                contentDescription = label
                setText(value)
                fields.addView(ui.fieldLabel(label))
                fields.addView(this)
            }
        val step = field("Increase (${kind.unit})", rule.step.toString())
        val min =
            if (kind.weighted) field("Reset to (${kind.unit})", rule.minimum.toString()) else null
        val max =
            if (kind.weighted)
                field("Increase weight when all sets reach (${kind.unit})", rule.maximum.toString())
            else null
        val kg =
            if (kind.weighted) field("Weight increase (kg)", formatWeight(rule.weightStep), true)
            else null
        val sessions =
            if (key != null)
                field(
                    "Sessions before increasing",
                    (custom?.sessions ?: defaultSessions).toString(),
                )
            else null
        var gradual = rule.gradual
        if (kind.weighted) {
            fields.addToggle("Increase one set at a time", gradual) { gradual = it }
        }
        fun setOverride(key: ProgressionKey, value: ProgressionOverride?) {
            if (routineItem != null) {
                routineItem.progressionOverride = value
            } else {
                val overrides =
                    if (value == null) settings.overrides - key
                    else settings.overrides + (key to value)
                data().progression = settings.copy(overrides = overrides)
            }
        }
        return ProgressionForm(body) {
            if (key != null && useDefaults) {
                setOverride(key, null)
                return@ProgressionForm true
            }
            val count = sessions?.text?.toString()?.toIntOrNull() ?: 0
            if (sessions != null && count <= 0) {
                sessions.error = "Enter a positive whole number"
                sessions.requestFocus()
                return@ProgressionForm false
            }
            val updated =
                ProgressionRule(
                    step.text.toString().toIntOrNull() ?: 0,
                    min?.text?.toString()?.toIntOrNull() ?: 0,
                    max?.text?.toString()?.toIntOrNull() ?: 0,
                    kg?.let { parseWeight(it.text.toString()) } ?: 0.0,
                    gradual,
                )
            if (!kind.valid(updated)) {
                when {
                    updated.step <= 0 -> step.error = "Enter a positive whole number"
                    updated.minimum <= 0 -> min?.error = "Enter a positive whole number"
                    updated.maximum < updated.minimum ->
                        max?.error = "Must be at least ${updated.minimum}"
                    else -> kg?.error = "Enter a positive weight"
                }
                return@ProgressionForm false
            }
            if (key == null) {
                data().progression = settings.copy(rules = settings.rules + (kind to updated))
            } else {
                setOverride(key, ProgressionOverride(kind, updated, count))
            }
            true
        }
    }

    private fun suggestedWorkoutsCard() =
        toggleCardWithOptions(
            "Suggested workouts",
            SUGGESTED_WORKOUTS_DESCRIPTION,
            data().suggestedWorkoutsEnabled,
            onSuggestedWorkoutsChanged,
        ) {
            val lookbackLabel = "Suggested workout lookback"
            addView(ui.fieldLabel(lookbackLabel))
            addView(
                ui.textField(DEFAULT_SUGGESTED_WORKOUT_LOOKBACK).apply {
                    contentDescription = lookbackLabel
                    setText(data().suggestedWorkoutLookback)
                    setSelectAllOnFocus(true)
                    doAfterTextChanged {
                        val value = it.toString()
                        if (suggestedWorkoutLookbackPattern.matches(value)) {
                            error = null
                            if (value != data().suggestedWorkoutLookback) {
                                data().suggestedWorkoutLookback = value
                                save()
                            }
                        } else {
                            error = "Use a duration like 3d, 4w, or 1m"
                        }
                    }
                }
            )
            addView(ui.metaText("d = days, w = weeks, m = months"))

            val setsLabel = "Suggested workout sets"
            addView(ui.fieldLabel(setsLabel))
            addView(
                ui.numberField(DEFAULT_SUGGESTED_WORKOUT_SETS.toString()).apply {
                    contentDescription = setsLabel
                    setText(data().suggestedWorkoutSets.toString())
                    doAfterTextChanged {
                        val sets = it.toString().toIntOrNull()
                        if (sets == null || sets < 1) {
                            error = "Enter a positive whole number"
                        } else {
                            error = null
                            if (sets != data().suggestedWorkoutSets) {
                                data().suggestedWorkoutSets = sets
                                save()
                            }
                        }
                    }
                }
            )
        }

    private fun hevySettingsCard(): View = ui.card {
        addView(ui.titleText("Hevy export"))
        addView(
            ui.metaText(
                "Use tokens from the same Hevy session. Refreshing a browser session may sign it out."
            )
        )
        var savedToken = hevySettings.accessToken
        var savedRefresh = hevySettings.refreshToken
        val tokenField =
            ui.textField("Bearer token").apply {
                setText(savedToken)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                contentDescription = "Hevy bearer token"
            }
        val refreshField =
            ui.textField("Refresh token (optional, for auto renewal)").apply {
                setText(savedRefresh)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                contentDescription = "Hevy refresh token"
            }
        listOf(tokenField, refreshField).forEach { field ->
            addView(field, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) })
        }
        addView(
            ui.actionButton("Save Hevy tokens", secondary = true) {
                val access = normalizeHevyBearer(tokenField.text.toString())
                val refresh = refreshField.text.toString().trim()
                if (access != savedToken || refresh != savedRefresh) {
                    // A new bearer token may belong to a different session.
                    hevySettings.saveTokenPair(access, if (refresh == savedRefresh) "" else refresh)
                    savedToken = hevySettings.accessToken
                    savedRefresh = hevySettings.refreshToken
                    tokenField.setText(savedToken)
                    refreshField.setText(savedRefresh)
                }
                Toast.makeText(activityContext, "Hevy tokens saved", Toast.LENGTH_SHORT).show()
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(10) },
        )
    }

    private fun mcpSettings(): View = ui.card {
        val details = LinearLayout(activityContext).apply { orientation = LinearLayout.VERTICAL }
        addToggle("MCP server", data().mcpEnabled) { enabled ->
            data().mcpEnabled = enabled
            save()
            onMcpChanged()
            if (enabled) details.addMcpDetails() else details.removeAllViews()
        }
        if (data().mcpEnabled) details.addMcpDetails()
        addView(details)
    }

    private fun LinearLayout.addMcpHeading(title: String) {
        addView(
            View(activityContext).apply {
                setBackgroundColor(ui.color(R.color.sage))
                alpha = 0.3f
            },
            LinearLayout.LayoutParams(-1, ui.dp(1)).apply {
                topMargin = ui.dp(14)
                bottomMargin = ui.dp(8)
            },
        )
        addView(ui.accentText(title).apply { isAccessibilityHeading = true })
    }

    private fun LinearLayout.addMcpDetails() {
        addMcpHeading("Network access")
        addMcpNetworkSettings()
        addMcpHeading("HTTPS certificate")
        addView(
            ui.horizontalActions(
                ui.smallButton("Download PEM", mcpSecurity::download),
                ui.smallButton("Regenerate", mcpSecurity::regenerate),
            )
        )
        addMcpHeading("Authentication")
        addMcpAuthentication()
        addMcpHeading("API keys")
        addMcpKeys()
        if (mcpSecurity.startFailed) return
        val urls = LinearLayout(activityContext).apply { orientation = LinearLayout.VERTICAL }
        urls.doOnAttach {
            mcpSecurity.onAddressesChanged = { urls.showMcpUrls() }
            urls.showMcpUrls()
            urls.doOnDetach { mcpSecurity.onAddressesChanged = null }
        }
        addView(urls)
    }

    private fun LinearLayout.addMcpNetworkSettings() {
        if (mcpSecurity.startFailed)
            addView(ui.metaText("MCP could not start. Check the port and certificate."))
        addView(
            LinearLayout(activityContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    ui.titleText("Port"),
                    LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        .apply { marginEnd = ui.dp(12) },
                )
                val portField =
                    ui.numberField("Port").apply {
                        setText(data().mcpPort.toString())
                        contentDescription = "MCP port"
                    }
                addView(
                    portField,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = ui.dp(12)
                    },
                )
                addView(
                    ui.actionButton("Apply", secondary = true) {
                        val port = portField.text.toString().toIntOrNull()
                        if (port == null || port !in 1..65535) {
                            portField.error = "Use a port from 1 to 65535"
                        } else if (port != data().mcpPort) {
                            onMcpPortChange(port) {
                                if (
                                    portField.isAttachedToWindow &&
                                        portField.text.toString().toIntOrNull() == port
                                )
                                    portField.error = "Port unavailable"
                            }
                        }
                    }
                )
            },
            LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                .apply {
                    topMargin = ui.dp(12)
                },
        )
        for (network in McpNetwork.entries) {
            val heading = ui.titleText(network.label)
            val row =
                if (network == McpNetwork.TAILSCALE) {
                    LinearLayout(activityContext).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(heading)
                        addView(
                            ui.metaText(McpNetwork.vpnRanges.joinToString(", ")),
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = ui.dp(10) },
                        )
                    }
                } else heading
            addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) })
            val current = data().mcpNetworks.getValue(network)
            val group = ui.choiceGroup(McpTransport.entries.map { it.label }, current.ordinal)
            McpTransport.entries.forEach { mode ->
                group.getChildAt(mode.ordinal).contentDescription = "${network.label} ${mode.label}"
            }
            group.setOnCheckedChangeListener { _, _ ->
                val selected = McpTransport.entries[ui.selectedChoice(group)]
                if (selected == current) return@setOnCheckedChangeListener
                data().mcpNetworks = data().mcpNetworks + (network to selected)
                save()
                onMcpChanged()
                onRefresh()
            }
            addView(group)
        }
        if (McpTransport.HTTP in data().mcpNetworks.values) {
            addView(
                ui.metaText(
                    "HTTP sends data and keys in cleartext. Use USB or an encrypted tunnel."
                )
            )
        }
        if (
            data().mcpNetworks[McpNetwork.LAN] != McpTransport.OFF &&
                mcpSecurity.needsLocalPermission()
        ) {
            addView(
                ui.actionButton("Allow local network", secondary = true) {
                    mcpSecurity.allowLocalNetwork()
                },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) },
            )
        }
    }

    private fun LinearLayout.addMcpAuthentication() {
        addToggle("Require API key", data().mcpAuth) { enabled ->
            data().mcpAuth = enabled
            save()
            onMcpChanged()
            onRefresh()
        }
        if (!data().mcpAuth) {
            addView(
                ui.metaText(
                    "Anyone who can reach the server can use the tools allowed without a key."
                )
            )
            addView(
                ui.actionButton("Permissions without a key", secondary = true) {
                    mcpSecurity.editPermissions(
                        "Permissions without a key",
                        data().mcpPermissions,
                    ) {
                        data().mcpPermissions = it
                        save()
                    }
                },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) },
            )
        }
    }

    private fun LinearLayout.addMcpKeys() {
        val grants = runCatching { mcpSecurity.keys.permissionsByName() }.getOrNull()
        when {
            grants == null -> addView(ui.metaText("Could not load API keys"))
            grants.isEmpty() -> addView(ui.metaText("No API keys yet"))
            else ->
                addView(
                    LinearLayout(activityContext).apply {
                        orientation = LinearLayout.VERTICAL
                        dividerDrawable =
                            GradientDrawable().apply {
                                setColor(ui.color(R.color.charcoal_surface_high))
                                setSize(-1, ui.dp(1))
                            }
                        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
                        grants.forEach { (name, permissions) ->
                            addView(apiKeyRow(name, permissions))
                        }
                    }
                )
        }
        addView(
            ui.actionButton("Add API key", secondary = true) { mcpSecurity.addKey(ui) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) },
        )
    }

    private fun apiKeyRow(name: String, permissions: Set<String>): View =
        LinearLayout(activityContext).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(
                ui.metaText(name).apply {
                    textSize = 16f
                    setTextColor(ui.color(R.color.cream))
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                    tooltipText = name
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            fun action(label: String, icon: Int, tint: Int, click: () -> Unit) {
                addView(
                    ImageButton(activityContext, null, android.R.attr.borderlessButtonStyle).apply {
                        setImageResource(icon)
                        imageTintList = ColorStateList.valueOf(ui.color(tint))
                        val inset = ui.dp(13)
                        setPadding(inset, inset, inset, inset)
                        contentDescription = label
                        tooltipText = label
                        setOnClickListener { click() }
                    },
                    LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)).apply {
                        marginStart = ui.dp(6)
                    },
                )
            }
            action("Permissions for $name", R.drawable.ic_permissions, R.color.sage) {
                mcpSecurity.editPermissions("Permissions · $name", permissions) {
                    mcpSecurity.keys.updatePermissions(name, it)
                }
            }
            action("Revoke $name", R.drawable.ic_delete, R.color.coral) { mcpSecurity.revoke(name) }
        }

    private fun LinearLayout.showMcpUrls() {
        removeAllViews()
        val urls =
            data().mcpNetworks.urls(data().mcpPort, mcpSecurity.interfaces?.addresses.orEmpty())
        if (urls.isEmpty()) return
        addMcpHeading("Server URLs")
        urls.forEach { url ->
            addView(ui.metaText(url).apply { setTextIsSelectable(true) })
        }
    }
}
