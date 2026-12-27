package app.smallthings.airbridge

import org.junit.Assert.*
import org.junit.Test

class VowConnectionPresentationTest {
    private fun state(
        selected: String? = null, reconnecting: Boolean = false, reconnectingName: String? = null,
        stopping: Boolean = false, permission: Boolean = false, connecting: String? = null,
        outgoing: String? = null, starting: Boolean = false, paused: Boolean = false,
    ) = VowConnectionPresentation.project(selected, reconnecting, reconnectingName, stopping, permission,
        connecting, outgoing, starting, paused)

    @Test fun knownPeerUsesOneSemanticProgressIconInsteadOfDuplicatedText() {
        for (status in listOf(state(selected = "Desktop", reconnecting = true),
            state(selected = "Desktop", starting = true))) {
            assertTrue(status.inlineProgress)
            assertNull(status.visibleLabel)
            assertTrue(status.progressDescription!!.contains("Desktop"))
        }
    }

    @Test fun unknownOrDifferentPeerKeepsMeaningfulLabel() {
        val reconnect = state(reconnecting = true, reconnectingName = "Other")
        assertFalse(reconnect.inlineProgress)
        assertEquals("Reconnecting to Other…", reconnect.visibleLabel)
        val connecting = state(selected = "Desktop", connecting = "Laptop")
        assertFalse(connecting.inlineProgress)
        assertEquals("Connecting to Laptop…", connecting.visibleLabel)
        assertFalse(state(selected = "Desktop", connecting = "Desktop").inlineProgress)
        val unknown = state(reconnecting = true)
        assertEquals("Reconnecting…", unknown.visibleLabel)
        assertFalse(unknown.inlineProgress)
    }

    @Test fun explicitPermissionPausedAndStoppingRemainUnderstandable() {
        val permission = state(selected = "Desktop", permission = true, outgoing = "Desktop")
        assertEquals("Waiting for permission…", permission.visibleLabel)
        assertNull(permission.progressDescription)
        assertFalse(permission.canCancel)
        val paused = state(selected = "Desktop", paused = true)
        assertEquals("Sending paused", paused.visibleLabel)
        assertNull(paused.progressDescription)
        val stopping = state(selected = "Desktop", stopping = true)
        assertEquals("Disconnecting…", stopping.visibleLabel)
        assertFalse(stopping.inlineProgress)
    }

    @Test fun cancelRemainsAvailableOnlyForUnacceptedOutgoingRequest() {
        val pending = state(outgoing = "Desktop")
        assertEquals("Waiting for Desktop", pending.visibleLabel)
        assertTrue(pending.canCancel)
        assertNull(pending.progressDescription)
        assertFalse(state(outgoing = "Desktop", connecting = "Desktop").canCancel)
        assertFalse(state(outgoing = "Desktop", permission = true).canCancel)
        assertEquals(VowConnectionPresentation(), state())
    }
}
