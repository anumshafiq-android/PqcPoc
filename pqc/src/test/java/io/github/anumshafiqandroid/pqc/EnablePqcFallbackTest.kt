package io.github.anumshafiqandroid.pqc

import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** conscrypt-android has no native code for a desktop JVM, so here enablePqc() always takes its fallback path. */
class EnablePqcFallbackTest {
    @Test fun keepsTheExistingTlsWhenConscryptCannotLoad() {
        val certs = HandshakeCertificates.Builder().build()
        val factory = certs.sslSocketFactory()
        val client = OkHttpClient.Builder().sslSocketFactory(factory, certs.trustManager).enablePqc().enablePqc().build()
        assertSame(factory, client.sslSocketFactory)
        assertSame(certs.trustManager, client.x509TrustManager)
        assertEquals(1, client.interceptors.size)
        assertEquals(1, client.networkInterceptors.size)
    }

    @Test fun acceptsACleartextOnlyClient() {
        OkHttpClient.Builder().connectionSpecs(listOf(ConnectionSpec.CLEARTEXT)).enablePqc().build()
    }
}
