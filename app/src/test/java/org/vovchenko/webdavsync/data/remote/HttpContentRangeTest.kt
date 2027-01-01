package org.vovchenko.webdavsync.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HttpContentRangeTest {

    @Test
    fun `parses a byte range with and without a known total`() {
        assertEquals(HttpContentRange(5, 10, 11), HttpContentRange.parse("bytes 5-10/11"))
        assertEquals(HttpContentRange(0, 99, null), HttpContentRange.parse("bytes 0-99/*"))
        assertEquals(HttpContentRange(0, 0, 1), HttpContentRange.parse("  Bytes 0-0/1 "))
    }

    @Test
    fun `rejects ranges that cannot continue a file`() {
        listOf(
            null,
            "",
            "bytes 10-5/11",
            "bytes 5-11/11",
            "bytes */11",
            "items 0-1/2",
            "bytes 5-10/abc",
            "bytes 5-10",
            "bytes 99999999999999999999-1/2",
        ).forEach { header -> assertNull(header, HttpContentRange.parse(header)) }
    }

    @Test
    fun `only a strong etag can guard a resumed download`() {
        assertNull(HttpContentRange.ifRangeFor(null))
        assertNull(HttpContentRange.ifRangeFor("  "))
        assertNull(HttpContentRange.ifRangeFor("W/\"abc\""))
        assertEquals("\"abc\"", HttpContentRange.ifRangeFor("\"abc\""))
        assertEquals("\"abc\"", HttpContentRange.ifRangeFor("abc"))
    }
}
