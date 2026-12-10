# Plan

Iglo-music plays the music library of [Iglo-OS](https://github.com/NickBevers/iglo-os)
on the TV, without Jellyfin or Kodi. It is light enough for a Raspberry Pi
and has no advanced features like suggested tracks.

## The parts

```
Iglo-OS, Music container                    Raspberry Pi 4, LibreELEC
┌─────────────────────────────┐             ┌──────────────────────────────┐
│ iglo-music (worker)         │             │ iglo-music-player            │
│   downloads into audio/     │             │   queue, shuffle, repeat     │
│                             │   HTTP      │   PCM to ALSA, HDMI          │
│ iglo-music-library          │◀────────────│   own UI on DRM/KMS          │
│   index of audio/           │             │   TV remote (CEC), controller│
│   playlists/*.m3u8          │             │   phone page                 │
│   PCM streams, covers       │             └──────────────────────────────┘
└─────────────────────────────┘                        ▲
                                                       │ HTTP
                                                     phone
```

- **iglo-music-library** runs on Iglo-OS, in the Music container. It indexes
  the songs in `audio/` of the Music share with `ffprobe`, and keeps the
  index in memory with a cache file, so a restart doesn't read every file
  again. Playlists are `.m3u8` files in `playlists/` of the share, readable by
  any player. It serves the library as JSON, the covers, and each song as raw
  PCM: 48 kHz, 16-bit, stereo, decoded by FFmpeg. The Pi then needs no
  decoder for M4A, Opus or anything else.
- **iglo-music-player** runs on the Pi. It is one static Go binary without
  cgo, so it runs on LibreELEC's read-only system from `/storage`. It keeps
  the queue, plays PCM to ALSA on HDMI and draws its own UI on the screen
  through DRM/KMS. The TV remote (HDMI-CEC, `/dev/cec0`) and the 8BitDo
  controller (evdev) drive it. It serves a small web page for the phone, to
  browse and control.
- **A Kodi add-on** starts the player. Kodi stops while it runs and comes back
  when it exits, as the Moonlight launcher does.

## Features

Version one:

- browse by artist, album, genre and playlist, and search;
- play, pause, next, previous and seek;
- a queue, with shuffle and repeat (one or all);
- playlists: make, rename, add, remove, reorder and delete;
- a now playing screen with the cover;
- the phone page with the same browsing and control.

Later: a library visualiser, gapless playback, and replay gain from tags.

Out: suggested or automatic tracks, streaming services, scrobbling.

## Order of work

1. The library service and its API, tested against sample files. (Started.)
2. The player without a screen: PCM from the API to ALSA, the queue, shuffle
   and the control API.
3. The phone page, on that control API.
4. The UI on DRM/KMS, with CEC and controller input.
5. The Iglo-OS change: the Music app installs and updates the library service.
   Jellyfin's Music library goes once the player replaces Kodi for music.
6. The Kodi launcher add-on.

## Choices

- **Go, standard library only** where it can. Each dependency needs a reason.
- **No database.** A home library of a few thousand songs is a few MB in
  memory. The cache is JSON, written only when it changed.
- **FFmpeg on the server, not on the Pi.** The Music container has it already.
  The stream is about 1.5 Mbit/s, which any home network carries.
- **The share holds the truth.** Songs and playlists are files on the NAS.
  The cache can always be deleted and rebuilt.
