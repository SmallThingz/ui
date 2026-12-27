package smallthingz.ui.email

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class MailStorageFlightTest {
    @Test fun singleFlightRejectsReentryAndStaleResults() {
        val flight = MailStorageFlight()
        val first = requireNotNull(flight.begin())
        assertTrue(flight.working)
        assertNull(flight.begin())
        assertFalse(flight.finish(Any()))
        assertTrue(flight.working)
        assertTrue(flight.finish(first))
        val second = requireNotNull(flight.begin())
        assertFalse(flight.finish(first))
        assertTrue(flight.working)
        flight.close()
        assertTrue(flight.closed)
        assertFalse(flight.working)
        assertFalse(flight.finish(second))
        assertNull(flight.begin())
    }

    @Test fun readOnlyInventoryCompletesWithOccupiedMailWorker() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { worker ->
            val busy = launch(worker) {
                started.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                val result = withTimeout(5000) {
                    readMailStorageInventory { checkpoint -> checkpoint(); 42 }
                }
                assertEquals(42, result)
                assertFalse(busy.isCompleted)
            } finally {
                release.countDown()
                busy.join()
            }
        }
    }

    @Test fun cancellationReachesActualInventoryCheckpoint() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val observed = AtomicBoolean(false)
        val task = async {
            readMailStorageInventory { checkpoint ->
                entered.complete(Unit)
                repeat(2000) {
                    try { checkpoint() } catch (cancelled: CancellationException) {
                        observed.set(true)
                        throw cancelled
                    }
                    Thread.sleep(1)
                }
                error("Inventory failed to observe cancellation")
            }
        }
        withTimeout(5000) { entered.await() }
        task.cancelAndJoin()
        assertTrue(observed.get())
        assertTrue(task.isCancelled)
    }
}
