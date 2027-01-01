package org.vovchenko.webdavsync.domain.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.vovchenko.webdavsync.data.remote.UnusableRangeResponse
import org.vovchenko.webdavsync.data.remote.WebDavException
import java.io.IOException
import java.net.SocketException

class FailureReasonsTest {

    @Test
    fun `server errors name the common causes`() {
        assertEquals("Server storage is full (HTTP 507)", FailureReasons.of(WebDavException.ServerError(507)))
        assertEquals("File is locked on the server (HTTP 423)", FailureReasons.of(WebDavException.ServerError(423)))
        assertEquals("Server returned HTTP 502", FailureReasons.of(WebDavException.ServerError(502)))
    }

    @Test
    fun `wrapped causes are unwrapped`() {
        assertEquals(
            "Server could not resume the download",
            FailureReasons.of(WebDavException.Unknown(UnusableRangeResponse("206 without a usable Content-Range"))),
        )
        assertEquals(
            FailureReasons.LOCAL_WRITE,
            FailureReasons.of(IOException("copy failed", LocalWriteException(IOException("ENOSPC")))),
        )
    }

    @Test
    fun `local and network errors are told apart`() {
        assertEquals("Device folder access was revoked", FailureReasons.of(SecurityException("uri")))
        assertEquals("Read or write error (SocketException)", FailureReasons.of(SocketException("reset")))
        assertEquals("Network error", FailureReasons.of(WebDavException.NetworkError()))
    }

    @Test
    fun `reasons never repeat paths or server messages`() {
        val reason = FailureReasons.of(WebDavException.NotFound("/secret/tax-2024.pdf"))
        assertFalse(reason, reason.contains("secret"))
        val io = FailureReasons.of(IOException("/storage/emulated/0/private.txt: EACCES"))
        assertFalse(io, io.contains("private"))
    }
}
