package com.example.pqcpoc.export

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore

/** Saves evidence through MediaStore (no storage permission on Android 10+). */
class EvidenceExporter(private val context: Context) {
    private val resolver get() = context.contentResolver

    fun savePng(bitmap: Bitmap, fileName: String): Uri =
        insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, fileName, "image/png", Environment.DIRECTORY_PICTURES) { out ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG encode failed" }
        }

    fun saveText(text: String, fileName: String, mime: String): Uri =
        insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, fileName, mime, Environment.DIRECTORY_DOWNLOADS) { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
        }

    fun share(uri: Uri, mime: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Share PQC evidence").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun copy(label: String, text: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun insert(
        collection: Uri, fileName: String, mime: String, baseDir: String, write: (java.io.OutputStream) -> Unit,
    ): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$baseDir/PQC-POC")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("MediaStore insert failed for $fileName")
        try {
            resolver.openOutputStream(uri)?.use(write) ?: error("Cannot open $fileName for writing")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        return uri
    }
}
