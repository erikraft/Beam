package com.erikraft.beam.core.storage
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.erikraft.beam.core.model.BeamFile
import java.io.File

data class PickedFile(val uri: Uri, val file: BeamFile)
object StorageManager {
    /** Lê nome/tamanho via SAF e calcula o SHA-256 em stream (nunca carrega o arquivo todo). */
    fun describe(context: Context, uri: Uri): PickedFile? = runCatching {
        var name = "arquivo"; var size = -1L
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0) name = c.getString(ni) ?: name
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        val sha = context.contentResolver.openInputStream(uri)?.use { TransferEngine.sha256OfStream(it) }
            ?: return null
        if (size < 0) size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1
        require(size >= 0) { "tamanho desconhecido" }
        PickedFile(uri, BeamFile(TransferEngine.sanitizeFileName(name), size, mime, sha))
    }.getOrNull()

    /** Move o arquivo verificado para Downloads/ErikrafT Beam e devolve onde ficou. */
    fun publishToDownloads(context: Context, received: ReceivedFile): String {
        val name = received.file.name
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, received.file.mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ErikrafT Beam")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("não foi possível criar o arquivo em Downloads")
            context.contentResolver.openOutputStream(uri)?.use { out ->
                received.partial.inputStream().use { it.copyTo(out, 64 * 1024) }
            } ?: throw IllegalStateException("não foi possível gravar em Downloads")
            values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
            received.partial.delete()
            return "Downloads/ErikrafT Beam/$name"
        }
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ErikrafT Beam")
        dir.mkdirs(); val dest = uniqueFile(dir, name)
        received.partial.copyTo(dest, overwrite = false); received.partial.delete()
        return dest.absolutePath
    }
    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name); var i = 1
        val base = name.substringBeforeLast('.', name); val ext = name.substringAfterLast('.', "")
        while (candidate.exists()) { candidate = File(dir, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext"); i++ }
        return candidate
    }
}
