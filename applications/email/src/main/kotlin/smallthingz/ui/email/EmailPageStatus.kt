package smallthingz.ui.email

import smallthingz.ui.components.NativeOperationStatus

/** Mail-specific meanings only; the shared slot owns visuals and accessibility. */
object EmailPageStatus {
    fun draftsLoading(operationId: Long, waitingForMail: Boolean) = NativeOperationStatus.Busy(
        operationId, if (waitingForMail) "Waiting for mail activity to finish" else "Loading local drafts")

    fun draftsResult(count: Int): NativeOperationStatus =
        if (count == 0) NativeOperationStatus.Message("No local drafts") else NativeOperationStatus.Idle

    fun draftsFailed(detail: String?) = NativeOperationStatus.Failed("Local drafts unavailable",
        detail?.takeUnless(String::isBlank) ?: "Local drafts unavailable")

    fun attachmentLoading(operationId: Long) = NativeOperationStatus.Busy(operationId, "Preparing attachment")

    fun headersLoading(sourceId: Long) = NativeOperationStatus.Busy(sourceId, "Loading message headers")

    fun headersFailed(changed: Boolean) = NativeOperationStatus.Failed("Message headers unavailable",
        if (changed) "Message changed. Reopen the message." else "Message headers unavailable")
}
