package com.example.pqcpoc.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pqcpoc.export.Table
import com.example.pqcpoc.export.Tables
import com.example.pqcpoc.model.ConnMode
import com.example.pqcpoc.model.Library
import com.example.pqcpoc.model.NetworkType

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MainScreen(vm: DiagnosticsViewModel = viewModel()) {
    val s by vm.state.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var hasLocation by remember { mutableStateOf(checkLocation(context)) }
    var deniedOnce by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        // Targeting 31+, a FINE-only request is ignored: ask for both, but only FINE gives the SSID.
        val fine = result[Manifest.permission.ACCESS_FINE_LOCATION] == true
        hasLocation = fine
        if (!fine) deniedOnce = true // includes "approximate only": settings button offers Precise
        vm.refreshNetwork()
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                hasLocation = checkLocation(context)
                vm.refreshNetwork()
            }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(Unit) {
        vm.messages.collect { snackbar.showSnackbar(it) }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.padding(padding).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("PQC Handshake POC", style = MaterialTheme.typography.headlineSmall)

            if (s.network.vpnOrProxy) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text(
                        "VPN or proxy detected. The network path differs from a direct connection, so results " +
                            "describe that path. Turn it off for direct-connection evidence.",
                        Modifier.padding(12.dp),
                    )
                }
            }

            // 1. Device & environment
            var expanded by rememberSaveable { mutableStateOf(false) }
            SectionCard("1. Device & environment") {
                MonoText(s.device.deviceLine)
                MonoText("OkHttp ${s.device.okHttpVersion} · Retrofit ${s.device.retrofitVersion}")
                MonoText("TLS provider: ${s.device.tlsProvider}")
                MonoText("Bundled Conscrypt: ${s.device.bundledConscryptVersion ?: "Unavailable"}")
                MonoText("Play services: ${s.device.playServicesVersion ?: "Unavailable"}")
                MonoText("Network: ${vm.displayLabel(s.network)}")
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Hide security providers" else "Show all security providers")
                }
                if (expanded) s.device.allProviders.forEach { MonoText(it) }
            }

            // Wi-Fi name help
            if (s.network.type == NetworkType.WIFI && s.network.name == null) {
                SectionCard("Wi-Fi name unavailable") {
                    if (!hasLocation) {
                        Text("Android only shares the Wi-Fi name with apps that have location permission. It is used only to label test results.")
                        Button(onClick = { permissionLauncher.launch(
                                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                            ) }) {
                            Text("Allow Wi-Fi name")
                        }
                        if (deniedOnce) {
                            OutlinedButton(onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                                )
                            }) { Text("Open app settings (allow Precise location)") }
                        }
                    } else {
                        Text("Turn on Location in system settings, then tap Refresh. Or type a label below.")
                        OutlinedButton(onClick = vm::refreshNetwork) { Text("Refresh") }
                    }
                    OutlinedTextField(
                        value = s.userNetworkLabel,
                        onValueChange = vm::setUserNetworkLabel,
                        label = { Text("Network label (e.g. Office Wi-Fi)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // 2. Test setup
            SectionCard("2. Test setup") {
                OutlinedTextField(
                    value = s.url, onValueChange = vm::setUrl, label = { Text("URL") },
                    singleLine = true, enabled = !s.running, modifier = Modifier.fillMaxWidth(),
                )
                ChoiceRow("Library", Library.entries, s.library, { it.label }, vm::setLibrary, !s.running)
                ChoiceRow("Mode", ConnMode.entries, s.mode, { if (it == ConnMode.FRESH) "Fresh" else "Warm" }, vm::setMode, !s.running)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::runOnce, enabled = !s.running) { Text("Run Test") }
                    Button(onClick = vm::runBatch, enabled = !s.running) { Text("Run ×${DiagnosticsViewModel.BATCH_SIZE}") }
                    OutlinedButton(onClick = vm::cancel, enabled = s.running) { Text("Cancel") }
                }
                s.progress?.let { Text(it) }
            }

            // 3. Latest result
            s.latest?.let { r ->
                SectionCard("3. Latest result") {
                    val resultTable = remember(r, s.device) { Tables.result(r, s.device, vm.displayLabel(r.network)) }
                    TableView(resultTable)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.saveResultImage() }) { Text("Save table image") }
                        OutlinedButton(onClick = { vm.saveResultImage(share = true) }) { Text("Share") }
                        OutlinedButton(onClick = vm::copyResultText) { Text("Copy as text") }
                    }
                }
            }

            // 4. History & stats
            if (s.history.isNotEmpty()) {
                val history: Table = remember(s.history, s.device) { Tables.history(s.history, s.device) { vm.displayLabel(it) } }
                SectionCard("4. History & stats") {
                    TableView(history)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = vm::saveHistoryImage) { Text("Save history image") }
                        OutlinedButton(onClick = vm::exportCsv) { Text("Export CSV") }
                        OutlinedButton(onClick = vm::clearHistory, enabled = !s.running) { Text("Clear") }
                    }
                }
            }

            // Settings
            SectionCard("Settings") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = s.includeWifiNameInExports, onCheckedChange = vm::setIncludeWifiName)
                    Spacer(Modifier.width(8.dp))
                    Text("Include Wi-Fi name in exported images/CSV (off = Wi-Fi #1, #2 …)", Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceRow(
    label: String, options: List<T>, selected: T, name: (T) -> String, onSelect: (T) -> Unit, enabled: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o ->
                FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(name(o)) }, enabled = enabled)
            }
        }
    }
}

private fun checkLocation(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
