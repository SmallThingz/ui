package smallthingz.ui.email

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/** Only defer read-only inventory. Never queue sends or mutations. */
suspend fun awaitMailDraftRead(
    mail: StateFlow<Boolean>,
    drafts: StateFlow<Boolean>,
    ownsDraft: () -> Boolean,
): Boolean {
    while (mail.value || drafts.value) {
        mail.first { !it }
        drafts.first { !it }
    }
    currentCoroutineContext().ensureActive()
    return ownsDraft()
}
