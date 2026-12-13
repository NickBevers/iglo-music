# The control API of the player

`iglo-music-player` runs on the Pi, always on, and plays what the library
service streams. Its API is the contract for the phone page and for
iglo-home's Music screen. The bodies are Go types in [api/player.go](../api/player.go),
so iglo-home imports them instead of copying.

JSON over HTTP, on port 8791 by default. With `-token-file`, every request
needs `Authorization: Bearer TOKEN`, except the phone page, its files and
`POST /api/pair`.
Every request that changes something needs the header `X-Iglo-Request: 1`, so
another web page can't send one from the phone's browser. Errors are
`{"error": "..."}` with a fitting status.

## HTTPS

HTTPS on port 8793 serves the API, event stream and phone page. Only HTTPS
accepts `POST /api/pair`. Port 8791 serves HTTP. Set `-listen-tls` to change
the HTTPS address. Pass `-listen-tls=` to turn HTTPS off.

Start the player with HTTPS enabled once to create the key. Run
`iglo-music-player -fingerprint` with the same `-state` setting and user
as the player. The command prints the SHA-256 hash of the certificate's DER
encoded SubjectPublicKeyInfo as 16 groups of 4 uppercase hex digits.
Clients compare that fingerprint when pairing and pin the public key before
sending the player token. The key pair lives in `tls/` beside the state file.
If state saves are disabled, the key pair uses the default state folder.

## Pairing

`POST /api/pair/code` works on either listener. Send `X-Iglo-Request: 1` and
the usual Bearer token if one is set. No body is needed. A new code replaces
any active code and expires after 5 minutes. The call returns 409 if HTTPS
is off. It also returns 409 if no address is available and `-pair-host` is
unset.

A 200 response contains a `PairCode` with these fields.

| Field | Value |
| --- | --- |
| `code` | 16 random characters from Crockford base32. The alphabet uses digits and uppercase letters other than I, L, O and U. |
| `status` | An opaque ID for checking the code's state. It contains 16 random bytes encoded as base64url without padding. It cannot redeem the code. Old clients can ignore it. |
| `expiresAt` | Expiry time in UTC, in RFC 3339 format. |
| `fingerprint` | The player's SPKI SHA-256 fingerprint, in 16 groups of 4 uppercase hex digits. |
| `origins` | HTTPS origins in the order below. Each uses the TLS listener's port. |
| `uri` | The QR payload. It uses `iglomusic://pair` with URL encoded query values. |

The `-pair-host` value comes first if set. Use a plain DNS name or an IP
address without a zone. The player refuses to start with an invalid host.
If HTTPS is bound to a specific IP, that IP is the only other address.
For a wildcard listener, the RFC 1918 IPv4 address used by the default route
comes next if available. Then come the other RFC 1918 IPv4 addresses from
interfaces that are up and running, in numeric order. The player skips
loopback, link-local and interfaces named `docker*`, `br-*`, `veth*` or `virbr*`.

The query holds `v=1`, `origin` set to the first origin, `fp` set to the 64
uppercase hex digits of the fingerprint without spaces, and `code` set to
the pairing code.

`POST /api/pair` returns 404 on HTTP. Over HTTPS, send `X-Iglo-Request: 1`
and `Content-Type: application/json`. Send a JSON `PairRequest` of at most
256 bytes with the `code` field. No Authorization header is needed. The
player accepts 16 ASCII characters, folds lowercase letters a to z to
uppercase and compares codes in constant time. A match uses up the code
and returns 200 with a `PairToken` containing the player's `token`, or an
empty string if no token is set.

The pairing response contract now includes an optional `library` object.
Old apps can ignore this field. The object contains `origin` and
`fingerprint` when `-library` is an HTTPS origin and
`-library-fingerprint` is set. It also contains `token` if
`-library-token-file` is set. The player reads that file when the phone
redeems the code so the phone gets the current token. A token file must
be a regular file of at most 4 KiB. After trimming surrounding spaces
and line endings, the token must contain at least 16 printable ASCII
characters. If the file cannot be read or is invalid, pairing still
returns the player token and omits the library object. The library
credentials are only returned after a successful redeem over HTTPS.
When the user accepts a library offer without a `token`, the phone removes
its saved library token.

A wrong, used or expired code returns 403. Five wrong tries cancel the
active code. The player allows 10 tries in any minute across all clients.
Further tries return 429 with `Retry-After` in seconds. If pairing is
blocked, show a new code on the TV and allow any `Retry-After` delay to pass.
The player never logs the code, either token or the library object.

`GET /api/pair/status/{status}` works on either listener. Use the `status`
ID from `PairCode` and send the usual Bearer token if one is set.
No `X-Iglo-Request` header is needed. A 200 response contains a
`PairStatus` with `state` and the code's original `expiresAt`.
Only `paired` includes `pairedAt`, the time of the successful redeem.
Both times use UTC in RFC 3339 format. The response omits the code,
token and QR URI.

| State | Meaning |
| --- | --- |
| `waiting` | The code is active. |
| `paired` | The phone redeemed this code successfully. |
| `expired` | The code went unused for 5 minutes or five wrong tries cancelled it. |
| `replaced` | A new code replaced this code while it was active. |

The player keeps each outcome for 10 minutes after the code stops being
active. It keeps at most eight entries, including the active code, and
drops the oldest when a new one would exceed that limit. An unknown ID returns 404.

While the QR is on screen, TV clients poll every 2 seconds. Stop polling
when the state changes from `waiting`. Treat 404 as `expired`.

## State

| Call | Answer |
| --- | --- |
| `GET /api/state` | `PlayerState`: state, track, position, queue, index, shuffle, repeat, volume, error, version |
| `GET /api/events` | Server-Sent Events. Each event is only the name `state`; read `/api/state` then. A comment every 30 seconds keeps it open. |

A client keeps a slow poll of `/api/state` too, about once a minute, because
streams drop.

## Playing

| Call | Body | What it does |
| --- | --- | --- |
| `POST /api/play` | `PlayRequest` | replaces the queue and plays `tracks[index]`; with `shuffle`, shuffles the rest after it |
| `POST /api/pause` | | pauses |
| `POST /api/resume` | | plays on from the same place |
| `POST /api/toggle` | | pause or resume, for one remote button |
| `POST /api/stop` | | stops; the queue stays |
| `POST /api/next` | | the next track; at the end, the first with repeat all, else stops |
| `POST /api/previous` | | the start of this track after 3 seconds, else the one before |
| `POST /api/seek` | `SeekRequest` | jumps within the track |
| `POST /api/jump` | `IndexRequest` | plays that place of the queue |

## The queue

| Call | Body | What it does |
| --- | --- | --- |
| `POST /api/queue/add` | `AddRequest` | adds at the end, or after the current track with `next` |
| `POST /api/queue/remove` | `IndexRequest` | removes a place; removing the current track plays the next |
| `POST /api/queue/move` | `MoveRequest` | moves a place |
| `POST /api/queue/clear` | | empties the queue and stops |
| `POST /api/shuffle` | `ShuffleRequest` | on: the rest of the queue in random order after the current track. Off: the order from before the shuffle, at the current track |
| `POST /api/repeat` | `RepeatRequest` | `off`, `one` or `all` |
| `POST /api/volume` | `VolumeRequest` | 0 to 100 |

Track IDs come from the library service. The player looks them up there with
`GET /api/tracks?ids=`.

## The library, through the player

`/library/...` passes on to the library service: `GET /library/api/albums` is
`GET /api/albums` of the library. The player adds the library's token, so the
phone never holds it. Playlist calls pass too, so the phone can edit them.

For an HTTPS library address, set `-library-fingerprint` to the library's
public key fingerprint. The player checks the same key for the proxy, track
lookups and audio streams. A different key makes the library unreachable
and upstream calls return HTTP 502.

## The phone page

`GET /` is a small web page for the phone, from files built into the player:
now playing with the cover, the queue, the library (artists, albums, genres,
playlists, BPM lists, search) and playlist editing. It uses only this API.

## What the player keeps

The queue, the place in it, the position, shuffle, repeat and volume are
saved in a state file when they change, at most once every 5 seconds while
playing. After a restart the player comes back paused at that place.
