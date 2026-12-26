package smallthingz.central.bridge

import smallthingz.ui.central.*
import java.io.*
import java.util.UUID

private class Fake : Pairing, Links, Mailbox, Ledger {
    var onFinish: () -> Unit = {}
    var onWrite: () -> Unit = {}
    var cancelled = 0
    var link: Link? = null
    var remote = false
    var nonce = 0
    var checkpoint = Checkpoint()
    override var verified: Identity = Identity.Google("synthetic")
    override var canReadMetadata = true
    var response: Reply = Reply.Retry
    var duringFetch: () -> Unit = {}
    var fetches = 0

    override fun current() = link
    override fun replace(expected: Link?, next: Link?, permitted: () -> Boolean): Boolean {
        onWrite()
        if (!permitted() || link != expected) return false
        link = next
        return true
    }
    override fun begin(active: () -> Boolean) = Offer(Review.Pair("attempt-${++nonce}", "Test device", "123456"), 100)
    override fun cancel(attempt: String) { cancelled++ }
    override fun finish(offer: Offer, active: () -> Boolean): Peer? {
        onFinish()
        return if (remote) Peer(UUID.randomUUID(), "Test device") else null
    }
    override fun fetch(folder: String, checkpoint: Checkpoint): Reply {
        fetches++
        duringFetch()
        return response
    }
    override fun read(scope: Scope) = checkpoint.takeIf { scope.grant == link?.grant }
    override fun commit(scope: Scope, expected: Checkpoint, reply: Reply, next: Checkpoint,
                        permitted: () -> Boolean): Boolean {
        if (read(scope) != expected || !permitted()) return false
        checkpoint = next
        return true
    }
}

fun main() {
    recovery()
    admissionChecks()
    transportChecks()
    stopChecks()
    val f = Fake()
    var time = 1L
    val consent = Consent(f, f) { time }
    val labels = Labels("Linked", "Off", "On", "One device")
    fun state() = consent.snapshot(labels)
    fun start(): CentralAction.ConfirmPairing {
        check(consent.handle(CentralAction.StartPairing))
        return CentralAction.ConfirmPairing((state().review as Review.Pair).attemptId)
    }
    val expired = start()
    check(consent.remainingMillis() == 99L)
    time = 100
    check(!consent.handle(expired))
    check(consent.remainingMillis() == if (time == 100L) null else 99L)
    time = 1
    val cancelled = start()
    check(consent.handle(CentralAction.Cancel(state().review!!)))
    check(!consent.handle(cancelled))
    check(!consent.handle(start()))
    f.remote = true
    val good = start()
    check(!consent.handle(expired))
    check(consent.remainingMillis() == if (time == 100L) null else 99L)
    check(consent.handle(good))
    check(!consent.handle(good))
    check(!state().apps.single().enabled)
    val device = state().devices.single().id
    check(!consent.handle(CentralAction.Revoke(device)))
    check(!consent.handle(CentralAction.SetSync("other", true)))
    fun toggle(on: Boolean) {
        state()
        check(consent.handle(CentralAction.SetSync("bettermail", on)))
    }
    toggle(true)
    println("PASS expiry, cancel, two confirmations, replay, opt-in, unlink review")
    val scope = Scope(f.link!!.grant!!, f.verified, "inbox")
    fun run() = syncPage(scope, f, f) { false }
    val original = f.verified
    f.verified = Identity.Google("Synthetic")
    check(run() == Outcome.INTERACTIVE)
    val ms = Identity.Microsoft(UUID.randomUUID(), UUID.randomUUID())
    f.verified = ms.copy(tenant = UUID.randomUUID())
    check(syncPage(scope.copy(identity = ms), f, f) { false } == Outcome.INTERACTIVE)
    f.verified = original
    f.canReadMetadata = false
    check(run() == Outcome.INTERACTIVE && f.fetches == 0)
    f.canReadMetadata = true
    check(run() == Outcome.RETRY && f.checkpoint.revision == 0L)
    f.response = Reply.Page(emptyList(), next = "page2")
    check(run() == Outcome.MORE && f.checkpoint.stable == null)
    check(run() == Outcome.RETRY)
    f.response = Reply.Page(listOf(Change("message", true)), final = "history")
    check(run() == Outcome.DONE && f.checkpoint.stable == "history")
    f.response = Reply.Expired
    check(run() == Outcome.MORE && f.checkpoint == Checkpoint(3))
    check(run() == Outcome.INTERACTIVE)
    f.response = Reply.Page(listOf(Change("message", null)), final = "new")
    f.duringFetch = { f.checkpoint = Checkpoint(4) }
    check(run() == Outcome.STALE && f.checkpoint.revision == 4L)
    var stopped = false
    f.duringFetch = { stopped = true }
    check(syncPage(scope, f, f) { stopped } == Outcome.STALE)
    f.duringFetch = { f.verified = Identity.Google("switched") }
    check(run() == Outcome.INTERACTIVE)
    f.verified = original
    f.duringFetch = { toggle(false); toggle(true) }
    check(run() == Outcome.STALE && f.checkpoint.revision == 4L)
    check(run() == Outcome.STALE)
    state()
    check(consent.handle(CentralAction.RequestUnlink(device)))
    check(!consent.handle(CentralAction.Revoke("different")))
    check(consent.handle(CentralAction.Revoke(device)))
    check(state().devices.isEmpty())
    println("PASS identity, scope, pagination, reset, competing commit, stop, switch, grant rotation")
    val id = UUID.randomUUID()
    fun bytes(provider: Int): ByteArray = ByteArrayOutputStream().apply {
        DataOutputStream(this).apply {
            writeInt(0x424D0101)
            writeLong(id.mostSignificantBits)
            writeLong(id.leastSignificantBits)
            writeByte(provider)
            writeByte(4)
            writeBytes("test")
        }
    }.toByteArray()
    fun parse(frame: ByteArray, challenge: UUID = id) =
        decodeHint(DataInputStream(frame.inputStream()), challenge)
    check(parse(bytes(1)) == Identity.Google("test"))
    check(runCatching { parse(bytes(1), UUID.randomUUID()) }.isFailure)
    check(runCatching { parse(bytes(3)) }.isFailure)
    check(runCatching { parse(bytes(1) + 1.toByte()) }.isFailure)
    check(runCatching { parse(bytes(1).copyOf(21)) }.isFailure)
    println("PASS hint roundtrip, challenge mismatch, unknown provider, trailing and truncated input")
}

private fun stopChecks() {
    val labels = Labels("Linked", "Off", "On", "One")
    val f = Fake()
    f.remote = true
    fun screen() = Consent(f, f) { 1L }.also { it.snapshot(labels) }
    val pairing = screen()
    check(pairing.handle(CentralAction.StartPairing))
    val review = pairing.snapshot(labels).review as Review.Pair
    f.onFinish = pairing::stop
    check(!pairing.handle(CentralAction.ConfirmPairing(review.attemptId)))
    check(f.cancelled == 1 && f.link == null)
    f.onFinish = {}
    val other = screen()
    check(other.handle(CentralAction.StartPairing))
    val second = other.snapshot(labels).review as Review.Pair
    f.onWrite = other::stop
    check(!other.handle(CentralAction.ConfirmPairing(second.attemptId)))
    check(f.cancelled == 2 && f.link == null)
    val peer = Peer(UUID.randomUUID(), "Peer")
    f.link = Link(peer)
    val enable = screen()
    f.onWrite = enable::stop
    check(!enable.handle(CentralAction.SetSync("bettermail", true)))
    check(f.link?.grant == null)
    f.onWrite = {}
    f.link = Link(peer, UUID.randomUUID())
    val disable = screen()
    disable.stop()
    check(disable.handle(CentralAction.SetSync("bettermail", false)))
    val remove = screen()
    val id = peer.id.toString()
    check(remove.handle(CentralAction.RequestUnlink(id)))
    remove.stop()
    check(remove.handle(CentralAction.Revoke(id)) && f.link == null)
    println("PASS stop during finish and commit, provisional cleanup, queued disable and revoke")
}
