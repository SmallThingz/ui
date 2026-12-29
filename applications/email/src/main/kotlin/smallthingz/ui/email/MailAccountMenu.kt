package smallthingz.ui.email

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Unified keeps the aggregate count index even though it is displayed first. */
internal class MailAccountMenu(accounts: List<String>) {
    val labels = accounts.toList()
    val unified = labels.size
    val order = listOf(unified) + labels.indices
    val users = labels.map { it.substringBeforeLast(" · ") }
    private val duplicates = users.groupingBy { it }.eachCount()

    fun matches(current: List<String>) = labels == current
    fun pending(index: Int) = index != unified && labels[index].endsWith(" · Sign in")
    fun title(index: Int) = when {
        index == unified -> "Unified inbox"
        pending(index) -> "Sign in · ${users[index]}"
        duplicates[users[index]] != 1 -> labels[index]
        else -> users[index]
    }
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
