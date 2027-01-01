package org.vovchenko.webdavsync.data.local.saf

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.vovchenko.webdavsync.data.local.FolderPairEntity

class IgnoredNamesTest {

    private val defaults = IgnoredNames(FolderPairEntity.DEFAULT_IGNORED_FILE_NAMES)

    @Test
    fun `default list skips office lock files and OS clutter`() {
        assertTrue(defaults.matches("~\$Report.docx"))
        assertTrue(defaults.matches("thumbs.DB"))
        assertTrue(defaults.matches("Desktop.ini"))
        assertTrue(defaults.matches(".DS_Store"))
        assertFalse(defaults.matches("Report.docx"))
        assertFalse(defaults.matches("my~\$notes.txt"))
    }

    @Test
    fun `star matches any run and question mark exactly one character`() {
        val names = IgnoredNames(listOf("*.bak", "a?.txt"))
        assertTrue(names.matches("old.bak"))
        assertTrue(names.matches(".bak"))
        assertTrue(names.matches("ab.txt"))
        assertFalse(names.matches("a.txt"))
        assertFalse(names.matches("abc.txt"))
        assertFalse(names.matches("old.bak.txt"))
    }

    @Test
    fun `other characters are literal`() {
        val names = IgnoredNames(listOf("file(1).txt", "a.b", "[x]"))
        assertTrue(names.matches("file(1).txt"))
        assertFalse(names.matches("file1.txt"))
        assertFalse(names.matches("axb"))
        assertTrue(names.matches("[x]"))
        assertFalse(names.matches("x"))
    }

    @Test
    fun `only the file name is matched, never a folder on the path`() {
        val names = IgnoredNames(listOf("Thumbs.db", "photos"))
        assertTrue(names.matchesPath("2024/trip/Thumbs.db"))
        assertFalse(names.matchesPath("photos/a.jpg"))
    }

    @Test
    fun `blank patterns match nothing`() {
        assertFalse(IgnoredNames(listOf("", "  ")).matches("anything"))
        assertFalse(IgnoredNames.NONE.matches("anything"))
        assertTrue(IgnoredNames(listOf("  *.tmp  ")).matches("x.tmp"))
    }

    @Test(timeout = 2_000)
    fun `many stars against a long name finish quickly`() {
        val names = IgnoredNames(listOf("*a*a*a*a*a*a*a*a*a*a*a*a*b"))
        assertFalse(names.matches("a".repeat(255)))
        assertTrue(names.matches("a".repeat(254) + "b"))
    }
}
