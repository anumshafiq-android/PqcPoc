package com.example.pqcpoc.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.pqcpoc.device.DeviceInfoCollector
import com.example.pqcpoc.device.NetworkInfoProvider
import com.example.pqcpoc.export.EvidenceExporter
import com.example.pqcpoc.export.TableImageRenderer
import com.example.pqcpoc.export.Tables
import com.example.pqcpoc.model.*
import com.example.pqcpoc.net.ConscryptProbe
import com.example.pqcpoc.net.CronetProbe
import com.example.pqcpoc.net.CronetSource
import com.example.pqcpoc.net.HttpClientFactory
import com.example.pqcpoc.net.OkHttpProbe
import com.example.pqcpoc.net.PlatformTlsPin
import com.example.pqcpoc.net.PlayServicesProbe
import com.example.pqcpoc.net.PlayServicesTls
import com.example.pqcpoc.net.RetrofitProbe
import com.example.pqcpoc.net.TlsProbe
import com.example.pqcpoc.net.UrlConnectionProbe
import com.example.pqcpoc.results.ResultLog
import com.example.pqcpoc.trace.NetworkLabeler
import com.example.pqcpoc.trace.ResultBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttp
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class UiState(
    val device: DeviceInfo,
    val network: NetworkSnapshot = NetworkSnapshot(NetworkType.NONE, null, false),
    val url: String = DiagnosticsViewModel.DEFAULT_URL,
    val library: Library = Library.OKHTTP,
    val mode: ConnMode = ConnMode.FRESH,
    val running: Boolean = false,
    val progress: String? = null,
    val latest: ProbeResult? = null,
    val history: List<ProbeResult> = emptyList(),
    val userNetworkLabel: String = "",
    val includeWifiNameInExports: Boolean = true,
)

class DiagnosticsViewModel(app: Application) : AndroidViewModel(app) {
    companion object {
        const val DEFAULT_URL = "https://www.cloudflare.com/cdn-cgi/trace"
        const val BATCH_SIZE = 10
        private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)
    }

    private val networkInfo = NetworkInfoProvider(app)
    private val exporter = EvidenceExporter(app)
    private val displayLabeler = NetworkLabeler()
    private val exportLabeler = NetworkLabeler() // keeps Wi-Fi #N numbering stable for the session
    private val log = ResultLog()
    private val baseClient = HttpClientFactory.create()
    private val playServicesVersion = PlayServicesTls.playServicesVersion(app)
    private val probes: Map<Library, TlsProbe> = mapOf(
        Library.OKHTTP to OkHttpProbe(baseClient),
        Library.RETROFIT to RetrofitProbe(baseClient),
        Library.CONSCRYPT to ConscryptProbe(baseClient),
        Library.PLAY_SERVICES to PlayServicesProbe(baseClient, requestPqc = false, playServicesVersion) { PlayServicesTls.provider(app) },
        Library.PLAY_SERVICES_PQC to PlayServicesProbe(baseClient, requestPqc = true, playServicesVersion) { PlayServicesTls.provider(app) },
        Library.OKHTTP_PQC to OkHttpProbe(baseClient, requestPqc = true),
        Library.RETROFIT_PQC to RetrofitProbe(baseClient, requestPqc = true),
        Library.URLCONNECTION to UrlConnectionProbe(requestPqc = false),
        Library.URLCONNECTION_PQC to UrlConnectionProbe(requestPqc = true),
        Library.CRONET_PLAY to CronetProbe(app, CronetSource.PLAY_SERVICES),
        Library.CRONET_EMBEDDED to CronetProbe(app, CronetSource.EMBEDDED),
    )
    private val _state = MutableStateFlow(UiState(device = DeviceInfoCollector.collect(playServicesVersion)))
    val state: StateFlow<UiState> = _state.asStateFlow()
    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()
    private var job: Job? = null
    private var lastProbeKey: String? = null

    init {
        PlatformTlsPin.sharedPqc // same reason, for the PQC-requested OkHttp and Retrofit runs
        PlatformTlsPin.shared // built before any Play services run, so its trust manager comes from the platform provider
        networkInfo.start()
        viewModelScope.launch { networkInfo.snapshot.collect { snap -> _state.update { it.copy(network = snap) } } }
    }

    override fun onCleared() {
        networkInfo.stop()
        // close() takes a lock that engine creation can hold for up to 30 s (Play services install), so never on the main thread
        val cronet = probes.values.filterIsInstance<CronetProbe>()
        if (cronet.isNotEmpty()) Thread({ cronet.forEach { it.close() } }, "cronet-close").start()
        baseClient.dispatcher.executorService.shutdown()
    }

    fun displayLabel(n: NetworkSnapshot): String = displayLabeler.label(n, includeName = true)

    fun setUrl(v: String) = _state.update { it.copy(url = v) }
    fun setLibrary(v: Library) = _state.update { it.copy(library = v) }
    fun setMode(v: ConnMode) = _state.update { it.copy(mode = v) }
    fun setUserNetworkLabel(v: String) = _state.update { it.copy(userNetworkLabel = v) }
    fun setIncludeWifiName(v: Boolean) = _state.update { it.copy(includeWifiNameInExports = v) }
    fun refreshNetwork() = networkInfo.restart()

    fun runOnce() = run(1)
    fun runBatch() = run(BATCH_SIZE)
    fun cancel() { job?.cancel() }

    fun clearHistory() {
        log.clear()
        _state.update { it.copy(latest = null, history = emptyList()) }
    }

    private fun currentNetwork(): NetworkSnapshot {
        val s = _state.value
        val n = networkInfo.snapshot.value
        return if (n.type == NetworkType.WIFI && n.name == null && s.userNetworkLabel.isNotBlank()) {
            n.copy(name = s.userNetworkLabel.trim(), userLabel = true)
        } else n
    }

    private fun run(times: Int) {
        if (job?.isActive == true) return
        val s = _state.value
        val probe = probes.getValue(s.library)
        val previous = job
        job = viewModelScope.launch {
            val me = coroutineContext[Job]
            var batchNetworkKey: String? = null
            try {
                withContext(NonCancellable) { previous?.join() } // a cancelled blocking call may still be finishing
                ensureActive()
                _state.update { it.copy(running = true) }
                for (i in 1..times) {
                    _state.update { it.copy(progress = "Run $i of $times") }
                    val net = currentNetwork()
                    val rawKeyBefore = networkInfo.snapshot.value.key
                    val startedAt = System.currentTimeMillis()
                    // WARM must never reuse a connection that was opened on another network.
                    if (net.key != lastProbeKey) {
                        withContext(Dispatchers.IO) { baseClient.connectionPool.evictAll() }
                        probes.values.forEach { it.onNetworkChanged() }
                        lastProbeKey = net.key
                    }
                    val url = s.url.trim()
                    val raw = probe.run(url, s.mode)
                    val changed = (batchNetworkKey != null && batchNetworkKey != net.key) ||
                        networkInfo.snapshot.value.key != rawKeyBefore
                    if (batchNetworkKey == null) batchNetworkKey = net.key
                    val result = ResultBuilder.build(
                        log.nextRunId(), startedAt, probe.library, probe.libraryVersion, s.mode, net, url, raw,
                    ).copy(networkChangedDuringBatch = changed)
                    log.add(result)
                    _state.update { it.copy(latest = result, history = log.all()) }
                }
            } finally {
                if (job === me) _state.update { it.copy(running = false, progress = null) }
            }
        }
    }

    // ---- Exports ----

    private fun exportLabel(n: NetworkSnapshot, includeName: Boolean) = exportLabeler.label(n, includeName)
    /** "OkHttp + Conscrypt" -> "OkHttp-Conscrypt" so filenames carry no spaces or '+'. */
    private fun fileTag(library: Library) = library.label.replace(Regex("[^A-Za-z0-9]+"), "-").trim('-')

    private fun stamp(): String = STAMP.format(Instant.now())

    fun saveResultImage(share: Boolean = false) = export {
        val s = _state.value
        val r = s.latest ?: return@export "Run a test first"
        val table = Tables.result(r, s.device, exportLabel(r.network, s.includeWifiNameInExports))
        val base = "pqc_result_${fileTag(r.library)}_okhttp${OkHttp.VERSION}_API${s.device.sdkInt}_${r.mode.name}_${stamp()}"
        val bmp = TableImageRenderer.render(table)
        val png = try { exporter.savePng(bmp, "$base.png") } finally { bmp.recycle() }
        exporter.saveText(table.toText(), "$base.txt", "text/plain")
        if (share) exporter.share(png, "image/png")
        "Saved $base.png to Pictures/PQC-POC and $base.txt to Download/PQC-POC"
    }

    fun copyResultText() {
        val s = _state.value
        val r = s.latest ?: return
        exporter.copy("PQC result", Tables.result(r, s.device, exportLabel(r.network, s.includeWifiNameInExports)).toText())
        _messages.trySend("Result copied to clipboard")
    }

    fun saveHistoryImage() = export {
        val s = _state.value
        if (s.history.isEmpty()) return@export "No runs yet"
        val table = Tables.history(s.history, s.device) { exportLabel(it, s.includeWifiNameInExports) }
        val base = "pqc_history_okhttp${OkHttp.VERSION}_API${s.device.sdkInt}_${stamp()}"
        exporter.saveText(table.toCsv(), "$base.csv", "text/csv") // first: an oversized image must not lose the CSV
        val bmp = TableImageRenderer.render(table)
        try { exporter.savePng(bmp, "$base.png") } finally { bmp.recycle() }
        "Saved $base.png to Pictures/PQC-POC and $base.csv to Download/PQC-POC"
    }

    fun exportCsv() = export {
        val s = _state.value
        if (s.history.isEmpty()) return@export "No runs yet"
        val table = Tables.history(s.history, s.device) { exportLabel(it, s.includeWifiNameInExports) }
        val base = "pqc_history_okhttp${OkHttp.VERSION}_API${s.device.sdkInt}_${stamp()}"
        val uri = exporter.saveText(table.toCsv(), "$base.csv", "text/csv")
        exporter.share(uri, "text/csv")
        "Saved $base.csv to Download/PQC-POC"
    }

    private fun export(block: () -> String) {
        viewModelScope.launch(Dispatchers.IO) {
            val msg = try { block() } catch (e: CancellationException) { throw e } catch (e: Throwable) { "Export failed: ${e.message ?: e.javaClass.simpleName}" }
            _messages.trySend(msg)
        }
    }
}
