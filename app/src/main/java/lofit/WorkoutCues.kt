package lofit

import android.content.Context
import android.os.VibrationEffect
import android.os.VibratorManager

internal fun Context.vibrateWorkoutCue() {
    getSystemService(VibratorManager::class.java)
        ?.defaultVibrator
        ?.takeIf { it.hasVibrator() }
        ?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 180, 100, 180), -1))
}
