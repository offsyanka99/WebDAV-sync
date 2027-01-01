package org.vovchenko.webdavsync.shortcut

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import org.vovchenko.webdavsync.R

/** Home-screen shortcuts that sync one folder pair (item 13). */
object FolderShortcuts {
    const val ACTION_SYNC_PAIR = "org.vovchenko.webdavsync.action.SYNC_PAIR"
    const val EXTRA_FOLDER_PAIR_ID = "org.vovchenko.webdavsync.EXTRA_FOLDER_PAIR_ID"

    /** @return false when the launcher cannot pin shortcuts. */
    fun requestPin(context: Context, folderPairId: Long, name: String): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val intent = Intent(context, SyncShortcutActivity::class.java)
            .setAction(ACTION_SYNC_PAIR)
            .putExtra(EXTRA_FOLDER_PAIR_ID, folderPairId)
        val shortcut = ShortcutInfoCompat.Builder(context, shortcutId(folderPairId))
            .setShortLabel(name)
            .setLongLabel("Sync $name")
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
        return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }

    /** Greys out a pinned shortcut whose pair is gone. Pair ids are never reused. */
    fun disable(context: Context, folderPairId: Long) {
        ShortcutManagerCompat.disableShortcuts(context, listOf(shortcutId(folderPairId)), MESSAGE_DELETED)
    }

    private fun shortcutId(folderPairId: Long) = "sync_pair_$folderPairId"

    private const val MESSAGE_DELETED = "This folder pair was deleted"
}
