package smallthingz.central.bridge

import android.content.Context
import android.os.Handler
import android.os.Looper
import smallthingz.ui.central.*
import smallthingz.ui.common.ControlTheme
import java.util.concurrent.Executor

/** Construct on the main thread for one foreground session. Supply a host-owned
 * FIFO serial executor that drains accepted work after this view closes. Close on stop, recreate on start. */
class CentralScreen(context: Context, dark: Boolean, private val controller: Consent,
    private val serial: Executor, private val labels: Labels, private val waiting: String,
    private val rejected: String, private val unavailable: String) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private var busy = false
    @Volatile private var closed = false
    private var state = CentralState(emptyList(), emptyList())
    private val panel = CentralPanel(context, ControlTheme.resolve(context, dark), ::submit)
    val view get() = panel.view
    private val expire = Runnable { submit(null) }

    init { submit(null) }

    private fun submit(action: CentralAction?) {
        if (busy || closed) return
        main.removeCallbacks(expire)
        busy = true
        panel.bind(state.copy(busy = true, notice = waiting))
        serial.execute {
            if (closed && action == null) return@execute
            val result = try {
                val accepted = action == null || controller.handle(action)
                if (closed) return@execute
                val fresh = controller.snapshot(labels)
                if (accepted) fresh else fresh.copy(notice = rejected)
            } catch (_: Exception) {
                runCatching { controller.dismiss() }
                CentralState(emptyList(), emptyList(), notice = unavailable, busy = true)
            }
            val remaining = controller.remainingMillis()
            main.post {
                if (!closed) {
                    state = result
                    busy = false
                    panel.bind(result)
                    if (result.review is Review.Pair && remaining != null) main.postDelayed(expire, remaining)
                }
            }
        }
    }

    override fun close() {
        if (closed) return
        controller.stop()
        closed = true
        main.removeCallbacks(expire)
        panel.close()
        serial.execute { runCatching { controller.dismiss() } }
    }
}
