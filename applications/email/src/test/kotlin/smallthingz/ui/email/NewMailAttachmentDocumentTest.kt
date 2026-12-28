package smallthingz.ui.email

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NewMailAttachmentDocumentTest {
    private class Provider {
        val documents = linkedMapOf("existing" to byteArrayOf(9))
        val deleted = mutableListOf<String>()
        var creates = 0
        var opens = 0
        var failOpen = false
        var failWrite = false
        var failClose = false
        var failDelete = false
        var onCreate = {}
        var onClose = {}
        fun create(): String = "new-${++creates}".also {
            documents[it] = byteArrayOf()
            onCreate()
        }
        fun open(id: String): OutputStream {
            opens++
            if (failOpen) throw IOException("open")
            val buffer = ByteArrayOutputStream()
            return object : OutputStream() {
                override fun write(value: Int) {
                    buffer.write(value)
                    documents[id] = buffer.toByteArray()
                    if (failWrite) throw IOException("write")
                }
                override fun close() {
                    if (failClose) throw IOException("close")
                    onClose()
                }
            }
        }
        fun remove(id: String) {
            deleted += id
            if (failDelete) throw IOException("delete")
            documents.remove(id)
        }
        suspend fun save(fetch: suspend () -> ByteArray = { byteArrayOf(1, 2, 3) }) =
            writeNewMailAttachmentDocument(fetch, ::create, ::open, ::remove)
    }

    @Test fun admissionFailureLeavesProviderUntouched() = runBlocking {
        val p = Provider()
        val failure = IOException("stale selection")
        assertSame(failure, runCatching { p.save { throw failure } }.exceptionOrNull())
        assertEquals(0, p.creates)
        assertEquals(0, p.opens)
        assertTrue(p.deleted.isEmpty())
        assertArrayEquals(byteArrayOf(9), p.documents.getValue("existing"))
    }

    @Test fun openPartialWriteAndCloseFailuresDeleteOnlyOwnedReceipt() = runBlocking {
        for (stage in listOf("open", "write", "close")) {
            val p = Provider().apply {
                failOpen = stage == "open"
                failWrite = stage == "write"
                failClose = stage == "close"
            }
            assertEquals(stage, runCatching { p.save() }.exceptionOrNull()?.message)
            assertEquals(listOf("new-1"), p.deleted)
            assertEquals(setOf("existing"), p.documents.keys)
            assertArrayEquals(byteArrayOf(9), p.documents.getValue("existing"))
        }
    }

    @Test fun deletionFailureDoesNotMaskWriteFailure() = runBlocking {
        val p = Provider().apply { failWrite = true; failDelete = true }
        assertEquals("write", runCatching { p.save() }.exceptionOrNull()?.message)
        assertEquals(listOf("new-1"), p.deleted)
        assertArrayEquals(byteArrayOf(1), p.documents.getValue("new-1"))
        assertArrayEquals(byteArrayOf(9), p.documents.getValue("existing"))
    }

    @Test fun cancellationAfterCreateCleansOnlyOwnedAndAfterCloseKeepsComplete() = runBlocking {
        val before = Provider()
        val pending = async {
            val owner = currentCoroutineContext()[Job]!!
            before.onCreate = { owner.cancel() }
            before.save()
        }
        pending.join()
        assertTrue(pending.isCancelled)
        assertEquals(0, before.opens)
        assertEquals(listOf("new-1"), before.deleted)
        assertEquals(setOf("existing"), before.documents.keys)

        val after = Provider()
        val committed = async {
            val owner = currentCoroutineContext()[Job]!!
            after.onClose = { owner.cancel() }
            after.save()
        }
        committed.join()
        assertTrue(committed.isCancelled)
        assertTrue(after.deleted.isEmpty())
        assertArrayEquals(byteArrayOf(1, 2, 3), after.documents.getValue("new-1"))
        assertArrayEquals(byteArrayOf(9), after.documents.getValue("existing"))
    }

    @Test fun successKeepsCompleteExactBytes() = runBlocking {
        val p = Provider()
        p.save { byteArrayOf(0, -1, 2) }
        assertTrue(p.deleted.isEmpty())
        assertArrayEquals(byteArrayOf(0, -1, 2), p.documents.getValue("new-1"))
        assertArrayEquals(byteArrayOf(9), p.documents.getValue("existing"))
    }
}
