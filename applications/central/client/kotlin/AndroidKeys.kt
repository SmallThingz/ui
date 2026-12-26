package smallthingz.central.bridge

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Host persists sealed records in its own no-backup transaction. Never recreate
 * a missing key on read. Serialize provisioning/deletion with grant changes. */
class AndroidKeys(peer: UUID, private val grant: UUID) {
    private val alias = "central.bettermail.v1.$peer"
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun provision() {
        check(!store.containsAlias(alias))
        val spec = KeyGenParameterSpec.Builder(alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build()
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(spec)
            generateKey()
        }
    }

    enum class Kind { ACCOUNT, CHECKPOINT, MEMBERSHIP }

    private fun cipher(kind: Kind, record: UUID, iv: ByteArray? = null): Cipher {
        val key = checkNotNull(store.getKey(alias, null) as? SecretKey)
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            if (iv == null) init(Cipher.ENCRYPT_MODE, key)
            else init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            updateAAD("$alias/$grant/${kind.name}/$record".toByteArray(Charsets.US_ASCII))
        }
    }

    fun seal(kind: Kind, record: UUID, bytes: ByteArray): ByteArray {
        require(bytes.size <= 65536)
        val cipher = cipher(kind, record)
        check(cipher.iv.size == 12)
        return cipher.iv + cipher.doFinal(bytes)
    }

    fun open(kind: Kind, record: UUID, sealed: ByteArray): ByteArray {
        require(sealed.size in 28..65564)
        return cipher(kind, record, sealed.copyOfRange(0, 12)).doFinal(sealed, 12, sealed.size - 12)
    }

    fun destroy() = store.deleteEntry(alias)
}
