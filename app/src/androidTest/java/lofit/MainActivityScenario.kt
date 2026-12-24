package lofit

import android.content.Intent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.test.core.app.ActivityScenario
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal fun withMainActivity(test: (ActivityScenario<MainActivity>) -> Unit) {
    ActivityScenario.launch(MainActivity::class.java).useMainActivity(test)
}

internal fun withMainActivity(intent: Intent, test: (ActivityScenario<MainActivity>) -> Unit) {
    ActivityScenario.launch<MainActivity>(intent).useMainActivity(test)
}

/**
 * Finish a foreground scenario directly so closing it doesn't launch an extra empty activity.
 * Scenario still handles exceptions, background activities and unregistering its callbacks.
 */
internal fun ActivityScenario<MainActivity>.useMainActivity(
    test: (ActivityScenario<MainActivity>) -> Unit
) {
    use { scenario ->
        test(scenario)
        if (scenario.state == Lifecycle.State.RESUMED) {
            val destroyed = CountDownLatch(1)
            scenario.onActivity { activity ->
                activity.lifecycle.addObserver(
                    LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_DESTROY) destroyed.countDown()
                    }
                )
                activity.finish()
            }
            check(destroyed.await(10, TimeUnit.SECONDS)) { "MainActivity did not finish" }
        }
    }
}
