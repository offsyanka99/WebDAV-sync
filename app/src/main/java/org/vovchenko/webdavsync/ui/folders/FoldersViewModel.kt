package org.vovchenko.webdavsync.ui.folders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.vovchenko.webdavsync.data.local.FolderPairEntity
import org.vovchenko.webdavsync.data.local.SyncFileEventEntity
import org.vovchenko.webdavsync.data.local.SyncPreviewEntity
import org.vovchenko.webdavsync.data.model.SyncFileEventKind
import org.vovchenko.webdavsync.data.repository.FolderPairRepository
import org.vovchenko.webdavsync.data.repository.PushRepository
import org.vovchenko.webdavsync.data.repository.SettingsRepository
import org.vovchenko.webdavsync.data.repository.SyncFileEventRepository
import org.vovchenko.webdavsync.data.repository.SyncPreviewRepository
import org.vovchenko.webdavsync.data.repository.WebDavAccountRepository
import org.vovchenko.webdavsync.domain.sync.FolderPairEditor
import org.vovchenko.webdavsync.push.PushStatus
import org.vovchenko.webdavsync.sync.worker.SyncScheduler
import javax.inject.Inject

data class FolderPairRow(
    val folderPair: FolderPairEntity,
    val accountName: String,
    /** WebDAV-Push subscription status; null while the feature is off. */
    val push: PushStatus.Line? = null,
    /** First pass waiting for approval. */
    val preview: SyncPreviewEntity? = null,
    /** Files that failed in the last pass, newest first. */
    val failures: List<SyncFileEventEntity> = emptyList(),
    /** Conflicts since the user last cleared the list, newest first. */
    val conflicts: List<SyncFileEventEntity> = emptyList(),
)

@HiltViewModel
class FoldersViewModel @Inject constructor(
    private val folderPairRepository: FolderPairRepository,
    private val folderPairEditor: FolderPairEditor,
    private val syncPreviewRepository: SyncPreviewRepository,
    private val syncFileEventRepository: SyncFileEventRepository,
    private val syncScheduler: SyncScheduler,
    accountRepository: WebDavAccountRepository,
    settingsRepository: SettingsRepository,
    pushRepository: PushRepository,
) : ViewModel() {

    private val baseRows = combine(
        folderPairRepository.observeAll(),
        accountRepository.observeAll(),
        settingsRepository.settings,
        pushRepository.observeRegistrations(),
        pushRepository.observeEndpoints(),
    ) { pairs, accounts, settings, registrations, endpoints ->
        val namesById = accounts.associate { it.id to it.displayName }
        pairs.map { pair ->
            FolderPairRow(
                folderPair = pair,
                accountName = namesById[pair.accountId] ?: "Unknown account",
                push = PushStatus.lineFor(pair, settings, registrations, endpoints),
            )
        }
    }

    val rows: StateFlow<List<FolderPairRow>> = combine(
        baseRows,
        syncPreviewRepository.observeAll(),
        syncFileEventRepository.observeAll(),
    ) { rows, previews, events ->
        val previewByPair = previews.associateBy { it.folderPairId }
        val eventsByPair = events.groupBy { it.folderPairId }
        rows.map { row ->
            val id = row.folderPair.id
            val pairEvents = eventsByPair[id].orEmpty()
            row.copy(
                // A preview left over from before an approval must not show again.
                preview = previewByPair[id]?.takeIf { !row.folderPair.firstSyncConfirmed },
                failures = pairEvents.filter { it.kind == SyncFileEventKind.FAILED },
                conflicts = pairEvents.filter { it.kind == SyncFileEventKind.CONFLICT },
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setEnabled(folderPair: FolderPairEntity, enabled: Boolean) {
        // A targeted write: the card's row can be older than a sync result stored since.
        viewModelScope.launch { folderPairRepository.setEnabled(folderPair.id, enabled) }
    }

    /** Approves the held-back first pass and starts it. */
    fun confirmFirstSync(folderPairId: Long) {
        viewModelScope.launch {
            folderPairRepository.setFirstSyncConfirmed(folderPairId, true)
            syncPreviewRepository.delete(folderPairId)
            syncScheduler.enqueueImmediateSync(folderPairId)
        }
    }

    fun clearConflicts(folderPairId: Long) {
        viewModelScope.launch { syncFileEventRepository.clear(folderPairId, SyncFileEventKind.CONFLICT) }
    }

    /** Deletes the folder-pair config only (never touches local/remote files, see FoldersScreen's confirm dialog copy). */
    fun delete(folderPair: FolderPairEntity) {
        viewModelScope.launch { folderPairEditor.delete(folderPair) }
    }
}

