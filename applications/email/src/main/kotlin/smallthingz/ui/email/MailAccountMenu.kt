package smallthingz.ui.email

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Row indexes, including the final unified row, belong to one ordered account list. */
internal class MailAccountMenu(accounts: List<String>) {
    private val labels = accounts.toList()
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
