package smallthingz.central.bridge

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.KeyStore
import java.security.Principal
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.UUID
import javax.net.ssl.*

/** Proposed single-use account selection frame. A hint cannot authorize mail access. */
internal fun decodeHint(input: DataInputStream, challenge: UUID): Identity {
    fun uuid() = UUID(input.readLong(), input.readLong())
    require(input.readInt() == 0x424D0101 && uuid() == challenge)
    val identity = when (input.readUnsignedByte()) {
        1 -> {
            val bytes = ByteArray(input.readUnsignedByte())
            input.readFully(bytes)
            Identity.Google(String(bytes, Charsets.US_ASCII))
        }
        2 -> Identity.Microsoft(uuid(), uuid())
        else -> error("Unsupported provider")
    }
    require(input.read() == -1)
    return identity
}

/** Identity material supplied exclusively from the authenticated pairing record. */
class Endpoint(val peer: UUID, val host: String, server: ByteArray, client: ByteArray) {
    internal val serverPin = Pin(server)
    internal val clientPin = Pin(client)
    internal val alias = "central.bettermail.tls.v1.$peer"
    init {
        require(host.length in 3..253 && '.' in host && host.any { it in 'a'..'z' })
        require(host.split('.').all {
            it.matches(Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?"))
        })
        require(!MessageDigest.isEqual(server, client))
    }
}

internal class Pin(digest: ByteArray) {
    private val expected = digest.copyOf().also { require(it.size == 32) }
    fun verify(spki: ByteArray) {
        if (!MessageDigest.isEqual(expected, MessageDigest.getInstance("SHA-256").digest(spki)))
            throw CertificateException("Pairing identity mismatch")
    }
}

// Check the paired key inside the handshake, before sending the client certificate.
// Require a platform implementation that supports endpoint-aware socket validation.
private class PairedTrust(private val endpoint: Endpoint) : X509ExtendedTrustManager() {
    private val platform = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(null as KeyStore?) }.trustManagers.filterIsInstance<X509ExtendedTrustManager>().single()

    override fun getAcceptedIssuers() = platform.acceptedIssuers
    override fun checkServerTrusted(chain: Array<X509Certificate>, auth: String, socket: Socket) {
        if (socket !is SSLSocket || socket.handshakeSession?.peerHost != endpoint.host ||
            socket.sslParameters.endpointIdentificationAlgorithm != "HTTPS" || chain.isEmpty()) reject()
        platform.checkServerTrusted(chain, auth, socket)
        endpoint.serverPin.verify(chain.first().publicKey.encoded)
    }
    private fun reject(): Nothing = throw CertificateException("Expected paired TLS client socket")
    override fun checkServerTrusted(chain: Array<X509Certificate>, auth: String): Unit = reject()
    override fun checkServerTrusted(chain: Array<X509Certificate>, auth: String, engine: SSLEngine): Unit = reject()
    override fun checkClientTrusted(chain: Array<X509Certificate>, auth: String): Unit = reject()
    override fun checkClientTrusted(chain: Array<X509Certificate>, auth: String, socket: Socket): Unit = reject()
    override fun checkClientTrusted(chain: Array<X509Certificate>, auth: String, engine: SSLEngine): Unit = reject()
}

private class PairedClient(endpoint: Endpoint) : X509ExtendedKeyManager() {
    private val alias = endpoint.alias
    private val entry = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        .getEntry(alias, null) as KeyStore.PrivateKeyEntry
    private val chain = entry.certificateChain.map { it as X509Certificate }.toTypedArray()
    init {
        chain.first().checkValidity()
        endpoint.clientPin.verify(chain.first().publicKey.encoded)
    }
    override fun chooseClientAlias(types: Array<out String>, issuers: Array<out Principal>?, socket: Socket?) =
        alias.takeIf { entry.privateKey.algorithm in types }
    override fun getClientAliases(type: String, issuers: Array<out Principal>?) =
        arrayOf(alias).takeIf { type == entry.privateKey.algorithm }
    override fun getPrivateKey(name: String?) = entry.privateKey.takeIf { name == alias }
    override fun getCertificateChain(name: String?) = chain.copyOf().takeIf { name == alias }
    override fun chooseServerAlias(type: String, issuers: Array<out Principal>?, socket: Socket?): String? = null
    override fun getServerAliases(type: String, issuers: Array<out Principal>?): Array<String>? = null
}

/** Single-use. Close on stop or grant invalidation. The host must revalidate
 * this exact peer/grant again when consuming the hint. */
class HintChannel(private val endpoint: Endpoint, private val grant: UUID) : AutoCloseable {
    private val used = AtomicBoolean()
    private val closed = AtomicBoolean()
    private val connection = AtomicReference<Socket?>()

    override fun close() {
        closed.set(true)
        connection.getAndSet(null)?.close()
    }

    fun receive(timer: ScheduledExecutorService, authorized: (UUID, UUID) -> Boolean): Identity {
        check(used.compareAndSet(false, true))
        fun verify() = check(!closed.get() && authorized(endpoint.peer, grant) && !closed.get())
        verify()
        val deadline = timer.schedule({ close() }, 20, TimeUnit.SECONDS)
        try {
            val tls = SSLContext.getInstance("TLS").apply {
                init(arrayOf(PairedClient(endpoint)), arrayOf(PairedTrust(endpoint)), null)
            }
            return Socket().use { raw ->
                connection.set(raw)
                verify()
                raw.connect(InetSocketAddress(endpoint.host, 443), 6000)
                (tls.socketFactory.createSocket(raw, endpoint.host, 443, true) as SSLSocket).use { socket ->
                    socket.soTimeout = 6000
                    socket.enabledProtocols = socket.supportedProtocols.filter {
                        it == "TLSv1.3" || it == "TLSv1.2"
                    }.toTypedArray()
                    socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                    verify()
                    socket.startHandshake()
                    val session = socket.session
                    endpoint.clientPin.verify(checkNotNull(session.localCertificates).first().publicKey.encoded)
                    endpoint.serverPin.verify(session.peerCertificates.first().publicKey.encoded)
                    verify()
                    val challenge = UUID.randomUUID()
                    DataOutputStream(socket.outputStream).apply {
                        writeInt(0x424D0100)
                        writeLong(challenge.mostSignificantBits)
                        writeLong(challenge.leastSignificantBits)
                        flush()
                    }
                    val hint = decodeHint(DataInputStream(socket.inputStream), challenge)
                    verify()
                    hint
                }
            }
        } finally {
            deadline.cancel(false)
            close()
        }
    }
}
