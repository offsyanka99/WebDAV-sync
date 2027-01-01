package org.vovchenko.webdavsync.data.local.saf

/**
 * Paths the sync engine must ignore on **both** sides.
 *
 * Applying a filter only to the local scan makes the diff treat those remote files as
 * locally deleted and remove them from the server.
 */
object PathFilters {
    private val TEMP_SUFFIXES = listOf(
        ".crdownload",
        ".partial",
        ".tmp",
        ".part",
        ".download",
        ".temp",
    )

    fun isHidden(relativePath: String): Boolean =
        relativePath.split('/').any { segment -> segment.startsWith('.') }

    /** Browser/download leftovers that are not finished files yet. */
    fun isTemporary(relativePath: String): Boolean {
        val name = relativePath.substringAfterLast('/').lowercase()
        return TEMP_SUFFIXES.any { suffix -> name.endsWith(suffix) }
    }

    fun excludedFromSync(relativePath: String, excludeHiddenFiles: Boolean): Boolean =
        isTemporary(relativePath) || (excludeHiddenFiles && isHidden(relativePath))
}

/**
 * A pair's ignored file names (`*` any run, `?` one character, case-insensitive). Matches the
 * file name only, never a folder, and must be applied to both scans like [PathFilters].
 */
class IgnoredNames(patterns: List<String>) {
    private val globs: List<String> = patterns.map { it.trim() }.filter { it.isNotEmpty() }

    fun matches(fileName: String): Boolean = globs.any { globMatches(it, fileName) }

    fun matchesPath(relativePath: String): Boolean = matches(relativePath.substringAfterLast('/'))

    /**
     * Greedy wildcard match with a single backtrack point: O(pattern × name) at worst. A regex
     * built from a pattern like `*a*a*a*b` can backtrack exponentially and stall the sync.
     */
    private fun globMatches(pattern: String, name: String): Boolean {
        var p = 0
        var n = 0
        var star = -1
        var mark = 0
        while (n < name.length) {
            when {
                p < pattern.length && pattern[p] == '*' -> {
                    star = p++
                    mark = n
                }
                p < pattern.length && (pattern[p] == '?' || pattern[p].equals(name[n], ignoreCase = true)) -> {
                    p++
                    n++
                }
                star >= 0 -> {
                    p = star + 1
                    n = ++mark
                }
                else -> return false
            }
        }
        while (p < pattern.length && pattern[p] == '*') p++
        return p == pattern.length
    }

    companion object {
        val NONE = IgnoredNames(emptyList())
    }
}
