# Working on iglo-music

Iglo-music is a companion of [Iglo-OS](https://github.com/NickBevers/iglo-os).
Its rules hold here too, where they apply. [docs/plan.md](docs/plan.md) says
what the parts are and why.

## The shape

- `cmd/iglo-music-library`: the library service, in the Music container of
  Iglo-OS. Linux amd64.
- `cmd/iglo-music-player`: the player on the Pi 4. Linux arm64, static, no cgo.
- `internal/library`: the index of the songs, read with `ffprobe`.
- `internal/playlist`: `.m3u8` playlists on the share.
- `internal/server`: the HTTP API of the library service.
- `internal/api`: the types that the library service and the player share.

## Rules

- Standard library first. Each dependency needs a reason in the PR, and a
  license that is free and open source.
- Keep it light: the player runs on a Pi next to nothing else, the library
  service in a small container. Measure memory before and after a change that
  could grow it.
- Write state files only when the state changed, and atomically.
- Paths from a request never leave the library folder. Test it.
- Checks: `gofmt -l .`, `go vet ./...` and `go test -race ./...`.

## Writing and Git

- No dashes as punctuation, short sentences, plain words. That covers code
  comments, docs, commits and PR descriptions.
- Commits: `type(scope): what changed`, with a body that says why. No Claude
  attribution.
- One branch and one PR per topic. Nick merges.
