package smallthingz.ui.email

import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Only for a provider's newly created document, never a user-selected existing destination. */
suspend fun <T : Any> writeNewMailAttachmentDocument(
    fetch: suspend () -> ByteArray,
    create: () -> T,
    open: (T) -> OutputStream,
    remove: (T) -> Unit,
) {
    val bytes = fetch()
    currentCoroutineContext().ensureActive()
    // create and receipt assignment must be synchronous: cancellation cannot lose ownership.
    val target = create()
    var complete = false
    var primary: Throwable? = null
    fun suppress(cleanup: Throwable) {
        val original = primary ?: throw cleanup
        if (cleanup !== original) original.addSuppressed(cleanup)
    }
    try {
        currentCoroutineContext().ensureActive()
        open(target).use { stream ->
            currentCoroutineContext().ensureActive()
            stream.write(bytes)
        }
        // The closed stream now belongs to the user, even if a subsequent suspension cancels.
        complete = true
    } catch (failure: Throwable) {
        primary = failure
        throw failure
    } finally {
        if (!complete) {
            // Preserve the actual write/cancellation Throwable and expose cleanup
            // failure to its caller. Never delete a successfully closed document.
            var cleanupFinished = false
            try {
                withContext(NonCancellable + Dispatchers.IO) {
                    try { remove(target) } catch (cleanup: Throwable) { suppress(cleanup) }
                    cleanupFinished = true
                }
            } catch (cleanup: Throwable) {
                // The dispatcher may rethrow the caller's cancellation when
                // returning from a completed NonCancellable cleanup. That is
                // not a second provider failure; the primary is already kept.
                if (!cleanupFinished || cleanup !is CancellationException) suppress(cleanup)
            }
        }
    }
}
