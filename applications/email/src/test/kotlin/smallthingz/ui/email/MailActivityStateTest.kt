package smallthingz.ui.email

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class MailActivityStateTest {
    @Test fun countsBelongToOrderedAccountSnapshot() {
        val labels = mutableListOf("A", "B")
        val menu = MailAccountMenu(labels)
        assertTrue(menu.matches(labels.toList()))
        assertEquals(listOf(2, 0, 1), menu.order)
        labels.reverse()
        assertFalse(menu.matches(labels))
        assertFalse(menu.matches(listOf("A")))
    }

    @Test fun pickerKeepsAccountIdentityAndShowsSignInBeforeLongNames() {
        val labels = mutableListOf("A · one", "A · two", "B · server", "Long Name · Sign in")
        val snapshot = MailAccountMenu(labels)
        labels.clear()
        assertFalse(snapshot.matches(labels))
        assertEquals(listOf("Unified inbox", "A · one", "A · two", "B", "Sign in · Long Name"),
            snapshot.order.map(snapshot::title))
        assertEquals(listOf(3), snapshot.order.filter(snapshot::pending))
    }

    @Test fun leaseRetirementDuringPromotionPreventsBrowserLaunch() = runBlocking {
        var live = true
        var stops = 0
        assertFalse(launchMailAuthorization({ live }, { yield(); live = false; true },
            { error("expired") }, { stops++ }))
        assertEquals(1, stops)
    }

    @Test fun successfulHandoffKeepsPollingAndFailureReleasesLease() = runBlocking {
        var stops = 0
        for (success in listOf(true, false)) {
            assertEquals(success, launchMailAuthorization({ true }, { true }, { success }, { stops++ }))
        }
        assertEquals(1, stops)
    }

    @Test fun cancellingPromotionReleasesLeaseOnce() = runBlocking {
        var stops = 0
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            launchMailAuthorization({ true }, { awaitCancellation() }, { error("cancelled") }, { stops++ })
        }
        task.cancelAndJoin()
        assertEquals(1, stops)
    }

    @Test fun cancelledPromotionCannotLaunchEvenIfItReturnsSuccess() = runBlocking {
        var launches = 0
        var stops = 0
        val task = launch {
            launchMailAuthorization({ true }, { currentCoroutineContext().cancel(); true },
                { launches++; true }, { stops++ })
        }
        task.join()
        assertTrue(task.isCancelled)
        assertEquals(0, launches)
        assertEquals(1, stops)
    }

    @Test fun accountSwitchWhileWaitingRejectsInventory() = runBlocking {
        val mail = MutableStateFlow(true)
        var owner = true
        val admitted = async(start = CoroutineStart.UNDISPATCHED) {
            awaitMailDraftRead(mail, MutableStateFlow(false)) { owner }
        }
        owner = false
        mail.value = false
        assertFalse(withTimeout(2000) { admitted.await() })
    }

    @Test fun inventoryWaitsForBothOperationsAndCancelsOnBack() = runBlocking {
        val mail = MutableStateFlow(true)
        val drafts = MutableStateFlow(true)
        var reads = 0
        fun read() = launch(start = CoroutineStart.UNDISPATCHED) {
            if (awaitMailDraftRead(mail, drafts) { true }) reads++
        }
        read().cancelAndJoin()
        val active = read()
        mail.value = false
        yield()
        assertEquals(0, reads)
        mail.value = true
        drafts.value = false
        yield()
        assertEquals(0, reads)
        mail.value = false
        withTimeout(2000) { active.join() }
        assertEquals(1, reads)
    }
}
