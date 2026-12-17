package com.example.pqcpoc.net

import android.content.Context
import com.google.android.gms.net.CronetProviderInstaller
import com.google.android.gms.tasks.Tasks
import org.chromium.net.CronetEngine
import org.chromium.net.CronetProvider
import java.util.concurrent.TimeUnit

/** Cronet could not be started; the message says why. */
class CronetUnavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Where the Cronet engine comes from. Never the fallback provider, which is plain HttpURLConnection. */
enum class CronetSource(val providerName: String) {
    PLAY_SERVICES(CronetProviderInstaller.PROVIDER_NAME),
    EMBEDDED(CronetProvider.PROVIDER_NAME_APP_PACKAGED),
}

object CronetEngines {
    /** Builds an engine from the provider named by [source]. Call off the main thread: installing can block. */
    fun create(context: Context, source: CronetSource): CronetEngine {
        if (source == CronetSource.PLAY_SERVICES && !CronetProviderInstaller.isInstalled()) {
            try {
                Tasks.await(CronetProviderInstaller.installProvider(context), 30, TimeUnit.SECONDS)
            } catch (e: Exception) {
                if (e is InterruptedException) Thread.currentThread().interrupt()
                throw CronetUnavailable("Play services Cronet could not be installed: ${(e.cause ?: e).message ?: e.javaClass.simpleName}", e)
            }
        }
        val all = CronetProvider.getAllProviders(context)
        val provider = all.firstOrNull { it.name == source.providerName && it.isEnabled }
            ?: throw CronetUnavailable(
                "${source.providerName} not available (found: ${all.joinToString { it.name + if (it.isEnabled) "" else " (disabled)" }})",
            )
        return try {
            provider.createBuilder()
                .enableHttp2(true)
                .enableQuic(false) // TLS over TCP, like the other options
                .build()
        } catch (t: Throwable) { // e.g. UnsatisfiedLinkError for an ABI without libcronet, or a Play services module load failure
            throw CronetUnavailable("${source.providerName} could not start: ${t.message ?: t.javaClass.simpleName}", t)
        }
    }
}
