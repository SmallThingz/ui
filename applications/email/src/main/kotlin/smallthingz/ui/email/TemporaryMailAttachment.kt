package smallthingz.ui.email

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val attachmentLifetimeMillis = 24 * 60 * 60 * 1000L

/** A temporary external-view receipt is owned by the app until an actual handoff succeeds. */
suspend fun <T> handOffTemporaryMailAttachment(
    root: File,
    name: String,
    fetch: suspend () -> ByteArray,
    prepare: (File) -> T,
    handOff: (T) -> Unit,
    nowMillis: () -> Long = System::currentTimeMillis,
    // Invoked only on the caller's context, never from the IO preparation worker.
    owns: () -> Boolean = { true },
) {
    if (!owns()) return
    require(name.isNotEmpty() && name != "." && name != ".." && '\u0000' !in name &&
        !File(name).isAbsolute && File(name).name == name)
    // A stale/failed/cancelled fetch must not touch even the temporary cache.
    val bytes = fetch()
    currentCoroutineContext().ensureActive()
    if (!owns()) return
    var owned: Pair<File, File>? = null
    var delivered = false
    try {
        val prepared = withContext(Dispatchers.IO) {
            check(!Files.isSymbolicLink(root.toPath()))
            // A superseded worker may concurrently create the same app-owned root.
            // Permit only a real directory after creation, never a symlink.
            if (!root.isDirectory) root.mkdirs()
            check(Files.isDirectory(root.toPath(), LinkOption.NOFOLLOW_LINKS))
            val canonicalRoot = root.canonicalFile
            val expiration = nowMillis() - attachmentLifetimeMillis
            canonicalRoot.listFiles()?.forEach { directory ->
                val uuid = runCatching { UUID.fromString(directory.name).toString() }.getOrNull()
                if (uuid == directory.name && !Files.isSymbolicLink(directory.toPath()) &&
                    directory.lastModified() < expiration)
                    removeOwnedMailAttachmentDirectory(canonicalRoot, directory)
            }
            val directory = canonicalRoot.resolve(UUID.randomUUID().toString())
            check(directory.mkdir())
            owned = canonicalRoot to directory
            val target = directory.resolve(name)
            check(target.canonicalFile.parentFile == directory.canonicalFile)
            Files.write(target.toPath(), bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
            prepare(target)
        }
        currentCoroutineContext().ensureActive()
        if (!owns()) return
        handOff(prepared)
        delivered = true
    } finally {
        if (!delivered) {
            // withContext may cancel while returning a just-created result.
            // The exact freshly created directory remains ours until handoff.
            owned?.let { (canonicalRoot, directory) ->
                withContext(NonCancellable + Dispatchers.IO) {
                    removeOwnedMailAttachmentDirectory(canonicalRoot, directory)
                }
            }
        }
    }
}

/** Only the app's flat UUID directories, never a symlink or nested/arbitrary tree. */
private fun removeOwnedMailAttachmentDirectory(root: File, directory: File) {
    try {
        if (Files.isSymbolicLink(directory.toPath()) || !directory.isDirectory ||
            directory.canonicalFile.parentFile != root) return
        val files = directory.listFiles() ?: return
        if (files.any { !Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) }) return
        files.forEach { it.delete() }
        directory.delete()
    } catch (_: IOException) {
        // Cleanup is best-effort; it must not mask the owning operation's failure.
    } catch (_: SecurityException) {
        // Never retry a directory whose ownership cannot be established.
    }
}
