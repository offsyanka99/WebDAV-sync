package org.vovchenko.webdavsync.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.vovchenko.webdavsync.data.model.ConflictPolicy
import org.vovchenko.webdavsync.data.model.SyncFileEventKind
import java.io.File

/**
 * Builds an old database from its exported schema JSON, then lets Room open it at the current
 * version. Room validates every table against the new schema after the migration and throws on
 * any drift. (MigrationTestHelper cannot see test assets under Robolectric.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AppDatabaseMigrationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun `migrate 4 to 5 keeps rows and adds push tables`() = runTest {
        createVersion(4) { db ->
            db.execSQL("INSERT INTO webdav_accounts (id, displayName, baseUrl) VALUES (1, 'Cloud', 'https://example.com/dav/')")
            db.execSQL(
                "INSERT INTO folder_pairs (id, accountId, name, remoteFolderPath, localFolderUri, syncMethod, " +
                    "excludeHiddenFiles, excludedSubfolders, deleteEmptyFolders, instantUpload, enabled, lastRemoteScanAt) " +
                    "VALUES (7, 1, 'Photos', 'Photos', 'content://photos', 'TWO_WAY', 1, '', 0, 0, 1, 123)",
            )
        }

        val room = Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()
        try {
            val pair = room.folderPairDao().getEnabled().single()
            assertEquals(7L, pair.id)
            assertEquals("Photos", pair.name)
            assertEquals(123L, pair.lastRemoteScanAt)
            assertNull(pair.remoteChangePendingAt)
            assertTrue(room.pushDao().getRegistrations().isEmpty())
            assertNull(room.pushDao().getEndpoint(1))
            room.openHelper.readableDatabase
                .query("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'push_registrations'")
                .use { c ->
                    val names = buildList { while (c.moveToNext()) add(c.getString(0)) }
                    assertTrue(names.contains("index_push_registrations_accountId_remotePath"))
                    assertTrue(names.contains("index_push_registrations_accountId_topic"))
                }
        } finally {
            room.close()
        }
    }

    @Test
    fun `migrate 5 to 6 keeps existing pairs confirmed with their old filters`() = runTest {
        createVersion(5) { db ->
            db.execSQL("INSERT INTO webdav_accounts (id, displayName, baseUrl) VALUES (1, 'Cloud', 'https://example.com/dav/')")
            db.execSQL(
                "INSERT INTO folder_pairs (id, accountId, name, remoteFolderPath, localFolderUri, syncMethod, " +
                    "excludeHiddenFiles, excludedSubfolders, deleteEmptyFolders, instantUpload, enabled) " +
                    "VALUES (7, 1, 'Photos', 'Photos', 'content://photos', 'TWO_WAY', 1, '', 0, 0, 1)",
            )
            db.execSQL(
                "INSERT INTO sync_file_state (folderPairId, relativePath, lastSyncedMtime, lastSyncedSize, isDirectory) " +
                    "VALUES (7, 'a.jpg', 10, 20, 0)",
            )
        }

        val room = Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB)
            .addMigrations(AppDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()
        try {
            val pair = room.folderPairDao().getEnabled().single()
            assertTrue(pair.firstSyncConfirmed)
            assertTrue(pair.ignoredFileNames.isEmpty())
            assertEquals(ConflictPolicy.NEWER_WINS, pair.conflictPolicy)
            val row = room.syncFileStateDao().getForPath(7, "a.jpg")
            assertEquals(20L, row?.lastSyncedSize)
            assertNull(row?.lastSyncedRemoteMtime)

            room.syncFileEventDao().insertAll(
                listOf(SyncFileEventEntity(folderPairId = 7, timestamp = 1, kind = SyncFileEventKind.FAILED, relativePath = "a.jpg")),
            )
            assertEquals("a.jpg", room.syncFileEventDao().observeAll().first().single().relativePath)
            room.syncPreviewDao().upsert(
                SyncPreviewEntity(
                    folderPairId = 7, createdAt = 1, uploads = 1, downloads = 0, deviceDeletes = 0,
                    cloudDeletes = 0, conflicts = 0, uploadBytes = 20, downloadBytes = 0,
                    samplePaths = listOf(PreviewChange.UPLOAD.encode("a.jpg")),
                ),
            )
            assertEquals(1, room.syncPreviewDao().observeAll().first().single().uploads)
        } finally {
            room.close()
        }
    }

    @Test
    fun `new pairs start unconfirmed with the default ignore list`() {
        val pair = FolderPairEntity(accountId = 1, name = "n", remoteFolderPath = "r", localFolderUri = "l")
        assertFalse(pair.firstSyncConfirmed)
        assertEquals(FolderPairEntity.DEFAULT_IGNORED_FILE_NAMES, pair.ignoredFileNames)
    }

    private fun createVersion(version: Int, seed: (SQLiteDatabase) -> Unit) {
        val schema = JSONObject(File(SCHEMA_DIR, "$version.json").readText()).getJSONObject("database")
        val file = context.getDatabasePath(TEST_DB).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.version = version
            seed(db)
        }
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
        const val SCHEMA_DIR = "schemas/org.vovchenko.webdavsync.data.local.AppDatabase"
    }
}
