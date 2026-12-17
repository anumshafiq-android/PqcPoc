package com.example.pqcpoc

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.pqcpoc.model.*
import com.example.pqcpoc.net.CronetProbe
import com.example.pqcpoc.net.CronetSource
import com.example.pqcpoc.net.CronetUnavailable
import com.example.pqcpoc.net.HttpClientFactory
import com.example.pqcpoc.net.OkHttpProbe
import com.example.pqcpoc.net.RetrofitProbe
import com.example.pqcpoc.net.UrlConnectionProbe
import com.example.pqcpoc.trace.ResultBuilder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith

/** Each new option reaches Cloudflare over TLS 1.3. Does not assert hybrid: that is the measurement. Needs internet. */
@RunWith(AndroidJUnit4::class)
class MoreClientsSmokeTest {
    private val url = "https://www.cloudflare.com/cdn-cgi/trace"
    private val net = NetworkSnapshot(NetworkType.OTHER, null, false)
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun check(library: Library, raw: RawOutcome, mode: ConnMode = ConnMode.FRESH): ProbeResult {
        assumeFalse("Cronet unavailable: ${raw.error?.message}", raw.error is CronetUnavailable)
        assertNull(raw.error?.toString(), raw.error)
        val r = ResultBuilder.build(1, 0, library, "test", mode, net, url, raw)
        Log.i("MoreClientsSmoke", "${library.label} $mode: kex=${r.kex} tls=${r.tlsVersionTrace} http=${r.httpProtocol} " +
            "handshake=${r.timings.handshakeMs} reused=${r.timings.reused} socket=${r.socketClass} provider=${r.tlsProvider}")
        assertEquals(200, r.httpCode)
        assertEquals("TLSv1.3", r.tlsVersionTrace)
        assertNotNull("Cloudflare kex", r.kex)
        return r
    }

    @Test fun okHttpPqcRequested() = runBlocking {
        check(Library.OKHTTP_PQC, OkHttpProbe(HttpClientFactory.create(), requestPqc = true).run(url, ConnMode.FRESH)); Unit
    }

    @Test fun retrofitPqcRequested() = runBlocking {
        check(Library.RETROFIT_PQC, RetrofitProbe(HttpClientFactory.create(), requestPqc = true).run(url, ConnMode.FRESH)); Unit
    }

    @Test fun urlConnectionDefault() = runBlocking {
        val r = check(Library.URLCONNECTION, UrlConnectionProbe(requestPqc = false).run(url, ConnMode.FRESH))
        assertNotNull("socket class", r.socketClass)
    }

    @Test fun urlConnectionPqcRequested() = runBlocking {
        check(Library.URLCONNECTION_PQC, UrlConnectionProbe(requestPqc = true).run(url, ConnMode.FRESH)); Unit
    }

    @Test fun urlConnectionWarmRunReusesTheConnection() = runBlocking {
        val p = UrlConnectionProbe(requestPqc = false)
        check(Library.URLCONNECTION, p.run(url, ConnMode.WARM), ConnMode.WARM)
        assertEquals(Reuse.YES, check(Library.URLCONNECTION, p.run(url, ConnMode.WARM), ConnMode.WARM).timings.reused)
    }

    @Test fun cronetPlayServices() = runBlocking {
        val p = CronetProbe(context, CronetSource.PLAY_SERVICES)
        try { check(Library.CRONET_PLAY, p.run(url, ConnMode.FRESH)) } finally { p.close() }
        Unit
    }

    @Test fun cronetEmbedded() = runBlocking {
        val p = CronetProbe(context, CronetSource.EMBEDDED)
        try { check(Library.CRONET_EMBEDDED, p.run(url, ConnMode.FRESH)) } finally { p.close() }
        Unit
    }

    @Test fun cronetWarmRunReusesTheConnection() = runBlocking {
        val p = CronetProbe(context, CronetSource.EMBEDDED)
        try {
            assertEquals(Reuse.NO, check(Library.CRONET_EMBEDDED, p.run(url, ConnMode.FRESH)).timings.reused)
            assertEquals(Reuse.YES, check(Library.CRONET_EMBEDDED, p.run(url, ConnMode.WARM), ConnMode.WARM).timings.reused)
        } finally { p.close() }
    }
}
