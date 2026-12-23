# The API of the library service

JSON over HTTP and HTTPS. With `-token-file`, every request needs
`Authorization: Bearer TOKEN`. The token has at least 16 characters, so an
empty file stops the service from starting. Without a token file, uploads
are disabled and the other calls work without a token.
Errors are `{"error": "..."}` with a
fitting status, except for a playlist version conflict. Requests that change
state need the `X-Iglo-Request: 1` header. The types are in [api](../api/types.go).

IDs are stable: a track's ID comes from its path, an album's from its album
artist and name, an artist's and a genre's from their name. They survive a
restart and a new scan.

## HTTPS

HTTPS listens on port 8792 by default and requires TLS 1.2 or newer. Use
`-listen-tls` to change the address or `-listen-tls=""` to turn it off.
Port 8790 stays plain HTTP. iglo-home uses it, and the Pi player can use
either port. Both ports serve the same API and use the same token rule.

On first use the service creates a self-signed ECDSA P-256 certificate valid
for 20 years. It keeps `cert.pem` and `key.pem` in the `tls` folder under
`-data` and reuses them on restart. The key file has mode `0600`. When HTTPS
is enabled, an unreadable file or a damaged pair stops the whole service
before either listener opens. This includes plain HTTP on port 8790.

Read the fingerprint from the `TLS on :8792, fingerprint ...` startup log
or run `iglo-music-library -fingerprint -data DIR` as the user that runs the
service, with the service's data folder. If the command creates the `tls`
folder under another user's account, the service will fail to start.
The command creates the pair if both files are absent, prints the
fingerprint and exits. The fingerprint is the SHA-256 hash of the
certificate's SubjectPublicKeyInfo DER, shown as 16 groups of 4 uppercase
hex digits separated by single spaces. Check it against the fingerprint
shown on the phone before trusting the library.

Keep the `-data` folder between updates and rebuilds of the service. The
phone trusts only this key. If the `tls` folder is lost, the service makes
a new key on its next start, and every phone refuses it with a warning that
the key changed. Each phone then has to check and trust the new fingerprint.
A warning that shows up after every update teaches people to click past
it, and then it no longer protects anyone. When the `tls` folder is lost,
expect the warning once and compare the fingerprint before trusting it.

## Library

| Call | Answer |
| --- | --- |
| `GET /api/status` | counts, and whether a scan runs or failed |
| `POST /api/scan` | 202; a scan starts in the background |
| `GET /api/artists` | all artists, by name ("The" sorts under its next word) |
| `GET /api/artists/{id}` | an artist with its albums, newest first |
| `GET /api/artists/{id}/tracks` | all tracks of an artist, to play |
| `GET /api/albums` | all albums, by artist and name |
| `GET /api/albums/{id}` | an album with its tracks, in disc and track order |
| `GET /api/albums/{id}/cover` | a JPEG of at most 600 by 600, or 404 |
| `GET /api/albums/{id}/cover?size=320` | the same cover, smaller; see below |
| `GET /api/genres` | all genres |
| `GET /api/genres/{id}` | a genre with its albums |
| `GET /api/genres/{id}/tracks` | all tracks of a genre, to play |
| `GET /api/tracks` | all tracks in library order, or `?ids=a,b,c` in that order |
| `GET /api/tracks?bpm=120-130&genre=ID` | the tracks in a tempo range, also at half or double tempo; `bpm=128` is 127 to 129; `genre` is optional |
| `GET /api/tracks/{id}` | one track |
| `DELETE /api/tracks/{id}` | 204. Deletes the song's file from the share for good; see below |
| `DELETE /api/albums/{id}` | 204. Deletes every song of the album for good; see below |
| `GET /api/search?q=` | up to 50 artists, albums and tracks that hold every word |

Tracks without tags still show: the title is the file name, the artist
"Unknown artist" and the album "Singles".

Track `size` is the file size in bytes and is omitted when unknown.

Track `added` is when a scan first saw the song, in RFC 3339 UTC. For a cached
file without a date, the scan uses the file's modification time once it sees
audio. This includes a move it recognizes during the upgrade. A modification
time before 2000 or after the scan time uses the scan time.

A song keeps its date through restarts, edits at the same path and moves
the scan recognizes. A song that returns to the same path keeps its date
while the library remembers that path. The library remembers up to 10,000
missing paths. A new song or a move the scan cannot match gets the scan
time, such as a move with new tags or several identical files moved at once.
The field is omitted when the date is unknown.

## Delete songs and albums

`DELETE /api/tracks/{id}` and `DELETE /api/albums/{id}` need
`X-Iglo-Request: 1`, and like uploads a service started with
`-token-file`. Without a token they return 403. They delete the files from the share, with no trash
folder and no undo. A folder that holds nothing else afterwards, or only a
folder cover like `cover.jpg`, is removed too, up to the library folder.
The library then scans, so the answer comes once the index has forgotten
the songs.

An album is deleted only when all its songs are in one folder, since an
album is a name in the tags. Otherwise the answer is 409; delete the songs
one by one. Send `?count=N`, the number of songs the user confirmed, and a
different count gives 409, so a song that arrived since is not deleted.
The player's `/library/` proxy never forwards these deletes. The phone
sends them to the library over HTTPS.

Playlists keep their lines for deleted songs. Those show as unavailable,
like a song that was removed on the share. 404 means the ID is not in the
library. 409 means the track changed under the request; read it again. 500
means some files could not be deleted, or a song of an album changed under
the request; the scan still runs, so the index shows what is left.

## Upload a song

Send the file as the body of `POST /api/upload?name=My%20Song.m4a`. Put
the file name in the query and encode it for a URL. Uploads always need
`Authorization: Bearer TOKEN` and `X-Iglo-Request: 1`.

Without `-token-file`, the service returns 403 before reading the body. The message is
"Uploads need a library token. Set one with -token-file."

The service ignores `Content-Type`.
`Content-Length` is optional. The limit is 1 GiB.

The file must have an audio stream. Its extension must match the format
read by ffprobe. The library accepts `.m4a`, `.mp4`, `.aac`, `.opus`, `.ogg`,
`.oga`, `.mp3`, `.flac`, `.wav`, `.wma`, `.aiff` and `.aif`.

The service saves the file under `Album artist/Album/File name`. It uses
the artist when the album artist is missing. The folder names fall back
to "Unknown artist" and "Unknown album". The service cleans each name,
replaces the characters a Windows share refuses (`\ / : * ? " < > |`) with
a space, and keeps the file extension. It waits for the scan before replying.

| Status | Answer |
| --- | --- |
| 201 | `{"duplicate": false, "track": ...}` with the new track |
| 200 | `{"duplicate": true, "track": ...}` with the existing track |
| 400 | no usable file name |
| 401 | missing or wrong token |
| 403 | no library token configured, or missing or wrong `X-Iglo-Request` |
| 409 | `{"error": "name_taken"}` when the path is taken by different content |
| 413 | file larger than 1 GiB |
| 415 | no audio stream, unreadable file, unsupported format or wrong extension |
| 500 | the service could not save or index the song |

The service checks the destination first. It never replaces a song.
An identical SHA-256 digest there means a duplicate. If the path is free,
the service also checks the digest of indexed songs with the same title,
artist and album. A match returns that track and leaves its path unchanged.

## Covers

A track has `cover: true` if it has an embedded picture or a cover in its
folder. The scan prefers an embedded picture. Otherwise it looks beside
the song for `cover`, `folder`, `front` and `album`, in that order. For each
name it tries `.jpg`, `.jpeg` and `.png` in order. Case does not matter.
Only regular files up to 20 MiB count. The scan skips symbolic links.

An album's `cover` is the ID of the first track with an embedded picture,
or the first track with folder art if none has an embedded picture.
Both fields are omitted when there is no cover.

`size` is the longest side in pixels that the client wants. The cover comes
in three sizes: 160, 320 and 600. The service picks the smallest that is at
least `size`, so `size=200` gives 320 and `size=1` gives 160. Above 600 it
gives 600, the largest there is. A cover smaller than the size stays as it
is; it is never scaled up. Without `size` the answer is the 600 cover, as
before. A `size` that is not a whole number from 1 is a 400.

The service keeps each size it made, so a few sizes keep the cache small and
let browsers and the player share it.

## Tempo

A track's `bpm` comes from its BPM tag, or is measured once by the scan from
one minute in the middle of the song, and kept in the cache. A song without a
clear beat has none. Any detector can count a song at half or double its
tempo, so a BPM list takes those too: 64 BPM is in a list of 120 to 130.

Save a BPM list as a playlist by making one and sending its track IDs.

## Playing

| Call | Answer |
| --- | --- |
| `GET /api/tracks/{id}/pcm?start=SECONDS` | the song as raw PCM: 48 kHz, signed 16-bit little endian, stereo |
| `GET /api/tracks/{id}/file` | the file as it is, with range requests, for a browser |

The headers `X-Sample-Rate`, `X-Channels` and `X-Sample-Format` repeat the
PCM format. At most 4 streams run at once; a fifth gets 503. Seeking is a new
request with `start`.

## Playlists

Playlists are `.m3u8` files in the playlists folder of the share. Their lines
point at the songs relative to the file, so other players read them too.

| Call | Answer |
| --- | --- |
| `GET /api/playlists` | all playlists, with their counts, IDs and versions |
| `POST /api/playlists` `{"name"}` | 201, an empty playlist with its ID and version. 409 when the name is taken |
| `GET /api/playlists/{name}` | a playlist with its tracks and unavailable lines |
| `PUT /api/playlists/{name}` `{"tracks": [ids], "exact": true}` | replaces the tracks, in order, and returns the saved playlist |
| `POST /api/playlists/{name}/rename` `{"name"}` | renames it and returns its list summary |
| `DELETE /api/playlists/{name}` | 204. The songs stay |

A playlist's `id` stays the same across edits and API renames. A rename on
the share keeps the ID when exactly one absent name and one new name share
the same version and the playlist has entries. The service remembers up to
1,000 absent names so a name that returns can recover its ID. IDs are stored
under `-data`. Calls still use the current name, which clients can look up by
ID in the list.

The `version` is the first 16 hex characters of the SHA-256 hash of the
file's bytes. The single playlist GET, create, PUT, rename and 412 replies
send it as a quoted `ETag`. PUT, rename and DELETE accept an optional
`If-Match` with one version or a comma-separated list. Versions may be
quoted or bare, and hex digits can use either case. Any matching strong
tag satisfies the condition. A weak tag with a `W/` prefix never matches.
Use `*` to require that the playlist exists. A mismatch returns 412 with
the same playlist JSON and `ETag` as GET and writes nothing. A missing
playlist returns 404.

The detail view includes `unavailable` when there are lines inside the
library whose tracks are absent. An entry has a zero-based `position` in
the order of lines inside the library, the track `id` for its path, and
`title`, `artist` and `duration` in seconds. The library keeps these fields
for up to 10,000 former paths with a title tag and an artist or album tag.
Other paths use `#EXTINF` when present.
The first ` - ` in `#EXTINF` text splits artist and title.
The file name without its extension supplies the title when there is no
`#EXTINF`. Lines outside the library are excluded from positions and still
count toward `missing`.
`tracks` and `count` include the available tracks.

Old calls keep working. Without `exact`, PUT accepts only IDs in the
current index and keeps unavailable lines at the end. With `"exact": true`,
send every ID to keep in playlist order, including any unavailable IDs
already in the playlist. Each retained unavailable line keeps its
`#EXTINF`. Omitting an unavailable ID removes its line. Lines outside the
library always stay at the end.

A scan can recognize a moved song when its metadata, file extension and
duration match uniquely. File sizes must also match when both are known.
Both files need a title tag and either an artist
or album tag. A playlist with an old path then shows the song at its new
path. If the destination disappears without another move, the old path
becomes unavailable. The scan leaves the `.m3u8` file alone. Saving the
playlist with that track writes the new path for other players.
