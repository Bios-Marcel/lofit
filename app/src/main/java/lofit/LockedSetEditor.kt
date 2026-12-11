package lofit

import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible

/** Keep the same fields (including cursor and partial input) across notification timer updates. */
internal class LockedSetEditor(
    private val activity: WorkoutLockActivity,
    ui: LofitViews,
    private val service: WorkoutVoiceService,
    private val workoutId: String,
) : LinearLayout(activity) {
    private val views = PlannedSetViews(activity, ui) { false }
    private var editingId: String? = null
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
        if (id == editingId && running == measuring) return
        if (hasFocus()) {
            WindowCompat.getInsetsController(activity.window, this)
                .hide(WindowInsetsCompat.Type.ime())
            requestFocus()
        }
        removeAllViews()
        checks.clear()
        editingId = null
        running = measuring
        isVisible = false
        if (id == null) return
        val (item, set) = session.currentSetForEdit(workoutId, id) ?: return
        val exercise =
            service.runtime.repository.data.exercises.firstOrNull { it.id == item.exerciseId }
                ?: return
        editingId = id
        val draft = set.copy()
        val timed = exercise.type.tracksDuration
        // The large live timer owns the elapsed value until measurement stops.
        val showActive = timed && !running
        addView(views.plannedSetHeader(exercise, showActiveHold = showActive))
        addView(
            views.plannedSetEditor(
                exercise,
                draft,
                item.plannedSets.indexOf(set),
                showActiveHold = showActive,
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
                onChanged = { service.editCurrentSet(workoutId, draft) },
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

    fun canComplete(setId: String?) = setId != null && editingId == setId && checks.all { it() }
}
