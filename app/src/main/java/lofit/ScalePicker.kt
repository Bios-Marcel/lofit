package lofit

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

internal class ScaleOption(
    val label: String,
    val scanner: ScaleScanner<*>,
    val searchHint: String = "Looking for $label scales…",
    val select: (ScaleDevice) -> Unit,
)

internal fun showScalePicker(
    context: Context,
    ui: LofitViews,
    title: String,
    models: List<ScaleOption>,
    onDismiss: () -> Unit = {},
): AlertDialog {
    require(models.isNotEmpty())
    val body =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8))
        }
    val modelPicker =
        Spinner(context, Spinner.MODE_DROPDOWN).apply {
            id = View.generateViewId()
            minimumHeight = ui.dp(48)
            adapter =
                ArrayAdapter(context, android.R.layout.simple_spinner_item, models.map { it.label })
                    .apply {
                        setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                    }
        }
    body.addView(ui.fieldLabel("Scale model").apply { labelFor = modelPicker.id })
    body.addView(modelPicker)
    val status = ui.metaText("")
    body.addView(status)
    val devices = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    body.addView(devices)
    val dialog =
        AlertDialog.Builder(context)
            .setTitle(title)
            .setView(ScrollView(context).apply { addView(body) })
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Scan again", null)
            .show()
    val handler = Handler(Looper.getMainLooper())
    var generation = 0
    var model = models.first()
    fun stop() {
        generation++
        model.scanner.stop()
        handler.removeCallbacksAndMessages(null)
    }
    val lifecycle = (context as? LifecycleOwner)?.lifecycle
    val observer =
        object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) = dialog.dismiss()
        }
    lifecycle?.addObserver(observer)
    dialog.setOnDismissListener {
        lifecycle?.removeObserver(observer)
        stop()
        onDismiss()
    }
    fun scan(selected: ScaleOption) {
        stop()
        model = selected
        val token = generation
        status.text = selected.searchHint
        devices.removeAllViews()
        val seen = mutableSetOf<String>()
        handler.postDelayed(
            {
                stop()
                status.text =
                    if (seen.isEmpty())
                        "No scales found. Turn on your ${selected.label} and scan again."
                    else "Scan ended · select your scale"
            },
            30_000,
        )
        selected.scanner.start(
            null,
            { device, _ ->
                if (token == generation && seen.add(device.address)) {
                    status.text = "Select your scale"
                    devices.addView(
                        ui.actionButton("${device.name}\n${device.address}", secondary = true) {
                            dialog.dismiss()
                            selected.select(device)
                        },
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12) },
                    )
                }
            },
            { message ->
                if (token == generation) {
                    stop()
                    status.text = message
                }
            },
        )
    }
    modelPicker.onItemSelectedListener =
        object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>,
                view: View?,
                position: Int,
                id: Long,
            ) {
                if (dialog.isShowing && models[position] !== model) scan(models[position])
            }

            override fun onNothingSelected(parent: AdapterView<*>) = Unit
        }
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { scan(model) }
    scan(model)
    return dialog
}
