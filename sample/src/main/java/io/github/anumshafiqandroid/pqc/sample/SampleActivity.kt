package io.github.anumshafiqandroid.pqc.sample

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.anumshafiqandroid.pqc.Pqc
import io.github.anumshafiqandroid.pqc.PqcHost
import io.github.anumshafiqandroid.pqc.PqcStatus
import io.github.anumshafiqandroid.pqc.enablePqc
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

private val client by lazy { OkHttpClient.Builder().enablePqc().build() }

private class Example(val title: String, val host: String)

private val examples = listOf(
    Example("Supports hybrid", "www.cloudflare.com"),
    Example("Classical only", "github.com"),
    Example("Connection fails: expired certificate, or dropped by the server", "expired.badssl.com"),
)

class SampleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Column(
                    Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Text("PQC sample", style = MaterialTheme.typography.headlineSmall)
                    examples.forEach { ExampleRow(it) }
                }
            }
        }
    }

    @Composable
    private fun ExampleRow(example: Example) {
        val statuses by Pqc.statuses.collectAsStateWithLifecycle()
        var last by remember { mutableStateOf("") }
        val status = statuses[PqcHost(example.host)] ?: PqcStatus.UNKNOWN
        // The wording and colours belong to this app, not to the library.
        val (label, color) = when (status) {
            PqcStatus.COMPATIBLE -> "PQC compatible" to Color(0xFF1B7F3B)
            PqcStatus.NOT_COMPATIBLE -> "Not compatible" to Color(0xFFB3261E)
            PqcStatus.UNKNOWN -> "Unknown" to Color(0xFF5F6368)
        }
        Column {
            Text(example.host, style = MaterialTheme.typography.titleMedium)
            Text(example.title)
            Text(label, color = color, style = MaterialTheme.typography.titleLarge)
            Text(last, style = MaterialTheme.typography.bodySmall)
            Button(onClick = { last = "Sending"; send(example.host) { last = it } }) { Text("Send request") }
        }
    }

    private fun send(host: String, done: (String) -> Unit) {
        client.newCall(Request.Builder().url("https://$host/").head().build()).enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) {
                val text = response.use { "HTTP ${it.code}" }
                runOnUiThread { done(text) }
            }

            override fun onFailure(call: Call, e: IOException) = runOnUiThread { done("Failed: ${e.javaClass.simpleName}") }
        })
    }
}
