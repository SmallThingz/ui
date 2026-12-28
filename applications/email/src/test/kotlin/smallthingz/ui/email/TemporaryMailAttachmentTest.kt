package smallthingz.ui.email

import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class TemporaryMailAttachmentTest {
    @Test fun staleOrInvalidFetchDoesNotCreateOrPruneAnything() = runBlocking {
        withFixture { parent ->
            val root = parent.resolve("view-attachments")
            var handoffs = 0
            val missing = runCatching {
                handOffTemporaryMailAttachment(root, "fixture.bin",
                    fetch = { error("synthetic stale selection") }, prepare = { it },
                    handOff = { ++handoffs })
            }
            assertTrue(missing.isFailure)
            assertFalse(root.exists())
            assertTrue(root.mkdir())
            val prior = oldDirectory(root)
            val oldBytes = prior.resolve("old.bin").readBytes()
            val stale = runCatching {
                handOffTemporaryMailAttachment(root, "fixture.bin",
                    fetch = { error("synthetic stale selection") }, prepare = { it },
                    handOff = { ++handoffs })
            }
            assertTrue(stale.isFailure)
            var fetched = false
            val invalid = runCatching {
                handOffTemporaryMailAttachment(root, "../escape.bin",
                    fetch = { fetched = true; byteArrayOf(1) }, prepare = { it },
                    handOff = { ++handoffs })
            }
            assertTrue(invalid.isFailure)
            assertFalse(fetched)
            assertEquals(0, handoffs)
            assertArrayEquals(oldBytes, prior.resolve("old.bin").readBytes())
            assertEquals(listOf(prior.name), root.list()!!.toList())
            assertFalse(parent.resolve("escape.bin").exists())
        }
    }

    @Test fun successfulHandoffKeepsExactBytesAndPrunesOnlyOldFlatOwnedDirectories() = runBlocking {
        withFixture { parent ->
            val root = parent.resolve("view-attachments").apply { check(mkdir()) }
            val old = oldDirectory(root)
            val unrelated = root.resolve("unrelated").apply { check(mkdir()) }
            unrelated.resolve("keep.bin").writeBytes(byteArrayOf(7))
            unrelated.setLastModified(1L)
            val nested = oldDirectory(root).also { directory ->
                check(directory.resolve("nested").mkdir())
                directory.setLastModified(1L)
            }
            val outside = parent.resolve("outside").apply { check(mkdir()) }
            outside.resolve("keep.bin").writeBytes(byteArrayOf(9))
            val link = root.resolve(UUID.randomUUID().toString())
            Files.createSymbolicLink(link.toPath(), outside.toPath())
            val bytes = byteArrayOf(0, 1, -1, 2)
            var handed: File? = null
            handOffTemporaryMailAttachment(root, "fixture.bin", fetch = { bytes }, prepare = { file ->
                assertArrayEquals(bytes, file.readBytes())
                file
            }, handOff = { handed = it })
            val current = requireNotNull(handed)
            assertArrayEquals(bytes, current.readBytes())
            assertEquals(root.canonicalFile, current.parentFile.canonicalFile.parentFile)
            assertFalse(old.exists())
            assertTrue(nested.exists())
            assertTrue(Files.isSymbolicLink(link.toPath()))
            assertArrayEquals(byteArrayOf(7), unrelated.resolve("keep.bin").readBytes())
            assertArrayEquals(byteArrayOf(9), outside.resolve("keep.bin").readBytes())
            Files.delete(link.toPath())
        }
    }

    @Test fun prepareOrHandoffFailureAndCancelledReturnCleanOnlyCurrentCopy() = runBlocking {
        withFixture { parent ->
            val root = parent.resolve("view-attachments").apply { check(mkdir()) }
            var prior: File? = null
            handOffTemporaryMailAttachment(root, "keep.bin", fetch = { byteArrayOf(3) },
                prepare = { it }, handOff = { prior = it })
            val retained = requireNotNull(prior)
            var failed: File? = null
            assertTrue(runCatching {
                handOffTemporaryMailAttachment(root, "prepare.bin", fetch = { byteArrayOf(4) },
                    prepare = { failed = it; error("Synthetic prepare failure") },
                    handOff = { _: File -> error("Must not hand off") })
            }.isFailure)
            assertFalse(requireNotNull(failed).parentFile.exists())
            assertTrue(runCatching {
                handOffTemporaryMailAttachment(root, "handoff.bin", fetch = { byteArrayOf(5) },
                    prepare = { failed = it; it },
                    handOff = { error("Synthetic external activity failure") })
            }.isFailure)
            assertFalse(requireNotNull(failed).parentFile.exists())

            val prepared = CompletableDeferred<File>()
            val release = CountDownLatch(1)
            var handed = false
            val task = async {
                handOffTemporaryMailAttachment(root, "cancel.bin", fetch = { byteArrayOf(6) },
                    prepare = { file ->
                        prepared.complete(file)
                        check(release.await(5, TimeUnit.SECONDS))
                        file
                    }, handOff = { handed = true })
            }
            val pending = try {
                withTimeout(5000) { prepared.await() }.also {
                    assertArrayEquals(byteArrayOf(6), it.readBytes())
                    task.cancel()
                }
            } finally {
                release.countDown()
            }
            withTimeout(5000) { task.join() }
            assertTrue(task.isCancelled)
            assertFalse(handed)
            assertFalse(pending.parentFile.exists())
            assertArrayEquals(byteArrayOf(3), retained.readBytes())
            assertEquals(listOf(retained.parentFile.name), root.list()!!.toList())
        }
    }

    private suspend fun withFixture(body: suspend (File) -> Unit) {
        val root = Files.createTempDirectory("synthetic-mail-attachment-").toFile()
        try { body(root) }
        finally { root.deleteRecursively() }
    }

    private fun oldDirectory(root: File): File =
        root.resolve(UUID.randomUUID().toString()).apply {
            check(mkdir())
            resolve("old.bin").writeBytes(byteArrayOf(1))
            check(setLastModified(1L))
        }
}
