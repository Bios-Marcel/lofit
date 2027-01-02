package lofit

import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner

class LofitTestRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle) {
        // Let Android create the app-owned directory before JaCoCo writes its report.
        if (arguments.getString("coverage") == "true") {
            checkNotNull(targetContext.getExternalFilesDir(null))
        }
        super.onCreate(arguments)
    }
}
