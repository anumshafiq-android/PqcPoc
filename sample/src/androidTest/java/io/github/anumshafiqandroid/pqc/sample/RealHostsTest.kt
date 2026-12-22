package io.github.anumshafiqandroid.pqc.sample

import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.anumshafiqandroid.pqc.Pqc
import io.github.anumshafiqandroid.pqc.PqcStatus
import io.github.anumshafiqandroid.pqc.enablePqc
import okhttp3.OkHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.security.cert.CertificateException

/** Needs internet. Real servers can change their TLS setup, so a failure here may be news about the server. */
@RunWith(AndroidJUnit4::class)
class RealHostsTest {
    private val client = OkHttpClient.Builder().enablePqc().build()

    private fun get(url: String) =
        client.newCall(Request.Builder().url(url).build()).execute().use { it.code to it.body!!.string() }

    @Test fun cloudflareIsCompatible() {
        get("https://www.cloudflare.com/cdn-cgi/trace")
        assertEquals(PqcStatus.COMPATIBLE, Pqc.statusOf("www.cloudflare.com"))
    }

    @Test fun githubIsNotCompatible() {
        get("https://github.com/robots.txt")
        assertEquals(PqcStatus.NOT_COMPATIBLE, Pqc.statusOf("github.com"))
    }

    @Test fun tls12ServerIsNotCompatible() {
        get("https://tls-v1-2.badssl.com:1012/")
        assertEquals(PqcStatus.NOT_COMPATIBLE, Pqc.statusOf("tls-v1-2.badssl.com", 1012))
    }

    @Test fun expiredCertificateIsUnknown() {
        // This server often resets hybrid connections before sending its certificate, so try a few times.
        val sawCertificate = (1..5).any {
            val e = assertThrows(IOException::class.java) { get("https://expired.badssl.com/") }
            assertEquals(PqcStatus.UNKNOWN, Pqc.statusOf("expired.badssl.com"))
            generateSequence<Throwable>(e) { it.cause }.any { it is CertificateException }
        }
        assumeTrue("the server never sent its certificate", sawCertificate) // skipped, not passed
    }

    /** The POC measurement, through the library: 10 fresh and 10 warm runs, each checked against Cloudflare's kex. */
    @Test fun statusAgreesWithCloudflareOnTwentyRuns() {
        get(TRACE) // so that the first warm run has a connection to reuse
        for (mode in listOf("WARM", "FRESH")) repeat(10) { i ->
            if (mode == "FRESH") client.connectionPool.evictAll()
            val start = System.nanoTime()
            val (code, body) = get(TRACE)
            val ms = (System.nanoTime() - start) / 1_000_000
            val kex = body.lineSequence().first { it.startsWith("kex=") }.removePrefix("kex=")
            val status = Pqc.statusOf("www.cloudflare.com")
            Log.i("PQCRUN", "${Build.MODEL},${Build.VERSION.RELEASE},${OkHttp.VERSION},$mode,${i + 1},$code,$kex,$status,$ms")
            assertEquals("kex=$kex", if (kex == "X25519MLKEM768") PqcStatus.COMPATIBLE else PqcStatus.NOT_COMPATIBLE, status)
        }
    }

    private companion object {
        const val TRACE = "https://www.cloudflare.com/cdn-cgi/trace"
    }
}
