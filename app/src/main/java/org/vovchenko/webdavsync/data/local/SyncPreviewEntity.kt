package org.vovchenko.webdavsync.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

/**
 * What the first pass of a pair would do, held back until the user approves it.
 * Only pairs with `firstSyncConfirmed = false` get a row.
 */
@Entity(
    tableName = "sync_previews",
    foreignKeys = [
        ForeignKey(
            entity = FolderPairEntity::class,
            parentColumns = ["id"],
            childColumns = ["folderPairId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class SyncPreviewEntity(
    @PrimaryKey val folderPairId: Long,
    val createdAt: Long,
    val uploads: Int,
    val downloads: Int,
    val deviceDeletes: Int,
    val cloudDeletes: Int,
    val conflicts: Int,
    val uploadBytes: Long,
    val downloadBytes: Long,
    /** First paths of the plan, each encoded by [PreviewChange.encode]. */
    val samplePaths: List<String>,
)

/** One planned change in [SyncPreviewEntity.samplePaths], stored as `<code>:<path>`. */
enum class PreviewChange(private val code: Char) {
    UPLOAD('U'),
    DOWNLOAD('D'),
    DELETE_DEVICE('L'),
    DELETE_CLOUD('R'),
    CONFLICT('C'),
    ;

    fun encode(path: String): String = "$code:$path"

    companion object {
        fun decode(line: String): Pair<PreviewChange, String>? {
            if (line.length < 2 || line[1] != ':') return null
            val change = entries.firstOrNull { it.code == line[0] } ?: return null
            return change to line.substring(2)
        }
    }
}
