package org.vovchenko.webdavsync.ui.settings

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.vovchenko.webdavsync.data.local.FolderPairEntity
import org.vovchenko.webdavsync.data.local.settings.AppSettings
import org.vovchenko.webdavsync.data.model.ConflictPolicy

/** Robolectric supplies a real org.json. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BackupSettingsJsonTest {

    @Test
    fun `instant download round-trips through backup JSON`() {
        val json = AppSettings(instantDownloadEnabled = true).toJson()
        assertTrue(json.getBoolean("instantDownloadEnabled"))
        assertTrue(JSONObject(json.toString()).toAppSettings(AppSettings()).instantDownloadEnabled)
    }

    @Test
    fun `missing key keeps the current value`() {
        val json = AppSettings().toJson().apply { remove("instantDownloadEnabled") }
        assertTrue(json.toAppSettings(AppSettings(instantDownloadEnabled = true)).instantDownloadEnabled)
        assertFalse(json.toAppSettings(AppSettings(instantDownloadEnabled = false)).instantDownloadEnabled)
    }

    @Test
    fun `backup JSON holds no push secrets`() {
        val text = AppSettings(instantDownloadEnabled = true).toJson().toString()
        listOf("endpoint", "auth", "secret", "registration", "topic").forEach { word ->
            assertFalse(word, text.contains(word, ignoreCase = true))
        }
    }

    @Test
    fun `speed limit round-trips through backup JSON`() {
        val json = JSONObject(AppSettings(transferSpeedLimitKBps = 2048).toJson().toString())
        assertEquals(2048, json.toAppSettings(AppSettings()).transferSpeedLimitKBps)
    }

    @Test
    fun `pair ignore list and conflict policy round-trip but the first-sync approval does not`() {
        val pair = FolderPairEntity(
            accountId = 7,
            name = "Docs",
            remoteFolderPath = "/docs",
            localFolderUri = "content://docs",
            ignoredFileNames = listOf("*.bak", "Thumbs.db"),
            conflictPolicy = ConflictPolicy.SERVER_WINS,
            firstSyncConfirmed = true,
        )
        val restored = JSONObject(pair.toJson("me", "https://dav.example").toString()).toFolderPairEntity(accountId = 3)
        assertEquals(listOf("*.bak", "Thumbs.db"), restored.ignoredFileNames)
        assertEquals(ConflictPolicy.SERVER_WINS, restored.conflictPolicy)
        assertEquals(3L, restored.accountId)
        assertFalse(restored.firstSyncConfirmed)
    }

    @Test
    fun `old backups get the new-pair defaults and bad values are cleaned`() {
        val old = FolderPairEntity(accountId = 1, name = "A", remoteFolderPath = "/a", localFolderUri = "content://a")
            .toJson(null, null)
            .apply {
                remove("ignoredFileNames")
                put("conflictPolicy", "EVERYONE_WINS")
            }
        val restored = old.toFolderPairEntity(accountId = 1)
        assertEquals(FolderPairEntity.DEFAULT_IGNORED_FILE_NAMES, restored.ignoredFileNames)
        assertEquals(ConflictPolicy.NEWER_WINS, restored.conflictPolicy)

        old.put("ignoredFileNames", JSONArray(listOf(" *.tmp ", "", "a/b", "*.TMP", "~\$*")))
        assertEquals(listOf("*.tmp", "~\$*"), old.toFolderPairEntity(accountId = 1).ignoredFileNames)
    }
}
