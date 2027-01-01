package org.vovchenko.webdavsync.data.local.saf

import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Downloads are written to a hidden sibling first, so a failed or cancelled transfer never
 * truncates the file already on the device. With a strong ETag the sibling is kept and the next
 * attempt continues it with an HTTP range request.
 */
object PartialDownloads {
    /** Ends in `.partial`, so both scanners already skip it as a temporary file. */
    const val SUFFIX = ".webdavsync.partial"

    /** Partial files untouched for this long belong to a version nobody will finish. */
    val STALE_AFTER_MS: Long = TimeUnit.DAYS.toMillis(3)

    /** `.<name>.<hash>.webdavsync.partial`, where the hash ties the file to one remote version. */
    fun pathFor(relativePath: String, etag: String?): String {
        val parent = relativePath.substringBeforeLast('/', missingDelimiterValue = "")
        val name = relativePath.substringAfterLast('/')
        val digest = MessageDigest.getInstance("SHA-256").digest("$name\n${etag.orEmpty()}".toByteArray())
        val hash = digest.take(4).joinToString("") { "%02x".format(it) }
        val partialName = ".${name.take(MAX_NAME_PREFIX)}.$hash$SUFFIX"
        return if (parent.isEmpty()) partialName else "$parent/$partialName"
    }

    fun isPartial(name: String): Boolean = name.endsWith(SUFFIX)

    private const val MAX_NAME_PREFIX = 100
}
