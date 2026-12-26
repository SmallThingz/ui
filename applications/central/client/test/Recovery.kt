package smallthingz.central.bridge

import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private class MemoryDatabase : MailDatabase, MailTransaction {
    var visible = mutableMapOf("old" to true)
    var staged = mutableMapOf<String, Boolean>()
    var checkpoint = Checkpoint()
    var fail = false
    val ownerLock = Any()
    var beforeLock: () -> Unit = {}
    var onCheckpoint: () -> Unit = {}
    var afterCommit: () -> Unit = {}
    var writes = 0
    override fun authorizedCheckpoint(): Checkpoint {
        check(Thread.holdsLock(ownerLock))
        onCheckpoint()
        return checkpoint
    }
    override fun clearStaging() {
        writes++
        staged.clear()
    }
    override fun apply(change: Change, staging: Boolean) {
        writes++
        val rows = if (staging) staged else visible
        if (change.unread == null) rows.remove(change.id) else rows[change.id] = change.unread
    }
    override fun replaceVisibleWithStaging() {
        writes++
        visible = staged.toMutableMap()
        staged.clear()
    }
    override fun save(checkpoint: Checkpoint) {
        writes++
        if (fail) error("simulated crash")
        this.checkpoint = checkpoint
    }
    override fun <T> transaction(scope: Scope, body: MailTransaction.() -> T): T {
        beforeLock()
        val result = synchronized(ownerLock) { atomic(body) }
        afterCommit()
        return result
    }
    private fun <T> atomic(body: MailTransaction.() -> T): T {
        val a = visible.toMutableMap()
        val b = staged.toMutableMap()
        val c = checkpoint
        try { return body(this) } catch (e: Exception) {
            visible = a
            staged = b
            checkpoint = c
            throw e
        }
    }
}

fun recovery() {
    val db = MemoryDatabase()
    val scope = Scope(UUID.randomUUID(), Identity.Google("synthetic"), "inbox")
    val ledger = TransactionalLedger(db)
    val mail = object : Mailbox {
        override val verified = scope.identity
        override val canReadMetadata = true
        var page = Reply.Page(listOf(Change("first", false)), next = "continue")
        override fun fetch(folder: String, checkpoint: Checkpoint) = page
    }
    fun run() = syncPage(scope, mail, ledger) { false }
    check(run() == Outcome.MORE && db.visible.keys == setOf("old"))
    db.fail = true
    mail.page = Reply.Page(listOf(Change("second", true)), final = "done")
    check(runCatching { run() }.exceptionOrNull()?.message == "simulated crash")
    check(db.visible.keys == setOf("old") && db.staged.keys == setOf("first"))
    check(db.checkpoint.continuation == "continue")
    db.fail = false
    check(run() == Outcome.DONE && db.visible.keys == setOf("first", "second"))
    mail.page = Reply.Page(listOf(Change("first", null), Change("second", false)), final = "delta")
    check(run() == Outcome.DONE && db.visible == mapOf("second" to false))
    println("PASS staging, rollback, replay, atomic swap, deletion and unread update")
}

/** Pause the real TransactionalLedger between fetch and mutation admission.
 * The test thread owns the database lock when the worker enters commit. */
fun admissionChecks() {
    val scope = Scope(UUID.randomUUID(), Identity.Google("synthetic"), "inbox")
    val worker = Executors.newSingleThreadExecutor()
    try {
        fun exercise(event: String, reply: Reply, expected: Outcome) {
            val db = MemoryDatabase()
            db.staged["retained"] = true
            if (reply == Reply.Expired) db.checkpoint = Checkpoint(7, continuation = "previous")
            val initial = db.checkpoint
            val ledger = TransactionalLedger(db)
            val fetched = CountDownLatch(1)
            val resume = CountDownLatch(1)
            val entering = CountDownLatch(1)
            var stopped = false
            var owner = 1
            val invocation = owner
            val mail = object : Mailbox {
                override var verified = scope.identity
                override var canReadMetadata = true
                override fun fetch(folder: String, checkpoint: Checkpoint): Reply {
                    fetched.countDown()
                    check(resume.await(5, TimeUnit.SECONDS))
                    return reply
                }
            }
            val result = worker.submit<Outcome> {
                syncPage(scope, mail, ledger) {
                    if (event == "checkpoint" && stopped) check(Thread.holdsLock(db.ownerLock))
                    stopped || invocation != owner
                }
            }
            check(fetched.await(5, TimeUnit.SECONDS))
            synchronized(db.ownerLock) {
                db.beforeLock = { entering.countDown() }
                resume.countDown()
                check(entering.await(5, TimeUnit.SECONDS))
                check(db.writes == 0)
                when (event) {
                    "stop" -> stopped = true
                    "owner" -> owner++
                    "principal" -> mail.verified = Identity.Google("different")
                    "permission" -> mail.canReadMetadata = false
                    "checkpoint" -> db.onCheckpoint = { stopped = true }
                    "late" -> db.afterCommit = { stopped = true }
                    else -> error("Unknown event")
                }
            }
            check(result.get(5, TimeUnit.SECONDS) == expected) { event }
            if (expected == Outcome.STALE) {
                check(db.writes == 0 && db.checkpoint == initial)
                check(db.visible == mapOf("old" to true) && db.staged == mapOf("retained" to true))
            } else if (expected == Outcome.MORE) {
                check(stopped && db.writes == 3 && db.checkpoint == Checkpoint(1, continuation = "next"))
                check(db.visible == mapOf("old" to true) && db.staged == mapOf("new" to false))
            } else {
                check(stopped && db.writes == 4 && db.checkpoint == Checkpoint(1, "done", rebuilding = false))
                check(db.visible == mapOf("new" to false) && db.staged.isEmpty())
            }
        }
        val final = Reply.Page(listOf(Change("new", false)), final = "done")
        for (event in listOf("stop", "owner", "principal", "permission", "checkpoint")) {
            exercise(event, final, Outcome.STALE)
            exercise(event, Reply.Expired, Outcome.STALE)
        }
        exercise("late", final, Outcome.DONE)
        exercise("late", Reply.Page(final.changes, next = "next"), Outcome.MORE)
        println("PASS locked admission, stop, supersession, provider change, expiry and durable success")
    } finally {
        worker.shutdownNow()
    }
}
