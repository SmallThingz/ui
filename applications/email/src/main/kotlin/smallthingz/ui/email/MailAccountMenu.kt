package smallthingz.ui.email

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Unified keeps the aggregate count index even though it is displayed first. */
internal class MailAccountMenu(accounts: List<String>) {
    private val labels = accounts.toList()
    val order = listOf(labels.size) + labels.indices
    fun matches(current: List<String>) = labels == current
}

/** Promotion can suspend while sign-in is cancelled or the activity stops. */
suspend fun launchMailAuthorization(
    eligible: () -> Boolean,
    promote: suspend () -> Boolean,
    launchBrowser: () -> Boolean,
    cancelLease: () -> Unit,
): Boolean {
    var launched = false
    try {
        currentCoroutineContext().ensureActive()
        if (!eligible() || !promote()) return false
        // A non-cooperative promotion may still complete after cancellation.
        currentCoroutineContext().ensureActive()
        launched = eligible() && launchBrowser()
        return launched
    } finally {
        if (!launched) cancelLease()
    }
}
