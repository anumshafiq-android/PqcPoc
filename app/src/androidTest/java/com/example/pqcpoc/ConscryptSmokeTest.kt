package com.example.pqcpoc

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.pqcpoc.model.*
import com.example.pqcpoc.net.ConscryptProbe
import com.example.pqcpoc.net.HttpClientFactory
import com.example.pqcpoc.trace.ResultBuilder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Bundled Conscrypt reaches Cloudflare and both sides report the same group. Does not assert hybrid: that is the measurement. */
@RunWith(AndroidJUnit4::class)
class ConscryptSmokeTest {
    private val url = "https://www.cloudflare.com/cdn-cgi/trace"
    private val net = NetworkSnapshot(NetworkType.OTHER, null, false)

    @Test fun conscryptRunReportsTraceAndMatchingLocalGroup() = runBlocking {
        val raw = ConscryptProbe(HttpClientFactory.create()).run(url, ConnMode.FRESH)
        assertNull(raw.error?.toString(), raw.error)
        val r = ResultBuilder.build(1, 0, Library.CONSCRYPT, "test", ConnMode.FRESH, net, url, raw)
        Log.i("ConscryptSmoke", "kex=${r.kex} kexLocal=${r.kexLocal} reused=${r.timings.reused} provider=${r.tlsProvider}")
        assertNotNull("Cloudflare kex", r.kex)
        assertNotNull("local group", r.kexLocal)
        assertEquals(r.kex, r.kexLocal)
        assertTrue(r.tlsProvider, r.tlsProvider!!.startsWith("Conscrypt "))
    }

    @Test fun conscryptWarmRunReusesTheConnection() = runBlocking {
        val probe = ConscryptProbe(HttpClientFactory.create())
        val fresh = probe.run(url, ConnMode.FRESH)
        val warm = probe.run(url, ConnMode.WARM)
        assertNull(fresh.error?.toString(), fresh.error)
        assertNull(warm.error?.toString(), warm.error)
        val rf = ResultBuilder.build(1, 0, Library.CONSCRYPT, "test", ConnMode.FRESH, net, url, fresh)
        val rw = ResultBuilder.build(1, 1, Library.CONSCRYPT, "test", ConnMode.WARM, net, url, warm)
        Log.i("ConscryptSmoke", "fresh reused=${rf.timings.reused} kexLocal=${rf.kexLocal}; warm reused=${rw.timings.reused} kexLocal=${rw.kexLocal}")
        assertEquals(Reuse.NO, rf.timings.reused)
        assertEquals(Reuse.YES, rw.timings.reused)
        assertNotNull("warm local group", rw.kexLocal)
        assertEquals(rf.kexLocal, rw.kexLocal)
    }
}
