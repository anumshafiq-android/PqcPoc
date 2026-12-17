package com.example.pqcpoc.net

import com.example.pqcpoc.model.Reuse
import com.example.pqcpoc.model.Timings
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Handshake
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy

/** One instance per call. Measures TLS handshake separately from total request time. */
class TimingEventListener(
    /** Reads the negotiated key-exchange group from the connection's socket; null when the TLS stack can't say. */
    private val groupReader: (java.net.Socket) -> String? = { null },
) : EventListener() {
    @Volatile private var callStart = System.nanoTime()
    @Volatile private var callEnd: Long? = null
    @Volatile private var secureStart: Long? = null
    @Volatile private var secureEnd: Long? = null
    @Volatile private var connectStarted = false
    @Volatile private var connectionAcquired = false
    @Volatile private var kexLocal: String? = null
    @Volatile private var socketClass: String? = null

    override fun callStart(call: Call) { callStart = System.nanoTime() }
    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) { connectStarted = true }
    override fun secureConnectStart(call: Call) { secureStart = System.nanoTime() }
    override fun secureConnectEnd(call: Call, handshake: Handshake?) { secureEnd = System.nanoTime() }
    override fun connectionAcquired(call: Call, connection: Connection) {
        connectionAcquired = true
        val socket = connection.socket()
        socketClass = socket.javaClass.name
        kexLocal = runCatching { groupReader(socket) }.getOrNull()
    }
    override fun callEnd(call: Call) { callEnd = System.nanoTime() }
    override fun callFailed(call: Call, ioe: IOException) { callEnd = System.nanoTime() }

    fun kexLocal(): String? = kexLocal

    fun socketClass(): String? = socketClass

    fun timings(): Timings {
        val end = callEnd ?: System.nanoTime()
        val s = secureStart
        val e = secureEnd
        val handshakeMs = if (s != null && e != null) (e - s) / 1_000_000 else null
        val reused = when {
            connectStarted -> Reuse.NO
            connectionAcquired -> Reuse.YES
            else -> Reuse.UNKNOWN
        }
        return Timings(handshakeMs, (end - callStart) / 1_000_000, reused)
    }
}
