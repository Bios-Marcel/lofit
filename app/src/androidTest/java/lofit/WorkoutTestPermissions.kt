package lofit

import android.Manifest
import android.app.Instrumentation
import android.content.pm.PackageManager

internal fun Instrumentation.ensurePermission(permission: String) {
    if (targetContext.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
        uiAutomation.grantRuntimePermission(targetContext.packageName, permission)
    }
}

internal fun Instrumentation.grantWorkoutStartPermissions() {
    ensurePermission(Manifest.permission.ACCESS_COARSE_LOCATION)
    ensurePermission(Manifest.permission.ACCESS_FINE_LOCATION)
    ensurePermission(Manifest.permission.POST_NOTIFICATIONS)
}
