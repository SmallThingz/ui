package app.smallthingz.bettermail

import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.util.IdentityHashMap
import kotlinx.coroutines.CancellationException

internal class MailDocumentStageFailure(val stage: String, cause: Throwable) : IOException(stage, cause)
internal class MailAttachmentLimit : IOException("Total attachment limit is 12 MiB.")

internal inline fun <T> mailDocumentStage(stage: String, operation: () -> T): T =
    try { operation() } catch (cancelled: CancellationException) { throw cancelled }
    catch (failure: MailDocumentStageFailure) { throw failure }
    catch (failure: MailAttachmentLimit) { throw failure }
    catch (failure: Exception) { throw MailDocumentStageFailure(stage, failure) }

/** Provider failures can embed private URIs, paths or addresses. Keep the
 * actual failing stage and safe cause; do not paste opaque exception dumps. */
internal fun mailDocumentReason(failure: Throwable): String {
    val seen = IdentityHashMap<Throwable, Boolean>()
    fun describe(error: Throwable, depth: Int): String {
        if (depth >= 5 || seen.put(error, true) != null) return "Additional operation failure"
        val description = when (error) {
            is MailAttachmentLimit -> "Total attachment limit is 12 MiB."
            is MailDocumentStageFailure -> "${error.stage}: ${describe(checkNotNull(error.cause), depth + 1)}"
            else -> {
                val kind = when (error) {
                    is SecurityException -> "Permission denied"
                    is FileNotFoundException -> "File not found"
                    else -> error.javaClass.simpleName.ifBlank { "Operation failed" }
                }
                val detail = error.message?.trim()?.takeIf { message ->
                    message in setOf("Attachment unavailable. Reopen the message.", "Provider returned no output stream.",
                        "Provider returned no new document.", "Provider did not delete the incomplete document.",
                        "Provider returned no input stream.", "Input stream returned no data.",
                        "No space left on device", "Disk full", "Stream closed", "Read-only file system",
                        "Permission denied", "File not found", "Broken pipe", "Input/output error",
                        "Invalid argument", "Operation not permitted") ||
                        message.matches(Regex("[A-Z][A-Z0-9_]{2,20} \\((?:No space left on device|Permission denied|File not found|Read-only file system|Input/output error|Invalid argument|Operation not permitted|Broken pipe)\\)"))
                }
                if (detail == null) kind else "$kind: $detail"
            }
        }
        return description + error.suppressed.take(3).joinToString("") { "; ${describe(it, depth + 1)}" }
    }
    return describe(failure, 0)
}

/** One transparent stream per file, bulk writes remain bulk; the existing
 * document transaction still owns create/close/cleanup and cancellation. */
internal fun mailDocumentOutput(stream: OutputStream): OutputStream = object : OutputStream() {
    override fun write(value: Int) = mailDocumentStage("Write destination") { stream.write(value) }
    override fun write(bytes: ByteArray) = mailDocumentStage("Write destination") { stream.write(bytes) }
    override fun write(bytes: ByteArray, offset: Int, length: Int) =
        mailDocumentStage("Write destination") { stream.write(bytes, offset, length) }
    override fun flush() = mailDocumentStage("Flush destination") { stream.flush() }
    override fun close() = mailDocumentStage("Close destination") { stream.close() }
}

internal fun removePartialMailDocument(remove: () -> Boolean) = mailDocumentStage("Remove incomplete document") {
    check(remove()) { "Provider did not delete the incomplete document." }
}

internal fun mailDocumentName(name: String): String =
    name.substringAfterLast('/').substringAfterLast('\\').filterNot { it.isISOControl() }.take(160)
        .ifBlank { "Attachment" }

internal data class MailDocumentOutcome(val saved: Int, val total: Int, val failures: List<String>) {
    fun message(): String = when {
        failures.isNotEmpty() -> ((if (total == 1 && saved == 0) "Could not save file" else "Saved $saved of $total files") +
            failures.joinToString(separator = "\n", prefix = "\n"))
        total == 1 -> "File saved"
        else -> "Saved $saved of $total files"
    }
}

/** Each exact selected part is attempted once; a failure cannot hide earlier
 * completed documents, abort the rest, or swallow coroutine cancellation. */
internal suspend fun saveMailDocuments(parts: List<MailAttachmentPart>,
    cancelledCleanup: (String) -> Unit = {},
    save: suspend (MailAttachmentPart) -> Unit): MailDocumentOutcome {
    var saved = 0
    val failures = mutableListOf<String>()
    for (part in parts) {
        try { save(part); saved++ }
        catch (cancelled: CancellationException) {
            // Lifecycle cancellation must remain cancellation. If cleanup also
            // failed, retain a separate transient diagnostic for the caller.
            if (cancelled.suppressed.isNotEmpty()) try {
                val cleanup = cancelled.suppressed.joinToString("; ") { mailDocumentReason(it) }
                cancelledCleanup("Save cancelled after $saved of ${parts.size} files. ${mailDocumentName(part.name)}: $cleanup")
            } catch (report: Throwable) {
                if (report !== cancelled) cancelled.addSuppressed(report)
            }
            throw cancelled
        }
        catch (failure: Exception) { failures += "${mailDocumentName(part.name)}: ${mailDocumentReason(failure)}" }
    }
    return MailDocumentOutcome(saved, parts.size, failures)
}
