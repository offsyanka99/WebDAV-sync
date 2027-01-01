package org.vovchenko.webdavsync.data.repository

import kotlinx.coroutines.flow.Flow
import org.vovchenko.webdavsync.data.local.SyncFileEventDao
import org.vovchenko.webdavsync.data.local.SyncFileEventEntity
import org.vovchenko.webdavsync.data.model.SyncFileEventKind
import javax.inject.Inject
import javax.inject.Singleton

/** Per-file failures and conflicts, shown on the folder cards. */
@Singleton
class SyncFileEventRepository @Inject constructor(
    private val dao: SyncFileEventDao,
) {
    fun observeAll(): Flow<List<SyncFileEventEntity>> = dao.observeAll()

    suspend fun record(events: List<SyncFileEventEntity>) {
        if (events.isNotEmpty()) dao.insertAll(events)
    }

    /** Records [event] unless the same path already has an event with the same kind and detail. */
    suspend fun recordOnce(event: SyncFileEventEntity) {
        if (dao.count(event.folderPairId, event.kind, event.relativePath, event.detail) == 0) {
            dao.insertAll(listOf(event))
        }
    }

    suspend fun clear(folderPairId: Long, kind: SyncFileEventKind) = dao.deleteForPair(folderPairId, kind)

    suspend fun prune(olderThan: Long, keepPerPair: Int) {
        dao.deleteOlderThan(olderThan)
        dao.trimPerPair(keepPerPair)
    }
}
