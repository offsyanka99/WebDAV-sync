package org.vovchenko.webdavsync.domain.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.vovchenko.webdavsync.data.local.PreviewChange
import org.vovchenko.webdavsync.domain.model.SyncAction

class FirstSyncReviewTest {

    @Test
    fun `copies and conflicts run without a review`() {
        val plan = listOf(
            SyncAction.UploadFile("a.txt"),
            SyncAction.DownloadFile("b.txt", remoteSizeBytes = 10),
            SyncAction.Conflict("c.txt", SyncAction.Side.LOCAL),
            SyncAction.CreateRemoteDirectory("dir"),
            SyncAction.RememberInSync("d.txt", sizeBytes = 1, lastModifiedEpochMillis = 1),
        )
        assertFalse(FirstSyncReview.needsReview(plan))
        assertFalse(FirstSyncReview.needsReview(emptyList()))
    }

    @Test
    fun `any delete on either side needs a review`() {
        assertTrue(FirstSyncReview.needsReview(listOf(SyncAction.DeleteLocalFile("a.txt"))))
        assertTrue(FirstSyncReview.needsReview(listOf(SyncAction.DeleteRemoteFile("a.txt"))))
        assertTrue(FirstSyncReview.needsReview(listOf(SyncAction.DeleteLocalDirectory("dir"))))
        assertTrue(FirstSyncReview.needsReview(listOf(SyncAction.DeleteRemoteDirectory("dir"))))
    }

    @Test
    fun `preview counts changes and lists deletes first`() {
        val plan = listOf(
            SyncAction.UploadFile("b.txt"),
            SyncAction.DownloadFile("a.txt", remoteSizeBytes = 300),
            SyncAction.DeleteRemoteFile("z.txt", sizeBytes = 5),
            SyncAction.DeleteLocalFile("y.txt", sizeBytes = 5),
            SyncAction.Conflict("c.txt", SyncAction.Side.REMOTE),
            SyncAction.RememberInSync("r.txt", sizeBytes = 1, lastModifiedEpochMillis = 1),
            SyncAction.CreateLocalDirectory("dir"),
            SyncAction.MoveRemote("m.txt", "old.txt", "old.txt", "m.txt"),
        )
        val preview = FirstSyncReview.preview(
            folderPairId = 4,
            actions = plan,
            localSizes = mapOf("b.txt" to 100L, "m.txt" to 50L, "r.txt" to 999L),
            now = 1234L,
        )
        assertEquals(4L, preview.folderPairId)
        assertEquals(1234L, preview.createdAt)
        assertEquals(2, preview.uploads)
        assertEquals(1, preview.downloads)
        assertEquals(1, preview.deviceDeletes)
        assertEquals(1, preview.cloudDeletes)
        assertEquals(1, preview.conflicts)
        assertEquals(150L, preview.uploadBytes)
        assertEquals(300L, preview.downloadBytes)
        assertEquals(
            listOf(
                PreviewChange.DELETE_DEVICE to "y.txt",
                PreviewChange.DELETE_CLOUD to "z.txt",
                PreviewChange.CONFLICT to "c.txt",
                PreviewChange.DOWNLOAD to "a.txt",
                PreviewChange.UPLOAD to "b.txt",
                PreviewChange.UPLOAD to "m.txt",
            ),
            preview.samplePaths.map { PreviewChange.decode(it) },
        )
    }

    @Test
    fun `preview keeps a bounded sample but counts everything`() {
        val plan = List(FirstSyncReview.MAX_SAMPLES + 10) { SyncAction.UploadFile("f$it.txt") }
        val preview = FirstSyncReview.preview(1, plan, emptyMap(), now = 0)
        assertEquals(FirstSyncReview.MAX_SAMPLES + 10, preview.uploads)
        assertEquals(FirstSyncReview.MAX_SAMPLES, preview.samplePaths.size)
        assertEquals(0L, preview.uploadBytes)
    }

    @Test
    fun `sample lines survive paths with colons and reject junk`() {
        assertEquals(PreviewChange.UPLOAD to "a:b/c.txt", PreviewChange.decode(PreviewChange.UPLOAD.encode("a:b/c.txt")))
        assertNull(PreviewChange.decode("x"))
        assertNull(PreviewChange.decode("Q:abc"))
        assertNull(PreviewChange.decode("Uabc"))
    }
}
