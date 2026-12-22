package com.tubeflow.app.storage

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream

/**
 * Manages download destination selection across Internal Storage and External SD Cards
 * using Android's Storage Access Framework (SAF) — no MANAGE_EXTERNAL_STORAGE required.
 */
class StorageManager(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    data class SavedResult(
        val uri: Uri,
        val displayPath: String,
        val sizeBytes: Long
    )

    fun savePickedTreeUri(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }
        prefs.edit()
            .putString(KEY_TREE_URI, uri.toString())
            .putString(KEY_TREE_LABEL, formatTreeLabel(uri))
            .apply()
    }

    fun clearPickedTreeUri() {
        prefs.edit()
            .remove(KEY_TREE_URI)
            .remove(KEY_TREE_LABEL)
            .apply()
    }

    fun getPickedTreeUri(): Uri? {
        val raw = prefs.getString(KEY_TREE_URI, null) ?: return null
        val uri = Uri.parse(raw)
        val hasPerm = context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isWritePermission
        }
        return if (hasPerm) uri else null
    }

    fun getStorageInfoJson(): JSONObject {
        val treeUri = getPickedTreeUri()
        return JSONObject().apply {
            if (treeUri != null) {
                put("isCustom", true)
                put("uri", treeUri.toString())
                put("label", prefs.getString(KEY_TREE_LABEL, formatTreeLabel(treeUri)))
                put("isSdCard", isExternalSdUri(treeUri))
            } else {
                put("isCustom", false)
                put("uri", "")
                put("label", "Internal Storage / Download / TubeFlow")
                put("isSdCard", false)
            }
        }
    }

    /**
     * Copies a completed file from our fast private staging dir into either the user's
     * SAF-picked folder (Phone or SD Card) or the default Downloads/TubeFlow folder.
     */
    fun publishFile(tempFile: File, displayName: String, mimeType: String): SavedResult {
        val safeName = sanitizeFilename(displayName)
        val treeUri = getPickedTreeUri()

        if (treeUri != null) {
            val dir = DocumentFile.fromTreeUri(context, treeUri)
            if (dir != null && dir.canWrite()) {
                val targetName = ensureUniqueDocName(dir, safeName)
                val targetDoc = dir.createFile(mimeType, targetName)
                    ?: throw IllegalStateException("Cannot create file in selected folder")

                context.contentResolver.openOutputStream(targetDoc.uri)?.use { out ->
                    FileInputStream(tempFile).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: throw IllegalStateException("Cannot open output stream for selected folder")

                val label = prefs.getString(KEY_TREE_LABEL, formatTreeLabel(treeUri)) ?: "Custom Folder"
                return SavedResult(
                    uri = targetDoc.uri,
                    displayPath = "$label / $targetName",
                    sizeBytes = tempFile.length()
                )
            }
        }

        // Default fallback: Public Downloads/TubeFlow via MediaStore (Android 10+) or legacy File
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/TubeFlow")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore failed to create download entry")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(tempFile).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: throw IllegalStateException("Failed to write to Downloads/TubeFlow")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            SavedResult(
                uri = uri,
                displayPath = "Internal Storage / Download / TubeFlow / $safeName",
                sizeBytes = tempFile.length()
            )
        } else {
            val folder = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "TubeFlow"
            )
            if (!folder.exists()) folder.mkdirs()
            val dest = ensureUniqueFile(folder, safeName)
            tempFile.copyTo(dest, overwrite = false)
            SavedResult(
                uri = Uri.fromFile(dest),
                displayPath = "Internal Storage / Download / TubeFlow / ${dest.name}",
                sizeBytes = dest.length()
            )
        }
    }

    private fun ensureUniqueDocName(dir: DocumentFile, name: String): String {
        if (dir.findFile(name) == null) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (i < 500) {
            val candidate = "$base ($i)$ext"
            if (dir.findFile(candidate) == null) return candidate
            i++
        }
        return "${System.currentTimeMillis()}_$name"
    }

    private fun ensureUniqueFile(dir: File, name: String): File {
        var dest = File(dir, name)
        if (!dest.exists()) return dest
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (dest.exists() && i < 500) {
            dest = File(dir, "$base ($i)$ext")
            i++
        }
        return dest
    }

    private fun isExternalSdUri(uri: Uri): Boolean {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return false
        val root = docId.substringBefore(':', "")
        return root.isNotEmpty() && !root.equals("primary", ignoreCase = true)
    }

    private fun formatTreeLabel(uri: Uri): String {
        return runCatching {
            val docId = DocumentsContract.getTreeDocumentId(uri)
            val parts = docId.split(":", limit = 2)
            val volume = parts.getOrNull(0).orEmpty()
            val path = parts.getOrNull(1).orEmpty().trim('/')
            val rootLabel = if (volume.equals("primary", ignoreCase = true)) {
                "Internal Storage"
            } else {
                "SD Card ($volume)"
            }
            if (path.isBlank()) rootLabel else "$rootLabel / ${path.replace("/", " / ")}"
        }.getOrElse {
            uri.lastPathSegment ?: "Selected Folder"
        }
    }

    companion object {
        private const val PREFS_NAME = "tubeflow_storage"
        private const val KEY_TREE_URI = "tree_uri"
        private const val KEY_TREE_LABEL = "tree_label"

        fun sanitizeFilename(raw: String): String {
            val cleaned = raw
                .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
                .replace(Regex("\\s+"), " ")
                .trim()
                .trim('.')
            return if (cleaned.isBlank()) "TubeFlow_${System.currentTimeMillis()}" else cleaned.take(140)
        }
    }
}
