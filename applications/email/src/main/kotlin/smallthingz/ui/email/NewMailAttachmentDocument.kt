package smallthingz.ui.email

import java.io.OutputStream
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
    try {
        currentCoroutineContext().ensureActive()
        open(target).use { stream ->
            currentCoroutineContext().ensureActive()
            stream.write(bytes)
        }
        // The closed stream now belongs to the user, even if a subsequent suspension cancels.
        complete = true
    } finally {
        if (!complete) withContext(NonCancellable + Dispatchers.IO) {
            // A provider may reject delete. Do not mask the original write/cancellation error.
            runCatching { remove(target) }
        }
    }
}
