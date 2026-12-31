package smallthingz.ui.components

import android.os.Handler
import android.os.Looper
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContract
import java.util.UUID

/**
 * Retained, main-thread-only receipt. A new launch must never overwrite an
 * outstanding one. The owner is application-defined; nothing is persisted here.
 */
class NativeOneShotOwner<T : Any>(private val prefix: String) {
    class Receipt<T : Any> internal constructor(val key: String, val owner: T)
    var pending: Receipt<T>? = null
        private set

    fun begin(owner: T): Receipt<T>? {
        if (pending != null) return null
        return Receipt("$prefix:${UUID.randomUUID()}", owner).also { pending = it }
    }

    /** Restore only after the caller has independently admitted its durable owner. */
    fun restore(key: String, owner: T): Receipt<T>? {
        if (pending != null || !key.startsWith("$prefix:")) return null
        val suffix = key.removePrefix("$prefix:")
        val canonical = runCatching { UUID.fromString(suffix).toString() }.getOrNull()
        if (canonical != suffix) return null
        return Receipt(key, owner).also { pending = it }
    }

    fun take(receipt: Receipt<T>): T? {
        if (pending !== receipt) return null
        pending = null
        return receipt.owner
    }
}

/**
 * Binds a unique per-launch registry key, not a reusable operation key.
 * The caller retains the receipt in its own ViewModel across recreation and
 * explicitly rebinds it after restoring the exact owner. Closing the window
 * releases only the registration, not the retained receipt.
 */
class NativeOwnedActivityResult<T : Any, R>(
    private val registry: ActivityResultRegistry,
    private val receipts: NativeOneShotOwner<T>,
    private val onResult: (T, R) -> Unit,
) : AutoCloseable {
    private var key: String? = null
    private var launcher: ActivityResultLauncher<*>? = null
    private var closed = false
    private val main = Handler(Looper.getMainLooper())

    fun <I> bind(receipt: NativeOneShotOwner.Receipt<T>, contract: ActivityResultContract<I, R>,
        launchInput: (() -> I)? = null): Boolean {
        if (closed || key != null || receipts.pending !== receipt) return false
        key = receipt.key
        var registering = true
        var synchronousFailure: Throwable? = null
        try {
            val next = registry.register(receipt.key, contract) { result ->
                if (closed || key != receipt.key) return@register
                val owner = receipts.take(receipt)
                detach(afterResult = true)
                if (owner != null) {
                    if (registering) {
                        // Let register() return the exact launcher even when its
                        // synchronous restored-result consumer throws. Otherwise
                        // the old registry callback could never be unregistered.
                        try { onResult(owner, result) }
                        catch (failure: Throwable) { synchronousFailure = failure }
                    } else onResult(owner, result)
                }
            }
            registering = false
            // A restored pending result may be delivered synchronously inside register().
            if (key != receipt.key || receipts.pending !== receipt) {
                // AndroidX removes the launched key after invoking the callback.
                main.post { next.unregister() }
                synchronousFailure?.let { throw it }
                return true
            }
            launcher = next
            if (launchInput != null) next.launch(launchInput())
            return true
        } catch (failure: Throwable) {
            // Always retire only this exact receipt; a reentrant result may
            // already have launched a successor with a new registry key.
            if (key == receipt.key) {
                try { detach() }
                catch (cleanup: Throwable) { if (cleanup !== failure) failure.addSuppressed(cleanup) }
            }
            receipts.take(receipt)
            throw failure
        }
    }

    private fun detach(afterResult: Boolean = false) {
        key = null
        val previous = launcher
        launcher = null
        if (previous != null) {
            // Retire the actual registry mapping only after dispatch removes
            // its launched key. No future action can use this old nonce.
            if (afterResult) main.post { previous.unregister() }
            else previous.unregister()
        }
    }

    override fun close() {
        closed = true
        detach()
    }
}
