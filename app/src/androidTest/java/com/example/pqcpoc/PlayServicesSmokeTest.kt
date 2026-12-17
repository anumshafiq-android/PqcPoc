package com.example.pqcpoc

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.pqcpoc.model.*
import com.example.pqcpoc.net.HttpClientFactory
import com.example.pqcpoc.net.OkHttpProbe
import com.example.pqcpoc.net.PlayServicesProbe
import com.example.pqcpoc.net.PlayServicesTls
import com.example.pqcpoc.trace.ResultBuilder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.security.Security

/**
 * Play services TLS reaches Cloudflare through the GmsCore_OpenSSL provider. Does not assert hybrid or which Conscrypt
 * the socket comes from: both are measurements. On Android 10+ Play services may hand back the phone's own Conscrypt
 * (logcat: "Installed default security provider AndroidOpenSSL (via CompatProvider)"). Needs Google Play and internet.
 */
@RunWith(AndroidJUnit4::class)
class PlayServicesSmokeTest {
    private val url = "https://www.cloudflare.com/cdn-cgi/trace"
    private val net = NetworkSnapshot(NetworkType.OTHER, null, false)
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val version = PlayServicesTls.playServicesVersion(context)

    private fun probe(requestPqc: Boolean) =
        PlayServicesProbe(HttpClientFactory.create(), requestPqc, version) { PlayServicesTls.provider(context) }

    private fun build(raw: RawOutcome, mode: ConnMode = ConnMode.FRESH) =
        ResultBuilder.build(1, 0, Library.PLAY_SERVICES, "test", mode, net, url, raw)

    @Test fun playServicesRunGoesThroughTheGmsCoreProvider() = runBlocking {
        val raw = probe(requestPqc = false).run(url, ConnMode.FRESH)
        assertNull(raw.error?.toString(), raw.error)
        val r = build(raw)
        Log.i("PlayServicesSmoke", "kex=${r.kex} tls=${r.tlsVersionTrace} socket=${r.socketClass} provider=${r.tlsProvider}")
        assertEquals(200, r.httpCode)
        assertEquals("TLSv1.3", r.tlsVersionTrace)
        assertNotNull("Cloudflare kex", r.kex)
        assertNotNull("socket class recorded", r.socketClass)
        assertTrue(r.tlsProvider, r.tlsProvider!!.startsWith(PlayServicesTls.PROVIDER_NAME))
    }

    @Test fun playServicesWarmRunReusesTheConnection() = runBlocking {
        val p = probe(requestPqc = false)
        val fresh = p.run(url, ConnMode.FRESH)
        val warm = p.run(url, ConnMode.WARM)
        assertNull(fresh.error?.toString(), fresh.error)
        assertNull(warm.error?.toString(), warm.error)
        assertEquals(Reuse.NO, fresh.timings.reused)
        assertEquals(Reuse.YES, warm.timings.reused)
    }

    @Test fun platformRunAfterInstallStillUsesThePhonesOwnTls() = runBlocking {
        assertNull(probe(requestPqc = false).run(url, ConnMode.FRESH).error)
        assertNotNull("installed app-wide", Security.getProvider(PlayServicesTls.PROVIDER_NAME))
        val raw = OkHttpProbe(HttpClientFactory.create()).run(url, ConnMode.FRESH)
        assertNull(raw.error?.toString(), raw.error)
        Log.i("PlayServicesSmoke", "platform after install: socket=${raw.socketClass} provider=${raw.tlsProvider}")
        assertTrue(raw.socketClass, raw.socketClass!!.startsWith("com.android.org.conscrypt"))
        assertTrue(raw.tlsProvider, raw.tlsProvider!!.startsWith("AndroidOpenSSL"))
    }

    @Test fun pqcRequestedRunRestoresTheNamedGroupsProperty() = runBlocking {
        val before = System.getProperty("jdk.tls.namedGroups")
        val raw = probe(requestPqc = true).run(url, ConnMode.FRESH)
        assertNull(raw.error?.toString(), raw.error)
        Log.i("PlayServicesSmoke", "PQC requested: kex=${build(raw).kex} socket=${raw.socketClass}")
        assertEquals(before, System.getProperty("jdk.tls.namedGroups"))
    }
}
