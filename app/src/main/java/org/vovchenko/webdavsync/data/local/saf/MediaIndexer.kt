package org.vovchenko.webdavsync.data.local.saf

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import org.vovchenko.webdavsync.data.local.diagnostics.DiagnosticLogger
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Asks the media scanner to index downloaded photos, videos, and audio (item 9). Files written
 * through SAF are not always picked up by MediaStore before Android 11, so galleries missed them
 * until the next full rescan. Only trees on device storage have a file path to scan.
 */
@Singleton
class MediaIndexer @Inject constructor(
    private val context: Context,
    private val diagnosticLogger: DiagnosticLogger,
) {
    fun index(treeUri: Uri, relativePaths: List<String>) {
        if (relativePaths.isEmpty()) return
        val base = runCatching {
            basePath(treeUri.authority, DocumentsContract.getTreeDocumentId(treeUri), primaryRoot())
        }.getOrNull() ?: return
        val paths = relativePaths
            .filter { path -> isMedia(path) && path.split('/').none { it == ".." || it == "." } }
            .map { File(base, it).path }
        if (paths.isEmpty()) return
        runCatching { MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null) }
            .onSuccess { diagnosticLogger.i(TAG, "Media scan requested for ${paths.size} file(s)") }
            .onFailure { diagnosticLogger.w(TAG, "Media scan request failed: ${it.javaClass.simpleName}") }
    }

    @Suppress("DEPRECATION") // Only the path is used; access still goes through SAF.
    private fun primaryRoot(): String = Environment.getExternalStorageDirectory().path

    companion object {
        private const val TAG = "MediaIndexer"
        private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
        private val MEDIA_PREFIXES = listOf("image/", "video/", "audio/")

        /**
         * The file-system folder of an external-storage tree, e.g. `primary:DCIM/Camera` →
         * `/storage/emulated/0/DCIM/Camera`, `1A2B-3C4D:Music` → `/storage/1A2B-3C4D/Music`.
         * Null for any other provider, whose documents have no path.
         */
        internal fun basePath(authority: String?, treeDocumentId: String, primaryRoot: String): String? {
            if (authority != EXTERNAL_STORAGE_AUTHORITY) return null
            val volume = treeDocumentId.substringBefore(':', missingDelimiterValue = "")
            val inVolume = treeDocumentId.substringAfter(':', missingDelimiterValue = "").trim('/')
            val root = when {
                volume == "primary" -> primaryRoot
                volume == "home" -> "$primaryRoot/${Environment.DIRECTORY_DOCUMENTS}"
                VOLUME_ID.matches(volume) -> "/storage/$volume"
                else -> return null
            }
            if (inVolume.split('/').any { it == ".." }) return null
            return if (inVolume.isEmpty()) root else "$root/$inVolume"
        }

        private val VOLUME_ID = Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")

        private fun isMedia(relativePath: String): Boolean {
            val mime = MimeTypes.guess(relativePath.substringAfterLast('/'))
            return MEDIA_PREFIXES.any { mime.startsWith(it) }
        }
    }
}
