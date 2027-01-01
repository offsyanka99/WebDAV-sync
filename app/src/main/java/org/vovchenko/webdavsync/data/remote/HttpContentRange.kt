package org.vovchenko.webdavsync.data.remote

import java.io.IOException

/**
 * A range response that cannot continue the partial file. Unlike a dropped connection, repeating
 * the same request would fail the same way, so the partial file must be discarded.
 */
class UnusableRangeResponse(message: String) : IOException(message)

/** A `Content-Range: bytes first-last/total` value from a 206 response. */
internal data class HttpContentRange(val first: Long, val last: Long, val total: Long?) {
    companion object {
        private val PATTERN = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)

        fun parse(header: String?): HttpContentRange? {
            val match = PATTERN.matchEntire(header?.trim() ?: return null) ?: return null
            val first = match.groupValues[1].toLongOrNull() ?: return null
            val last = match.groupValues[2].toLongOrNull() ?: return null
            val total = match.groupValues[3].takeIf { it != "*" }?.let { it.toLongOrNull() ?: return null }
            if (last < first || (total != null && last >= total)) return null
            return HttpContentRange(first, last, total)
        }

        /**
         * The `If-Range` value for [etag], or null when resuming would not be safe: a weak or
         * missing ETag cannot guard a range (RFC 9110 section 13.1.5).
         */
        fun ifRangeFor(etag: String?): String? {
            val value = etag?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (value.startsWith("W/")) return null
            return if (value.startsWith("\"") && value.endsWith("\"") && value.length >= 2) value else "\"$value\""
        }
    }
}
