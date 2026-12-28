package lofit

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

internal class RestBar(
    context: Context,
    ui: LofitViews,
    subtract: () -> Unit,
    add: () -> Unit,
    skip: () -> Unit,
) : LinearLayout(context) {
    private var resting: Boolean? = null
    private val time =
        TextView(context).apply {
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
        }
    private val heartRate =
        TextView(context).apply {
            textSize = 16f
            visibility = GONE
        }
    private val subtractButton = ui.smallButton("−15", subtract)
    private val skipButton = ui.smallButton("Skip", skip)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ui.dp(14), ui.dp(8), ui.dp(10), ui.dp(8))
        contentDescription = "Rest timer overlay"
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        addView(
            LinearLayout(context).apply {
                orientation = VERTICAL
                addView(heartRate)
                addView(time)
            },
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
        )
        addView(subtractButton, LayoutParams(ui.dp(56), ui.dp(48)))
        addView(
            ui.smallButton("+15", add),
            LayoutParams(ui.dp(56), ui.dp(48)).apply { marginStart = ui.dp(6) },
        )
        addView(skipButton, LayoutParams(ui.dp(64), ui.dp(48)).apply { marginStart = ui.dp(6) })
    }

    fun bind(remaining: String?, showHeartRate: Boolean, bpm: Int?) {
        val active = remaining != null
        if (resting != active) {
            resting = active
            setBackgroundColor(
                context.getColor(if (active) R.color.coral_dark else R.color.rest_idle)
            )
            val textColor = context.getColor(if (active) R.color.cream else R.color.charcoal)
            time.setTextColor(textColor)
            heartRate.setTextColor(textColor)
            subtractButton.isEnabled = active
            skipButton.isEnabled = active
        }
        heartRate.visibility = if (showHeartRate) VISIBLE else GONE
        val rate =
            if (showHeartRate) context.getString(R.string.live_heart_rate, bpm?.toString() ?: "—")
            else ""
        if (heartRate.text != rate) heartRate.text = rate
        val label = "Rest ${remaining ?: "00"}"
        if (time.text != label) time.text = label
    }
}
