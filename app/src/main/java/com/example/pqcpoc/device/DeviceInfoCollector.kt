package com.example.pqcpoc.device

import android.os.Build
import com.example.pqcpoc.BuildConfig
import com.example.pqcpoc.model.DeviceInfo
import okhttp3.OkHttp
import java.security.Security
import javax.net.ssl.SSLContext

object DeviceInfoCollector {
    fun collect(): DeviceInfo {
        val active = runCatching { SSLContext.getInstance("TLS").provider }.getOrNull()
        return DeviceInfo(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            osRelease = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            okHttpVersion = OkHttp.VERSION,
            retrofitVersion = BuildConfig.RETROFIT_VERSION,
            tlsProvider = active?.let { "${it.name} - ${it.info}" } ?: "Unavailable",
            allProviders = Security.getProviders().map { "${it.name}: ${it.info}" },
        )
    }
}

