package lofit

import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Call from the main thread. Serialize socket operations across activity recreation. */
internal class McpServerLifecycle(
    private val main: Executor,
    private val open: (port: Int, isCurrent: () -> Boolean) -> McpHttpServer,
) {
    private companion object {
        val worker =
            ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS, LinkedBlockingQueue()) {
                Thread(it, "lofit-mcp-start").apply { isDaemon = true }
            }
    }

    // Only the worker touches the socket. The main thread owns the binding identities.
    private class Binding {
        var server: McpHttpServer? = null

        fun close() = worker.execute { server?.close() }
    }

    private var active: Binding? = null
    private var pending: Binding? = null
    val running
        get() = active != null

    fun start(port: Int, complete: (Boolean) -> Unit) {
        pending?.close()
        val binding = Binding()
        pending = binding
        worker.execute {
            val server =
                try {
                    // Requests are checked on main, including those arriving just after bind.
                    open(port) { active === binding || pending === binding }
                } catch (_: Exception) {
                    null
                }
            binding.server = server
            main.execute {
                if (pending === binding) {
                    pending = null
                    if (server != null) {
                        active?.close()
                        active = binding
                    }
                    complete(server != null)
                }
            }
        }
    }

    fun stop() {
        pending?.close()
        pending = null
        active?.close()
        active = null
    }
}
