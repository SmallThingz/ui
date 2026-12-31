package smallthingz.ui.components

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NativeOwnedActivityResultTest {
    private class Registry : ActivityResultRegistry() {
        val launches = mutableListOf<Int>()
        var launchFailure: Throwable? = null
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
            input: I, options: ActivityOptionsCompat?) {
            launchFailure?.let { throw it }
            launches += requestCode
        }
    }
    private val uri = Uri.parse("content://owned.invalid/fixture")
    private fun deliver(registry: Registry, code: Int, value: Uri?) =
        registry.dispatchResult(code, if (value == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
            value?.let { Intent().setData(it) })

    @Test fun oldResultNeverConsumesSuccessorAndCancellationConsumesOnce() {
        val registry = Registry()
        val store = NativeOneShotOwner<String>("fixture")
        val seen = mutableListOf<Pair<String, Uri?>>()
        val binding = NativeOwnedActivityResult<String, Uri?>(registry, store) { owner, result -> seen += owner to result }
        try {
            val a = checkNotNull(store.begin("A"))
            assertTrue(binding.bind(a, ActivityResultContracts.OpenDocument()) { arrayOf("*/*") })
            assertNull(store.begin("replacement"))
            val codeA = registry.launches.single()
            deliver(registry, codeA, null)
            assertEquals(listOf("A" to null), seen)
            val b = checkNotNull(store.begin("B"))
            assertTrue(binding.bind(b, ActivityResultContracts.OpenDocument()) { arrayOf("*/*") })
            val codeB = registry.launches.last()
            assertNotEquals(a.key, b.key)
            assertNotEquals(codeA, codeB)
            deliver(registry, codeA, uri)
            assertSame(b, store.pending)
            deliver(registry, codeB, uri)
            deliver(registry, codeB, uri)
            assertEquals(listOf("A" to null, "B" to uri), seen)
            assertNull(store.pending)
        } finally { binding.close(); shadowOf(Looper.getMainLooper()).idle() }
    }

    @Test fun savedRegistryPendingResultRebindUsesExactReceiptAndNoNewLaunch() {
        val first = Registry()
        val store = NativeOneShotOwner<String>("fixture")
        val seen = mutableListOf<Pair<String, Uri?>>()
        val a = checkNotNull(store.begin("A"))
        val old = NativeOwnedActivityResult<String, Uri?>(first, store) { owner, result -> seen += owner to result }
        assertTrue(old.bind(a, ActivityResultContracts.OpenDocument()) { arrayOf("*/*") })
        val code = first.launches.single()
        val saved = Bundle().also(first::onSaveInstanceState)
        old.close()
        assertSame(a, store.pending)
        val next = Registry().apply { onRestoreInstanceState(saved) }
        deliver(next, code, uri) // arrives while no callback is registered
        val restored = NativeOwnedActivityResult<String, Uri?>(next, store) { owner, result -> seen += owner to result }
        try {
            assertTrue(restored.bind(a, ActivityResultContracts.OpenDocument()))
            assertTrue(next.launches.isEmpty())
            assertNull(store.pending)
            assertEquals(listOf("A" to uri), seen)
            deliver(next, code, uri)
            assertEquals(1, seen.size)
        } finally { restored.close(); shadowOf(Looper.getMainLooper()).idle() }
    }

    @Test fun synchronousRestoredConsumerFailureRetiresOldCallbackAndPreservesOriginalThrowable() {
        val first = Registry()
        val store = NativeOneShotOwner<String>("fixture")
        val receipt = checkNotNull(store.begin("A"))
        val old = NativeOwnedActivityResult<String, Uri?>(first, store) { _, _ -> fail("retired window callback") }
        assertTrue(old.bind(receipt, ActivityResultContracts.OpenDocument()) { arrayOf("*/*") })
        val codeA = first.launches.single()
        val saved = Bundle().also(first::onSaveInstanceState)
        old.close()
        val registry = Registry().apply { onRestoreInstanceState(saved) }
        deliver(registry, codeA, uri)
        val cause = AssertionError("exact failed consumer")
        val seen = mutableListOf<Pair<String, Uri?>>()
        val binding = NativeOwnedActivityResult<String, Uri?>(registry, store) { owner, result ->
            seen += owner to result
            if (owner == "A") throw cause
        }
        try {
            assertSame(cause, runCatching { binding.bind(receipt, ActivityResultContracts.OpenDocument()) }.exceptionOrNull())
            assertNull(store.pending)
            shadowOf(Looper.getMainLooper()).idle()
            val b = checkNotNull(store.begin("B"))
            assertTrue(binding.bind(b, ActivityResultContracts.OpenDocument()) { arrayOf("*/*") })
            val codeB = registry.launches.single()
            deliver(registry, codeA, uri)
            assertSame(b, store.pending)
            deliver(registry, codeB, uri)
            assertEquals(listOf("A" to uri, "B" to uri), seen)
            assertNull(store.pending)
        } finally { binding.close(); shadowOf(Looper.getMainLooper()).idle() }
    }

    @Test fun launchFailureRetiresExactlyItsReceiptAndSuccessorCanLaunch() {
        val registry = Registry()
        val store = NativeOneShotOwner<String>("fixture")
        val cause = java.io.IOException("exact launch failure")
        registry.launchFailure = cause
        val seen = mutableListOf<Pair<String, Uri?>>()
        val binding = NativeOwnedActivityResult<String, Uri?>(registry, store) { owner, result -> seen += owner to result }
        try {
            val a = checkNotNull(store.begin("A"))
            assertSame(cause, runCatching {
                binding.bind(a, ActivityResultContracts.OpenDocument()) { arrayOf("*/*") }
            }.exceptionOrNull())
            assertNull(store.pending)
            registry.launchFailure = null
            val b = checkNotNull(store.begin("B"))
            assertTrue(binding.bind(b, ActivityResultContracts.OpenDocument()) { arrayOf("*/*") })
            deliver(registry, registry.launches.single(), uri)
            assertEquals(listOf("B" to uri), seen)
        } finally { binding.close(); shadowOf(Looper.getMainLooper()).idle() }
    }

    @Test fun durableRestoreIsExplicitAndRejectsMalformedOrCompetingKey() {
        val original = NativeOneShotOwner<String>("fixture")
        val key = checkNotNull(original.begin("first")).key
        val restored = NativeOneShotOwner<String>("fixture")
        assertNull(restored.restore("wrong:${key.substringAfter(':')}", "bad"))
        assertNull(restored.restore("fixture:bad", "bad"))
        val receipt = checkNotNull(restored.restore(key, "admitted"))
        assertNull(restored.restore(key, "replacement"))
        assertEquals("admitted", restored.take(receipt))
        assertNull(restored.take(receipt))
    }
}
