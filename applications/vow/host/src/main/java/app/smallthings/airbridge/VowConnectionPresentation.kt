package app.smallthings.airbridge

/** Pure presentation policy: only unambiguous progress in a selected device row is icon-only. */
internal data class VowConnectionPresentation(
    val visibleLabel: String? = null,
    val progressDescription: String? = null,
    val inlineProgress: Boolean = false,
    val canCancel: Boolean = false,
) {
    companion object {
        fun project(
            selectedName: String?,
            reconnecting: Boolean,
            reconnectingName: String?,
            stopping: Boolean,
            waitingPermission: Boolean,
            connectingName: String?,
            outgoingName: String?,
            startingOrWaiting: Boolean,
            sendPaused: Boolean,
        ): VowConnectionPresentation {
            val canCancel = !waitingPermission && outgoingName != null && connectingName == null
            fun progress(verb: String, peer: String?, inline: Boolean = false): VowConnectionPresentation {
                val description = if (peer.isNullOrBlank()) "$verb…" else "$verb to $peer…"
                return VowConnectionPresentation(if (inline) null else description, description, inline, canCancel)
            }
            return when {
                sendPaused -> VowConnectionPresentation(visibleLabel = "Sending paused", canCancel = canCancel)
                reconnecting -> progress("Reconnecting", selectedName ?: reconnectingName, selectedName != null)
                stopping -> progress("Disconnecting", null)
                waitingPermission -> VowConnectionPresentation(visibleLabel = "Waiting for permission…", canCancel = canCancel)
                connectingName != null -> progress("Connecting", connectingName)
                outgoingName != null -> VowConnectionPresentation("Waiting for $outgoingName", canCancel = canCancel)
                selectedName != null && startingOrWaiting -> progress("Connecting", selectedName, true)
                else -> VowConnectionPresentation(canCancel = canCancel)
            }
        }
    }
}
