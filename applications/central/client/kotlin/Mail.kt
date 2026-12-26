package smallthingz.central.bridge

import java.util.UUID

/** Identifiers from a validated identity, never an address or a bearer credential. */
sealed interface Identity {
    data class Google(val sub: String) : Identity {
        override fun toString() = "Google(redacted)"
        init { require(sub.matches(Regex("[A-Za-z0-9._-]{1,255}"))) }
    }
    // Public Microsoft cloud only. National clouds require separate authority binding.
    data class Microsoft(val tenant: UUID, val oid: UUID) : Identity {
        override fun toString() = "Microsoft(redacted)"
    }
}

data class Scope(val grant: UUID, val identity: Identity, val folder: String) {
    override fun toString() = "Scope(redacted)"
    init { require(folder.isNotBlank()) }
}

/** Return only after local provider authorization and account-specific consent.
 * The resulting API must stay bound to that principal for its entire lifetime. */
interface Mailbox {
    val verified: Identity
    val canReadMetadata: Boolean
    fun fetch(folder: String, checkpoint: Checkpoint): Reply
}

data class Checkpoint(val revision: Long = 0, val stable: String? = null,
    val continuation: String? = null, val rebuilding: Boolean = true) {
    override fun toString() = "Checkpoint(revision=$revision, rebuilding=$rebuilding)"
}
data class Change(val id: String, val unread: Boolean?) { // null removes this folder membership
    override fun toString() = "Change(redacted)"
}
sealed interface Reply {
    data class Page(val changes: List<Change>, val next: String? = null, val final: String? = null) : Reply {
        init {
            require((next == null) != (final == null))
            require(!(next ?: final).isNullOrBlank())
            require(changes.size <= 1000 && changes.all { it.id.isNotBlank() })
        }
        override fun toString() = "Page(count=${changes.size})"
    }
    object Expired : Reply
    object Retry : Reply
    object Interactive : Reply
}

interface Ledger {
    /** Null if the grant, folder, or account is no longer enabled. */
    fun read(scope: Scope): Checkpoint?
    /** One database transaction checking live consent, account binding and revision.
     * Invoke permitted after acquiring the owner lock and checking the checkpoint,
     * immediately before the first mutation. False means no writes or acknowledgement.
     * Return true only once durable, even if cancellation arrives after admission.
     * Expired discards staging only. Rebuild pages target staging until the final
     * cursor swaps it into view. Apply changes in order, idempotently by message ID. */
    fun commit(scope: Scope, expected: Checkpoint, reply: Reply, next: Checkpoint,
               permitted: () -> Boolean): Boolean
}

enum class Outcome { DONE, MORE, RETRY, INTERACTIVE, STALE }

/** One bounded unit, used by both foreground and scheduled sync.
 * stopped must track this exact invocation, including supersession. It and the
 * mailbox authorization getters must be local, nonblocking and safe under the
 * transaction lock. Never open a nested database transaction from these checks. */
fun syncPage(scope: Scope, mail: Mailbox, ledger: Ledger, stopped: () -> Boolean): Outcome {
    fun allowed() = mail.verified == scope.identity && mail.canReadMetadata
    if (!allowed()) return Outcome.INTERACTIVE
    val before = ledger.read(scope) ?: return Outcome.STALE
    if (stopped()) return Outcome.STALE
    val reply = mail.fetch(scope.folder, before)
    if (stopped()) return Outcome.STALE
    if (!allowed()) return Outcome.INTERACTIVE
    val revision = Math.addExact(before.revision, 1L)
    val after = when (reply) {
        Reply.Interactive -> return Outcome.INTERACTIVE
        Reply.Retry -> return Outcome.RETRY
        Reply.Expired -> {
            if (before.rebuilding && before.continuation == null) return Outcome.INTERACTIVE
            Checkpoint(revision)
        }
        is Reply.Page -> if (reply.next != null) {
            if (reply.next == before.continuation) return Outcome.RETRY
            before.copy(revision = revision, continuation = reply.next)
        } else Checkpoint(revision, reply.final, rebuilding = false)
    }
    if (stopped()) return Outcome.STALE
    val committed = ledger.commit(scope, before, reply, after) { allowed() && !stopped() }
    if (!committed) return Outcome.STALE
    return if (after.rebuilding || after.continuation != null) Outcome.MORE else Outcome.DONE
}

/** Transaction adapter. Host binds every operation to one account/folder and
 * keeps the authorization row in the same transaction domain as mail state. */
interface MailTransaction {
    fun authorizedCheckpoint(): Checkpoint?
    fun clearStaging()
    fun apply(change: Change, staging: Boolean)
    fun replaceVisibleWithStaging()
    fun save(checkpoint: Checkpoint)
}

interface MailDatabase {
    /** Hold the scope owner lock through admission and commit. Serialize with
     * revocation, provider rebinding and owner changes. Roll back on exception. */
    fun <T> transaction(scope: Scope, body: MailTransaction.() -> T): T
}

class TransactionalLedger(private val db: MailDatabase) : Ledger {
    override fun read(scope: Scope) = db.transaction(scope) { authorizedCheckpoint() }
    override fun commit(scope: Scope, expected: Checkpoint, reply: Reply, next: Checkpoint,
                        permitted: () -> Boolean) =
        db.transaction(scope) {
            if (authorizedCheckpoint() != expected || !permitted()) return@transaction false
            when (reply) {
                Reply.Expired -> clearStaging()
                is Reply.Page -> {
                    if (expected.rebuilding && expected.continuation == null) clearStaging()
                    reply.changes.forEach { apply(it, expected.rebuilding) }
                    if (expected.rebuilding && reply.final != null) replaceVisibleWithStaging()
                }
                else -> return@transaction false
            }
            save(next)
            true
        }
}
