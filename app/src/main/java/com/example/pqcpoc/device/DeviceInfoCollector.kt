package com.example.pqcpoc.device

import android.os.Build
import com.example.pqcpoc.BuildConfig
import com.example.pqcpoc.model.DeviceInfo
import com.example.pqcpoc.net.TlsProviders
import okhttp3.OkHttp
import java.security.Security

object DeviceInfoCollector {
    fun collect(playServicesVersion: String? = null): DeviceInfo = DeviceInfo(
        manufacturer = Build.MANUFACTURER,
        model = Build.MODEL,
        osRelease = Build.VERSION.RELEASE,
        sdkInt = Build.VERSION.SDK_INT,
        okHttpVersion = OkHttp.VERSION,
        retrofitVersion = BuildConfig.RETROFIT_VERSION,
        tlsProvider = TlsProviders.platformLabel(),
        allProviders = Security.getProviders().map { "${it.name}: ${it.info}" },
        bundledConscryptVersion = TlsProviders.bundledConscryptVersion(),
        playServicesVersion = playServicesVersion,
    )
}
