package lofit

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged

internal class SettingsScreen(
    private val activityContext: Context,
    private val ui: LofitViews,
    private val data: () -> AppData,
    private val save: () -> Unit,
    private val hevySettings: HevySettings,
    private val onSuggestedWorkoutsChanged: (Boolean) -> Unit,
    private val onHealthChanged: (Boolean) -> Unit,
    private val onMcpChanged: () -> Unit,
    private val onMcpPortChange: (Int) -> Boolean,
    private val craneScaleSettings: () -> View,
    private val onCreateBackup: () -> Unit,
    private val onRestoreBackup: () -> Unit,
    private val onRefresh: () -> Unit,
) {
    fun genderChoice(
        selected: BiologicalGender,
        onChange: (BiologicalGender) -> Unit,
    ): View = ui.card {
        addView(ui.titleText("Biological gender"))
        addView(ui.metaText("Only changes appearances in the app."))
        addView(
            ui.choiceGroup(BiologicalGender.entries.map { it.label }, selected.ordinal).apply {
                setOnCheckedChangeListener { group, _ ->
                    onChange(BiologicalGender.entries[ui.selectedChoice(group)])
                }
            }
        )
    }

    fun healthIntegrationChoice(enabled: Boolean, onChange: (Boolean) -> Unit): View = ui.card {
        addHealthConnectToggle(enabled, onChange)
    }

    private fun LinearLayout.addHealthConnectToggle(enabled: Boolean, onChange: (Boolean) -> Unit) {
        addView(
            LinearLayout(activityContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    ui.titleText("Health Connect"),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(
                    Switch(activityContext).apply {
                        isChecked = enabled
                        minWidth = ui.dp(72)
                        minHeight = ui.dp(48)
                        contentDescription = "Android health integration"
                        setOnCheckedChangeListener { _, checked -> onChange(checked) }
                    }
                )
            }
        )
        addView(ui.metaText("Save weight and average heart rate with workouts."))
    }

    fun recordCelebrationsChoice(enabled: Boolean, onChange: (Boolean) -> Unit): View = ui.card {
        addView(
            LinearLayout(activityContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    ui.titleText("Record celebrations"),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = ui.dp(12)
                    },
                )
                addView(
                    Switch(activityContext).apply {
                        isChecked = enabled
                        minWidth = ui.dp(72)
                        minHeight = ui.dp(48)
                        contentDescription = "Record celebrations"
                        setOnCheckedChangeListener { _, checked -> onChange(checked) }
                    }
                )
            }
        )
        addView(ui.metaText("Show record popups and play a victory sound."))
    }

    fun settingsScreen(): View =
        ui.page("Settings") { body ->
            body.addView(
                settingsSection("Profile") {
                    addView(
                        genderChoice(data().biologicalGender) {
                            data().biologicalGender = it
                            save()
                        }
                    )
                }
            )
            body.addView(
                settingsSection("Workouts") {
                    addView(
                        recordCelebrationsChoice(data().recordCelebrationsEnabled) {
                            data().recordCelebrationsEnabled = it
                            save()
                        }
                    )
                    addView(soundCuesCard())
                    addView(
                        ui.card {
                            addView(
                                Switch(activityContext).apply {
                                    ui.titleText("Lock screen controls", this)
                                    switchPadding = ui.dp(12)
                                    minHeight = ui.dp(48)
                                    isChecked = data().lockScreenControlsEnabled
                                    setOnCheckedChangeListener { _, enabled ->
                                        data().lockScreenControlsEnabled = enabled
                                        save()
                                    }
                                }
                            )
                        }
                    )
                    val suggestionOptions = suggestedWorkoutOptions()
                    addView(
                        ui.card {
                            addView(
                                Switch(activityContext).apply {
                                    ui.titleText("Suggested workouts", this)
                                    switchPadding = ui.dp(12)
                                    minHeight = ui.dp(48)
                                    isChecked = data().suggestedWorkoutsEnabled
                                    setOnCheckedChangeListener { _, enabled ->
                                        onSuggestedWorkoutsChanged(enabled)
                                        suggestionOptions.visibility =
                                            if (enabled) View.VISIBLE else View.GONE
                                    }
                                }
                            )
                            addView(ui.metaText("Save workout locations for nearby suggestions."))
                        }
                    )
                    addView(suggestionOptions)
                }
            )
            body.addView(
                settingsSection("Integrations") {
                    addView(craneScaleSettings())
                    addView(healthConnectSettingsCard())
                    addView(hevySettingsCard())
                }
            )
            body.addView(
                settingsSection("Data") {
                    addView(backupSettingsCard())
                }
            )
            body.addView(
                settingsSection("Advanced") {
                    addView(
                        ui.card {
                            addView(
                                Switch(activityContext).apply {
                                    text = "Debug mode"
                                    minHeight = ui.dp(48)
                                    isChecked = data().debugMode
                                    setOnCheckedChangeListener { _, enabled ->
                                        data().debugMode = enabled
                                        save()
                                    }
                                }
                            )
                        }
                    )
                    addView(mcpSettings())
                }
            )
            body.addView(
                ui.metaText("v${BuildConfig.VERSION_NAME}").apply {
                    gravity = Gravity.CENTER
                    setPadding(0, ui.dp(16), 0, 0)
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

    private fun soundCuesCard(): View = ui.card {
        addView(
            LinearLayout(activityContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    LinearLayout(activityContext).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(ui.titleText("Sound cues"))
                        addView(ui.metaText("Play rest and hold sounds. Cues always vibrate."))
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = ui.dp(12)
                    },
                )
                addView(
                    Switch(activityContext).apply {
                        isChecked = data().soundCuesEnabled
                        textOn = "On"
                        textOff = "Off"
                        isClickable = true
                        isFocusable = true
                        minWidth = ui.dp(72)
                        textSize = 14f
                        contentDescription = "Sound cues"
                        setOnCheckedChangeListener { _, enabled ->
                            data().soundCuesEnabled = enabled
                            save()
                        }
                    }
                )
            }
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

    private fun backupSettingsCard(): View = ui.card {
        val padding = ui.dp(16)
        setPadding(padding, padding, padding, padding)
        addView(ui.titleText("Backup and restore").apply { isAccessibilityHeading = true })
        addView(
            ui.actionButton("Create backup", secondary = true, action = onCreateBackup),
            LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                .apply { topMargin = ui.dp(14) },
        )
        addView(
            ui.actionButton("Restore backup", secondary = true, action = onRestoreBackup),
            LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                .apply { topMargin = ui.dp(10) },
        )
    }

    private fun suggestedWorkoutOptions(): View =
        LinearLayout(activityContext).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (data().suggestedWorkoutsEnabled) View.VISIBLE else View.GONE
            addView(
                ui.card {
                    val label = "Suggested workout lookback"
                    addView(ui.titleText(label))
                    addView(ui.metaText("d = days, w = weeks, m = months"))
                    addView(
                        ui.textField(DEFAULT_SUGGESTED_WORKOUT_LOOKBACK).apply {
                            contentDescription = label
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
                }
            )
            addView(
                ui.card {
                    val label = "Suggested workout sets"
                    addView(ui.titleText(label))
                    addView(
                        ui.numberField(DEFAULT_SUGGESTED_WORKOUT_SETS.toString()).apply {
                            contentDescription = label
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
            )
        }

    private fun hevySettingsCard(): View = ui.card {
        addView(ui.titleText("Hevy export"))
        addView(
            ui.metaText(
                "Use access and refresh tokens from one Hevy session, or a Hevy Pro API key. Refreshing a browser session may sign it out."
            )
        )
        val initialToken = hevySettings.accessToken
        val initialRefresh = hevySettings.refreshToken
        val initialKey = hevySettings.apiKey
        val tokenField =
            ui.textField("Bearer token").apply {
                setText(initialToken)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                contentDescription = "Hevy bearer token"
            }
        val keyField =
            ui.textField("API key (optional)").apply {
                setText(initialKey)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                contentDescription = "Hevy API key"
            }
        val refreshField =
            ui.textField("Refresh token (for auto renewal)").apply {
                setText(initialRefresh)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                contentDescription = "Hevy refresh token"
            }
        listOf(tokenField, refreshField, keyField).forEach { field ->
            addView(
                field,
                LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    .apply { bottomMargin = ui.dp(10) },
            )
        }
        addView(
            ui.actionButton("Save Hevy tokens", secondary = true) {
                val access = tokenField.text.toString().trim()
                val refresh = refreshField.text.toString().trim()
                val accessChanged =
                    access.replace(Regex("^Bearer\\s+", RegexOption.IGNORE_CASE), "") !=
                        initialToken
                val refreshChanged = refresh != initialRefresh
                if (accessChanged || refreshChanged) {
                    hevySettings.saveTokenPair(
                        access,
                        if (accessChanged && !refreshChanged) "" else refresh,
                    )
                    refreshField.setText(hevySettings.refreshToken)
                }
                hevySettings.apiKey =
                    if (accessChanged && keyField.text.toString() == initialKey) ""
                    else keyField.text.toString()
                keyField.setText(hevySettings.apiKey)
                Toast.makeText(activityContext, "Hevy tokens saved", Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun mcpSettings(): View = ui.card {
        addView(
            LinearLayout(activityContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    ui.titleText("MCP server"),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = ui.dp(12)
                    },
                )
                addView(
                    Switch(activityContext).apply {
                        isChecked = data().mcpEnabled
                        minWidth = ui.dp(72)
                        contentDescription = "MCP server"
                        setOnCheckedChangeListener { _, enabled ->
                            data().mcpEnabled = enabled
                            save()
                            onMcpChanged()
                            onRefresh()
                        }
                    }
                )
            }
        )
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
                            if (!onMcpPortChange(port)) {
                                portField.error = "Port unavailable"
                                return@actionButton
                            }
                            data().mcpPort = port
                            save()
                            onRefresh()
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
        if (data().mcpEnabled) {
            McpHttpServer.urls(data().mcpPort).forEachIndexed { index, url ->
                addView(
                    ui.metaText(url).apply { setTextIsSelectable(true) },
                    LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                        .apply {
                            if (index == 0) topMargin = ui.dp(10)
                        },
                )
            }
        }
    }
}
