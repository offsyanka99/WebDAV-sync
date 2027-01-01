package org.vovchenko.webdavsync.data.local.saf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PartialDownloadsTest {

    @Test
    fun `partial file is a hidden sibling in the same folder`() {
        val path = PartialDownloads.pathFor("a/b/photo.jpg", "\"e1\"")
        assertTrue(path, path.startsWith("a/b/.photo.jpg."))
        assertTrue(path, path.endsWith(PartialDownloads.SUFFIX))
        assertFalse(path.substringAfter("a/b/").contains('/'))
        val root = PartialDownloads.pathFor("photo.jpg", "\"e1\"")
        assertTrue(root, root.startsWith(".photo.jpg."))
    }

    @Test
    fun `the name is tied to one remote version`() {
        val v1 = PartialDownloads.pathFor("photo.jpg", "\"e1\"")
        assertEquals(v1, PartialDownloads.pathFor("photo.jpg", "\"e1\""))
        assertNotEquals(v1, PartialDownloads.pathFor("photo.jpg", "\"e2\""))
        assertNotEquals(v1, PartialDownloads.pathFor("photo.jpg", null))
    }

    @Test
    fun `both scanners skip partial files`() {
        val path = PartialDownloads.pathFor("docs/report.pdf", "\"e1\"")
        assertTrue(PathFilters.isTemporary(path))
        assertTrue(PathFilters.excludedFromSync(path, excludeHiddenFiles = false))
        assertTrue(PartialDownloads.isPartial(path.substringAfterLast('/')))
        assertFalse(PartialDownloads.isPartial("report.pdf"))
    }

    @Test
    fun `long names are shortened to stay under file-system limits`() {
        val name = PartialDownloads.pathFor("x".repeat(250) + ".bin", "\"e1\"")
        assertTrue(name.length.toString(), name.length <= 1 + 100 + 1 + 8 + PartialDownloads.SUFFIX.length)
    }
}
