# Iglo Music handoff

The Raspberry Pi boots into Iglo Home. The Iglo Music player starts as a
separate service, and the phone remote responds. Read [AGENTS.md](AGENTS.md)
and the [player API](docs/player-api.md) before changing playback or the
phone app. Dashboard design and TV Music Queue and Library screens belong
to [Iglo Home](https://github.com/NickBevers/iglo-home).

## Todo in priority order

1. **Finish and verify the phone controls.** Pick up the compact track rows
   in [PR 13](https://github.com/NickBevers/iglo-music/pull/13). Reuse the
   shared test notes in [PR 9](https://github.com/NickBevers/iglo-music/pull/9).
   On Android and the Pi, verify album browsing, queue edits, pause and
   resume, and volume. Confirm that reconnecting restores the current
   track, queue and position from the Pi. Record the tested builds and
   results in the PR.
2. **Build the first offline Android release.** Start from the design in
   [PR 12](https://github.com/NickBevers/iglo-music/pull/12). The first slice
   downloads one album, plays it in airplane mode after an app restart,
   and supports lock screen playback controls. Then add playlists and the
   output switch between the phone and Pi. Agree on what happens to the
   queue when switching outputs before implementing that part.
3. **Investigate music volume, then improve track transitions.** Music
   sounded quieter than video on the same setup. Record the Pi output
   device, player volume and listening setup first. Use a tagged album to
   test ReplayGain and confirm louder tracks avoid clipping. Follow with
   a separate gapless playback change and test it on tracks that should
   join without a silence.

Keep phone and player changes compatible with the TV client. Use the
repository checks and one PR per topic.

## Original implementation brief

The following sections record the original player and phone page build.

You build `iglo-music-player`, the music player on the Raspberry Pi 4, and
its phone page. Read these first, in this order:

1. [AGENTS.md](AGENTS.md): the layout and the rules. They are not optional.
2. [docs/plan.md](docs/plan.md): what iglo-music is and why.
3. [docs/player-api.md](docs/player-api.md) and [api/player.go](api/player.go):
   the contract you build. iglo-home builds against it at the same time.
4. [docs/api.md](docs/api.md) and `internal/server`: the library service the
   player streams from. It is done and tested; read it for the style.

## What exists

The library service is done: it indexes the songs, measures their tempo, and
serves artists, albums, genres, search, BPM lists, playlists, covers and each
song as raw PCM (48 kHz, signed 16-bit little endian, stereo) with seeking.
`go run ./cmd/iglo-music-library -library DIR -playlists DIR -data DIR` runs
it on any folder of songs; it needs FFmpeg.

## What to build

### 1. The player core (`internal/player`, `internal/libclient`)

- A client of the library service with the types of `api`.
- The queue and its rules exactly as `docs/player-api.md` says: play, next,
  previous (restart after 3 seconds), jump, add, add next, remove, move,
  clear, shuffle on and off (off restores the order from before), repeat
  off, one and all.
- The playback loop: open `GET /api/tracks/{id}/pcm?start=` of the current
  track, scale the samples by the volume, write them to the output, and go on
  to the next track at the end. Seek is a new stream from the new place.
  Pause stops writing and closes the stream; resume opens it again at the
  heard position.
- The position is what was heard: samples written minus what the output
  still buffers.
- State is saved as the contract says, and restored paused after a restart.
- A library that doesn't answer sets `error`, waits and tries again; it
  never crashes the player.
- Every change raises `version` and wakes the event stream.
- Test it all with a fake library (`httptest`, serving a sine as PCM), a fake
  output that collects samples, and an injected clock. Test the queue rules
  as a table.

### 2. The sound output (`internal/output`)

- An `Output` interface: write PCM, how much it buffers, close.
- The first implementation pipes into `aplay` (alsa-utils, on Raspberry Pi
  OS Lite): `aplay -D DEVICE -t raw -f S16_LE -r 48000 -c 2` with a buffer of
  about 200 ms. No cgo. Check the flags against the alsa-utils version that
  Raspberry Pi OS Lite (Debian 13) ships, and write the version and date in
  a comment.
- `-device` picks the ALSA device: HDMI by default, or a USB DAC or the
  headphone jack, so music can play with the TV off.
- A pure Go ALSA output through `/dev/snd` ioctls may come later. Leave room
  for it behind the interface; don't build it now.

### 3. The control API (`internal/control`, `cmd/iglo-music-player`)

- Every call of `docs/player-api.md`, with the token, `X-Iglo-Request` and
  the error format of the library service.
- `GET /api/events` as Server-Sent Events that name `state` only.
- `/library/...` as a proxy to the library service that adds its token.
- Flags: `-library URL`, `-library-token-file`, `-device`, `-listen :8791`,
  `-state FILE`, `-token-file`.

### 4. The phone page (`internal/phone`)

- Plain HTML, CSS and JavaScript, embedded with `embed`. No npm, no build
  step, no framework. It must stay small and load fast on a phone.
- Screens: now playing (cover, title, artist, position, play and pause, next,
  previous, seek, shuffle, repeat, volume), the queue (jump, remove, move,
  clear), the library (artists, albums, genres, playlists, BPM lists with a
  range picker, search), and playlist editing (make, rename, add to, remove
  from, reorder, delete, save a BPM list as a playlist).
- It uses the event stream and falls back to a slow poll.
- Mobile first, readable in the dark, WCAG 2.2 AA: real buttons, labels,
  focus that shows, contrast, and targets of at least 44 by 44 pixels.

### 5. Deploy (`deploy/`)

- A systemd unit for Raspberry Pi OS Lite: its own user in the `audio`
  group, `Restart=on-failure`, a memory limit, and the hardening of the
  Iglo-OS units (`NoNewPrivileges`, `ProtectSystem=strict`, and so on).
- `deploy/install.sh`: installs the arm64 binary and the unit, makes the
  user and the state folder, and asks for the library address. Bash, `set
  -euo pipefail`, checked with ShellCheck.

## How to split the work

Use subagents, each on its own branch and its own PR, in this order of
dependency:

1. **Core**: `internal/libclient` and `internal/player`, with the fake output.
2. **Output**: `internal/output`, in parallel with the core; it only needs
   the interface, which the core agent writes first and pushes early.
3. **Control**: `internal/control` and the command, once the core's methods
   exist.
4. **Phone page**: `internal/phone`, in parallel with control, against the
   contract; it can run against a small fake of the control API meanwhile.
5. **Deploy**, last.

One coordinator agent keeps the order, reviews each PR against AGENTS.md and
the contract, and runs the checks before a PR is opened. Subagents don't
change the contract on their own; they tell the coordinator.

## Done means

- Every call of `docs/player-api.md` works and is tested.
- `go test -race ./...`, `go vet`, `gofmt` and the arm64 build pass.
- Played end to end on a laptop: the library service on a folder of songs,
  the player with a fake or real output, the phone page in a browser.
- Each PR says what was tested and what wasn't, with memory numbers for the
  player at idle and while playing.
- Nothing is merged by an agent. Nick merges.

## Not now

The Iglo-OS change that installs the library service is a separate task in
the iglo-os repository. The Music screen on the TV is iglo-home's work.
Gapless playback, replay gain and genre lookups are later.
