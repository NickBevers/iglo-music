# Plan

Iglo-music plays the music library of [Iglo-OS](https://github.com/NickBevers/iglo-os)
on the TV, without Jellyfin or Kodi. It is light enough for a Raspberry Pi
and has no advanced features like suggested tracks.

## The parts

```
Iglo-OS, Music container                    Raspberry Pi 4, Pi OS Lite
┌─────────────────────────────┐             ┌──────────────────────────────┐
│ iglo-music (worker)         │             │ iglo-music-player            │
│   downloads into audio/     │             │   queue, shuffle, repeat     │
│                             │   HTTP      │   PCM to ALSA, HDMI          │
│ iglo-music-library          │◀────────────│   control API, phone page    │
│   index of audio/           │             │   screen: iglo-home          │
│   playlists/*.m3u8          │             │                              │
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
- **iglo-music-player** runs on the Pi as a service of its own, always on.
  It is one static Go binary without cgo. It keeps the queue and plays PCM to
  ALSA: HDMI, or a USB DAC or the 3.5 mm jack into a soundbar, so music can
  play with the TV off. It has a control API and serves a small web page for
  the phone, to browse and control.
- **The TV screen is [iglo-home](https://github.com/NickBevers/iglo-home)**,
  the TV app that replaces Kodi. Its Music screen browses the library and
  drives the player through the control API. Iglo-music draws nothing on the
  TV itself.

## Features

Version one:

- browse by artist, album, genre and playlist, and search;
- play, pause, next, previous and seek;
- a queue, with shuffle and repeat (one or all);
- playlists: make, rename, add, remove, reorder and delete;
- a now playing screen with the cover;
- the phone page with the same browsing and control.

BPM lists: the scan measures each song's tempo once, in Go (package
`tempo`), and the API lists songs in a range of BPM, in a genre if you like.

Later: a library visualiser, gapless playback, replay gain from tags, and
genres for songs without a genre tag (a MusicBrainz lookup, or set by hand).

Out: suggested or automatic tracks, streaming services, scrobbling.

## Order of work

1. The library service and its API, tested against sample files. (Done.)
2. The Iglo-OS change: the Music app installs and updates the library service,
   so it runs on the real library.
3. The player service: PCM from the API to ALSA, the queue, shuffle, repeat
   and the control API.
4. The phone page, on that control API.
5. The Music screen, in iglo-home.
6. Test the real library, Android controls and Iglo Home together on the Pi.
   See the [shared Pi test](../README.md#test-with-iglo-home).
7. Jellyfin's Music library goes, once the TV plays music without Kodi.

## Choices

- **Go, standard library only** where it can. Each dependency needs a reason.
- **No database.** A home library of a few thousand songs is a few MB in
  memory. The cache is JSON, written only when it changed.
- **FFmpeg on the server, not on the Pi.** The Music container has it already.
  The stream is about 1.5 Mbit/s, which any home network carries.
- **The share holds the truth.** Songs and playlists are files on the NAS.
  The cache can always be deleted and rebuilt.
