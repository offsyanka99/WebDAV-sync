package org.vovchenko.webdavsync.data.local.saf

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject

/**
 * Translates folder-pair-relative paths into SAF [DocumentFile] I/O for the sync engine (Phase 4).
 *
 * SAF [DocumentFile.createFile] / [DocumentFile.createDirectory] may auto-rename when they believe
 * a name already exists (e.g. `photo.jpg` → `photo (1).jpg`). Writing through that renamed document
 * while the engine still uses the original relative path leaves local-only "ghost" files that the
 * next two-way pass uploads as new cloud files. Create helpers below reject renames and re-resolve.
 */
class LocalFileIo @Inject constructor(
    private val context: Context,
) {
    private fun root(rootUri: Uri): DocumentFile? = DocumentFile.fromTreeUri(context, rootUri)

    private fun segments(relativePath: String): List<String> = relativePath.split('/').filter { it.isNotEmpty() }

    fun find(rootUri: Uri, relativePath: String): DocumentFile? {
        var current = root(rootUri) ?: return null
        for (segment in segments(relativePath)) {
            current = current.findFile(segment) ?: return null
        }
        return current
    }

    /** Creates any missing directories along [relativePath] (a directory path, not a file path). */
    fun ensureDirectory(rootUri: Uri, relativePath: String): DocumentFile? {
        var current = root(rootUri) ?: return null
        for (segment in segments(relativePath)) {
            val existing = current.findFile(segment)
            if (existing != null) {
                current = existing
                continue
            }
            val created = current.createDirectory(segment) ?: return null
            val createdName = created.name
            if (createdName != null && createdName != segment) {
                // Provider auto-renamed (e.g. "Photos (1)") — never use the ghost tree.
                created.delete()
                current = current.findFile(segment) ?: return null
            } else {
                current = created
            }
        }
        return current
    }

    fun openInputStream(rootUri: Uri, relativePath: String): InputStream? {
        val file = find(rootUri, relativePath) ?: return null
        return context.contentResolver.openInputStream(file.uri)
    }

    /**
     * Opens [relativePath] for writing, creating parent dirs and the file as needed. Truncates
     * unless [append] is set.
     */
    fun openOutputStream(rootUri: Uri, relativePath: String, append: Boolean = false): OutputStream? {
        val parentPath = relativePath.substringBeforeLast('/', missingDelimiterValue = "")
        val fileName = relativePath.substringAfterLast('/')
        val parent = if (parentPath.isEmpty()) root(rootUri) else ensureDirectory(rootUri, parentPath)
        val target = parent?.let { resolveOrCreateFile(it, fileName) } ?: return null
        return context.contentResolver.openOutputStream(target.uri, if (append) "wa" else "wt")
    }

    /**
     * Puts the finished file at [sourcePath] in place of [targetPath] (same folder). SAF has no
     * atomic replace, so the old target is deleted and the source renamed; a provider that cannot
     * rename gets a copy instead. Returns false when nothing was written; [sourcePath] stays then.
     */
    fun replace(rootUri: Uri, sourcePath: String, targetPath: String): Boolean {
        val source = find(rootUri, sourcePath) ?: return false
        val parentPath = targetPath.substringBeforeLast('/', missingDelimiterValue = "")
        val parent = (if (parentPath.isEmpty()) root(rootUri) else find(rootUri, parentPath)) ?: return false
        val targetName = targetPath.substringAfterLast('/')
        val existing = parent.findFile(targetName)
        if (existing != null) {
            if (existing.isDirectory) return false
            if (!existing.delete()) return copyOnto(source, parent, targetName)
        }
        if (!source.renameTo(targetName)) return copyOnto(source, parent, targetName)
        // A provider that still saw a file with that name picked another one, e.g. "a (1).txt".
        return source.name == targetName || copyOnto(source, parent, targetName)
    }

    private fun copyOnto(source: DocumentFile, parent: DocumentFile, targetName: String): Boolean {
        val target = resolveOrCreateFile(parent, targetName) ?: return false
        val resolver = context.contentResolver
        val input = resolver.openInputStream(source.uri) ?: return false
        input.use { from ->
            val output = resolver.openOutputStream(target.uri, "wt") ?: return false
            output.use { to -> from.copyTo(to) }
        }
        source.delete()
        return true
    }

    /**
     * Returns an existing document named [fileName], or creates one. If create auto-renames
     * (collision / race), deletes the rename and re-finds the canonical name so we never write
     * content under a path the sync engine does not track.
     */
    private fun resolveOrCreateFile(parent: DocumentFile, fileName: String): DocumentFile? {
        parent.findFile(fileName)?.let { return it }
        val created = parent.createFile(MimeTypes.guess(fileName), fileName) ?: return null
        val createdName = created.name
        if (createdName == null || createdName == fileName) return created
        // e.g. "PXL_….jpg" became "PXL_… (1).jpg" — drop the ghost and use the real name if present.
        created.delete()
        return parent.findFile(fileName)
    }

    fun delete(rootUri: Uri, relativePath: String): Boolean = find(rootUri, relativePath)?.delete() ?: false

    /**
     * Deletes only the *contents* of [relativePath] (recursively), never the folder document at
     * [relativePath] itself. Used for "also delete data" account/folder-pair removal (security
     * audit finding #2): [relativePath] is often the SAF tree root the user granted access to,
     * which may be a much broader folder (e.g. an entire SD card) than "this folder pair's data" —
     * deleting the tree-root document itself would be far more destructive than the user intends.
     */
    fun deleteContents(rootUri: Uri, relativePath: String): Boolean {
        val target = find(rootUri, relativePath) ?: return false
        if (!target.isDirectory) return target.delete()
        return target.listFiles().fold(true) { allDeleted, child -> deleteRecursively(child) && allDeleted }
    }

    private fun deleteRecursively(file: DocumentFile): Boolean {
        if (file.isDirectory) {
            val childrenDeleted = file.listFiles().fold(true) { allDeleted, child -> deleteRecursively(child) && allDeleted }
            if (!childrenDeleted) return false
        }
        return file.delete()
    }

    fun isEmptyDirectory(rootUri: Uri, relativePath: String): Boolean {
        val dir = find(rootUri, relativePath) ?: return false
        return dir.isDirectory && dir.listFiles().isEmpty()
    }

    fun statOrNull(rootUri: Uri, relativePath: String): LocalFileEntry? {
        val file = find(rootUri, relativePath) ?: return null
        return LocalFileEntry(relativePath, file.isDirectory, file.length(), file.lastModified())
    }
}
