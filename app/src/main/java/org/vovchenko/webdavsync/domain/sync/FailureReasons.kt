package org.vovchenko.webdavsync.domain.sync

import org.vovchenko.webdavsync.data.remote.UnusableRangeResponse
import org.vovchenko.webdavsync.data.remote.WebDavException
import java.io.IOException

/** Short reasons stored with a failed file (item 3). No paths or server URLs. */
object FailureReasons {
    const val LOCAL_MISSING = "The device file disappeared before upload"
    const val LOCAL_UNREADABLE = "The device file could not be read"
    const val LOCAL_WRITE = "Could not write to the device folder"
    const val LOCAL_DELETE = "Could not delete the device file"
    const val LOCAL_EMPTIED = "The device file was emptied during upload"
    const val SIZE_MISMATCH = "Downloaded size does not match the server"
    const val CONFLICT_PRESERVE = "Could not keep a copy of the other version"
    const val FOLDER_CREATE = "Could not create the folder"
    const val FOLDER_DELETE = "Could not delete the folder"

    fun of(error: Throwable): String {
        if (generateSequence(error) { it.cause }.any { it is LocalWriteException }) return LOCAL_WRITE
        return when (error) {
            is WebDavException.AuthenticationFailed -> "Sign-in was rejected"
            is WebDavException.CertificateUntrusted -> "Server certificate is not trusted"
            is WebDavException.NotFound -> "Not found on the server"
            is WebDavException.Timeout -> "Connection timed out"
            is WebDavException.NetworkError -> "Network error"
            is WebDavException.ForeignOrigin -> "Server redirected to another site"
            is WebDavException.Unknown -> error.cause?.takeIf { it !== error }?.let(::of) ?: "Unexpected error"
            is WebDavException.ServerError -> when (error.httpCode) {
                409 -> "Server folder is missing (HTTP 409)"
                413 -> "File is too large for the server (HTTP 413)"
                416 -> "Server could not resume the download (HTTP 416)"
                423 -> "File is locked on the server (HTTP 423)"
                507 -> "Server storage is full (HTTP 507)"
                else -> "Server returned HTTP ${error.httpCode}"
            }
            is UnusableRangeResponse -> "Server could not resume the download"
            is SecurityException -> "Device folder access was revoked"
            is IOException -> "Read or write error (${error.javaClass.simpleName})"
            else -> error.javaClass.simpleName.ifEmpty { "Unexpected error" }
        }
    }
}

/** A failed write to local storage, kept apart from network read errors in the same copy loop. */
class LocalWriteException(cause: Throwable?) : IOException(FailureReasons.LOCAL_WRITE, cause)
