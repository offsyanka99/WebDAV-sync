package org.vovchenko.webdavsync.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import org.vovchenko.webdavsync.data.model.ConflictPolicy
import org.vovchenko.webdavsync.data.model.SyncMethod

/** A configured local↔cloud folder pair (requirements.md §Add folder window, plan §3). */
@Entity(
    tableName = "folder_pairs",
    foreignKeys = [
        ForeignKey(
            entity = WebDavAccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("accountId")],
)
data class FolderPairEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val name: String,
    val remoteFolderPath: String,
    val localFolderUri: String,
    val syncMethod: SyncMethod = SyncMethod.TWO_WAY,
    val excludeHiddenFiles: Boolean = true,
    // Relative paths/globs to skip, recursive sync otherwise — plan §4.7.
    val excludedSubfolders: List<String> = emptyList(),
    val deleteEmptyFolders: Boolean = false,
    val instantUpload: Boolean = false,
    val enabled: Boolean = true,
    val lastSyncAt: Long? = null,
    val lastSyncDurationMs: Long? = null,
    val lastSyncStatus: String? = null,
    /** Full local-tree fingerprint from the last successful scan; used to skip an unchanged remote walk. */
    val lastLocalFingerprint: Long? = null,
    /** Wall-clock time of the last PROPFIND walk. Unchanged-tree skips expire after a day. */
    val lastRemoteScanAt: Long? = null,
    /**
     * Cheap root snapshot from the last full local walk whose mtimes were real.
     * Null when that walk saw mtime 0, so the next pass cannot skip the walk.
     */
    val lastCheapFingerprint: Long? = null,
    /** Wall-clock time of the last full SAF walk. */
    val lastFullLocalScanAt: Long? = null,
    /** Wall-clock time of the last content-hash sweep of mtime-0 files. */
    val lastContentHashSweepAt: Long? = null,
    /**
     * Wall-clock time of the last unconsumed WebDAV-Push for this pair. Non-null forces a full
     * local walk and a remote scan. Written only by the dedicated [FolderPairDao] queries.
     */
    val remoteChangePendingAt: Long? = null,
    /**
     * False until the first pass has run. A first pass that would delete anything waits for the
     * user's approval. Set back to false whenever the baseline is reset. Existing pairs migrate as true.
     */
    @ColumnInfo(defaultValue = "1")
    val firstSyncConfirmed: Boolean = false,
    /** File-name globs (`*`, `?`, case-insensitive) skipped on both sides. Migrated pairs start empty. */
    @ColumnInfo(defaultValue = "")
    val ignoredFileNames: List<String> = DEFAULT_IGNORED_FILE_NAMES,
    @ColumnInfo(defaultValue = "NEWER_WINS")
    val conflictPolicy: ConflictPolicy = ConflictPolicy.NEWER_WINS,
) {
    companion object {
        /**
         * Office lock files and OS folder metadata. Temporary suffixes such as `.tmp` and
         * `.partial` are always skipped by [org.vovchenko.webdavsync.data.local.saf.PathFilters].
         */
        val DEFAULT_IGNORED_FILE_NAMES: List<String> = listOf("~\$*", "Thumbs.db", "desktop.ini", ".DS_Store")
    }
}
