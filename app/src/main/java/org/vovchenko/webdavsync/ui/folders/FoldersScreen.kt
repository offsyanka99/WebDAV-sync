package org.vovchenko.webdavsync.ui.folders

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AddToHomeScreen
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import org.vovchenko.webdavsync.data.local.FolderPairEntity
import org.vovchenko.webdavsync.data.local.PreviewChange
import org.vovchenko.webdavsync.data.local.SyncFileEventEntity
import org.vovchenko.webdavsync.data.local.SyncPreviewEntity
import org.vovchenko.webdavsync.domain.sync.SyncStatusDisplay
import org.vovchenko.webdavsync.push.PushStatus
import org.vovchenko.webdavsync.shortcut.FolderShortcuts
import org.vovchenko.webdavsync.ui.components.Formatters
import org.vovchenko.webdavsync.ui.components.LabeledRow
import org.vovchenko.webdavsync.ui.theme.StatusError
import org.vovchenko.webdavsync.ui.theme.StatusOk
import org.vovchenko.webdavsync.ui.theme.StatusWarn
import org.vovchenko.webdavsync.ui.components.SectionCard
import org.vovchenko.webdavsync.ui.components.ToggleRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoldersScreen(
    modifier: Modifier = Modifier,
    onAddFolderClick: () -> Unit = {},
    onEditFolderClick: (Long) -> Unit = {},
    onManageAccountsClick: () -> Unit = {},
    viewModel: FoldersViewModel = hiltViewModel(),
) {
    val rows by viewModel.rows.collectAsState()
    var pendingDelete by remember { mutableStateOf<FolderPairEntity?>(null) }
    var reviewPairId by remember { mutableStateOf<Long?>(null) }
    var failuresPairId by remember { mutableStateOf<Long?>(null) }
    var conflictsPairId by remember { mutableStateOf<Long?>(null) }
    val context = LocalContext.current

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Folders") },
                actions = {
                    IconButton(onClick = onManageAccountsClick) {
                        Icon(imageVector = Icons.Filled.ManageAccounts, contentDescription = "Manage accounts")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAddFolderClick) {
                Icon(imageVector = Icons.Filled.Add, contentDescription = "Add folder pair")
            }
        },
    ) { innerPadding ->
        if (rows.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "No folder pairs configured yet")
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(rows, key = { it.folderPair.id }) { row ->
                    val pair = row.folderPair
                    SectionCard(title = pair.name) {
                        LabeledRow(label = "Account", value = row.accountName)
                        LabeledRow(label = "Remote", value = pair.remoteFolderPath)
                        LabeledRow(label = "Sync method", value = pair.syncMethod.name)
                        val resolved = SyncStatusDisplay.resolve(pair.lastSyncStatus, syncing = false)
                        Text(
                            text = "Status: ${resolved.text}",
                            color = folderStatusColor(resolved.colorRole),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        row.push?.let { push ->
                            Text(
                                text = push.text,
                                color = pushToneColor(push.tone),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        if (row.preview != null) {
                            Text(
                                text = TEXT_REVIEW_NEEDED,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Button(
                                onClick = { reviewPairId = pair.id },
                                modifier = Modifier.padding(top = 4.dp),
                            ) { Text("Review first sync") }
                        }
                        row.failures.firstOrNull()?.let { latest ->
                            Text(
                                text = "Last error: ${latest.relativePath} \u2014 ${latest.detail ?: "Failed"}",
                                color = StatusError,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (row.failures.size > 1 || row.conflicts.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (row.failures.size > 1) {
                                    TextButton(onClick = { failuresPairId = pair.id }) {
                                        Text("Failed files (${row.failures.size})")
                                    }
                                }
                                if (row.conflicts.isNotEmpty()) {
                                    TextButton(onClick = { conflictsPairId = pair.id }) {
                                        Text("Conflicts (${row.conflicts.size})")
                                    }
                                }
                            }
                        }
                        ToggleRow(
                            label = "Enabled",
                            checked = pair.enabled,
                            onCheckedChange = { viewModel.setEnabled(pair, it) },
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            IconButton(onClick = {
                                if (!FolderShortcuts.requestPin(context, pair.id, pair.name)) {
                                    Toast.makeText(context, TEXT_NO_PIN, Toast.LENGTH_LONG).show()
                                }
                            }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.AddToHomeScreen,
                                    contentDescription = "Add sync shortcut to home screen",
                                )
                            }
                            IconButton(onClick = { onEditFolderClick(pair.id) }) {
                                Icon(imageVector = Icons.Filled.Edit, contentDescription = "Edit folder pair")
                            }
                            IconButton(onClick = { pendingDelete = pair }) {
                                Icon(imageVector = Icons.Filled.Delete, contentDescription = "Delete folder pair")
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDelete?.let { pair ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete folder pair?") },
            text = { Text("Delete \"${pair.name}\"? This only removes the sync configuration — no files on device or in the cloud are deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(pair)
                    pendingDelete = null
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }

    reviewPairId?.let { id ->
        val row = rows.firstOrNull { it.folderPair.id == id }
        val preview = row?.preview
        if (preview == null) {
            SideEffect { reviewPairId = null }
        } else {
            FirstSyncReviewDialog(
                pairName = row.folderPair.name,
                preview = preview,
                onConfirm = {
                    viewModel.confirmFirstSync(id)
                    reviewPairId = null
                },
                onDismiss = { reviewPairId = null },
            )
        }
    }

    failuresPairId?.let { id ->
        val failures = rows.firstOrNull { it.folderPair.id == id }?.failures.orEmpty()
        if (failures.isEmpty()) {
            SideEffect { failuresPairId = null }
        } else {
            FileEventsDialog(
                title = "Failed in the last sync",
                events = failures,
                onDismiss = { failuresPairId = null },
            )
        }
    }

    conflictsPairId?.let { id ->
        val row = rows.firstOrNull { it.folderPair.id == id }
        if (row == null || row.conflicts.isEmpty()) {
            SideEffect { conflictsPairId = null }
        } else {
            FileEventsDialog(
                title = "Conflicts",
                intro = TEXT_CONFLICTS_INTRO,
                events = row.conflicts,
                onDismiss = { conflictsPairId = null },
                extraButtons = {
                    TextButton(onClick = {
                        viewModel.clearConflicts(id)
                        conflictsPairId = null
                    }) { Text("Clear list") }
                    TextButton(onClick = {
                        if (!openFolder(context, row.folderPair.localFolderUri)) {
                            Toast.makeText(context, TEXT_NO_FOLDER_APP, Toast.LENGTH_LONG).show()
                        }
                    }) { Text("Open folder") }
                },
            )
        }
    }
}

@Composable
private fun FirstSyncReviewDialog(
    pairName: String,
    preview: SyncPreviewEntity,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val samples = preview.samplePaths.mapNotNull(PreviewChange::decode)
    val total = preview.uploads + preview.downloads + preview.deviceDeletes + preview.cloudDeletes + preview.conflicts
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Review first sync") },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = DIALOG_LIST_MAX_HEIGHT),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item {
                    Text(
                        "The first sync of \u201c$pairName\u201d will make these changes. " +
                            "If the folders or the sync method are wrong, edit the pair instead.",
                    )
                }
                if (preview.deviceDeletes > 0) {
                    item { Text("Delete on device: ${countText(preview.deviceDeletes)}", color = StatusError) }
                }
                if (preview.cloudDeletes > 0) {
                    item { Text("Delete on server: ${countText(preview.cloudDeletes)}", color = StatusError) }
                }
                if (preview.uploads > 0) {
                    item { Text("Upload: ${countText(preview.uploads)}, ${Formatters.bytes(preview.uploadBytes)}") }
                }
                if (preview.downloads > 0) {
                    item { Text("Download: ${countText(preview.downloads)}, ${Formatters.bytes(preview.downloadBytes)}") }
                }
                if (preview.conflicts > 0) {
                    item { Text("Conflicts: ${countText(preview.conflicts)} (both versions are kept)") }
                }
                item {
                    Text(
                        "Planned changes",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                items(samples) { (change, path) ->
                    Text(
                        text = "${change.label()}: $path",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (change.deletes()) StatusError else Color.Unspecified,
                    )
                }
                if (total > samples.size) {
                    item {
                        Text(
                            "and ${total - samples.size} more",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Start sync") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}

@Composable
private fun FileEventsDialog(
    title: String,
    events: List<SyncFileEventEntity>,
    onDismiss: () -> Unit,
    intro: String? = null,
    extraButtons: @Composable (() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = DIALOG_LIST_MAX_HEIGHT),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                intro?.let { item { Text(it) } }
                items(events, key = { it.id }) { event ->
                    Column {
                        Text(event.relativePath, style = MaterialTheme.typography.bodyMedium)
                        event.detail?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            Formatters.timestamp(event.timestamp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = extraButtons?.let { buttons -> { Row { buttons() } } },
    )
}

/** Opens the pair's device folder in a file manager. False when no app can show it. */
private fun openFolder(context: Context, treeUri: String): Boolean {
    val documentUri = try {
        val tree = Uri.parse(treeUri)
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    } catch (_: IllegalArgumentException) {
        return false
    }
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(documentUri, DocumentsContract.Document.MIME_TYPE_DIR)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

private fun countText(count: Int): String = if (count == 1) "1 item" else "$count items"

private fun PreviewChange.label(): String = when (this) {
    PreviewChange.UPLOAD -> "Upload"
    PreviewChange.DOWNLOAD -> "Download"
    PreviewChange.DELETE_DEVICE -> "Delete on device"
    PreviewChange.DELETE_CLOUD -> "Delete on server"
    PreviewChange.CONFLICT -> "Conflict"
}

private fun PreviewChange.deletes(): Boolean =
    this == PreviewChange.DELETE_DEVICE || this == PreviewChange.DELETE_CLOUD

private val DIALOG_LIST_MAX_HEIGHT = 420.dp
private const val TEXT_REVIEW_NEEDED = "The first sync would delete files. It waits until you review it."
private const val TEXT_CONFLICTS_INTRO =
    "These files changed on both the device and the server. Each entry says which version was kept."
private const val TEXT_NO_PIN = "Your home screen app does not support pinned shortcuts"
private const val TEXT_NO_FOLDER_APP = "No app on this device can open the folder"

private fun folderStatusColor(role: SyncStatusDisplay.ColorRole): Color = when (role) {
    SyncStatusDisplay.ColorRole.WARN -> StatusWarn
    SyncStatusDisplay.ColorRole.OK -> StatusOk
    SyncStatusDisplay.ColorRole.ERROR -> StatusError
    SyncStatusDisplay.ColorRole.NEUTRAL -> Color.Unspecified
}

private fun pushToneColor(tone: PushStatus.Tone): Color = when (tone) {
    PushStatus.Tone.OK -> StatusOk
    PushStatus.Tone.WARN -> StatusWarn
    PushStatus.Tone.ERROR -> StatusError
    PushStatus.Tone.NEUTRAL -> Color.Unspecified
}
