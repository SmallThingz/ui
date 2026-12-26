package smallthingz.central.bridge

import smallthingz.ui.central.*
import java.util.UUID

/** Supplied by an authenticated pairing backend. Deadline uses elapsedRealtime. */
data class Offer(val review: Review.Pair, val deadline: Long) {
    override fun toString() = "Offer(redacted)"
}
data class Peer(val id: UUID, val safeName: String) {
    override fun toString() = "Peer(redacted)"
}
data class Link(val peer: Peer, val grant: UUID? = null) {
    override fun toString() = "Link(enabled=${grant != null})"
}
data class Labels(val linked: String, val disabled: String, val enabled: String, val singlePeer: String)

/** All methods run on one serialized host executor. Exceptions must fail closed. */
interface Pairing {
    /** Clean up on cancellation or failure even before an attempt ID is returned. */
    fun begin(active: () -> Boolean): Offer
    /** Idempotently abandon a provisional exchange, including after a failed finish.
     * Resolve uncertain local commits against durable storage before cleanup. */
    fun cancel(attempt: String)
    /** Atomically consume this exact transcript only after both confirmations, ownership
     * and expiry checks. Return a fresh local pairing ID. Null consumes a failed attempt. */
    fun finish(offer: Offer, active: () -> Boolean): Peer?
}

interface Links {
    fun current(): Link?
    /** Durable compare-and-set. Invalidate old mail leases before returning success. */
    // Check permitted at the transaction linearization point, before activation.
    fun replace(expected: Link?, next: Link?, permitted: () -> Boolean): Boolean
}

/** A controller per foreground session. Refresh after every action and on expiry. */
class Consent(private val pairing: Pairing, private val links: Links, private val now: () -> Long) {
    @Volatile private var stopped = false

    /** Called synchronously by the UI. Never block the UI on storage or network. */
    fun stop() { stopped = true }

    private var pending: Offer? = null
    private var removal: Link? = null
    private var shown: Link? = null

    fun dismiss() {
        val active = pending
        pending = null
        removal = null
        shown = null
        if (active != null) pairing.cancel(active.review.attemptId)
    }

    private fun validate(link: Link?) {
        val active = pending
        if ((active != null && (link != null || now() >= active.deadline)) ||
            (removal != null && removal != link)) dismiss()
    }

    internal fun remainingMillis(): Long? = pending?.let { (it.deadline - now()).coerceAtLeast(1) }

    fun snapshot(labels: Labels): CentralState {
        val link = links.current()
        validate(link)
        shown = link
        val enabled = link?.grant != null
        return CentralState(
            listOfNotNull(link?.peer?.let { LinkedDevice(it.id.toString(), it.safeName, labels.linked) }),
            listOf(SyncApp("bettermail", "BetterMail",
                if (enabled) labels.enabled else labels.disabled, enabled, link != null)),
            pending?.review ?: removal?.let { Review.Unlink(it.peer.id.toString()) },
            if (link != null) labels.singlePeer else null
        )
    }

    fun handle(action: CentralAction): Boolean {
        val restrictive = action is CentralAction.Revoke ||
            (action is CentralAction.SetSync && !action.enabled)
        if (stopped && !restrictive) return false
        val link = links.current()
        validate(link)
        if (shown != link) return false
        val active = pending
        val removing = removal
        val idle = active == null && removing == null
        when (action) {
            CentralAction.StartPairing -> {
                if (!idle || link != null) return false
                pending = pairing.begin { !stopped }
                if (stopped) {
                    dismiss()
                    return false
                }
                validate(null)
                return pending != null
            }
            is CentralAction.ConfirmPairing -> {
                if (active == null || active.review.attemptId != action.attemptId) return false
                pending = null
                val permitted = { !stopped && now() < active.deadline }
                var linked = false
                try {
                    if (!permitted()) return false
                    val peer = pairing.finish(active, permitted) ?: return false
                    if (!permitted()) return false
                    linked = links.replace(null, Link(peer), permitted)
                    return linked
                } finally {
                    if (!linked) pairing.cancel(active.review.attemptId)
                }
            }
            is CentralAction.Cancel -> {
                val review = active?.review ?: removing?.let { Review.Unlink(it.peer.id.toString()) }
                if (review != action.review) return false
                dismiss()
            }
            is CentralAction.RequestUnlink -> {
                if (!idle || link == null || link.peer.id.toString() != action.deviceId) return false
                removal = link
            }
            is CentralAction.Revoke -> {
                if (removing == null || removing.peer.id.toString() != action.deviceId) return false
                removal = null
                return links.replace(removing, null) { true }
            }
            is CentralAction.SetSync -> {
                if (!idle || link == null || action.appId != "bettermail" ||
                    (link.grant != null) == action.enabled) return false
                val next = link.copy(grant = if (action.enabled) UUID.randomUUID() else null)
                return links.replace(link, next) { !action.enabled || !stopped }
            }
        }
        return true
    }
}
