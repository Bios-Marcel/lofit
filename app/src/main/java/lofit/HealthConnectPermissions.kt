package lofit

import android.content.Context
import android.content.pm.PackageManager
import android.health.connect.HealthPermissions
import android.os.Build
import android.os.ext.SdkExtensions
import java.time.Duration
import java.time.Instant

private val historyPermission: String?
    get() =
        if (SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 13)
            HealthPermissions.READ_HEALTH_DATA_HISTORY
        else null

internal fun healthReadPermissions(): Array<String> =
    listOfNotNull(
            HealthPermissions.READ_WEIGHT,
            HealthPermissions.READ_HEART_RATE,
            historyPermission,
        )
        .toTypedArray()

internal fun Context.healthReadStart(): Instant {
    val permission = historyPermission
    return if (
        permission != null && checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    )
        Instant.EPOCH
    else Instant.now().minus(Duration.ofDays(30))
}
