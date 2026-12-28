package lofit

import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding

/** Keep the same fields (including cursor and partial input) across notification timer updates. */
internal class LockedSetEditor(
    private val activity: WorkoutLockActivity,
    private val ui: LofitViews,
    private val service: WorkoutVoiceService,
    private val workoutId: Long,
) : LinearLayout(activity) {
    private val views = PlannedSetViews(activity, ui) { false }
    private var editingSet: PlannedSet? = null
    private var running = false
    private val checks = mutableListOf<() -> Boolean>()

    init {
        orientation = VERTICAL
        isVisible = false
        isFocusableInTouchMode = true
    }

    fun bind(state: WorkoutVoiceNotificationState) {
        val id = state.setId?.takeIf { state.canComplete && state.restEndsAt == null }
        val session = service.runtime.session
        val measuring = id != null && session.isRunning(id)
        if (
            id == editingSet?.id &&
                running == measuring &&
                (id == null || editingSet?.targetZone == state.targetZone)
        )
            return
        if (hasFocus()) {
            WindowCompat.getInsetsController(activity.window, this)
                .hide(WindowInsetsCompat.Type.ime())
            requestFocus()
        }
        removeAllViews()
        checks.clear()
        editingSet = null
        running = measuring
        isVisible = false
        if (id == null) return
        val (item, set) = session.currentSetForEdit(workoutId, id) ?: return
        val exercise =
            service.runtime.repository.data.exercises.firstOrNull { it.id == item.exerciseId }
                ?: return
        val draft = set.copy()
        editingSet = draft
        val timed = exercise.type.tracksDuration
        // The large live timer owns the elapsed value until measurement stops.
        val showActive = timed && !running
        addView(
            views.plannedSetHeader(exercise, showActiveHold = showActive).apply {
                layoutParams.height = ui.dp(28)
                updatePadding(bottom = 0)
            }
        )
        addView(
            views.plannedSetEditor(
                exercise,
                draft,
                item.plannedSets.indexOf(set),
                showActiveHold = showActive,
                compactRow = true,
                onWeightReady = { field ->
                    validate(field, "Enter a weight") { parseWeight(it) != null }
                },
                onAmountReady = { field ->
                    when {
                        running && timed -> field.isEnabled = false
                        timed ->
                            validate(field, "Enter a goal time") {
                                (parseDurationInput(it) ?: 0) > 0
                            }
                        else -> validate(field, "Enter repetitions") { (it.toIntOrNull() ?: 0) > 0 }
                    }
                },
                onActiveAmountReady = { field ->
                    validate(field, "Enter active time") { parseDurationInput(it) != null }
                },
                onChanged = {
                    // Soft keyboard input need not dispatch a touch or key event to the activity.
                    activity.keepBrightUntilSleep()
                    service.editCurrentSet(workoutId, draft)
                },
            )
        )
        isVisible = true
    }

    private fun validate(field: EditText, message: String, valid: (String) -> Boolean) {
        checks.add {
            val ok = valid(field.text.toString())
            if (!ok) {
                field.requestFocus()
                field.error = message
            }
            ok
        }
    }

    fun canComplete(setId: Long?) = setId != null && editingSet?.id == setId && checks.all { it() }
}
