# iglo-music

<img src="docs/logo/iglo-music-icon.svg" alt="The Iglo Music logo" width="96">

Plays the music library of [Iglo-OS](https://github.com/NickBevers/iglo-os)
without Jellyfin or Kodi. At home a Raspberry Pi plays it to the TV or a
soundbar. The Android app plays downloaded songs offline and controls the
Pi in remote mode. See [docs/plan.md](docs/plan.md).

| Part | Where | State |
| --- | --- | --- |
| The download worker | `cmd/iglo-music`, [downloader/](downloader/) | done |
| The library service | `cmd/iglo-music-library` | done |
| The Pi player and its phone page | `cmd/iglo-music-player`, [deploy/](deploy/README.md) | done |
| Iglo Music for Android | [android/](android/README.md) | native offline playback, downloads, playlists and Pi remote mode |

## The download worker

Iglo-OS pins this module and builds `iglo-music` for the Music container
(CT 105). The worker downloads tracks, albums and videos through the media
VPN. It stages them on SSD and publishes them to the Music share.
The [download worker guide](docs/download-worker.md) covers supported links,
queue controls, limits and VPN waits.

## The library service

`iglo-music-library` indexes a folder of songs and serves it over HTTP and HTTPS.
It needs `ffprobe` and `ffmpeg`.

```sh
go run ./cmd/iglo-music-library -library ~/Music/audio -playlists ~/Music/playlists -data /tmp/iglo-music
curl -s localhost:8790/api/status
```

| Flag | Default | What |
| --- | --- | --- |
| `-library` | `/data/music/audio` | the songs, read-only |
| `-playlists` | `/data/music/playlists` | the `.m3u8` playlists |
| `-data` | `/var/lib/iglo-music-library` | the cache, covers and TLS pair |
| `-listen` | `:8790` | the HTTP address of the API |
| `-listen-tls` | `:8792` | the HTTPS address of the API. An empty value turns TLS off |
| `-fingerprint` | `false` | print the TLS fingerprint and exit |
| `-token-file` | none | a file with a token; then every request needs `Authorization: Bearer TOKEN` |

The API is in [docs/api.md](docs/api.md).

## Test with Iglo Home

Use a Pi 4 running Raspberry Pi OS Lite 64 bit with SSH and `sudo` access.
Start the library in the Iglo-OS Music container. Follow the
[player installation guide](deploy/README.md) to connect the Pi player
to that library over HTTPS on port 8792. Set `LIBRARY_FINGERPRINT` in the
service settings or pass `-library-fingerprint` when running the player
directly. Select the intended ALSA output.

Pair the Iglo Music Android app with the Pi over HTTPS on port 8793.
Play a track through the TV or sound system. Install Iglo Home on the same
Pi and set its `music.url` to `http://127.0.0.1:8791`. If authentication is enabled,
use the player token for both clients. The library token belongs to the
player service.

Start an album from the TV, pause it from Android, then resume it from
the TV. Confirm both show the same track, queue and position. Leave the
TV Music screen and check that the track keeps playing. Record the result
using the [shared Pi test in Iglo Home](https://github.com/NickBevers/iglo-home/blob/main/docs/pi-test.md),
which also covers Jellyfin, the phone remote and Wolf.

## Checks

```sh
gofmt -l . && go vet ./... && go test -race ./...
```

The tests that need FFmpeg skip without it.

## Logo

The logo is in [docs/logo](docs/logo): `iglo-music-icon.svg` is the app icon on
its dark square, `iglo-music-mark.svg` is the mark alone, in the current text
colour.
