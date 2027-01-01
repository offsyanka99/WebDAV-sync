package org.vovchenko.webdavsync.domain.model

/** Aggregate result of one sync pass, feeding `SyncLogEntity` and the Overview "Recent changes" card. */
data class SyncOutcome(
    val uploaded: Int = 0,
    val downloaded: Int = 0,
    val deletedLocal: Int = 0,
    val deletedRemote: Int = 0,
    val conflicts: Int = 0,
    val errors: Int = 0,
    val durationMs: Long = 0,
    /** True when the user cancelled via notification action mid-pass. */
    val cancelled: Boolean = false,
    /** Files skipped (e.g. size limit) — not counted as uploads/downloads. */
    val skipped: Int = 0,
    /** Local paths written by this pass (downloads and conflict copies), for the media scanner. */
    val downloadedPaths: List<String> = emptyList(),
) {
    val hasErrors: Boolean get() = errors > 0 && !cancelled
    val totalChanges: Int get() = uploaded + downloaded + deletedLocal + deletedRemote

    /**
     * True when the pass confirmed both sides match and did no work.
     * Used so a short follow-up sync does not overwrite Last sync / Duration / Recent changes.
     */
    val isIdleNoOp: Boolean
        get() = !cancelled && !hasErrors && totalChanges == 0 && conflicts == 0 && skipped == 0
}
