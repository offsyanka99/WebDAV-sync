package org.vovchenko.webdavsync.shortcut

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.vovchenko.webdavsync.data.repository.FolderPairRepository
import org.vovchenko.webdavsync.sync.worker.SyncScheduler
import javax.inject.Inject

/**
 * Target of a pinned "sync this folder" shortcut. Shows no UI.
 *
 * Not exported: launchers start pinned shortcuts as this app, so other apps cannot start a sync
 * through it. The sync follows the same Wi-Fi and charging rules as any manual sync.
 */
@AndroidEntryPoint
class SyncShortcutActivity : ComponentActivity() {

    @Inject lateinit var folderPairRepository: FolderPairRepository
    @Inject lateinit var syncScheduler: SyncScheduler
    @Inject lateinit var appScope: CoroutineScope

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getLongExtra(FolderShortcuts.EXTRA_FOLDER_PAIR_ID, -1L)
        if (intent.action == FolderShortcuts.ACTION_SYNC_PAIR && id > 0) {
            val appContext = applicationContext
            appScope.launch {
                val pair = folderPairRepository.observeById(id).first()
                val message = when {
                    pair == null -> {
                        FolderShortcuts.disable(appContext, id)
                        MESSAGE_MISSING
                    }
                    !pair.enabled -> "\u201c${pair.name}\u201d is turned off"
                    else -> {
                        syncScheduler.enqueueImmediateSync(id)
                        "Syncing \u201c${pair.name}\u201d"
                    }
                }
                withContext(Dispatchers.Main) {
                    Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
                }
            }
        }
        finish()
    }

    private companion object {
        const val MESSAGE_MISSING = "This folder pair was deleted"
    }
}
