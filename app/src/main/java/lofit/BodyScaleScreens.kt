package lofit

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnAttach
import androidx.core.view.doOnDetach
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

internal class BodyScaleScreens(
    private val activity: AppCompatActivity,
    private val ui: LofitViews,
    private val repository: LofitRepository,
    private val withBluetooth: (() -> Unit) -> Unit,
    private val refresh: () -> Unit,
    private val scanners: Map<BodyScaleModel, ScaleScanner<BodyScaleReading>> =
        BodyScaleModel.entries.associateWith { it.scanner(activity) },
) {
    private fun select(scale: PairedBodyScale?) {
        repository.data.bodyScale = scale
        repository.save()
        refresh()
    }

    fun settingsCard(): View = ui.card {
        addView(ui.titleText("Body scale"))
        val selected = repository.data.bodyScale
        if (selected != null) {
            addView(ui.metaText(selected.model.label))
            addView(ui.metaText(selected.device.address))
        }
        val action =
            if (selected == null) {
                ui.actionButton("Pair body scale", secondary = true) {
                    withBluetooth {
                        if (!isAttachedToWindow) return@withBluetooth
                        showScalePicker(
                            activity,
                            ui,
                            "Select body scale",
                            scanners.map { (model, scanner) ->
                                ScaleOption(
                                    model.label,
                                    scanner,
                                    "Step on your scale to find it…",
                                ) { device ->
                                    select(PairedBodyScale(model, device))
                                }
                            },
                        )
                    }
                }
            } else ui.actionButton("Forget body scale", secondary = true) { select(null) }
        addView(action, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) })
    }

    fun liveView(onStable: (BodyScaleReading) -> Unit): View {
        val scale =
            repository.data.bodyScale
                ?: return ui.metaText(
                    "Pair a body scale in Settings → Integrations for live weight."
                )
        val scanner = scanners.getValue(scale.model)
        val weight =
            ui.titleText("—").apply {
                setTextColor(ui.color(R.color.coral))
                contentDescription = "Live body weight"
                textSize = 48f
                gravity = Gravity.CENTER
            }
        val status =
            ui.metaText("").apply {
                contentDescription = "Body scale status"
                gravity = Gravity.CENTER
            }
        val waiting = "Step on your scale…"
        var stable: BodyScaleReading? = null
        val stale = Runnable {
            stable = null
            weight.text = "—"
            status.text = "No signal · waiting for scale…"
        }
        var generation = 0
        fun stop() {
            generation++
            stable = null
            scanner.stop()
            weight.removeCallbacks(stale)
            weight.text = "—"
        }
        fun start() {
            stop()
            val token = generation
            status.text = "Bluetooth access needed"
            withBluetooth {
                if (token != generation) return@withBluetooth
                status.text = waiting
                scanner.start(
                    scale.device.address,
                    onReading@{ device, reading ->
                        if (token != generation || device.address != scale.device.address)
                            return@onReading
                        weight.removeCallbacks(stale)
                        if (!reading.stable || reading.kilograms == 0.0) stable = null
                        if (reading.kilograms == 0.0) {
                            weight.text = "—"
                            status.text = waiting
                        } else {
                            val value = formatBodyWeight(reading.kilograms)
                            weight.text = "$value kg"
                            weight.postDelayed(stale, 5_000)
                            if (reading.stable) {
                                // Impedance can arrive later than weight in the same weigh-in.
                                val previous = stable
                                if (
                                    previous?.kilograms != reading.kilograms ||
                                        (reading.impedanceOhms != null && previous != reading)
                                ) {
                                    stable = reading
                                    onStable(reading)
                                }
                            }
                            status.text =
                                when {
                                    !reading.stable -> "Measuring…"
                                    stable?.impedanceOhms == null ->
                                        "Stable · waiting for impedance…"
                                    else -> "Stable · ${stable?.impedanceOhms} Ω"
                                }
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
        }
        val observer =
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = start()

                override fun onStop(owner: LifecycleOwner) = stop()
            }
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            keepScreenOn = true
            addView(weight)
            addView(
                LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(ui.metricIcon(activity, R.drawable.ic_body_scale, R.color.coral))
                    addView(status, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(
                        ui.smallButton("Retry") { start() },
                        LinearLayout.LayoutParams(ui.dp(70), -2).apply { marginStart = ui.dp(8) },
                    )
                }
            )
            doOnAttach {
                activity.lifecycle.addObserver(observer)
                doOnDetach {
                    activity.lifecycle.removeObserver(observer)
                    stop()
                }
            }
        }
    }
}
