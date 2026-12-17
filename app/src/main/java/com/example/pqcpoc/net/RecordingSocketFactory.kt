package com.example.pqcpoc.net

import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Pass-through SSLSocketFactory: every socket comes from [delegate] unchanged. It only records each TLS socket it
 * creates (class name, creation time, handshake completion) so a probe can tell which stack ran, how long the
 * handshake took and whether a run opened a new connection.
 */
class RecordingSocketFactory(private val delegate: SSLSocketFactory) : SSLSocketFactory() {
    class Recorded(val socket: SSLSocket, private val createdAt: Long) {
        private val done = CountDownLatch(1)
        @Volatile private var endedAt = 0L

        internal fun handshakeDone() { endedAt = System.nanoTime(); done.countDown() }

        /**
         * Handshake time, measured from socket creation. On Android the built-in client creates the TLS socket by
         * layering it over an already-connected TCP socket, so this is close to the pure TLS handshake; on the JVM it
         * also includes the TCP connect. The listener may fire on another thread, so wait up to [waitMs]. */
        fun handshakeMs(waitMs: Long): Long? =
            if (done.await(waitMs, TimeUnit.MILLISECONDS)) (endedAt - createdAt) / 1_000_000 else null
    }

    private val created = AtomicInteger()
    @Volatile var last: Recorded? = null
        private set

    fun createdCount(): Int = created.get()

    private fun record(s: Socket): Socket {
        if (s is SSLSocket) {
            val r = Recorded(s, System.nanoTime())
            s.addHandshakeCompletedListener { r.handshakeDone() }
            last = r
            created.incrementAndGet()
        }
        return s
    }

    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
    override fun createSocket(): Socket = record(delegate.createSocket())
    override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket =
        record(delegate.createSocket(s, host, port, autoClose))
    override fun createSocket(host: String?, port: Int): Socket = record(delegate.createSocket(host, port))
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        record(delegate.createSocket(host, port, localHost, localPort))
    override fun createSocket(host: InetAddress?, port: Int): Socket = record(delegate.createSocket(host, port))
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        record(delegate.createSocket(address, port, localAddress, localPort))
}
