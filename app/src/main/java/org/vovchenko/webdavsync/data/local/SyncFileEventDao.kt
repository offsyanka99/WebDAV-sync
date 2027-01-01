package org.vovchenko.webdavsync.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import org.vovchenko.webdavsync.data.model.SyncFileEventKind

@Dao
interface SyncFileEventDao {
    @Insert
    suspend fun insertAll(events: List<SyncFileEventEntity>)

    /** Newest first. Pruning keeps the table small, so the UI can group it in memory. */
    @Query("SELECT * FROM sync_file_events ORDER BY timestamp DESC, id DESC")
    fun observeAll(): Flow<List<SyncFileEventEntity>>

    @Query("DELETE FROM sync_file_events WHERE timestamp < :olderThan")
    suspend fun deleteOlderThan(olderThan: Long)

    @Query("DELETE FROM sync_file_events WHERE folderPairId = :folderPairId AND kind = :kind")
    suspend fun deleteForPair(folderPairId: Long, kind: SyncFileEventKind)

    @Query(
        "SELECT COUNT(*) FROM sync_file_events WHERE folderPairId = :folderPairId AND kind = :kind " +
            "AND relativePath = :relativePath AND detail IS :detail",
    )
    suspend fun count(folderPairId: Long, kind: SyncFileEventKind, relativePath: String, detail: String?): Int

    /** Keeps the newest [keep] events of each pair. */
    @Query(
        "DELETE FROM sync_file_events WHERE id NOT IN (" +
            "SELECT e.id FROM sync_file_events e WHERE e.folderPairId = sync_file_events.folderPairId " +
            "ORDER BY e.timestamp DESC, e.id DESC LIMIT :keep)",
    )
    suspend fun trimPerPair(keep: Int)
}
