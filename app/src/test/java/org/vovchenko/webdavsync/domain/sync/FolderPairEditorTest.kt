package org.vovchenko.webdavsync.domain.sync

import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.vovchenko.webdavsync.data.local.AppDatabase
import org.vovchenko.webdavsync.data.local.FolderPairEntity
import org.vovchenko.webdavsync.data.local.SyncFileStateEntity
import org.vovchenko.webdavsync.data.local.SyncPreviewEntity
import org.vovchenko.webdavsync.data.local.WebDavAccountEntity
import org.vovchenko.webdavsync.data.local.saf.SafFolderAccess
import org.vovchenko.webdavsync.data.repository.FolderPairRepository
import org.vovchenko.webdavsync.data.repository.SyncFileStateRepository
import org.vovchenko.webdavsync.data.repository.SyncPreviewRepository

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class FolderPairEditorTest {

    private lateinit var db: AppDatabase
    private lateinit var editor: FolderPairEditor

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        editor = FolderPairEditor(
            FolderPairRepository(db.folderPairDao(), db),
            SyncFileStateRepository(db.syncFileStateDao()),
            SyncPreviewRepository(db.syncPreviewDao()),
            SafFolderAccess(ApplicationProvider.getApplicationContext()),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `changing the local folder clears the baseline`() = runTest {
        val accountId = db.webDavAccountDao().insert(
            WebDavAccountEntity(displayName = "Cloud", baseUrl = "https://example.com/dav"),
        )
        val pair = FolderPairEntity(
            accountId = accountId,
            name = "Photos",
            remoteFolderPath = "Photos",
            localFolderUri = "content://old",
        )
        val id = db.folderPairDao().insert(pair)
        db.syncFileStateDao().upsert(
            SyncFileStateEntity(
                folderPairId = id,
                relativePath = "a.jpg",
                lastSyncedMtime = 1,
                lastSyncedSize = 10,
            ),
        )
        val existing = db.folderPairDao().observeById(id).first()!!
        editor.save(existing, existing.copy(localFolderUri = "content://new"))
        assertTrue(db.syncFileStateDao().getForFolderPair(id).isEmpty())
        assertEquals("content://new", db.folderPairDao().observeById(id).first()!!.localFolderUri)
    }

    @Test
    fun `a new baseline needs a new first-sync approval but a rename does not`() = runTest {
        val accountId = db.webDavAccountDao().insert(
            WebDavAccountEntity(displayName = "Cloud", baseUrl = "https://example.com/dav"),
        )
        val id = db.folderPairDao().insert(
            FolderPairEntity(
                accountId = accountId,
                name = "Photos",
                remoteFolderPath = "Photos",
                localFolderUri = "content://a",
                firstSyncConfirmed = true,
            ),
        )
        val preview = SyncPreviewEntity(
            folderPairId = id, createdAt = 1, uploads = 0, downloads = 0, deviceDeletes = 1,
            cloudDeletes = 0, conflicts = 0, uploadBytes = 0, downloadBytes = 0, samplePaths = emptyList(),
        )
        db.syncPreviewDao().upsert(preview)

        val existing = db.folderPairDao().observeById(id).first()!!
        editor.save(existing, existing.copy(name = "Camera"))
        val renamed = db.folderPairDao().observeById(id).first()!!
        assertTrue(renamed.firstSyncConfirmed)
        assertEquals(1, db.syncPreviewDao().observeAll().first().size)

        editor.save(renamed, renamed.copy(remoteFolderPath = "Camera"))
        assertFalse(db.folderPairDao().observeById(id).first()!!.firstSyncConfirmed)
        assertTrue(db.syncPreviewDao().observeAll().first().isEmpty())
    }

    @Test
    fun `folder grant is released when the last pair using it goes`() = runTest {
        val access = SafFolderAccess(ApplicationProvider.getApplicationContext())
        val tree = "content://com.android.externalstorage.documents/tree/primary%3APhotos"
        val other = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
        access.persistAccess(Uri.parse(tree))
        access.persistAccess(Uri.parse(other))
        val accountId = db.webDavAccountDao().insert(
            WebDavAccountEntity(displayName = "Cloud", baseUrl = "https://example.com/dav"),
        )
        val first = db.folderPairDao().insert(
            FolderPairEntity(accountId = accountId, name = "A", remoteFolderPath = "A", localFolderUri = tree),
        )
        db.folderPairDao().insert(
            FolderPairEntity(accountId = accountId, name = "B", remoteFolderPath = "B", localFolderUri = tree),
        )
        val third = db.folderPairDao().insert(
            FolderPairEntity(accountId = accountId, name = "C", remoteFolderPath = "C", localFolderUri = other),
        )

        editor.delete(db.folderPairDao().observeById(first).first()!!)
        assertTrue(access.hasAccess(Uri.parse(tree)))

        val moved = db.folderPairDao().observeById(third).first()!!
        editor.save(moved, moved.copy(localFolderUri = tree))
        assertFalse(access.hasAccess(Uri.parse(other)))

        db.folderPairDao().observeAll().first().forEach { editor.delete(it) }
        assertFalse(access.hasAccess(Uri.parse(tree)))
    }
}
