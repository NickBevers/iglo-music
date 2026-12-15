# Working on iglo-music

Iglo-music is a companion of [Iglo-OS](https://github.com/NickBevers/iglo-os).
Its rules hold here too, where they apply. [docs/plan.md](docs/plan.md) says
what the parts are and why. [PROMPT.md](PROMPT.md) is the brief for the work
that is next.

## The shape

- `api/`: the types of both APIs. Public, because iglo-home imports it.
  Change a type here and both sides see it; never copy them.
- `downloader/` holds the download service and its public types. The Iglo-OS
  manager, agent and development mock import this package.
- `cmd/iglo-music` runs the [download worker](docs/download-worker.md).
  Iglo-OS pins this module and builds the binary for the Music container
  (CT 105) on Linux amd64. The installer and systemd unit stay in Iglo-OS.
- `cmd/iglo-music-library`: the library service, in the Music container of
  Iglo-OS. Linux amd64. Done.
- `cmd/iglo-music-player`: the player on the Pi 4. Linux arm64, static, no
  cgo. Done.
- `internal/library`: the index of the songs, read with `ffprobe`.
- `internal/tempo`: the beat detector.
- `internal/playlist`: `.m3u8` playlists on the share.
- `internal/media`: FFmpeg for streams, covers and tempo samples.
- `internal/server`: the HTTP API of the library service.
- The player: `internal/player` (queue, state, playback loop),
  `internal/output` (the sound device), `internal/libclient` (the client of
  the library service), `internal/control` (the player's HTTP API and the
  library proxy), `internal/phone` (the phone page, embedded), `deploy/`
  (the systemd unit and the install script for Raspberry Pi OS Lite).
- `android/`: Iglo Music for Android. A native offline player with a remote
  mode for the Pi. See the milestones in [docs/plan.md](docs/plan.md).

## The contracts

- [docs/api.md](docs/api.md): the library service. Done; change it only with
  a reason, and keep old calls working.
- [docs/player-api.md](docs/player-api.md): the player. iglo-home builds its
  Music screen on it at the same time, so build it as written. When a call
  must change, change the doc and `api/player.go` in the same PR, and say so
  in the PR.

## Rules

- Standard library first. Each dependency needs a reason in the PR, and a
  license that is free and open source.
- Raise the `iglo-remote` version here before raising it in Iglo-OS.
  This ensures Iglo-OS builds the worker against a version this repo's
  CI has tested.
- No cgo anywhere. The player must build with
  `CGO_ENABLED=0 GOOS=linux GOARCH=arm64`. CI checks it.
- Keep it light: the player runs on a Pi next to iglo-home, the library
  service in a small container. Measure memory before and after a change that
  could grow it, and write the numbers in the PR.
- Write state files only when the state changes. Use `library.WriteFileAtomic`.
  The downloader saves its queue with `worker.Save` from `iglo-remote`
  because it shares the queue format and admission file with the Iglo-OS
  agent. Both functions write atomically.
- Paths from a request never leave the library folder. Test it.
- Tokens never go to logs, to the phone page or to a file in git.
- Every request that changes something needs `X-Iglo-Request: 1`.
- Tests use fakes for the outside world: an `httptest` library service, a
  fake output that collects samples, an injected clock. A test that needs
  FFmpeg or a real device skips without it.
- A test that reads a stream must not race its first event: take the first
  state before the stream opens.
- Checks: `gofmt -l .`, `go vet ./...`, `go test -race ./...` and the arm64
  build. CI runs them on every PR.

## Writing and Git

- No dashes as punctuation, short sentences, plain words. That covers code
  comments, docs, commits and PR descriptions.
- Commits: `type(scope): what changed`, with a body that says why. No Claude
  or Codex attribution.
- One branch and one PR per topic. Say in the PR what it builds on, what was
  tested and what wasn't. Nick merges: open the PR and stop there.
