# Plan

Iglo-music plays the music library of [Iglo-OS](https://github.com/NickBevers/iglo-os)
without Jellyfin or Kodi. It has two ways to listen:

- **On the phone.** Iglo Music for Android is a full music player that works
  offline. It plays songs it downloaded from the library, like a music app
  with downloads, and it needs no network to play them.
- **At home, on the Pi.** The Pi player plays to the TV or a soundbar. The
  phone app, iglo-home on the TV and a web page in any browser control it.

Both ways share one app on the phone. A switch picks where the music plays.
Everything stays light, and there are no advanced features like suggested
tracks.

## The parts

```
Iglo-OS, Music container                    Raspberry Pi 4, Pi OS Lite
┌─────────────────────────────┐             ┌──────────────────────────────┐
│ iglo-music (worker)         │             │ iglo-music-player            │
│   downloads into audio/     │             │   queue, shuffle, repeat     │
│                             │   HTTPS     │   PCM to ALSA, HDMI          │
│ iglo-music-library          │◀────────────│   control API, phone page    │
│   index of audio/           │             │   screen: iglo-home          │
│   playlists/*.m3u8          │             │                              │
│   files, PCM, covers        │             └──────────────────────────────┘
└─────────────────────────────┘                        ▲
               ▲                                       │ HTTPS, remote mode
               │ HTTPS: browse, download,              │
               │ sync playlists                        │
               │ (home Wi-Fi or Tailscale)             │
┌──────────────┴───────────────────────────────────────┴────────┐
│ Android phone: Iglo Music                                     │
│   Compose UI: Home, Library, Downloads, mini player, Now      │
│   Playing with Up next                                        │
│   local mode: Media3 plays downloads, in a foreground service │
│   remote mode: the same UI drives the Pi player               │
│   Room: library cache, downloads, playlists, queue            │
│   app storage: song files and covers                          │
│   Android Keystore: the key that guards the tokens            │
└───────────────────────────────────────────────────────────────┘
```

- **iglo-music-library** runs on Iglo-OS, in the Music container. It indexes
  the songs in `audio/` of the Music share with `ffprobe`, and keeps the
  index in memory with a cache file, so a restart doesn't read every file
  again. Playlists are `.m3u8` files in `playlists/` of the share, readable by
  any player. It serves the library as JSON, covers in three sizes, each song
  as raw PCM for the Pi (48 kHz, 16-bit, stereo, decoded by FFmpeg), and each
  song as its original file with range requests, for the phone. The API is in
  [api.md](api.md).
- **iglo-music-player** runs on the Pi as a service of its own, always on.
  It is one static Go binary without cgo. It keeps the queue and plays PCM to
  ALSA: HDMI, or a USB DAC or the 3.5 mm jack into a soundbar, so music can
  play with the TV off. It has a control API, described in
  [player-api.md](player-api.md), and serves a small web page that works as a
  remote in any browser.
- **The TV screen is [iglo-home](https://github.com/NickBevers/iglo-home)**,
  the TV app that replaces Kodi. Its Music screen browses the library and
  drives the player through the control API. Iglo-music draws nothing on the
  TV itself.
- **Iglo Music for Android** lives in `android/`. The native app plays
  music offline and controls the Pi.

## The Android app

### Two modes, one UI

- **Local mode** is the default. The phone plays its own downloads with
  Media3 (ExoPlayer and a MediaSession) in a foreground service. The
  notification, the lock screen, Bluetooth and headset buttons all control
  it, and it follows audio focus: it pauses for a call and ducks for a
  navigation prompt.
- **Remote mode** uses the same screens to control the Pi over HTTPS.
  The phone pairs with the Pi on port 8793 and pins its public key. Sound
  comes from the Pi. Pi controls stay inside the app. A Pi notification and
  lock screen controls are outside this milestone.

The screens do not know which mode runs. They talk to one playback interface
with two implementations: one over the Media3 session, one over the player
API and its event stream. The queue rules are the ones in
[player-api.md](player-api.md) in both: previous restarts the track after 3
seconds, shuffle off restores the order from before, repeat is off, one or
all. So a user sees the same behaviour in both modes.

The switch sits where the user expects an output picker: in the mini player
and in Now Playing. When the mode changes, the app offers to move the queue
and the position: "Continue on the Pi?" or "Continue on this phone?". With
**Move the queue**, the app keeps the current play order and position,
turns shuffle off, and stops the first player. With **Keep both queues**,
each player keeps its own queue. The phone can stream a song it has not
downloaded if streaming is enabled. The app lists any songs it skips.
In remote mode, the phone's volume keys adjust the Pi from the app.

The Pi keeps serving its own phone page for browsers, so a laptop or a
guest's phone can still control it. It gets light upkeep, not new features.

### The feel

The app follows the patterns of a modern music app such as YouTube Music, not
its branding or its exact look:

- bottom navigation: Home, Library, Downloads (the names are a proposal);
- a mini player above the bottom navigation, on every screen;
- Now Playing, opened from the mini player, with Up next as a drawer;
- an art led Home: large covers, few words.

The reference for the native screens is the redesign in #11: the Light and
Dark palettes in `android/app/src/main/java/com/nickbevers/iglomusic/ui/theme/IgloTheme.kt`
and `internal/phone/assets/app/app.css`, the Library grid, the mini player,
Now Playing with swipes over the cover, the queue drawer with a partial and an
expanded height, the long press row menu with Move up, Move down and Remove,
and the confirmation before Clear queue. Every text pair meets 4.5:1 and
every control edge 3:1, as there. The headings use Plus Jakarta Sans, under
the SIL Open Font License, as the phone page does.

### How the phone reaches the library

The phone talks straight to iglo-music-library. It knows two addresses:

- a **home address**, used on the home network, where Tailscale stays off;
- an **away address**, the library's Tailscale name, used everywhere else.

The app tries the home address first and falls back to the away address. It
remembers which one answered and tries that one first next time. The user
enters both addresses and the library token once. The phone uses:

- `GET /api/status` to see whether the library is reachable, and its
  `scanned` time to tell whether anything may have changed since the last
  sync;
- the library calls (`/api/artists`, `/api/albums`, `/api/genres`,
  `/api/playlists`, `/api/search` and the views of each) to browse online;
- `GET /api/tracks/{id}/file` to download a song as it is, with range
  requests, so a download resumes where it stopped;
- `GET /api/albums/{id}/cover?size=` to fetch a cover in 160, 320 or 600;
- the playlist calls to sync playlists both ways.

In remote mode the phone also talks to the player, on its own address with
the player token. It browses the library directly then too, so there is one
library client, not two.

### What the phone stores

All of it lives in app storage. The app needs no storage permission, and the
files go when the app is uninstalled.

- **Room** holds the library cache for what was browsed or downloaded
  (tracks, albums, artists, playlists as the API sends them), the pins (what
  the user chose to download), the state of each file download, the local
  playlists with the version they were based on, and the queue with its
  position, so playback comes back after a restart.
- **Song files** go in the app's files folder, one file per track ID, in the
  format the library holds. A download writes to a partial file first and
  renames it when it is complete.
- **Covers** are kept at 320 for lists and grids and at 600 for Now Playing.
  160 is for the smallest rows if 320 turns out to be heavy.
- **Settings** (mode, theme, Wi-Fi only, streaming on mobile data, the two
  addresses) are plain preferences.
- **Tokens** are encrypted, see below. `allowBackup` stays off, so none of it
  goes to a cloud backup.

### Downloads

- The user downloads chosen items only: a song, an album, an artist or a
  playlist. There is no "download everything". Nick listens by song more than
  by album, so a single song downloads on its own, as in YouTube Music, from
  the menu on any track row.
- A downloaded item is a pin, and every pin follows the library. A pinned
  playlist gets the songs added to it on the share. A pinned album picks up
  added or retagged tracks. A pinned artist gets new albums as they arrive.
  Songs that left a pin are deleted from the phone at the next sync.
  A moved or renamed file keeps its download if its tags match one song.
- A song file is kept while at least one pin needs it. Removing a pin
  deletes only the files that no other pin needs.
- Downloads default to Wi-Fi only (an unmetered network). A setting allows
  mobile data. Browsing and playlist sync are small and run on any network.
- Downloads run in WorkManager, so they survive the app closing and the
  phone restarting. A download that stops resumes with a range request from
  the size of the partial file, with `If-Range` so a song that changed on the
  share starts over. The library serves files with `http.ServeContent`, which
  supports both.
- A finished download is checked against the length the library sent before
  it counts.
- Downloads shows what is pinned, what is waiting, the space used, and a way
  to remove a pin.
- Pins sync every 6 hours on any network, or when you tap Sync now. Sync skips
  a library that is empty, scanning or reporting an error. If a pinned item
  is gone, Downloads marks it as missing and keeps its files on the phone.

### Streaming

When the library is reachable, the phone may also play a song it has not
downloaded, from `GET /api/tracks/{id}/file`. Media3 reads it with range
requests and the token in the header. Streaming defaults to Wi-Fi only; a
setting allows mobile data, off by default. When the library can't be
reached, songs that are not downloaded show dimmed and can't be played.
Streaming uses a library address with pinned HTTPS.

#### Formats

With Media3 1.11 on Android 8.0 and later, the app plays AAC in `.m4a` or
`.mp4`, ADTS AAC in `.aac`, MP3 in `.mp3`, PCM in `.wav`, and Ogg Vorbis
or Opus in `.ogg`, `.oga` or `.opus`. The file still needs a supported
codec and profile. For example, Android lists xHE-AAC from Android 9.

The app uses Media3's built-in extractors for native `.flac` and Ogg FLAC.
They pass FLAC frames to a decoder. Android's media formats table lists a
platform FLAC decoder from Android 3.1 for mono or stereo at up to 48 kHz.
The Media3 guide says the platform codec it relies on is required from
Android 8.1 (API 27). On Android 8.0 (API 26), that codec depends on the
device. The app dims and skips `.wma`, `.aiff` and `.aif`. Media3 1.11 has
no default AIFF extractor and lists no WMA support.

See [Media3 supported formats](https://developer.android.com/media/media3/exoplayer/supported-formats#progressive-container-formats)
and [Android media formats](https://developer.android.com/media/platform/supported-formats#audio-formats).

### Playlists offline

Playlists can be made, renamed, edited and deleted on the phone, offline. The
change is kept in Room with the version of the playlist it started from. The
next time the phone reaches the library, it sends its changes:

- changed only on the phone: the phone writes it;
- changed only on the share: the phone takes it;
- changed in both places: the app asks which to keep, the phone's or the
  share's, and shows both track lists. Nothing is merged without asking.

The phone checks for duplicate names without matching case and allows up to
10,000 tracks per playlist. If the share rejects a save, the phone keeps its
edits and offers both copies. The conflict sheet shows which copy each action
keeps.

After a scan, the phone refreshes clean playlists so they pick up moved
songs even if the playlist file stayed the same. If a save reply is lost, the
phone accepts the share's copy when the name and ordered track IDs match.
If a create reply is lost, the phone can attach to a matching empty playlist
on the share. A name already used by another share playlist is a conflict
and the app asks for another name.

Deleting a playlist on the phone removes its pin right away. Songs that
another pin needs stay on the phone. If the share deletes a playlist,
Downloads marks the pin as missing and keeps its files.

#### What the playlist API provides for offline edits

The library service keeps old calls working. See [api.md](api.md) for the
playlist contract.

- **Versions.** List and detail calls return a hash of the playlist file's
  bytes as its version. The detail call also sends it as an `ETag`. The app
  sends the version in `If-Match` on PUT, rename or DELETE. A change on the
  share gives a 412 with the current playlist, and nothing is written. PUT
  and rename return the saved version.
- **Renames.** The library keeps a stable playlist ID in its data folder. It
  survives an API rename and an unambiguous rename on the share. The phone
  keys its copy on that ID, then uses the current name for API calls.
- **Songs that left the library.** A scan can recognize a move and resolve
  the old line to the new track. The next save writes the new path. If a
  song is still unavailable, the phone can show its title greyed out in
  place. An exact PUT keeps the unavailable lines the phone sends, in that
  order, and removes any it leaves out.

### The token

The phone needs the library token to browse and sync, and the player token in
remote mode.

- Each token is encrypted with an AES key that lives in the Android Keystore
  and can't leave it. Only the encrypted token is stored. The platform API is
  enough; no extra library.
- A token goes only in the `Authorization` header. Never in a URL, a log,
  a crash report, saved UI state, a notification or a file in git.
- The token field is a password field. The app never shows a saved token
  again; it can only be replaced or removed.
- This changes one rule of the remote. Until now the phone never held the
  library token, because the player's `/library/...` proxy added it. The
  phone now holds it, so a lost phone means a new library token. The Pi's
  phone page in a browser keeps using the proxy.
- See the next section for the link itself.

### Library connections at home

The library serves HTTPS on port 8792. It creates a self-signed certificate
and keeps its key in the data folder. The phone pins the public key after
the user checks its fingerprint. The Pi uses the fingerprint set at install
for library requests, including the proxy and audio streams. Both refuse a
different key.

Plain HTTP stays available on port 8790 for existing clients. Anyone who
can intercept that traffic can read the library token and use it to browse
or download the library and edit or delete playlists. The Pi warns at
startup if it is configured to send the library token over HTTP. Away from
home, Tailscale encrypts the link.
- **Outside this repository:** keep guests on a guest network, apart from
  the network the library is on.

### Dependencies

Each one is Apache 2.0, from AndroidX or Kotlin, and builds from source, so
the app stays fit for the private F-Droid repository. No Google Play
services, no trackers, no closed parts.

| Dependency | Why |
| --- | --- |
| Jetpack Compose (with Material 3) | the UI; the redesign's screens are easier to build and test in Compose than in Views |
| Media3 ExoPlayer and Session | playback, the MediaSession, the notification, Bluetooth and headset buttons and audio focus, which the platform alone makes hard |
| Room | the local data, with queries that Compose can watch and with migrations |
| WorkManager | downloads and sync that survive the app and a restart, with a Wi-Fi only constraint |
| Navigation for Compose | the bottom navigation and Back between screens |
| Kotlin coroutines | the async work that the above already use |

HTTP uses the platform's `HttpURLConnection`, and JSON uses the platform's
`org.json`, until a measured reason says otherwise. Covers load through a
small cache of our own first; an image library is a later choice with its
own reason.

Keep it light. Measure memory with `adb shell dumpsys meminfo` at idle, while
browsing and while playing, before and after a change that could grow it, and
write the numbers in the PR.

## Features

Done:

- browse by song, artist, album, genre and playlist, and search;
- play, pause, next, previous and seek on the Pi;
- a queue, with shuffle and repeat (one or all);
- playlists: make, rename, add, remove, reorder and delete;
- now playing with the cover;
- the redesigned phone page on the Pi and native remote mode in the Android app;
- BPM lists: the scan measures each song's tempo once, in Go (package
  `tempo`), and the API lists songs in a range of BPM, in a genre if you like.

Next, on the phone: Home and the release build.

Later: BPM lists on the phone, a library visualiser, gapless playback, replay
gain from tags, and genres for songs without a genre tag (a MusicBrainz
lookup, or set by hand).

Out: suggested or automatic tracks, streaming services, scrobbling, and
importing downloads from streaming apps. YouTube Music, Spotify and the like
keep their downloads encrypted in private app storage. Getting them out
means breaking copy protection. Files bought as files (Bandcamp, Qobuz,
7digital) or ripped from CDs work through milestones 12 and 13.

## What is done

- **The library service** and its API, tested against sample files,
  with tempo in #1 and covers in three sizes in #10.
- **The Pi player**: the core, the ALSA output, the control API, the phone
  page and the install for Raspberry Pi OS Lite (#4 to #8).
- **The remote redesign**: the Pi's phone page opens to Library (#11).
- **Milestone 9: Android remote mode.** The app pairs with the Pi over HTTPS
  on port 8793 and switches playback from the output button. Handoff keeps
  the current play order with shuffle off. The phone's volume keys adjust
  Pi volume in remote mode. A Pi notification and lock screen controls come
  later. The WebView shell was removed. The Pi still serves its phone page
  to browsers on port 8791.

Outside this repository: the Iglo-OS change that installs the library service
in the Music container, and the Music screen in iglo-home.

Alongside the phone work, outside the milestones below:

- **The shared Pi test.** Test the real library, the Android controls and
  Iglo Home together on the Pi. See the
  [shared Pi test](../README.md#test-with-iglo-home).
- **Jellyfin's Music library goes**, once the TV plays music without Kodi.

## Milestones

Each milestone is one branch and one PR. The order puts something usable on
the phone early and keeps the risky parts small.

1. **The native app skeleton.** Compose, the design tokens in Light and Dark,
   bottom navigation, connecting to the library with the token in the
   Keystore, and browsing the library online. No playback. The WebView remote
   stays reachable from the app until milestone 9. The Android build joins
   CI. See [PROMPT.md](../PROMPT.md).
2. **HTTPS for the library.** TLS in the library service with a self-signed
   certificate, and pinning in the app, as described above. Go and Android in
   one PR, since neither half is useful alone. Old plain HTTP clients keep
   working.
3. **Downloads.** Pins for albums, artists and playlists that follow the
   library, Room, WorkManager, Wi-Fi only, resume with ranges, covers, and
   the Downloads screen with the space used.
4. **Local playback.** The Media3 service with the notification, the lock
   screen, Bluetooth and headset buttons and audio focus. The mini player
   and Now Playing, for downloaded songs, and streaming of the rest when the
   library is reachable. Check here which formats the library holds against
   what Media3 plays on the phone's Android versions.
5. **The queue.** Up next as a drawer with its two heights, the long press
   menu, Clear queue with its confirmation, shuffle and repeat by the rules
   of the player API, and the queue restored after a restart.
6. **Pinned items stay in sync.** A periodic sync when the library is
   reachable: new songs come down, songs that left a pin go.
7. **Playlist versions and IDs in the library service.** The API changes
   above, in Go, with tests, in `api/types.go` and [api.md](api.md): a
   version and `If-Match`, a stable `id`, and keeping unavailable lines on
   `PUT`. Old calls keep working. This can run in parallel with 3 to 6.
8. **Playlists offline.** Make and edit playlists on the phone, sync them
   back with `If-Match`, and the dialog that asks which to keep.
9. **Remote mode.** The switch, the offer to move the queue, the player API
   client with the event stream and the slow poll, and the player token in
   the Keystore. The native controls replace the WebView shell. Browsers
   still use the Pi's phone page.
10. **Home.** The art led Home from what the phone knows: recently played,
    downloads, playlists. Denser than today: smaller cards, more rows on a
    screen, shelves and a grid of quick picks, with YouTube Music's density
    as the model and Iglo's own look.
11. **A release.** The release build for the private F-Droid repository, the
    memory numbers, and the README for testing on the phone.
12. **Local files.** Play music files that are already on the phone, from
    Android's shared audio or a folder the user picks, next to the library
    downloads. Browse, search, the queue and playlists treat them like any
    other song. The app also works with no library at all, which makes a
    public release as a player for local files possible.
13. **Upload to the library.** Send local files from the phone to the share
    of the Music container, so the library, the Pi and every phone see them.
    A new upload call in the library service, in Go and in
    [api.md](api.md), with `X-Iglo-Request: 1`. It keeps files inside the
    library folder, refuses names it would overwrite, and checks the format
    with `ffprobe` before the scan picks the file up.
14. **A token per phone.** Today every paired phone gets the player's one
    token, which Iglo Home uses too, so a lost phone can only be shut out by
    changing the token everywhere. QR pairing makes a token for that phone
    alone, stored with the phone's name and only as a hash in the player's
    state. Iglo Home lists the paired phones in its Music settings and can
    remove one. The main token stays for Iglo Home and manual pairing. The
    player, the app and Iglo Home each change, in their own PRs. Old phones
    keep working with the main token.
    The library gets its own one-time pairing codes and a QR on the
    Iglo-OS admin page. A phone can pair with the library without the TV.
    Each phone gets a library token that can be revoked on its own.
    The library is secured by tokens, never by IP address, so the same
    rules hold for anyone who runs their own Iglo-OS:
    - **A token by default.** Iglo-OS makes a random library token when it
      installs the Music app, so no library runs open and uploads work
      from the start.
    - **One token per phone.** The library keeps each phone's token only
      as a hash, with the phone's name, and can remove one without the
      others pairing again.
    - **Tokens only over HTTPS.** The library refuses a request that
      carries a token over plain HTTP from another machine, because anyone
      on the network could read it there.

## Choices

- **Go, standard library only** where it can, on the server and the Pi. Each
  dependency needs a reason.
- **No database on the server.** A home library of a few thousand songs is a
  few MB in memory. The cache is JSON, written only when it changed. The
  phone uses Room, because it keeps state of its own: downloads, pins, edits
  made offline.
- **FFmpeg on the server, not on the Pi.** The Music container has it already.
  The stream is about 1.5 Mbit/s, which any home network carries.
- **Original files on the phone, not PCM.** The phone decodes, so a download
  is the size of the song on the share, not the several times larger PCM stream.
- **The share holds the truth.** Songs and playlists are files on the NAS.
  The caches, on the server and on the phone, can always be deleted and
  rebuilt. The one exception is a playlist edit the phone has not sent yet;
  the app says so before it lets the user delete it.

## Decided

Decided on 2026-12-11:

- **The queue across modes:** the app offers to move the queue and the
  position when the mode changes.
- **Streaming:** allowed when the library is reachable, Wi-Fi only by
  default, with a setting for mobile data.
- **Pins:** albums and artists follow the library, like playlists.
- **Addresses:** a home address without Tailscale, and the Tailscale name
  away from home. This makes HTTPS for the library milestone 2.
- **Playlist renames:** the library gives playlists a stable `id`.
- **Songs that left the library:** their lines stay, greyed out on the phone.
- **The Pi's phone page:** it stays for browsers.

Decided on 2026-12-12:

- **Local files and upload** join the plan as milestones 12 and 13, after
  the milestones before them.
- **Home** takes its density from YouTube Music. Designs from Stitch may
  come later.

Decided on 2026-12-13:

- **Pairing with a QR code** on the TV, holding the address, the fingerprint
  and a one-time code, not the token (#34, #35).
- **A token per phone** joins the plan as milestone 14.

Decided on 2026-12-15:

- **Phone folders** come from the Storage Access Framework, picked by the
  user. Phone songs mix into the library lists with a phone icon and an
  "On this phone" filter.
- **Uploads** land under album artist and album, skip songs the library
  already has, and always need the library token.
- **Library security** rests on tokens, not on addresses (milestone 14).

## Open questions

- **The library's reach.** Can the phone reach the library port at home and
  over Tailscale today? That is Iglo-OS work. Check it before milestone 1 is
  tested on the phone; until then, test against a library service on a
  computer on the home network.
