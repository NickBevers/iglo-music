# iglo-music

Plays the music library of [Iglo-OS](https://github.com/NickBevers/iglo-os) on
the TV, from a Raspberry Pi, without Jellyfin or Kodi. See
[docs/plan.md](docs/plan.md).

## The library service

`iglo-music-library` indexes a folder of songs and serves it over HTTP. It
needs `ffprobe` and `ffmpeg`.

```sh
go run ./cmd/iglo-music-library -library ~/Music/audio -playlists ~/Music/playlists -data /tmp/iglo-music
curl -s localhost:8790/api/status
```

| Flag | Default | What |
| --- | --- | --- |
| `-library` | `/data/music/audio` | the songs, read-only |
| `-playlists` | `/data/music/playlists` | the `.m3u8` playlists |
| `-data` | `/var/lib/iglo-music-library` | the cache and the covers |
| `-listen` | `:8790` | the address of the API |
| `-token-file` | none | a file with a token; then every request needs `Authorization: Bearer TOKEN` |

The API is in [docs/api.md](docs/api.md).

## Checks

```sh
gofmt -l . && go vet ./... && go test -race ./...
```

The tests that need FFmpeg skip without it.
