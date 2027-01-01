package lofit

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import androidx.appcompat.app.AlertDialog

internal fun showRestingHeartRate(
    context: Context,
    ui: LofitViews,
    sensor: HeartRateSensor,
    connection: HeartRateConnection,
    workoutMonitor: LiveHeartRate?,
    onUse: (Int) -> Unit,
): AlertDialog {
    val handler = Handler(Looper.getMainLooper())
    val status =
        ui.titleText(context.getString(R.string.heart_rate_connect, sensor.name)).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(16), ui.dp(24), ui.dp(16), ui.dp(12))
        }
    val dialog =
        AlertDialog.Builder(context)
            .setTitle("Resting heart rate")
            .setView(status)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Use reading", null)
            .show()
    val use = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    use.isEnabled = false
    var latest: Int? = null
    var receivedAt = 0L
    fun stop() {
        handler.removeCallbacksAndMessages(null)
        connection.close()
    }
    dialog.setOnDismissListener { stop() }
    fun unavailable() {
        stop()
        latest = null
        use.isEnabled = false
        status.text = "No reading. Check the monitor and try again."
    }
    val timeout = Runnable { unavailable() }
    val stale = Runnable {
        latest = null
        use.isEnabled = false
        status.text = "Waiting for a reading…"
    }
    fun reading(bpm: Int?) {
        if (!dialog.isShowing) return
        if (bpm == null || bpm <= 0) {
            stale.run()
            return
        }
        latest = bpm
        receivedAt = SystemClock.elapsedRealtime()
        status.text = "$bpm bpm"
        use.isEnabled = true
        handler.removeCallbacks(stale)
        handler.removeCallbacks(timeout)
        handler.postDelayed(stale, HEART_RATE_STALE_MS)
        handler.postDelayed(timeout, 30_000)
    }
    use.setOnClickListener {
        val bpm = latest ?: return@setOnClickListener
        val now = SystemClock.elapsedRealtime()
        if (
            now - receivedAt >= HEART_RATE_STALE_MS ||
                (workoutMonitor != null && workoutMonitor.currentBpm(now) == null)
        ) {
            stale.run()
            return@setOnClickListener
        }
        onUse(bpm)
        dialog.dismiss()
    }
    if (workoutMonitor != null) {
        // The workout owns the Bluetooth subscription. Never use simulated display BPM.
        handler.postDelayed(timeout, 30_000)
        handler.post(
            object : Runnable {
                override fun run() {
                    if (!dialog.isShowing) return
                    reading(workoutMonitor.currentBpm(SystemClock.elapsedRealtime()))
                    handler.postDelayed(this, 500)
                }
            }
        )
    } else {
        connection.connect(
            sensor,
            onReady = {
                if (latest == null) stale.run()
                handler.postDelayed(timeout, 30_000)
            },
            onReading = ::reading,
            onFailure = ::unavailable,
        )
    }
    return dialog
}
