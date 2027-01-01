package org.vovchenko.webdavsync.domain.sync

import org.vovchenko.webdavsync.data.local.PreviewChange
import org.vovchenko.webdavsync.data.local.SyncPreviewEntity
import org.vovchenko.webdavsync.domain.model.SyncAction

/**
 * The first pass of a new pair is held back until the user approves it when it would delete
 * anything (item 1): a wrong folder or sync method would otherwise empty a whole tree before
 * anyone sees the plan. Copies and conflicts keep every version, so they run without a review.
 */
object FirstSyncReview {
    /** `lastSyncStatus` of a pair whose first pass waits for approval. */
    const val STATUS = "REVIEW"
    const val MAX_SAMPLES = 50

    /** True when the plan deletes a file or folder on either side. */
    fun needsReview(actions: List<SyncAction>): Boolean = actions.any {
        val change = changeOf(it)
        change == PreviewChange.DELETE_DEVICE || change == PreviewChange.DELETE_CLOUD
    }

    fun preview(
        folderPairId: Long,
        actions: List<SyncAction>,
        localSizes: Map<String, Long>,
        now: Long,
    ): SyncPreviewEntity {
        val changes = actions.mapNotNull { action -> changeOf(action)?.let { it to action } }
        val counts = changes.groupingBy { it.first }.eachCount()
        val uploadBytes = changes.filter { it.first == PreviewChange.UPLOAD }
            .sumOf { (_, action) -> localSizes[action.relativePath]?.coerceAtLeast(0L) ?: 0L }
        val downloadBytes = changes.sumOf { (_, action) ->
            (action as? SyncAction.DownloadFile)?.remoteSizeBytes?.coerceAtLeast(0L) ?: 0L
        }
        // Deletes first: they are the changes a wrong setup makes irreversible.
        val samples = changes
            .sortedWith(compareBy({ SAMPLE_ORDER.indexOf(it.first) }, { it.second.relativePath }))
            .take(MAX_SAMPLES)
            .map { (change, action) -> change.encode(action.relativePath) }
        return SyncPreviewEntity(
            folderPairId = folderPairId,
            createdAt = now,
            uploads = counts[PreviewChange.UPLOAD] ?: 0,
            downloads = counts[PreviewChange.DOWNLOAD] ?: 0,
            deviceDeletes = counts[PreviewChange.DELETE_DEVICE] ?: 0,
            cloudDeletes = counts[PreviewChange.DELETE_CLOUD] ?: 0,
            conflicts = counts[PreviewChange.CONFLICT] ?: 0,
            uploadBytes = uploadBytes,
            downloadBytes = downloadBytes,
            samplePaths = samples,
        )
    }

    private fun changeOf(action: SyncAction): PreviewChange? = when (action) {
        is SyncAction.UploadFile, is SyncAction.MoveRemote -> PreviewChange.UPLOAD
        is SyncAction.DownloadFile -> PreviewChange.DOWNLOAD
        is SyncAction.DeleteLocalFile, is SyncAction.DeleteLocalDirectory -> PreviewChange.DELETE_DEVICE
        is SyncAction.DeleteRemoteFile, is SyncAction.DeleteRemoteDirectory -> PreviewChange.DELETE_CLOUD
        is SyncAction.Conflict -> PreviewChange.CONFLICT
        is SyncAction.CreateLocalDirectory,
        is SyncAction.CreateRemoteDirectory,
        is SyncAction.RememberInSync,
        is SyncAction.RememberDirectory,
        is SyncAction.DropBaseline,
        -> null
    }

    private val SAMPLE_ORDER = listOf(
        PreviewChange.DELETE_DEVICE,
        PreviewChange.DELETE_CLOUD,
        PreviewChange.CONFLICT,
        PreviewChange.DOWNLOAD,
        PreviewChange.UPLOAD,
    )
}
