package org.vovchenko.webdavsync.data.repository

import kotlinx.coroutines.flow.Flow
import org.vovchenko.webdavsync.data.local.SyncPreviewDao
import org.vovchenko.webdavsync.data.local.SyncPreviewEntity
import javax.inject.Inject
import javax.inject.Singleton

/** First-sync plans waiting for the user's approval. */
@Singleton
class SyncPreviewRepository @Inject constructor(
    private val dao: SyncPreviewDao,
) {
    fun observeAll(): Flow<List<SyncPreviewEntity>> = dao.observeAll()

    suspend fun save(preview: SyncPreviewEntity) = dao.upsert(preview)

    suspend fun delete(folderPairId: Long) = dao.delete(folderPairId)
}
