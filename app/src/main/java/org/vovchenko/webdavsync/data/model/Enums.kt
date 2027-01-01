package org.vovchenko.webdavsync.data.model

/** Per-folder-pair sync direction (Add Folder Pair screen, requirements.md §Add folder window). */
enum class SyncMethod {
    TWO_WAY,
    TO_DEVICE,
    TO_CLOUD,
}

/** WebDAV auth scheme, set on an account after the auto-detection probe (plan §4.4). */
enum class AuthScheme {
    BASIC,
    DIGEST,
}

/**
 * Which side a true conflict keeps (both sides changed since the last sync). The losing side is
 * always saved as a "conflicted copy", except with [SKIP], which leaves both sides untouched.
 */
enum class ConflictPolicy {
    /** Newer modification time wins; a tie keeps the device version. */
    NEWER_WINS,
    SERVER_WINS,
    DEVICE_WINS,

    /** Change nothing and report the conflict; it is raised again on every pass until resolved. */
    SKIP,
}

/** Kind of a per-file event in `sync_file_events`. */
enum class SyncFileEventKind {
    FAILED,
    CONFLICT,
}

/** SyncLogEntity event kinds (plan §4.2, §4.5 data model). */
enum class SyncEventType {
    SYNC_START,
    SYNC_END,
    UPLOAD,
    DOWNLOAD,
    DELETE_DEVICE,
    DELETE_CLOUD,
    CONFLICT,
    ERROR,
}
