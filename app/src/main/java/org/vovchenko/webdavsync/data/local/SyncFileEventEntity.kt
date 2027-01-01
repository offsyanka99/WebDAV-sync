package org.vovchenko.webdavsync.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import org.vovchenko.webdavsync.data.model.SyncFileEventKind

/**
 * One file that failed or hit a conflict during a pass. The sync log only keeps counts; this
 * table tells the user which file it was and why.
 */
@Entity(
    tableName = "sync_file_events",
    foreignKeys = [
        ForeignKey(
            entity = FolderPairEntity::class,
            parentColumns = ["id"],
            childColumns = ["folderPairId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("folderPairId"), Index("timestamp")],
)
data class SyncFileEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderPairId: Long,
    val timestamp: Long,
    val kind: SyncFileEventKind,
    val relativePath: String,
    /** Short text for the user: the failure reason, or what happened to the conflict. */
    val detail: String? = null,
)
