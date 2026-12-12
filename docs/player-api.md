# The control API of the player

`iglo-music-player` runs on the Pi, always on, and plays what the library
service streams. Its API is the contract for the phone page and for
iglo-home's Music screen. The bodies are Go types in [api/player.go](../api/player.go),
so iglo-home imports them instead of copying.

JSON over HTTP, on port 8791 by default. With `-token-file`, every request
needs `Authorization: Bearer TOKEN`, except the phone page and its files.
Every request that changes something needs the header `X-Iglo-Request: 1`, so
another web page can't send one from the phone's browser. Errors are
`{"error": "..."}` with a fitting status.

## HTTPS

The same API, event stream and phone page are available over HTTPS on port
8793. The same token and request header rules apply. Port 8791 still serves
HTTP. Set `-listen-tls` to change the HTTPS address. Pass `-listen-tls=`
to turn HTTPS off.

Start the player with HTTPS enabled once to create the key. Run
`iglo-music-player -fingerprint` with the same `-state` setting and user
as the player. The command prints the SHA-256 hash of the certificate's DER
encoded SubjectPublicKeyInfo as 16 groups of 4 uppercase hex digits.
Clients compare that fingerprint when pairing and pin the public key before
sending the player token. The key pair lives in `tls/` beside the state file.
If state saves are disabled, the key pair uses the default state folder.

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
