package smallthingz.central.bridge

import java.security.MessageDigest
import java.security.cert.CertificateException
import java.util.UUID
import java.util.concurrent.Executors

fun transportChecks() {
    val peer = UUID.randomUUID()
    val grant = UUID.randomUUID()
    fun digest(v: String) = MessageDigest.getInstance("SHA-256").digest(v.toByteArray())
    val server = digest("server")
    val client = digest("client")
    fun endpoint(host: String) = Endpoint(peer, host, server, client)
    listOf("https://example.invalid", "user@example.invalid", "127.0.0.1", "bad..invalid",
        "bad-.invalid").forEach { check(runCatching { endpoint(it) }.isFailure) }
    check(runCatching { Endpoint(peer, "a.invalid", server, server) }.isFailure)
    val e = endpoint("test.invalid")
    server.fill(0)
    e.serverPin.verify("server".toByteArray())
    e.clientPin.verify("client".toByteArray())
    check(runCatching { e.clientPin.verify("server".toByteArray()) }.exceptionOrNull() is CertificateException)
    check(runCatching { e.serverPin.verify("client".toByteArray()) }.exceptionOrNull() is CertificateException)
    val timer = Executors.newSingleThreadScheduledExecutor()
    try {
        var calls = 0
        val channel = HintChannel(e, grant)
        fun denied() = runCatching {
            channel.receive(timer) { p, g ->
                require(p == peer && g == grant)
                calls++
                false
            }
        }.exceptionOrNull() is IllegalStateException
        check(denied() && denied() && calls == 1)
        val stopped = HintChannel(e, grant)
        stopped.close()
        check(runCatching { stopped.receive(timer) { _, _ -> calls++; true } }.isFailure)
        check(calls == 1)
        val identity = Identity.Google("sensitive")
        check(listOf(identity, Scope(grant, identity, "sensitive"), Change("sensitive", true),
            Checkpoint(stable = "sensitive")).none { "sensitive" in it.toString() })
    } finally { timer.shutdownNow() }
    println("PASS endpoint validation, distinct pins, immutable digest, denied and single-use channel, redaction")
}
