package org.vovchenko.webdavsync.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncPreviewDao {
    @Upsert
    suspend fun upsert(preview: SyncPreviewEntity)

    @Query("SELECT * FROM sync_previews")
    fun observeAll(): Flow<List<SyncPreviewEntity>>

    @Query("DELETE FROM sync_previews WHERE folderPairId = :folderPairId")
    suspend fun delete(folderPairId: Long)
}
