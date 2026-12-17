package com.example.pqcpoc

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.pqcpoc.model.*
import com.example.pqcpoc.net.CronetProbe
import com.example.pqcpoc.net.CronetSource
import com.example.pqcpoc.net.CronetUnavailable
import com.example.pqcpoc.net.UrlConnectionProbe
import org.junit.Assume.assumeFalse
import com.example.pqcpoc.net.PlayServicesProbe
import com.example.pqcpoc.net.PlayServicesTls
import com.example.pqcpoc.net.ConscryptProbe
import com.example.pqcpoc.net.HttpClientFactory
import com.example.pqcpoc.net.OkHttpProbe
import com.example.pqcpoc.net.RetrofitProbe
import com.example.pqcpoc.trace.ErrorDescriber
import com.example.pqcpoc.trace.ResultBuilder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** TC10: default certificate validation must stay enabled. Needs internet on the device. */
@RunWith(AndroidJUnit4::class)
class CertificateValidationTest {
    private val net = NetworkSnapshot(NetworkType.OTHER, null, false)
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun playServices(requestPqc: Boolean) =
        PlayServicesProbe(HttpClientFactory.create(), requestPqc, null) { PlayServicesTls.provider(context) }

    private fun assertRejected(raw: RawOutcome) {
        val r = ResultBuilder.build(1, 0, Library.OKHTTP, "test", ConnMode.FRESH, net, "https://example.invalid/", raw)
        assertEquals(Status.FAILED, r.status)
        assertTrue(r.errorMessage, r.errorMessage!!.startsWith(ErrorDescriber.CERT_FAILED))
    }

    @Test fun okHttpRejectsExpiredCertificate() = runBlocking {
        assertRejected(OkHttpProbe(HttpClientFactory.create()).run("https://expired.badssl.com/", ConnMode.FRESH))
    }

    @Test fun retrofitRejectsWrongHostCertificate() = runBlocking {
        assertRejected(RetrofitProbe(HttpClientFactory.create()).run("https://wrong.host.badssl.com/", ConnMode.FRESH))
    }

    @Test fun conscryptRejectsExpiredCertificate() = runBlocking {
        assertRejected(ConscryptProbe(HttpClientFactory.create()).run("https://expired.badssl.com/", ConnMode.FRESH))
    }

    @Test fun conscryptRejectsWrongHostCertificate() = runBlocking {
        assertRejected(ConscryptProbe(HttpClientFactory.create()).run("https://wrong.host.badssl.com/", ConnMode.FRESH))
    }

    @Test fun playServicesRejectsExpiredCertificate() = runBlocking {
        assertRejected(playServices(requestPqc = false).run("https://expired.badssl.com/", ConnMode.FRESH))
    }

    @Test fun playServicesRejectsWrongHostCertificate() = runBlocking {
        assertRejected(playServices(requestPqc = false).run("https://wrong.host.badssl.com/", ConnMode.FRESH))
    }

    @Test fun playServicesPqcRejectsExpiredCertificate() = runBlocking {
        assertRejected(playServices(requestPqc = true).run("https://expired.badssl.com/", ConnMode.FRESH))
    }

    @Test fun playServicesPqcRejectsWrongHostCertificate() = runBlocking {
        assertRejected(playServices(requestPqc = true).run("https://wrong.host.badssl.com/", ConnMode.FRESH))
    }

    private suspend fun cronet(source: CronetSource, url: String): RawOutcome {
        val p = CronetProbe(context, source)
        try {
            val raw = p.run(url, ConnMode.FRESH)
            assumeFalse("Cronet unavailable: ${raw.error?.message}", raw.error is CronetUnavailable)
            return raw
        } finally { p.close() }
    }

    @Test fun urlConnectionRejectsExpiredCertificate() = runBlocking {
        assertRejected(UrlConnectionProbe(requestPqc = false).run("https://expired.badssl.com/", ConnMode.FRESH))
    }

    @Test fun urlConnectionRejectsWrongHostCertificate() = runBlocking {
        assertRejected(UrlConnectionProbe(requestPqc = false).run("https://wrong.host.badssl.com/", ConnMode.FRESH))
    }

    @Test fun cronetPlayServicesRejectsExpiredCertificate() = runBlocking {
        assertRejected(cronet(CronetSource.PLAY_SERVICES, "https://expired.badssl.com/"))
    }

    @Test fun cronetPlayServicesRejectsWrongHostCertificate() = runBlocking {
        assertRejected(cronet(CronetSource.PLAY_SERVICES, "https://wrong.host.badssl.com/"))
    }

    @Test fun cronetEmbeddedRejectsExpiredCertificate() = runBlocking {
        assertRejected(cronet(CronetSource.EMBEDDED, "https://expired.badssl.com/"))
    }

    @Test fun cronetEmbeddedRejectsWrongHostCertificate() = runBlocking {
        assertRejected(cronet(CronetSource.EMBEDDED, "https://wrong.host.badssl.com/"))
    }
}
