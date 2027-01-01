package org.vovchenko.webdavsync.data.local.saf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Robolectric supplies `Environment.DIRECTORY_DOCUMENTS`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MediaIndexerPathTest {

    private fun base(treeDocumentId: String, authority: String? = AUTHORITY) =
        MediaIndexer.basePath(authority, treeDocumentId, "/root")

    @Test
    fun `external storage trees map to their folder`() {
        assertEquals("/root/DCIM/Camera", base("primary:DCIM/Camera"))
        assertEquals("/root/DCIM", base("primary:DCIM/"))
        assertEquals("/root", base("primary:"))
        assertEquals("/storage/1A2B-3C4D/Music", base("1A2B-3C4D:Music"))
        assertEquals("/root/Documents/Notes", base("home:Notes"))
    }

    @Test
    fun `other providers and odd ids have no path`() {
        assertNull(base("primary:DCIM", authority = "com.android.providers.downloads.documents"))
        assertNull(base("primary:DCIM", authority = null))
        assertNull(base("raw:/storage/emulated/0/Download"))
        assertNull(base("primary:../../data"))
        assertNull(base("DCIM"))
    }

    private companion object {
        const val AUTHORITY = "com.android.externalstorage.documents"
    }
}
