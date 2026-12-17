package com.example.pqcpoc.net

import okhttp3.OkHttpClient
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.security.Security

class PlatformTlsPinTest {
    // The JVM has no AndroidOpenSSL; SunJSSE stands in for "a provider found by name".
    private val sunJsse = Security.getProvider("SunJSSE")

    @Test fun pinnedClientsShareOneSocketFactorySoWarmRunsCanReuse() {
        assertNotNull(sunJsse)
        val pin = PlatformTlsPin { sunJsse }
        val a = pin.applyTo(OkHttpClient.Builder()).build()
        val b = pin.applyTo(OkHttpClient.Builder()).build()
        assertSame(a.sslSocketFactory, b.sslSocketFactory)
    }

    @Test fun withoutTheProviderTheBuilderIsLeftUnchanged() {
        val builder = OkHttpClient.Builder()
        assertSame(builder, PlatformTlsPin { null }.applyTo(builder))
    }
}
