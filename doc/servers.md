# Server notes

What WebDAV-sync 1.4.1 expects from a server, and how common servers behave. Versions and settings change, so check your own server with the commands at the end before you report a sync bug.

## What the app uses

| Feature | Used for | Without it |
|---|---|---|
| `getcontentlength` in PROPFIND | Size. A size change is always an edit. | Required. |
| `getetag` in PROPFIND | Catching a server edit that kept the same size. | The app falls back to `getlastmodified`. |
| `getlastmodified` in PROPFIND | Conflict winner (newer wins), and the fallback edit check when there is no ETag. | A same-size edit on the server is missed. |
| `Range` and `If-Range` on GET | Continuing a download that was cut off. | A cut-off download starts over. |
| `quota-available-bytes` (RFC 4331) | The quota line on Overview. | The line is hidden. |
| WebDAV-Push for files | Starting a sync when the server changes. | The schedule picks up changes. |

An edit check against `getlastmodified` compares the server’s value with the server’s own value from the last sync. The phone’s clock does not take part, so a clock difference between phone and server does not look like an edit.

A download resumes only when the ETag is strong (not `W/"…"`). The app then sends `Range: bytes=<n>-` and `If-Range: "<etag>"`. If the server answers `200` instead of `206`, the app starts the file over. The finished file is checked against `Content-Length` or `Content-Range`, or the PROPFIND size when the response has neither.

The app asks for `Accept-Encoding: identity` on downloads, so a byte offset means the same thing on both sides.

## Common servers

| Server | ETags | Range on GET | WebDAV-Push for files |
|---|---|---|---|
| Nextcloud | Yes, strong | Yes | No, as of this writing |
| ownCloud (10.x and Infinite Scale) | Yes, strong | Yes | No |
| Apache httpd with `mod_dav_fs` | Yes, strong by default | Yes | No |
| `rclone serve webdav` | Yes, see below | Yes | No |
| [NexusDAV](https://github.com/offsyanka99/NexusDAV) | Check below | Check below | Yes, when enabled |

### Nextcloud

- ETags change on every content change. Folder ETags also change when something inside changes.
- `getlastmodified` has one-second precision.
- WebDAV URL: `https://<host>/remote.php/dav/files/<user>/`.
- An app password from **Settings → Security** works with Basic auth when the account uses two-factor login.

### ownCloud

- ownCloud 10 behaves like Nextcloud here. Its WebDAV URL is `https://<host>/remote.php/dav/files/<user>/`.
- Infinite Scale (oCIS) uses spaces. Use the WebDAV URL of the space from the web UI.

### Apache httpd

- `mod_dav_fs` builds the ETag from the file’s `FileETag` setting (size and modification time by default in 2.4). A changed modification time gives a new ETag even when the bytes are the same. That costs one extra download, not data.
- `mod_deflate` can change or weaken ETags on compressed responses. The app does not ask for compression, but check the `ETag` header with the commands below if downloads never resume.
- `Range` works for static files.

### rclone serve webdav

- Without `--etag-hash`, the ETag is built from modification time and size. With `--etag-hash auto` (or a named hash), it comes from the backend’s checksum, which is better for backends with coarse modification times.
- Modification times depend on the backend. Some backends cannot store them, so every upload gets the upload time.
- `Range` and `If-Range` are handled by Go’s HTTP file server.
- Use `--user` and `--pass` (or `--htpasswd`) and serve over HTTPS (`--cert`, `--key`). The app requires HTTPS.

### NexusDAV

NexusDAV can push changes to files. Turn on **Settings → Enable Include Files in push** on the server, then turn on **Download server changes instantly** in the app. See [Server](../README.md#server) in the README for the push service choices.

## Check your server

Replace the URL, user, and path. `curl` asks for the password.

ETag, modification time, and size of one folder’s children:

```bash
curl -u USER -X PROPFIND -H "Depth: 1" -H "Content-Type: application/xml" \
  --data '<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:getetag/><d:getlastmodified/><d:getcontentlength/></d:prop></d:propfind>' \
  https://example.com/dav/folder/
```

A `getetag` that starts with `W/` is weak, and downloads from that server do not resume.

Range support on one file:

```bash
curl -u USER -s -o /dev/null -D - -H "Accept-Encoding: identity" -H "Range: bytes=0-0" \
  https://example.com/dav/folder/file.bin
```

`HTTP/1.1 206` with `Content-Range: bytes 0-0/<size>` means Range works. `200` means the server ignores it. Add `-H 'If-Range: "<etag>"'` with the ETag from the first command to confirm that it still answers `206`.

WebDAV-Push discovery on a folder:

```bash
curl -u USER -X PROPFIND -H "Depth: 0" -H "Content-Type: application/xml" \
  --data '<?xml version="1.0"?><d:propfind xmlns:d="DAV:" xmlns:p="https://bitfire.at/webdav-push"><d:prop><p:transports/><p:topic/><p:supported-triggers/></d:prop></d:propfind>' \
  https://example.com/dav/folder/
```

The app subscribes only when a `200` propstat has a non-empty `topic`, a `web-push` transport, and a `content-update` trigger. A `404` propstat for those properties means the server does not offer push for that folder.
