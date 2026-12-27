package smallthingz.ui.email

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Main-thread-owned admission for the storage route's one refresh or removal. */
class MailStorageFlight {
    private var active: Any? = null
    var closed = false
        private set
    val working: Boolean get() = active != null

    /** Browse the last immutable inventory while refresh/removal is in flight.
     * This admits navigation only, never another mutation or inventory job. */
    fun admitsNavigation(hasSnapshot: Boolean): Boolean = !closed && hasSnapshot

    fun begin(): Any? {
        if (closed || working) return null
        return Any().also { active = it }
    }

    /** Only the admitted operation can publish its result. */
    fun finish(token: Any): Boolean {
        if (closed || active !== token) return false
        active = null
        return true
    }

    fun close() {
        closed = true
        active = null
    }
}

/** Shared scheduler for metadata-only, cancellable inventory. Never used for mutations. */
internal suspend fun <T> readMailStorageInventory(scan: (() -> Unit) -> T): T =
    withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        scan { context.ensureActive() }
    }
