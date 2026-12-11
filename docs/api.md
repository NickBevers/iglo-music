# The API of the library service

JSON over HTTP and HTTPS. With `-token-file`, every request
needs `Authorization: Bearer TOKEN`. Errors are `{"error": "..."}` with a
fitting status. The types are in [api](../api/types.go).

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
| `GET /api/search?q=` | up to 50 artists, albums and tracks that hold every word |

Tracks without tags still show: the title is the file name, the artist
"Unknown artist" and the album "Singles".

## Cover sizes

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
| `GET /api/playlists` | all playlists, with their counts |
| `POST /api/playlists` `{"name"}` | 201, an empty playlist; 409 when the name is taken |
| `GET /api/playlists/{name}` | a playlist with its tracks |
| `PUT /api/playlists/{name}` `{"tracks": [ids]}` | replaces the tracks, in order |
| `POST /api/playlists/{name}/rename` `{"name"}` | renames it |
| `DELETE /api/playlists/{name}` | 204; the songs stay |

`PUT` is the one call to add, remove and move tracks. A line that points at a
song that is gone stays in the file and counts as `missing`, so the song plays
again when it comes back.
