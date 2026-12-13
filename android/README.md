# Iglo Music for Android

Iglo Music plays downloaded songs offline. Use the same screens to listen
on the phone or control the Pi. Open **Library connection** from the app
menu to browse and set up downloads.

## Pair with the Pi

1. Install a [Pi player build with HTTPS support](../deploy/README.md).
   Connect the phone to a network that can reach the Pi.
2. Open **Play on…** from the avatar menu, the mini player or Now Playing.
   Choose **Iglo Pi**.
3. Enter the Pi address, such as `https://iglo-pi:8793`. Entering just
   `iglo-pi` uses HTTPS on port 8793. Enter the player token if the Pi
   requires one. Use the library token separately under **Library connection**.
4. Enter the player fingerprint printed by the install script and tap
   **Test**. If you leave the field blank, the app shows the key. Compare
   it with the printed fingerprint before trusting it. To print the
   fingerprint again, run this on the Pi:

   ```sh
   sudo -u iglo-music-player /usr/local/bin/iglo-music-player -fingerprint -state /var/lib/iglo-music-player/state.json
   ```

   Use the same state path as the service. When upgrading from the old
   Android app, the saved Pi address appears in the pairing screen. Check
   the fingerprint to finish pairing.

## Switch the output

Use **Play on…** to pick **This phone** or **Iglo Pi**. When the current
player has a queue, the app offers two choices. **Move the queue** keeps
the current play order with shuffle off. It stops the first player and
lists any songs it had to skip. **Keep both queues** switches the controls
to the other player and leaves both queues where they are.

In remote mode, use the volume slider in **Play on…** or the phone's
volume keys from Now Playing or the main screen. The Pi plays through
its own audio output. Pi controls stay inside the app.

## Build a test APK

Set `JAVA_HOME` to a JDK 17 installation and `ANDROID_HOME` to an Android SDK
with Android 36 and Build Tools 36.0.0. From this folder, run:

```sh
./gradlew :app:assembleDebug
```

The test APK is `app/build/outputs/apk/debug/app-debug.apk`. Transfer it to an
Android device or install it over ADB:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Test on the Pi and phone

1. Start the library with at least three indexed songs. Pair the app with
   the Pi and connect the app to the library.
2. Play an album on the Pi. Check the audio output, title and cover. Open
   Now Playing and test pause, resume and seek. Swipe across the cover to
   change tracks. Open **Up next** and hold a track to move or remove it.
   Check that **Clear queue** asks for confirmation.
3. In **Library**, open **Playlists** and create a test playlist. Add two
   tracks, reorder them and rename the playlist. Reopen it to check the
   changes, then delete it.
4. Try both output choices with a queue on each device. Move playback in
   both directions and check the track, position and order. Confirm that
   keeping both queues leaves them in place. In remote mode, check the
   volume slider and the phone's volume keys.
5. Briefly disconnect the phone from the network. Playback should continue
   on the Pi. Reconnect and check that the title and position catch up.
6. Seek to a position and pause. Reboot the Pi, then reopen the app. Check
   that the queue, selected track and position are restored paused.

If a test fails, note the step, the screen message and which output device
you used. Check the Pi service and recent logs:

```sh
systemctl status iglo-music-player
sudo journalctl -u iglo-music-player -n 50 --no-pager
aplay -L
```

## Personal releases

Create a release key once and keep it outside this repository. Use the same
key for every update: Android only accepts an update signed with the same
key.

Use the `keytool` of a full JDK. On macOS without a Java install, the one in
`/usr/bin` fails; use the JDK Gradle downloaded, which
`find ~/.gradle/jdks -name keytool` shows.

```sh
mkdir -p ~/.iglo-keys && chmod 700 ~/.iglo-keys
keytool -genkeypair -v -storetype PKCS12 -keystore ~/.iglo-keys/iglo-music-release.p12 \
  -alias iglo-music -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Iglo Music"
chmod 600 ~/.iglo-keys/iglo-music-release.p12
```

PKCS12 uses one password for the store and the key. Don't put a backslash in
it, because Gradle's properties file treats a backslash as special. Back up
the key file and its password, for example in a password manager.

Set these properties in `~/.gradle/gradle.properties` (`chmod 600`), or use
environment variables with the `ORG_GRADLE_PROJECT_` prefix.

- `igloReleaseStoreFile`: the absolute path to the key file.
- `igloReleaseStorePassword`: its password.
- `igloReleaseKeyAlias`: `iglo-music`.
- `igloReleaseKeyPassword`: the same password.

From this folder, build the release and check its signature.

```sh
./gradlew :app:assembleRelease
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --print-certs app/build/outputs/apk/release/app-release.apk
```

If any signing property is missing, the build produces
`app/build/outputs/apk/release/app-release-unsigned.apk`.

The release app (`com.nickbevers.iglomusic`) installs next to the debug app
(`com.nickbevers.iglomusic.debug`). Each app has its own data.

The private F-Droid repository runs in an Iglo-OS container.
