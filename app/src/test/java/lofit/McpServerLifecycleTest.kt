package lofit

import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class McpServerLifecycleTest {
    private val callbacks = LinkedBlockingQueue<Runnable>()

    private fun completeBind() {
        checkNotNull(callbacks.poll(5, TimeUnit.SECONDS)) { "No bind result" }.run()
    }

    @Test
    fun stopDuringBackgroundStartReleasesPortBeforeRecreation() {
        val caller = Thread.currentThread()
        val bound = CountDownLatch(1)
        val release = CountDownLatch(1)
        var port = 0
        val first =
            McpServerLifecycle(callbacks::add) { _, _ ->
                assertNotSame(caller, Thread.currentThread())
                McpHttpServer(0) { null }
                    .also {
                        port = it.port
                        bound.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                    }
            }
        var bindFailure: Exception? = null
        val recreated =
            McpServerLifecycle(callbacks::add) { target, _ ->
                try {
                    McpHttpServer(target) { null }
                } catch (failure: Exception) {
                    bindFailure = failure
                    throw failure
                }
            }
        try {
            first.start(0) { fail("Stopped activity received startup callback") }
            assertTrue(bound.await(5, TimeUnit.SECONDS))
            first.stop()
            recreated.start(port) { started ->
                if (!started) throw AssertionError("Could not reopen port $port", bindFailure)
            }
            release.countDown()
            completeBind()
            completeBind()
            assertFalse(first.running)
            assertTrue(recreated.running)
        } finally {
            release.countDown()
            first.stop()
            recreated.stop()
        }
    }

    @Test
    fun supersededFailureCannotDisableANewerListener() {
        var current: (() -> Boolean)? = null
        val lifecycle =
            McpServerLifecycle(callbacks::add) { port, valid ->
                if (port == 1) throw java.io.IOException("Unavailable")
                current = valid
                McpHttpServer(0) { null }
            }
        try {
            lifecycle.start(1) { fail("Superseded failure was delivered") }
            lifecycle.start(0) { assertTrue(it) }
            completeBind()
            completeBind()
            assertTrue(current!!.invoke())
            lifecycle.start(1) { assertFalse(it) }
            completeBind()
            assertTrue(lifecycle.running)
            assertTrue(current!!.invoke())
        } finally {
            lifecycle.stop()
        }
        assertFalse(current!!.invoke())
    }
}
