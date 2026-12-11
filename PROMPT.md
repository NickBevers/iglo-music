# Iglo Music handoff

The Raspberry Pi boots into Iglo Home. The Iglo Music player starts as a
separate service, and the phone remote responds. Read [AGENTS.md](AGENTS.md),
the [plan](docs/plan.md) and the [player API](docs/player-api.md) before
changing playback or the phone app. Dashboard design and TV Music Queue and
Library screens belong to [Iglo Home](https://github.com/NickBevers/iglo-home).

## Todo in priority order

1. **Verify the phone controls on the Pi.** The compact track rows (#13) and
   the shared Pi test (#9) are merged. Run the
   [shared Pi test](README.md#test-with-iglo-home). On Android and the Pi,
   verify album browsing, queue edits, pause and resume, and volume. Confirm
   that reconnecting restores the current track, queue and position from the
   Pi. Record the tested builds and the results with the shared test notes.
2. **Build the offline Android app, one milestone at a time.** The milestones
   are in [docs/plan.md](docs/plan.md#milestones). The first is the online
   skeleton, briefed below: browse the library from a native app, no
   playback yet. HTTPS for the library comes second, then downloads and
   playback. What happens to the queue when switching between the phone and
   the Pi is decided: the app offers to move it.
3. **Investigate music volume, then improve track transitions.** Music
   sounded quieter than video on the same setup. Record the Pi output
   device, player volume and listening setup first. Use a tagged album to
   test ReplayGain and confirm louder tracks avoid clipping. Follow with
   a separate gapless playback change and test it on tracks that should
   join without a silence.

Keep phone and player changes compatible with the TV client. Use the
repository checks and one PR per topic.

## Brief: the native app skeleton

You build the first milestone of the native Iglo Music app for Android: a
Compose app that connects to the library service and browses it online. No
playback yet. Read these first, in this order:

1. [AGENTS.md](AGENTS.md): the layout and the rules. They are not optional.
2. [docs/plan.md](docs/plan.md): the product, the two modes, the milestones,
   and why. This is milestone 1.
3. [docs/api.md](docs/api.md) and [api/types.go](api/types.go): the library
   service you talk to. It is done; don't change it in this PR.
4. [android/README.md](android/README.md) and the code in `android/`: the
   app as it is, a WebView shell around the Pi's phone page.
5. The redesign, your visual reference:
   `android/app/src/main/java/com/nickbevers/iglomusic/ui/NativeStyle.kt`,
   `internal/phone/assets/app/app.css` and the screens in
   `internal/phone/assets/components/`.

### What exists

- The library service serves the library as JSON, covers in 160, 320 and 600,
  and each file with range requests. With `-token-file` every call needs
  `Authorization: Bearer TOKEN`. `go run ./cmd/iglo-music-library -library DIR
  -playlists DIR -data DIR -token-file FILE` runs it on any folder of songs;
  it needs FFmpeg.
- The Android app is a plain `android.app.Activity` with Views and no AndroidX
  library at all. It saves a player address, opens the Pi's phone page in a
  WebView, and has a theme setting (System, Light, Dark). `PlayerOrigin`
  checks a typed address. `NativeStyle` holds the colour tokens of the
  redesign for Light and Dark.
- The build: AGP 8.13, Kotlin 2.2, compileSdk and targetSdk 36, minSdk 26,
  JDK 17. CI runs only the Go checks.

### What to build

#### 1. Compose and the tokens

- Move the app to Jetpack Compose with Material 3, on a `ComponentActivity`.
  Kotlin 2 needs the Compose compiler Gradle plugin at the Kotlin version.
- A theme in `ui/theme`: the Light and Dark colours of `NativeStyle` and
  `app.css` as a Material colour scheme plus the extra tokens Material has no
  slot for (ember, surfaces, outline). Type sizes, radii and spacing from the
  custom properties in `app.css`. Plus Jakarta Sans for headings, with its
  OFL license file next to it, as the phone page has it.
- The theme setting keeps working: System, Light or Dark, kept between
  launches under the same preference as today.
- Keep each text pair at 4.5:1 and each control edge at 3:1, as the tokens
  were chosen for.

#### 2. The frame

- Bottom navigation with Home, Library and Downloads. Back works between
  tabs and inside them, and a tab keeps its scroll position.
- Leave a slot for the mini player above the bottom navigation. It stays
  empty in this milestone.
- Home shows an art led grid of albums from the library, as a placeholder
  until milestone 10. Downloads shows an empty state that says downloads come
  in a later update.
- An avatar menu at the top, as today, with Settings, Help and the library
  connection.

#### 3. Connecting to the library (`library`, `secure`)

- A connect screen: a home address, an away address (the library's Tailscale
  name) and the token. A bare host uses port 8790. Reuse the checks of
  `PlayerOrigin` for the addresses; don't copy them. The away address is
  optional.
- The client tries the home address first and the away address second, and
  remembers which one answered. See "How the phone reaches the library" in
  [docs/plan.md](docs/plan.md).
- The connect screen says plainly when the link is plain HTTP and therefore
  not encrypted. HTTPS for the library is milestone 2.
- The app tests the pair with `GET /api/status` and says plainly what went
  wrong: no route to the host, not a library service, or a wrong token (401).
- `TokenStore`: an AES key made in the Android Keystore, never exported. The
  token is encrypted with AES/GCM and only the ciphertext and its IV are
  stored. Behind an interface, so tests use a fake.
- The token goes only in the `Authorization` header. Never in a URL, a log, a
  crash message, saved instance state or Compose saved state. The field is a
  password field. Settings can replace or remove the token, never show it.
- A library client over `HttpURLConnection` and `org.json`, on a background
  dispatcher, with timeouts. It reads the types of `api/types.go`. It sends
  `X-Iglo-Request: 1` on any call that changes something, though this
  milestone makes none.

#### 4. Browsing online

- Library: Artists, Albums, Genres and Playlists, as in the redesign, with
  search over `GET /api/search`.
- The album grid and list rows show covers from
  `GET /api/albums/{id}/cover?size=320`, with the token. A small memory cache
  with a fixed budget, decoded to the size shown, loaded off the main thread.
  A missing cover shows the placeholder of the redesign.
- Pages for an artist (its albums), an album (its tracks in order), a genre
  (its albums) and a playlist (its tracks, read only).
- A library that doesn't answer shows a message with a Retry, never a crash
  or an empty screen without a word.

#### 5. The Pi remote stays

The WebView remote is how the phone reaches the Pi until milestone 9. Keep it
reachable from the avatar menu as "Pi remote", with its own saved address.
Move its code; don't rewrite it.

#### 6. CI

Add an Android job to `.github/workflows/checks.yml`: JDK 17, the Android
SDK, and `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`
in `android/`. The Go job stays as it is.

### Dependencies

Each one gets a line in the PR with its reason and its license. All of these
are Apache 2.0 and fit the private F-Droid repository:

- Compose (through its BOM), Material 3 and `activity-compose`: the UI.
- `navigation-compose`: the bottom navigation and Back.
- `lifecycle-viewmodel-compose`, if you need view models: state that lives
  through a rotation.
- Kotlin coroutines: the network work off the main thread.

Nothing else. No image library, no HTTP library, no JSON library, no Google
Play services. Room, WorkManager and Media3 come in later milestones.

### Not in this milestone

- Playback of any kind, the mini player, Now Playing and the queue.
- Downloads, Room, WorkManager and Media3.
- Making or editing playlists, and BPM lists.
- Remote mode in native screens. The WebView remote stays as it is.
- Any change to the Go code, the library API or the player API.
- The art led Home beyond the placeholder grid.

### Checks

- `cd android && ./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`
- Unit tests on the JVM for: the address checks for the library, the JSON
  reading of each type the app uses, the mapping of errors to messages, and
  that the token never shows up in a request URL or a string meant for a log.
  Use a fake `TokenStore` and a fake library over a local server.
- The Go checks still pass: `gofmt -l .`, `go vet ./...`,
  `go test -race ./...` and the arm64 build.

### Verify on the phone

1. Run the library service with a token file on a folder with a few albums,
   some with covers and one without.
2. Build the debug APK and install it over the old one with
   `adb install -r app/build/outputs/apk/debug/app-debug.apk`. The theme
   choice from the old app is still there.
3. Enter the library address with a wrong token: the app says the token is
   wrong. Enter the right one: Library opens. Enter a home address that
   doesn't answer and a working away address: the app falls back to the away
   address.
4. Browse artists, albums, genres and playlists. Open an album and an
   artist. Search for a known track. Covers load as you scroll, and the album
   without a cover shows the placeholder.
5. Rotate the phone and switch between tabs: nothing reloads that was shown,
   and each tab keeps its place. Press Back at each layer.
6. Switch Light, Dark and System in Settings. Check both palettes on Home,
   Library and an album page.
7. Turn on TalkBack. Each tab, cover and row has a name, headings read as
   headings, and every target is at least 48 by 48 dp.
8. Stop the library service: the app shows a message with Retry. Start it
   and Retry.
9. Force stop the app and open it again: it connects without asking for the
   token. Run `adb logcat -d | grep -i <part of the token>`: nothing.
10. Open the Pi remote from the avatar menu: the old remote still works.
11. Memory: `adb shell dumpsys meminfo com.nickbevers.iglomusic.debug` at
    idle on Library, and after scrolling the album grid to the end. Write
    both in the PR next to the same numbers for the WebView app of 0.1.2.

### Done means

- Every point above works on a real phone, and the PR says which phone and
  Android version.
- The checks pass locally and in CI.
- The PR says what it builds on, what was tested and what wasn't, each new
  dependency with its reason and license, and the memory numbers.
- Nothing is merged by an agent. Nick merges.
