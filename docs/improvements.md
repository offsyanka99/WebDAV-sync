# Improvements

Planning note for WebDAV-sync 1.4.1. Compared with FolderSync, Syncthing, the Nextcloud Android app, and rclone. Those products are the ones people use when they expect a folder on the phone to stay faithful to a folder on a server.

The list was written against 1.3.1. Each item has a **Status** line for 1.4.1.

Priority is about user harm, then how often the gap shows up.

| Priority | Meaning |
|---|---|
| Now | A sync can hide a change, delete the wrong side, or fail without saying which file. |
| Next | Daily use is harder than in the leading apps, and the fix is local to this app. |
| Later | Power-user parity. Useful, and safe to wait. |

Effort is how much work it is: Small, Medium, or Large. It is separate from priority.

## Already in the app

Leave these alone unless a later item says to extend them.

- Three directions: two-way, to device, to cloud. A first matching scan stores a baseline. Later deletes stay deleted.
- A first sync that would delete waits for review (item 1). Remote edits are found by ETag or server time (item 2).
- Conflict handling keeps both sides. Per pair: newer wins (default, a tie stays local), server wins, device wins, or skip. The loser is a conflict copy, and that copy is not nested again.
- Per pair: hidden files, excluded subfolders (globs), ignored file names, conflict choice, instant upload, empty-folder cleanup, enable switch, pinned home-screen shortcut.
- Global: size limits, speed limit, Wi-Fi only, mobile-data warning, charging, battery, schedule from 15 minutes to 7 days, retries, parallel transfers with a large-upload throttle.
- Interrupted downloads resume with HTTP Range. Downloaded media is passed to the media scanner.
- Failed files and conflicts are listed per file on the pair.
- WebDAV-Push and UnifiedPush or Google Play, off by default. The phone’s own uploads are not echoed.
- Quota, a status widget, JSON backup without passwords, encrypted credentials, an imported leaf certificate, a diagnostic log, and an open-source licenses screen.

## Now

### 1. Show the plan before the first two-way pass

**Effort:** Medium.

**Status:** Done in 1.4.1. A first sync whose plan deletes anything stops before it writes, and the pair shows REVIEW. The review shows the upload, download, and delete counts and the first 50 paths. **Start sync** approves it. A plan without deletes runs at once. The review applies to every direction, and again after the account, local folder, remote path, or method changes, and to pairs restored from a backup.

The first sync of two trees that do not match will upload, download, and delete. FolderSync and Syncthing both show that list, or they offer a one-way first run, before they write. This app records a baseline when the trees already match, and otherwise acts.

Add a preview for a pair that has no baseline: counts of uploads, downloads, and deletes, and the first screenful of paths. Require a confirm when the plan includes deletes. After that, the normal schedule can run.

### 2. Treat a same-size remote edit as a change

**Effort:** Medium.

**Status:** Done in 1.4.1. When both the baseline and the listing have an ETag, a different ETag is an edit. Without one, the server’s Last-Modified is compared with the server value stored at the last sync, never with the phone’s clock. The first full pass after the upgrade fills in the server values. `lastSyncedHash` is now written for files whose server sends no ETag or no time, and it is used to confirm renames.

Remote files are modified only when the size changes. Modification time and ETag are stored and then ignored, because server clocks used to cause false conflicts. A file replaced with the same number of bytes never downloads.

rclone and Nextcloud compare a checksum or an ETag when the size matches. Use the ETag when the server sends one and the size is unchanged. Keep the size rule when the ETag is missing. Do not go back to treating a clock difference as an edit.

The `lastSyncedHash` column exists and nothing writes it. A hash is the fallback for servers that omit ETags. Compute it only for files whose size matches the baseline, not for every file on every pass.

### 3. Name the file that failed

**Effort:** Medium.

**Status:** Done in 1.4.1. Table `sync_file_events` has one row per failed file and per conflict, with the path and a reason such as “Server storage is full (HTTP 507)”. Rows are kept for 90 days, at most 100 per pair. The pair card shows the latest failure, and the pair opens a list of failed files and conflicts. `pruneOlderThan()` now runs after each session.

The history log stores batch totals, not one row per file. `pruneOlderThan()` exists and is never called. Overview can say ERROR and still not say which path, or why.

FolderSync’s history and Syncthing’s recent-changes list are per file. Write one row for each failure and each conflict, with the relative path and the HTTP status or the exception name. Prune by age. Surface the latest failure on the pair. A pass that failed three files should not look the same as a pass that failed the connection.

### 4. Resume a large download

**Effort:** Large.

**Status:** Done in 1.4.1. A download writes to a hidden partial file next to the target. The next try sends `Range` with `If-Range` and the stored strong ETag. A 206 with a matching `Content-Range` appends. A 200 starts over. The finished size is checked against the response length, or the PROPFIND size when the response has none, before the target is replaced and the baseline stored. Partials older than 3 days are deleted.

A cancelled or failed download deletes the partial file. That is safe, and it makes a few hundred megabytes start over. The app already has a history of large transfers stalling.

HTTP Range, when the server accepts it, should continue from the bytes already on disk. If the server ignores Range, delete the partial and start over, which is today’s behavior. Verify the finished size against the PROPFIND size before saving the baseline.

## Next

### 5. Let the pair choose what a conflict does

**Effort:** Medium.

**Status:** Done in 1.4.1 for two-way pairs: newer wins (default), server wins, device wins, or skip. Skip leaves both sides and lists the conflict once. One-way pairs have no conflicts, so the choice is hidden for them.

The current rule is reasonable and should stay the default: newer modification time wins, tie stays local, loser is kept. FolderSync also offers server-wins, device-wins, and skip. Add that choice per pair. Do not add a modal in the middle of an unattended pass. Unattended sync has to have an answer.

### 6. Per-pair network and schedule

**Effort:** Medium.

**Status:** Deferred. WorkManager constraints belong to a work request, and one sync session runs every enabled pair. Per-pair rules need one periodic request per pair, or a session that skips pairs whose rules fail, and both change how retries and the widget report a pass.

Wi-Fi only, charging, and the interval are global. FolderSync sets them per task, because photos and documents do not want the same policy. Keep the global values as the default for a new pair. Let a pair override them. Battery saver can still force the global profile.

### 7. Keep a short remote history for two-way deletes

**Effort:** Large.

**Status:** Deferred. The review from item 1 now exists, but it does not yet show “will archive”. This item waits for that.

Two-way deletes the other side when a file disappears. Syncthing’s simple versioning and Dropbox’s rewind exist because that is the common data-loss report. For two-way pairs, move a remotely deleted file to a hidden history folder on the server, capped by count or age, instead of deleting it outright. To-device and to-cloud stay as they are. Off by default until the preview in item 1 can show “will archive” rather than “will delete”.

### 8. Ignore file names, not only subfolders

**Effort:** Small.

**Status:** Done in 1.4.1. Each pair has a list of ignored file names with `*` and `?`. New pairs start with `~$*`, `Thumbs.db`, `desktop.ini`, and `.DS_Store`. Pairs from 1.3.1 start with an empty list, so an upgrade does not change what they sync. `*.tmp` is not a default, because some people keep real files with that name.

Excluded subfolders are globs on directory paths. Leading apps also skip `*.tmp`, `~$*`, and `thumbs.db`. Use the same glob list on file names. Ship a small default set that the pair can clear. Hidden-file exclusion stays its own switch.

### 9. Make downloaded media visible

**Effort:** Small.

**Status:** Done in 1.4.1. After a pass, image, video, and audio downloads under shared storage are passed to the media scanner. Files in other providers are skipped.

A photo saved through the Storage Access Framework often does not appear in the gallery until something scans it. FolderSync triggers a media scan after image and video downloads. Do that for those types only, after the baseline is stored.

### 10. Review conflict copies

**Effort:** Small.

**Status:** Done in 1.4.1. The pair opens a list of recent conflicts from item 3, with Open folder and Clear list.

Conflict copies are written and then easy to miss. Add a filter on the pair for the latest conflict paths, from the log in item 3. Opening the folder is enough. Do not build an editor.

## Later

### 11. Limit transfer speed

**Effort:** Medium.

**Status:** Done in 1.4.1. One global limit, from 256 KB/s to 50 MB/s, shared by all transfers and applied to the body streams. Off by default.

There is a parallelism cap and a large-upload throttle, and no bytes-per-second limit. rclone and Syncthing use a limit so a sync does not take the whole link. One global limit is enough. Apply it to the body stream, not by shrinking the parallel count to 1.

### 12. Restrict scheduled sync to named networks

**Effort:** Medium.

**Status:** Deferred. Reading the Wi-Fi name needs location permission, and on recent Android versions location must be on. That is a large privacy cost for this app.

Wi-Fi only treats every wireless network as equal. FolderSync can require an SSID. Store the allowed names on the device. A manual Sync and a confirmed mobile-data sync stay exempt, matching the way Wi-Fi only already yields for one explicit pass.

### 13. Sync one pair from the widget

**Effort:** Small.

**Status:** Done in 1.4.1 as a pinned home-screen shortcut per pair (the home-screen button on the pair card). The widget is unchanged.

The widget starts a pass for every enabled pair. A widget, or a share-sheet shortcut, bound to one pair matches FolderSync’s per-folder controls. The global widget stays.

### 14. Ask the system to index only after a quiet period

**Effort:** Small.

**Status:** Done in 1.4.1. Media files are collected during a pass and sent in one scan request per pair after the pass ends.

Instant upload already coalesces a burst into one pass, and the root is polled because some storage apps never notify. After item 9, wait until the burst’s pass finishes before scanning, so the gallery does not update once per file.

### 15. Publish a server note

**Effort:** Small.

**Status:** Done in 1.4.1: [doc/servers.md](../doc/servers.md).

One page for Nextcloud, ownCloud, Apache, and `rclone serve webdav`: which of them send ETags, which accept Range, and which can do WebDAV-Push. NexusDAV stays the push example. This is documentation, and it stops false bug reports when item 2 ships.

## Not a fit

These show up in nearby products and would pull this app off folder sync.

- CalDAV or CardDAV. The release build already drops those dav4jvm types. DAVx⁵ covers them.
- WebDAV LOCK. Few file servers honor it, and a crashed client leaves a lock behind.
- A second sync engine, or a cached full-file copy, to make retries easier. Uploads already re-read the source. A cache copy is the failure the large-file test is there to catch.
- Analytics, or an account with the app author. The privacy section is part of why the app is small.
