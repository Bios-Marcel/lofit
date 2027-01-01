package lofit

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.doOnDetach

internal class HeartRateSettings(
    private val context: Context,
    private val ui: LofitViews,
    private val withBluetooth: (() -> Unit) -> Unit,
    private val workoutMonitor: () -> LiveHeartRate?,
    private val select: (HeartRateSensor?) -> Unit,
) {
    private var picker: AlertDialog? = null
    private var measurement: AlertDialog? = null

    fun card(sensor: HeartRateSensor?): View = ui.card {
        addView(ui.titleText(context.getString(R.string.heart_rate_monitor)))
        if (sensor != null) {
            addView(ui.metaText(sensor.name))
            addView(ui.metaText(sensor.address))
        }
        val button =
            if (sensor == null) {
                pairButton()
            } else {
                ui.actionButton(context.getString(R.string.heart_rate_forget), secondary = true) {
                    select(null)
                }
            }
        addView(button, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) })
    }

    fun pairButton(): View {
        val button =
            ui.actionButton(context.getString(R.string.heart_rate_pair), secondary = true) {}
        button.setOnClickListener {
            withBluetooth { if (button.isAttachedToWindow) choose() }
        }
        return button
    }

    fun measure(sensor: HeartRateSensor, field: EditText) {
        withBluetooth {
            if (!field.isAttachedToWindow) return@withBluetooth
            close()
            val dialog =
                showRestingHeartRate(
                    context,
                    ui,
                    sensor,
                    HeartRateGatt(context),
                    workoutMonitor(),
                ) {
                    field.setText(it.toString())
                }
            measurement = dialog
            dialog.window?.decorView?.doOnDetach {
                if (measurement === dialog) measurement = null
            }
        }
    }

    fun close() {
        measurement?.dismiss()
        measurement = null
        picker?.dismiss()
        picker = null
    }

    @SuppressLint("MissingPermission") // Only opened after the Nearby devices prompt.
    private fun choose() {
        close()
        val handler = Handler(Looper.getMainLooper())
        val gatt = HeartRateGatt(context)
        val seen = mutableSetOf<String>()
        val status = ui.metaText(context.getString(R.string.heart_rate_search))
        val list =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(24), ui.dp(12), ui.dp(24), ui.dp(12))
                addView(status)
            }
        val dialog =
            AlertDialog.Builder(context)
                .setTitle(context.getString(R.string.heart_rate_picker))
                .setView(ScrollView(context).apply { addView(list) })
                .setNegativeButton("Cancel", null)
                .show()
        picker = dialog
        var scanning = true
        val scanner = runCatching {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
        }
            .getOrNull()
        val callback =
            object : ScanCallback() {
                fun stop() {
                    if (!scanning) return
                    scanning = false
                    handler.removeCallbacksAndMessages(null)
                    runCatching { scanner?.stopScan(this) }
                }

                override fun onScanFailed(errorCode: Int) = scanFailed()

                fun scanFailed() {
                    if (!scanning) return
                    stop()
                    status.text = context.getString(R.string.heart_rate_scan_failed)
                }

                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    if (!scanning || !result.isConnectable) return
                    val address = result.device.address
                    if (!seen.add(address)) return
                    val name =
                        result.scanRecord?.deviceName
                            ?: context.getString(R.string.heart_rate_monitor)
                    val sensor = HeartRateSensor(address, name, bonded = false)
                    status.text = context.getString(R.string.heart_rate_select)
                    list.addView(
                        ui.actionButton("$name\n$address", secondary = true) {
                            stop()
                            list.removeViews(1, list.childCount - 1)
                            status.text = context.getString(R.string.heart_rate_connect, name)
                            gatt.connect(
                                sensor,
                                onReady = { verified ->
                                    if (picker === dialog && dialog.isShowing) {
                                        gatt.close()
                                        dialog.dismiss()
                                        select(verified)
                                    }
                                },
                                onReading = {},
                                onFailure = {
                                    status.text = context.getString(R.string.heart_rate_pair_failed)
                                },
                            )
                        },
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) },
                    )
                }
            }
        dialog.setOnDismissListener {
            if (picker === dialog) picker = null
            callback.stop()
            gatt.close()
        }
        try {
            if (scanner == null) return callback.scanFailed()
            scanner.startScan(
                listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(HEART_RATE_SERVICE)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                callback,
            )
            handler.postDelayed(
                {
                    callback.stop()
                    if (seen.isEmpty())
                        status.text = context.getString(R.string.heart_rate_no_monitors)
                },
                15_000,
            )
        } catch (_: RuntimeException) {
            callback.scanFailed()
        }
    }
}
