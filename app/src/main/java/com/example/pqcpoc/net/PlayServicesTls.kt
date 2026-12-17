package com.example.pqcpoc.net

import android.content.Context
import com.google.android.gms.common.GooglePlayServicesNotAvailableException
import com.google.android.gms.common.GooglePlayServicesRepairableException
import com.google.android.gms.security.ProviderInstaller
import java.security.Provider
import java.security.Security

/** Play services' TLS could not be installed; the message says why. */
class PlayServicesTlsUnavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Google Play services' Conscrypt ("GmsCore_OpenSSL"). Installed once with ProviderInstaller and left installed
 * app-wide, as a real app would. Call [provider] off the main thread: installing can take a moment.
 */
object PlayServicesTls {
    const val PROVIDER_NAME = "GmsCore_OpenSSL"
    private const val GMS_PACKAGE = "com.google.android.gms"

    @Volatile private var installed: Provider? = null

    fun provider(context: Context): Provider = installed ?: synchronized(this) {
        installed ?: install(context.applicationContext).also { installed = it }
    }

    private fun install(context: Context): Provider {
        try {
            ProviderInstaller.installIfNeeded(context)
        } catch (e: GooglePlayServicesRepairableException) {
            throw PlayServicesTlsUnavailable("Google Play services needs an update or is disabled (code ${e.connectionStatusCode})", e)
        } catch (e: GooglePlayServicesNotAvailableException) {
            throw PlayServicesTlsUnavailable("Google Play services is not available (code ${e.errorCode})", e)
        } catch (e: RuntimeException) {
            throw PlayServicesTlsUnavailable("ProviderInstaller failed: ${e.javaClass.simpleName}", e)
        }
        return Security.getProvider(PROVIDER_NAME)
            ?: throw PlayServicesTlsUnavailable("$PROVIDER_NAME provider not found after install")
    }

    /** Play services' versionName, e.g. "25.48.33 (190400-...)"; null when it is not installed. */
    @Suppress("DEPRECATION")
    fun playServicesVersion(context: Context): String? =
        runCatching { context.packageManager.getPackageInfo(GMS_PACKAGE, 0).versionName }.getOrNull()
}
