package org.vovchenko.webdavsync.domain.sync

import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.vovchenko.webdavsync.data.local.SyncFileEventEntity
import org.vovchenko.webdavsync.data.local.SyncFileStateEntity
import org.vovchenko.webdavsync.data.local.diagnostics.DiagnosticLogger
import org.vovchenko.webdavsync.data.local.saf.LocalFileIo
import org.vovchenko.webdavsync.data.local.saf.MimeTypes
import org.vovchenko.webdavsync.data.local.saf.PartialDownloads
import org.vovchenko.webdavsync.data.model.SyncFileEventKind
import org.vovchenko.webdavsync.data.remote.HttpContentRange
import org.vovchenko.webdavsync.data.remote.UnusableRangeResponse
import org.vovchenko.webdavsync.data.remote.WebDavClient
import org.vovchenko.webdavsync.data.remote.WebDavException
import org.vovchenko.webdavsync.data.repository.SyncFileEventRepository
import org.vovchenko.webdavsync.data.repository.SyncFileStateRepository
import org.vovchenko.webdavsync.domain.model.SyncAction
import org.vovchenko.webdavsync.domain.model.SyncOutcome
import org.vovchenko.webdavsync.sync.control.SyncControl
import org.vovchenko.webdavsync.sync.control.SyncProgress
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject

/** Everything [TransferExecutor] needs for one folder pair's transfers. */
data class TransferContext(
    val folderPairId: Long,
    val localRootUri: Uri,
    val remoteRootPath: String,
    val client: WebDavClient,
    val uploadSizeLimitBytes: Long?,
    val downloadSizeLimitBytes: Long?,
    val maxParallelTransfers: Int,
    val retryAttempts: Int,
    val retryDelayMs: Long,
    /** Shared by all transfers of the pass; null means unlimited. */
    val bandwidth: BandwidthLimiter? = null,
)

private sealed class ActionResult {
    object Uploaded : ActionResult()
    object Downloaded : ActionResult()
    object DeletedLocal : ActionResult()
    object DeletedRemote : ActionResult()
    object Skipped : ActionResult()
    object Remembered : ActionResult()
    data class ConflictResolved(val winningSide: SyncAction.Side, val copyPath: String) : ActionResult()
    data class Failed(val reason: String) : ActionResult()
}

/** Result of streaming a download into its partial file. */
private sealed class Fetch {
    data class Done(val sizeBytes: Long, val appended: Boolean, val expectedBytes: Long?) : Fetch()
    object LimitExceeded : Fetch()
    data class Failed(val reason: String, val keepPartial: Boolean) : Fetch()
}

/**
 * Executes the actions from [SyncDiffCalculator], with optional parallelism, upload/download
 * size limits, and retry-on-transient-failure (plan Phase 4). Updates the per-file baseline
 * ([SyncFileStateEntity]) as each action completes.
 */
class TransferExecutor @Inject constructor(
    private val localFileIo: LocalFileIo,
    private val conflictResolver: ConflictResolver,
    private val syncFileStateRepository: SyncFileStateRepository,
    private val syncFileEventRepository: SyncFileEventRepository,
    private val syncControl: SyncControl,
    private val syncProgress: SyncProgress,
    private val diagnosticLogger: DiagnosticLogger,
) {
    suspend fun executeAll(actions: List<SyncAction>, ctx: TransferContext): SyncOutcome {
        var directoryErrors = 0
        val events = mutableListOf<SyncFileEventEntity>()
        val (directoryActions, fileActions) = actions.partition {
            it is SyncAction.CreateLocalDirectory || it is SyncAction.CreateRemoteDirectory ||
                it is SyncAction.DeleteLocalDirectory || it is SyncAction.DeleteRemoteDirectory ||
                it is SyncAction.RememberDirectory || it is SyncAction.DropBaseline
        }
        diagnosticLogger.i(
            TAG,
            "Executing transfers pairId=${ctx.folderPairId}: ${directoryActions.size} dir action(s), " +
                "${fileActions.size} file action(s), parallel=${ctx.maxParallelTransfers}",
        )

        val earlyDirectories = directoryActions.filter {
            it is SyncAction.CreateLocalDirectory ||
                it is SyncAction.CreateRemoteDirectory ||
                it is SyncAction.RememberDirectory
        }
        // Creates run sequentially, already ordered shallowest-first by the diff calculator.
        // Deletes run after file transfers so a removed directory is empty first.
        for (action in earlyDirectories) {
            if (shouldAbortAtCheckpoint()) break
            diagnosticLogger.i(TAG, "Dir action start type=${action::class.simpleName} path=${action.relativePath}")
            val ok = runCatching { executeDirectoryAction(action, ctx) }.getOrElse {
                if (it is CancellationException) throw it
                diagnosticLogger.e(TAG, "Directory action failed path=${action.relativePath}", it)
                false
            }
            if (!ok) {
                directoryErrors++
                events += failedEvent(ctx, action.relativePath, FailureReasons.FOLDER_CREATE)
                diagnosticLogger.w(TAG, "Directory action failed path=${action.relativePath}")
            } else {
                diagnosticLogger.i(TAG, "Dir action done path=${action.relativePath}")
            }
        }

        if (syncControl.shouldStop()) {
            diagnosticLogger.i(TAG, "Transfers cancelled after directory phase pairId=${ctx.folderPairId}")
            recordEvents(ctx.folderPairId, events, replaceFailures = false)
            return SyncOutcome(errors = directoryErrors, cancelled = true)
        }

        val directoryDeletes = directoryActions.filter {
            it is SyncAction.DeleteLocalDirectory || it is SyncAction.DeleteRemoteDirectory || it is SyncAction.DropBaseline
        }.sortedByDescending { action -> action.relativePath.count { it == '/' } }

        val plan = TransferPlanner.plan(
            fileActions = fileActions,
            localSizes = localSizes(fileActions, ctx),
            remoteSizes = remoteSizes(fileActions),
            isRenameOf = renameCheck(fileActions, ctx),
        )

        // Parallel multi‑100MB SAF reads + full-body staging used to OOM/hang with no further
        // log lines after "Executing transfers". Cap concurrency for heavy upload batches.
        val parallel = effectiveFileParallelism(plan.primary, ctx)
        diagnosticLogger.i(
            TAG,
            "File phase start pairId=${ctx.folderPairId}: ${plan.primary.size} action(s), " +
                "${plan.guardedDeletes.size} delete(s), parallel=$parallel (configured=${ctx.maxParallelTransfers})",
        )
        Log.i(TAG, "File phase start pairId=${ctx.folderPairId} actions=${plan.primary.size} parallel=$parallel")
        val semaphore = Semaphore(parallel)
        val succeededPaths = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val primaryResults = coroutineScope {
            plan.primary.map { action ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val result = executeFileActionWithRetry(action, ctx)
                        if (result.isTransferSuccess()) succeededPaths.add(action.relativePath)
                        recordLiveProgress(result)
                        result
                    }
                }
            }.awaitAll()
        }
        val deleteResults = coroutineScope {
            plan.guardedDeletes.map { guarded ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        val required = guarded.afterRelativePath
                        if (required != null && required !in succeededPaths) {
                            diagnosticLogger.w(
                                TAG,
                                "Skip delete path=${guarded.action.relativePath} because $required did not succeed",
                            )
                            return@withPermit ActionResult.Skipped
                        }
                        val result = executeFileActionWithRetry(guarded.action, ctx)
                        recordLiveProgress(result)
                        result
                    }
                }
            }.awaitAll()
        }
        val results = primaryResults + deleteResults
        val resultActions = plan.primary + plan.guardedDeletes.map { it.action }
        val downloadedPaths = mutableListOf<String>()
        resultActions.zip(results).forEach { (action, result) ->
            when (result) {
                is ActionResult.Failed -> events += failedEvent(ctx, action.relativePath, result.reason)
                is ActionResult.ConflictResolved -> {
                    events += conflictEvent(ctx, action.relativePath, result)
                    if (result.winningSide == SyncAction.Side.REMOTE) downloadedPaths += action.relativePath
                    downloadedPaths += result.copyPath
                }
                ActionResult.Downloaded -> downloadedPaths += action.relativePath
                else -> Unit
            }
        }

        for (action in directoryDeletes) {
            if (shouldAbortAtCheckpoint()) break
            val ok = runCatching { executeDirectoryAction(action, ctx) }.getOrElse {
                if (it is CancellationException) throw it
                diagnosticLogger.e(TAG, "Directory delete failed path=${action.relativePath}", it)
                false
            }
            if (!ok) {
                directoryErrors++
                events += failedEvent(ctx, action.relativePath, FailureReasons.FOLDER_DELETE)
            }
        }
        recordEvents(ctx.folderPairId, events)

        var uploaded = 0
        var downloaded = 0
        var deletedLocal = 0
        var deletedRemote = 0
        var conflicts = 0
        var skipped = 0
        var errors = directoryErrors
        for (result in results) {
            when (result) {
                ActionResult.Uploaded -> uploaded++
                ActionResult.Downloaded -> downloaded++
                ActionResult.DeletedLocal -> deletedLocal++
                ActionResult.DeletedRemote -> deletedRemote++
                is ActionResult.ConflictResolved -> {
                    conflicts++
                    if (result.winningSide == SyncAction.Side.LOCAL) uploaded++ else downloaded++
                }
                ActionResult.Skipped -> skipped++
                ActionResult.Remembered -> Unit
                is ActionResult.Failed -> errors++
            }
        }

        diagnosticLogger.i(
            TAG,
            "Transfers done pairId=${ctx.folderPairId}: up=$uploaded down=$downloaded " +
                "delLocal=$deletedLocal delRemote=$deletedRemote conflicts=$conflicts skipped=$skipped " +
                "errors=$errors cancelled=${syncControl.isCancelled}",
        )

        return SyncOutcome(
            uploaded = uploaded,
            downloaded = downloaded,
            deletedLocal = deletedLocal,
            deletedRemote = deletedRemote,
            conflicts = conflicts,
            errors = errors,
            cancelled = syncControl.isCancelled,
            skipped = skipped,
            downloadedPaths = downloadedPaths,
        )
    }

    private fun failedEvent(ctx: TransferContext, relativePath: String, reason: String) = SyncFileEventEntity(
        folderPairId = ctx.folderPairId,
        timestamp = System.currentTimeMillis(),
        kind = SyncFileEventKind.FAILED,
        relativePath = relativePath,
        detail = reason,
    )

    private fun conflictEvent(
        ctx: TransferContext,
        relativePath: String,
        result: ActionResult.ConflictResolved,
    ): SyncFileEventEntity {
        val copyName = result.copyPath.substringAfterLast('/')
        val detail = if (result.winningSide == SyncAction.Side.LOCAL) {
            "Kept the device version; the server version was saved as $copyName"
        } else {
            "Kept the server version; the device version was saved as $copyName"
        }
        return SyncFileEventEntity(
            folderPairId = ctx.folderPairId,
            timestamp = System.currentTimeMillis(),
            kind = SyncFileEventKind.CONFLICT,
            relativePath = relativePath,
            detail = detail,
        )
    }

    /**
     * Failures describe the latest pass, so they replace the previous pass's; conflicts stay until
     * the user clears them. Event rows are a convenience: a failed insert never fails the pass.
     */
    private suspend fun recordEvents(
        folderPairId: Long,
        events: List<SyncFileEventEntity>,
        replaceFailures: Boolean = true,
    ) {
        runCatching {
            if (replaceFailures) syncFileEventRepository.clear(folderPairId, SyncFileEventKind.FAILED)
            syncFileEventRepository.record(events)
        }.onFailure {
            if (it is CancellationException) throw it
            diagnosticLogger.e(TAG, "Could not record ${events.size} file event(s)", it)
        }
    }

    private suspend fun executeDirectoryAction(action: SyncAction, ctx: TransferContext): Boolean = when (action) {
        is SyncAction.CreateLocalDirectory -> localFileIo.ensureDirectory(ctx.localRootUri, action.relativePath) != null
        is SyncAction.CreateRemoteDirectory ->
            ctx.client.createDirectory(RemotePaths.join(ctx.remoteRootPath, action.relativePath)).isSuccess
        is SyncAction.RememberDirectory -> {
            saveBaseline(ctx.folderPairId, action.relativePath, sizeBytes = 0L, mtime = 0L, isDirectory = true)
            true
        }
        is SyncAction.DropBaseline -> {
            syncFileStateRepository.deleteForPath(ctx.folderPairId, action.relativePath)
            true
        }
        is SyncAction.DeleteLocalDirectory -> {
            if (!localFileIo.isEmptyDirectory(ctx.localRootUri, action.relativePath)) {
                true
            } else if (localFileIo.delete(ctx.localRootUri, action.relativePath)) {
                syncFileStateRepository.deleteForPath(ctx.folderPairId, action.relativePath)
                true
            } else {
                false
            }
        }
        is SyncAction.DeleteRemoteDirectory -> {
            val remotePath = RemotePaths.join(ctx.remoteRootPath, action.remoteRelativePath)
            val children = ctx.client.list(remotePath).getOrNull()
            if (children == null) {
                false
            } else if (children.isNotEmpty()) {
                true
            } else {
                val result = ctx.client.delete(remotePath)
                val ok = result.isSuccess || result.exceptionOrNull() is WebDavException.NotFound
                if (ok) syncFileStateRepository.deleteForPath(ctx.folderPairId, action.relativePath)
                ok
            }
        }
        else -> true
    }

    private suspend fun executeFileActionWithRetry(action: SyncAction, ctx: TransferContext): ActionResult {
        if (shouldAbortAtCheckpoint()) return ActionResult.Skipped

        var lastResult: ActionResult = ActionResult.Failed("Not attempted")
        val maxAttempts = ctx.retryAttempts.coerceAtLeast(1)
        for (attempt in 1..maxAttempts) {
            if (shouldAbortAtCheckpoint()) return ActionResult.Skipped

            lastResult = runCatching { executeFileAction(action, ctx) }.getOrElse {
                // Cancellation (e.g. this sync got superseded) must propagate, not be treated as a
                // retryable failure — retrying after cancellation re-downloaded/re-uploaded files
                // that had already completed, and re-created "conflicted copy" duplicates.
                if (it is CancellationException) throw it
                diagnosticLogger.e(TAG, "File action threw path=${action.relativePath} attempt=$attempt/$maxAttempts", it)
                ActionResult.Failed(FailureReasons.of(it))
            }
            if (syncControl.shouldStop()) return ActionResult.Skipped
            val failed = lastResult as? ActionResult.Failed
            if (failed == null || attempt == maxAttempts) {
                if (failed != null) {
                    diagnosticLogger.w(
                        TAG,
                        "File action failed path=${action.relativePath} after $attempt attempt(s): " +
                            failed.reason,
                    )
                }
                return lastResult
            }
            diagnosticLogger.w(TAG, "Retrying path=${action.relativePath} attempt=${attempt + 1}/$maxAttempts")
            delay(ctx.retryDelayMs)
        }
        return lastResult
    }

    private suspend fun executeFileAction(action: SyncAction, ctx: TransferContext): ActionResult = when (action) {
        is SyncAction.UploadFile -> uploadFile(action.relativePath, action.remoteRelativePath, ctx)
        is SyncAction.DownloadFile -> downloadFile(
            action.relativePath,
            action.remoteRelativePath,
            action.remoteSizeBytes,
            ctx,
            remoteEtag = action.remoteEtag,
            remoteMtime = action.remoteMtime,
        )
        is SyncAction.DeleteLocalFile -> deleteLocalFile(action.relativePath, ctx)
        is SyncAction.DeleteRemoteFile -> deleteRemoteFile(action.relativePath, action.remoteRelativePath, ctx)
        is SyncAction.Conflict -> resolveConflict(action, ctx)
        is SyncAction.RememberInSync -> rememberInSync(action, ctx)
        is SyncAction.MoveRemote -> moveRemote(action, ctx)
        is SyncAction.CreateLocalDirectory,
        is SyncAction.CreateRemoteDirectory,
        is SyncAction.DeleteLocalDirectory,
        is SyncAction.DeleteRemoteDirectory,
        is SyncAction.RememberDirectory,
        is SyncAction.DropBaseline,
        -> ActionResult.Skipped
    }

    /** [remoteRelativePath] is the server's actual name; it can differ from [relativePath] (the local-safe canonical path). */
    private suspend fun uploadFile(relativePath: String, remoteRelativePath: String, ctx: TransferContext): ActionResult {
        val local = localFileIo.statOrNull(ctx.localRootUri, relativePath)
        if (local == null) {
            diagnosticLogger.w(TAG, "Upload skipped — local file not found path=$relativePath")
            return ActionResult.Failed(FailureReasons.LOCAL_MISSING)
        }
        if (local.sizeBytes < 0L) {
            diagnosticLogger.w(TAG, "Skip upload of unreadable local file path=$relativePath")
            return ActionResult.Skipped
        }
        if (ctx.uploadSizeLimitBytes != null && local.sizeBytes > ctx.uploadSizeLimitBytes) {
            diagnosticLogger.i(TAG, "Skip upload (size limit) path=$relativePath size=${local.sizeBytes}")
            return ActionResult.Skipped
        }

        diagnosticLogger.i(
            TAG,
            "Upload start path=$relativePath remote=$remoteRelativePath size=${local.sizeBytes}",
        )
        Log.i(TAG, "Upload start path=$relativePath size=${local.sizeBytes}")
        // Probe stream is openable before starting HTTP.
        localFileIo.openInputStream(ctx.localRootUri, relativePath)?.close()
            ?: run {
                diagnosticLogger.w(TAG, "Upload failed — cannot open local stream path=$relativePath")
                return ActionResult.Failed(FailureReasons.LOCAL_UNREADABLE)
            }
        val remotePath = RemotePaths.join(ctx.remoteRootPath, remoteRelativePath)
        val fileName = relativePath.substringAfterLast('/')
        // Re-open SAF stream on every writeTo (Digest retry); do not stage multi‑100MB to cache.
        val result = ctx.client.upload(
            remotePath = remotePath,
            contentType = MimeTypes.guess(fileName),
            contentLength = local.sizeBytes,
            openContent = {
                (
                    localFileIo.openInputStream(ctx.localRootUri, relativePath)
                        ?: throw IOException("Cannot re-open local stream path=$relativePath")
                    ).throttled(ctx.bandwidth)
            },
        )
        if (result.isFailure) {
            val error = result.exceptionOrNull()
            diagnosticLogger.w(TAG, "Upload failed path=$relativePath: ${error?.message}")
            Log.w(TAG, "Upload failed path=$relativePath: ${error?.message}")
            // A cancelled PUT must not delete a copy that actually landed.
            if (!syncControl.shouldStop()) {
                runCatching { deleteIncompleteRemoteAfterFailedUpload(remotePath, local.sizeBytes, ctx) }
                    .onFailure { if (it is CancellationException) throw it }
            }
            return ActionResult.Failed(error?.let(FailureReasons::of) ?: "Upload failed")
        }

        // Re-stat after upload: never treat a wiped/empty local file as a successful transfer.
        val after = localFileIo.statOrNull(ctx.localRootUri, relativePath)
        if (after == null || after.sizeBytes <= 0L) {
            diagnosticLogger.e(
                TAG,
                "Local file empty after upload path=$relativePath (was ${local.sizeBytes} bytes) — not updating baseline",
            )
            return ActionResult.Failed(FailureReasons.LOCAL_EMPTIED)
        }

        diagnosticLogger.i(TAG, "Uploaded path=$relativePath size=${after.sizeBytes}")
        val hash = if (result.getOrNull().isNullOrBlank() || after.lastModifiedEpochMillis == 0L) {
            localFileIo.openInputStream(ctx.localRootUri, relativePath)?.use { ContentHash.sha256(it) }
        } else {
            null
        }
        saveBaseline(
            ctx.folderPairId,
            relativePath,
            after.sizeBytes,
            after.lastModifiedEpochMillis,
            etag = result.getOrNull(),
            hash = hash,
        )
        return ActionResult.Uploaded
    }

    /** [remoteRelativePath] is the server's actual name; it can differ from [relativePath] (the local-safe canonical path). */
    private suspend fun downloadFile(
        relativePath: String,
        remoteRelativePath: String,
        remoteSizeBytes: Long,
        ctx: TransferContext,
        remoteEtag: String? = null,
        remoteMtime: Long? = null,
    ): ActionResult {
        val limit = ctx.downloadSizeLimitBytes
        // Enforce limit before streaming so oversized files never count as downloads and never
        // touch local storage (partial write + delete was easy to misread as a "Download").
        if (limit != null && remoteSizeBytes > 0L && remoteSizeBytes > limit) {
            diagnosticLogger.i(
                TAG,
                "Skip download (size limit) path=$relativePath size=$remoteSizeBytes limit=$limit",
            )
            return ActionResult.Skipped
        }

        val remotePath = RemotePaths.join(ctx.remoteRootPath, remoteRelativePath)
        // Bytes land in a hidden sibling and replace the file only once complete: writing in
        // place truncated the device copy first, so a failed transfer left a cut-off file.
        val partialPath = PartialDownloads.pathFor(relativePath, remoteEtag)
        val ifRange = HttpContentRange.ifRangeFor(remoteEtag)
        val resumeFrom = resumeOffset(partialPath, ifRange, remoteSizeBytes, ctx)
        diagnosticLogger.i(
            TAG,
            "Download start path=$relativePath remote=$remoteRelativePath size=$remoteSizeBytes resumeFrom=$resumeFrom",
        )
        val fetched = try {
            fetchToPartial(remotePath, partialPath, resumeFrom, ifRange, limit, ctx)
        } catch (e: CancellationException) {
            // With a strong ETag the next pass continues these bytes; without one they are useless.
            if (ifRange == null) runCatching { localFileIo.delete(ctx.localRootUri, partialPath) }
            throw e
        }
        val done = when (fetched) {
            Fetch.LimitExceeded -> {
                localFileIo.delete(ctx.localRootUri, partialPath)
                diagnosticLogger.i(TAG, "Skip download (size limit while streaming) path=$relativePath limit=$limit")
                return ActionResult.Skipped
            }
            is Fetch.Failed -> {
                val keep = fetched.keepPartial && ifRange != null
                if (!keep) localFileIo.delete(ctx.localRootUri, partialPath)
                diagnosticLogger.w(TAG, "Download failed path=$relativePath: ${fetched.reason} keptPartial=$keep")
                return ActionResult.Failed(fetched.reason)
            }
            is Fetch.Done -> fetched
        }

        // An appended file is checked on disk: the bytes before this attempt are not counted.
        val onDisk = if (done.appended) {
            localFileIo.statOrNull(ctx.localRootUri, partialPath)?.sizeBytes
        } else {
            done.sizeBytes
        }
        // The response's own length wins; a chunked reply without one is held to the PROPFIND size.
        val expected = done.expectedBytes ?: remoteSizeBytes.takeIf { it > 0L }
        if (onDisk == null || (expected != null && onDisk != expected)) {
            localFileIo.delete(ctx.localRootUri, partialPath)
            diagnosticLogger.w(TAG, "Download size mismatch path=$relativePath got=$onDisk expected=$expected")
            return ActionResult.Failed(FailureReasons.SIZE_MISMATCH)
        }
        if (!localFileIo.replace(ctx.localRootUri, partialPath, relativePath)) {
            localFileIo.delete(ctx.localRootUri, partialPath)
            diagnosticLogger.w(TAG, "Could not move the finished download into place path=$relativePath")
            return ActionResult.Failed(FailureReasons.LOCAL_WRITE)
        }

        val stat = localFileIo.statOrNull(ctx.localRootUri, relativePath)
            ?: return ActionResult.Failed(FailureReasons.LOCAL_WRITE)
        diagnosticLogger.i(
            TAG,
            "Downloaded path=$relativePath size=${stat.sizeBytes} resumedFrom=${if (done.appended) resumeFrom else 0L}",
        )
        val hash = if (remoteEtag.isNullOrBlank() || stat.lastModifiedEpochMillis == 0L) {
            localFileIo.openInputStream(ctx.localRootUri, relativePath)?.use { ContentHash.sha256(it) }
        } else {
            null
        }
        saveBaseline(
            ctx.folderPairId,
            relativePath,
            stat.sizeBytes,
            stat.lastModifiedEpochMillis,
            etag = remoteEtag,
            hash = hash,
            remoteMtime = remoteMtime,
        )
        return ActionResult.Downloaded
    }

    /**
     * Where to continue a partial download: its size, when a strong ETag guards the range and
     * the partial is shorter than the file. Anything else at that path is removed.
     */
    private fun resumeOffset(partialPath: String, ifRange: String?, remoteSizeBytes: Long, ctx: TransferContext): Long {
        val partial = localFileIo.statOrNull(ctx.localRootUri, partialPath) ?: return 0L
        if (partial.isDirectory) return 0L
        if (ifRange != null && partial.sizeBytes in 1 until remoteSizeBytes) return partial.sizeBytes
        localFileIo.delete(ctx.localRootUri, partialPath)
        return 0L
    }

    /** Streams [remotePath] into [partialPath], appending when the server honours the range. */
    private suspend fun fetchToPartial(
        remotePath: String,
        partialPath: String,
        resumeFrom: Long,
        ifRange: String?,
        limit: Long?,
        ctx: TransferContext,
    ): Fetch {
        val result = ctx.client.download(remotePath, resumeFrom, ifRange) { response ->
            // A 200 instead of a 206 (range ignored, or the file changed) starts the file over.
            val append = resumeFrom > 0L && response.startOffset == resumeFrom
            if (response.startOffset != 0L && !append) {
                throw UnusableRangeResponse("Server resumed at ${response.startOffset}, expected $resumeFrom")
            }
            if (append && response.etag != null && response.etag.trim() != ifRange) {
                throw UnusableRangeResponse("ETag changed while resuming")
            }
            val output = try {
                localFileIo.openOutputStream(ctx.localRootUri, partialPath, append)
            } catch (e: Exception) {
                throw LocalWriteException(e)
            } ?: throw LocalWriteException(null)
            val copied = try {
                copyBody(response.body.throttled(ctx.bandwidth), output, limit?.minus(response.startOffset))
            } catch (e: Throwable) {
                runCatching { output.close() }
                throw e
            }
            try {
                output.close()
            } catch (e: IOException) {
                throw LocalWriteException(e)
            }
            if (copied < 0L) Fetch.LimitExceeded else Fetch.Done(response.startOffset + copied, append, response.totalBytes)
        }
        return result.getOrElse { error ->
            val chain = generateSequence(error) { it.cause }
            // Only a dropped connection leaves a partial that the next attempt can continue.
            val interrupted = (error is WebDavException.NetworkError || error is WebDavException.Timeout) &&
                chain.none { it is LocalWriteException || it is UnusableRangeResponse }
            Fetch.Failed(FailureReasons.of(error), keepPartial = interrupted)
        }
    }

    /**
     * Copies [input] to [output] and returns the byte count, or -1 once more than [limitBytes]
     * arrived. A failed write is a [LocalWriteException], so it is not reported as a network error.
     */
    private fun copyBody(input: InputStream, output: OutputStream, limitBytes: Long?): Long {
        val buffer = ByteArray(DEFAULT_COPY_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) return total
            total += read
            if (limitBytes != null && total > limitBytes) return -1L
            try {
                output.write(buffer, 0, read)
            } catch (e: IOException) {
                throw LocalWriteException(e)
            }
        }
    }

    private suspend fun deleteLocalFile(relativePath: String, ctx: TransferContext): ActionResult {
        val deleted = localFileIo.delete(ctx.localRootUri, relativePath)
        if (!deleted && localFileIo.statOrNull(ctx.localRootUri, relativePath) != null) {
            diagnosticLogger.w(TAG, "Local delete failed path=$relativePath")
            return ActionResult.Failed(FailureReasons.LOCAL_DELETE)
        }
        syncFileStateRepository.deleteForPath(ctx.folderPairId, relativePath)
        return ActionResult.DeletedLocal
    }

    private suspend fun deleteRemoteFile(relativePath: String, remoteRelativePath: String, ctx: TransferContext): ActionResult {
        val remotePath = RemotePaths.join(ctx.remoteRootPath, remoteRelativePath)
        val result = ctx.client.delete(remotePath)
        // A 404 here just means it's already gone remotely — treat as success either way.
        val error = result.exceptionOrNull()
        if (error != null && error !is WebDavException.NotFound) return ActionResult.Failed(FailureReasons.of(error))
        syncFileStateRepository.deleteForPath(ctx.folderPairId, relativePath)
        return ActionResult.DeletedRemote
    }

    private suspend fun resolveConflict(action: SyncAction.Conflict, ctx: TransferContext): ActionResult {
        val relativePath = action.relativePath
        // Never nest: if we somehow still get a Conflict on an existing conflicted-copy path,
        // reconcile by size instead of minting "… (conflicted copy) (conflicted copy)…".
        if (isConflictedCopyPath(relativePath)) {
            diagnosticLogger.w(TAG, "Skip nested conflict path=$relativePath — repairing by size")
            val local = localFileIo.statOrNull(ctx.localRootUri, relativePath)
            return if (local != null) {
                uploadFile(relativePath, action.remoteRelativePath, ctx)
            } else {
                downloadFile(relativePath, action.remoteRelativePath, remoteSizeBytes = 0L, ctx)
            }
        }

        val losingSide = if (action.winningSide == SyncAction.Side.LOCAL) SyncAction.Side.REMOTE else SyncAction.Side.LOCAL
        val conflictCopyPath = conflictResolver.conflictedCopyPath(relativePath, losingSide)

        val preserved = when (losingSide) {
            // Remote wins → local's current content is the loser, back it up as a local copy first.
            SyncAction.Side.LOCAL -> preserveLocal(relativePath, conflictCopyPath, ctx)
            // Local wins → remote's current content is the loser, download it aside as a local copy first.
            SyncAction.Side.REMOTE -> preserveRemoteWithinLimit(action, conflictCopyPath, ctx)
        }
        if (!preserved) {
            diagnosticLogger.w(TAG, "Conflict preserve failed path=$relativePath")
            return ActionResult.Failed(FailureReasons.CONFLICT_PRESERVE)
        }

        val applied = when (action.winningSide) {
            SyncAction.Side.LOCAL -> uploadFile(relativePath, action.remoteRelativePath, ctx)
            SyncAction.Side.REMOTE -> downloadFile(
                relativePath,
                action.remoteRelativePath,
                remoteSizeBytes = action.remoteSizeBytes,
                ctx,
                remoteEtag = action.remoteEtag,
                remoteMtime = action.remoteMtime,
            )
        }
        if (applied is ActionResult.Failed) {
            return applied
        }

        // Upload the preserved copy in the same pass so the next follow-up does not treat it as a
        // brand-new local file that races with a partial remote PUT after a timeout.
        val copyUpload = uploadFile(conflictCopyPath, conflictCopyPath, ctx)
        if (copyUpload is ActionResult.Failed || copyUpload is ActionResult.Skipped) {
            diagnosticLogger.w(
                TAG,
                "Conflict copy not uploaded yet path=$conflictCopyPath result=$copyUpload — will retry next pass",
            )
        }

        diagnosticLogger.i(TAG, "Conflict resolved path=$relativePath winner=${action.winningSide} copy=$conflictCopyPath")
        return ActionResult.ConflictResolved(action.winningSide, conflictCopyPath)
    }

    /** Copies the losing device file aside; a half-written copy is removed. */
    private fun preserveLocal(relativePath: String, conflictCopyPath: String, ctx: TransferContext): Boolean {
        val input = localFileIo.openInputStream(ctx.localRootUri, relativePath) ?: return false
        val copied = input.use { from ->
            try {
                localFileIo.openOutputStream(ctx.localRootUri, conflictCopyPath)?.use { to -> from.copyTo(to) } != null
            } catch (e: IOException) {
                diagnosticLogger.w(TAG, "Conflict copy write failed path=$conflictCopyPath: ${e.message}")
                false
            }
        }
        if (!copied) runCatching { localFileIo.delete(ctx.localRootUri, conflictCopyPath) }
        return copied
    }

    private suspend fun saveBaseline(
        folderPairId: Long,
        relativePath: String,
        sizeBytes: Long,
        mtime: Long,
        etag: String? = null,
        hash: String? = null,
        isDirectory: Boolean = false,
        remoteMtime: Long? = null,
    ) {
        syncFileStateRepository.upsert(
            SyncFileStateEntity(
                folderPairId = folderPairId,
                relativePath = relativePath,
                lastSyncedMtime = mtime,
                lastSyncedSize = sizeBytes,
                lastSyncedHash = hash,
                lastSyncedEtag = etag,
                isDirectory = isDirectory,
                lastSyncedRemoteMtime = remoteMtime,
            ),
        )
    }

    private suspend fun rememberInSync(action: SyncAction.RememberInSync, ctx: TransferContext): ActionResult {
        val hash = if (action.remoteEtag.isNullOrBlank() || action.lastModifiedEpochMillis == 0L) {
            localFileIo.openInputStream(ctx.localRootUri, action.relativePath)?.use { ContentHash.sha256(it) }
        } else {
            null
        }
        saveBaseline(
            ctx.folderPairId,
            action.relativePath,
            action.sizeBytes,
            action.lastModifiedEpochMillis,
            etag = action.remoteEtag,
            hash = hash,
            remoteMtime = action.remoteMtime,
        )
        return ActionResult.Remembered
    }

    private suspend fun moveRemote(action: SyncAction.MoveRemote, ctx: TransferContext): ActionResult {
        val from = RemotePaths.join(ctx.remoteRootPath, action.remoteFromRelativePath)
        val to = RemotePaths.join(ctx.remoteRootPath, action.remoteToRelativePath)
        val moved = ctx.client.move(from, to)
        if (moved.isSuccess) {
            val local = localFileIo.statOrNull(ctx.localRootUri, action.relativePath)
            if (local != null) {
                saveBaseline(ctx.folderPairId, action.relativePath, local.sizeBytes, local.lastModifiedEpochMillis)
            }
            syncFileStateRepository.deleteForPath(ctx.folderPairId, action.fromRelativePath)
            diagnosticLogger.i(TAG, "Moved remote ${action.fromRelativePath} -> ${action.relativePath}")
            return ActionResult.Uploaded
        }
        diagnosticLogger.w(TAG, "MOVE failed ${action.fromRelativePath}: ${moved.exceptionOrNull()?.message}")
        val uploaded = uploadFile(action.relativePath, action.remoteToRelativePath, ctx)
        if (uploaded != ActionResult.Uploaded) return uploaded
        val deleted = deleteRemoteFile(action.fromRelativePath, action.remoteFromRelativePath, ctx)
        if (deleted is ActionResult.Failed) {
            diagnosticLogger.w(TAG, "Rename uploaded new path but old remote remains ${action.fromRelativePath}")
        }
        return ActionResult.Uploaded
    }

    /** Downloads the losing remote side under the same size limit as a normal download. */
    private suspend fun preserveRemoteWithinLimit(
        action: SyncAction.Conflict,
        conflictCopyPath: String,
        ctx: TransferContext,
    ): Boolean {
        val limit = ctx.downloadSizeLimitBytes
        if (limit != null && action.remoteSizeBytes > 0L && action.remoteSizeBytes > limit) {
            diagnosticLogger.i(TAG, "Skip conflict preserve (size limit) path=${action.relativePath}")
            return false
        }
        val remotePath = RemotePaths.join(ctx.remoteRootPath, action.remoteRelativePath)
        val copied = try {
            ctx.client.download(remotePath) { response ->
                val output = try {
                    localFileIo.openOutputStream(ctx.localRootUri, conflictCopyPath)
                } catch (e: Exception) {
                    throw LocalWriteException(e)
                } ?: throw LocalWriteException(null)
                output.use { copyBody(response.body.throttled(ctx.bandwidth), it, limit) }
            }
        } catch (e: CancellationException) {
            runCatching { localFileIo.delete(ctx.localRootUri, conflictCopyPath) }
            throw e
        }
        if (copied.getOrNull()?.let { it >= 0L } != true) {
            diagnosticLogger.w(TAG, "Conflict preserve download failed path=${action.relativePath}: ${copied.exceptionOrNull()?.message}")
            runCatching { localFileIo.delete(ctx.localRootUri, conflictCopyPath) }
            return false
        }
        return true
    }

    private fun localSizes(actions: List<SyncAction>, ctx: TransferContext): Map<String, Long> {
        val sizes = mutableMapOf<String, Long>()
        for (action in actions) {
            when (action) {
                is SyncAction.UploadFile -> {
                    val size = localFileIo.statOrNull(ctx.localRootUri, action.relativePath)?.sizeBytes
                    if (size != null) sizes[action.relativePath] = size
                }
                is SyncAction.DeleteLocalFile -> if (action.sizeBytes >= 0) sizes[action.relativePath] = action.sizeBytes
                else -> Unit
            }
        }
        return sizes
    }

    /**
     * A remote delete is only planned when the server copy still matches the baseline, so the new
     * local file is a rename of it when it matches that baseline: same mtime (a rename keeps it),
     * or the same content hash when one was recorded.
     */
    private suspend fun renameCheck(
        actions: List<SyncAction>,
        ctx: TransferContext,
    ): (String, String) -> Boolean {
        val hasCandidates = actions.any { it is SyncAction.UploadFile } && actions.any { it is SyncAction.DeleteRemoteFile }
        if (!hasCandidates) return { _, _ -> false }
        val baseline = syncFileStateRepository.getForFolderPair(ctx.folderPairId).associateBy { it.relativePath }
        return { uploadPath, deletedPath -> isRenameOf(uploadPath, baseline[deletedPath], ctx) }
    }

    private fun isRenameOf(uploadPath: String, previous: SyncFileStateEntity?, ctx: TransferContext): Boolean {
        if (previous == null || previous.isDirectory) return false
        val local = localFileIo.statOrNull(ctx.localRootUri, uploadPath) ?: return false
        if (local.sizeBytes != previous.lastSyncedSize) return false
        val localMtime = local.lastModifiedEpochMillis
        if (localMtime > 0L && previous.lastSyncedMtime > 0L &&
            kotlin.math.abs(localMtime - previous.lastSyncedMtime) <= RENAME_MTIME_TOLERANCE_MS
        ) {
            return true
        }
        val hash = previous.lastSyncedHash ?: return false
        return localFileIo.openInputStream(ctx.localRootUri, uploadPath)?.use { ContentHash.sha256(it) } == hash
    }

    private fun remoteSizes(actions: List<SyncAction>): Map<String, Long> {
        val sizes = mutableMapOf<String, Long>()
        for (action in actions) {
            when (action) {
                is SyncAction.DownloadFile -> sizes[action.relativePath] = action.remoteSizeBytes
                is SyncAction.DeleteRemoteFile -> if (action.sizeBytes >= 0) sizes[action.relativePath] = action.sizeBytes
                else -> Unit
            }
        }
        return sizes
    }

    private fun ActionResult.isTransferSuccess(): Boolean = when (this) {
        ActionResult.Uploaded, ActionResult.Downloaded -> true
        is ActionResult.ConflictResolved -> true
        else -> false
    }

    /** Pause/cancel checkpoint: await resume, then true if the worker should stop. */
    private suspend fun shouldAbortAtCheckpoint(): Boolean {
        if (syncControl.shouldStop()) return true
        syncControl.awaitWhilePaused()
        return syncControl.shouldStop()
    }

    private fun recordLiveProgress(result: ActionResult) {
        when (result) {
            ActionResult.Uploaded -> syncProgress.recordUploaded()
            ActionResult.Downloaded -> syncProgress.recordDownloaded()
            ActionResult.DeletedLocal -> syncProgress.recordDeletedDevice()
            ActionResult.DeletedRemote -> syncProgress.recordDeletedCloud()
            is ActionResult.ConflictResolved -> {
                if (result.winningSide == SyncAction.Side.LOCAL) {
                    syncProgress.recordUploaded()
                } else {
                    syncProgress.recordDownloaded()
                }
            }
            ActionResult.Skipped, ActionResult.Remembered, is ActionResult.Failed -> Unit
        }
    }

    /**
     * After a failed PUT, drop a truncated remote object so the next pass uploads cleanly.
     * Only deletes when the remote size is strictly less than the local source size.
     */
    private suspend fun deleteIncompleteRemoteAfterFailedUpload(
        remotePath: String,
        localSizeBytes: Long,
        ctx: TransferContext,
    ) {
        val parent = remotePath.substringBeforeLast('/', missingDelimiterValue = "")
        val name = remotePath.substringAfterLast('/')
        val listing = ctx.client.list(if (parent.isEmpty()) "/" else parent).getOrNull() ?: return
        val remote = listing.firstOrNull { resource ->
            !resource.isDirectory && resource.path.trimEnd('/').substringAfterLast('/') == name
        } ?: return
        val remoteSize = remote.sizeBytes
        if (remoteSize in 1 until localSizeBytes) {
            diagnosticLogger.w(
                TAG,
                "Removing incomplete remote after failed upload path=$remotePath remoteSize=$remoteSize localSize=$localSizeBytes",
            )
            ctx.client.delete(remotePath)
        }
    }

    /**
     * Heavy multi-file uploads (e.g. ~375MB / 12 files) with parallel=4 used to hang: concurrent
     * SAF multi-stream reads + full-body temp staging exhausted memory/IO with no further logs.
     * Use serial concurrency when the batch is upload-heavy.
     */
    private fun effectiveFileParallelism(fileActions: List<SyncAction>, ctx: TransferContext): Int {
        val configured = ctx.maxParallelTransfers.coerceAtLeast(1)
        var uploadCount = 0
        var totalUploadBytes = 0L
        var maxUploadBytes = 0L
        for (action in fileActions) {
            when (action) {
                is SyncAction.UploadFile -> {
                    val size = localFileIo.statOrNull(ctx.localRootUri, action.relativePath)?.sizeBytes ?: 0L
                    uploadCount++
                    totalUploadBytes += size
                    if (size > maxUploadBytes) maxUploadBytes = size
                }
                is SyncAction.Conflict -> if (action.winningSide == SyncAction.Side.LOCAL) {
                    val size = localFileIo.statOrNull(ctx.localRootUri, action.relativePath)?.sizeBytes ?: 0L
                    uploadCount++
                    totalUploadBytes += size
                    if (size > maxUploadBytes) maxUploadBytes = size
                }
                else -> Unit
            }
        }
        if (uploadCount == 0) return configured
        if (maxUploadBytes >= LARGE_FILE_BYTES || totalUploadBytes >= HEAVY_BATCH_BYTES || uploadCount >= 4) {
            diagnosticLogger.i(
                TAG,
                "Throttling upload concurrency to 1 (uploads=$uploadCount totalBytes=$totalUploadBytes max=$maxUploadBytes)",
            )
            return 1
        }
        return configured
    }

    private companion object {
        const val TAG = "TransferExecutor"
        const val DEFAULT_COPY_BUFFER_SIZE = 8192
        const val LARGE_FILE_BYTES = 2L * 1024 * 1024 // 2 MiB
        const val HEAVY_BATCH_BYTES = 32L * 1024 * 1024 // 32 MiB total
        /** Same tolerance as change detection in SyncMethodStrategy. */
        const val RENAME_MTIME_TOLERANCE_MS = 2000L
    }
}
