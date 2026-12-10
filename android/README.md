# Iglo Music for Android

The app saves a player address and opens the phone remote from that player.
The Pi continues to play the music. The app keeps the address between launches.
Enter a player token, if required, on the remote. The token stays in the page
until it closes or reloads.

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

Open Iglo Music and enter the Pi address, such as `iglo-pi:8791` or
`http://192.168.1.20:8791`. A bare host uses port 8791. The phone needs a route
to the Pi over Wi-Fi or a private network such as Tailscale. Use HTTPS if you
have a trusted certificate configured. Use plain HTTP on your own Wi-Fi or
over Tailscale.

## Test on the Pi and phone

1. **Start the library.** Run it in the Iglo-OS Music container with FFmpeg
   installed and at least three indexed songs. Use the existing service if
   it is already running. For a manual start with the standard share layout,
   run this in the container:

   ```sh
   ./iglo-music-library -library /data/music/audio -playlists /data/music/playlists -data /var/lib/iglo-music-library
   ```

2. **Install or update the Pi player.** Use the [Pi install instructions](../deploy/README.md).
   Give the installer the library address as seen by the Pi, such as
   `http://music-container:8790`. Use the intended HDMI, USB or headphone output.
   The phone remote is served by this Pi binary, so update it to see the
   latest Library, Now Playing and queue screens.

3. **Connect from Android.** Open **Iglo Music**, enter the Pi’s address, and
   tap **Connect**. Tap the avatar to see the current address or choose
   **Change player**. If you see
   **Sign in to your player**, enter the player token. The library token stays
   on the Pi. The Library opens first. Search for a known track and confirm
   that album covers load as you scroll.
   The avatar menu also has **Help**, **Settings** for System, Light or Dark
   appearance, and **Log out** to end the phone session while music keeps playing.

4. **Listen and control playback.** Play an album. Confirm that sound comes
   from the intended Pi output and that the mini player at the bottom of the
   Library shows the title and cover when one exists. Pause and resume from
   the mini player, then tap its title to open Now Playing. Seek, skip forward
   and skip back, and change the volume. Try shuffle, and tap repeat until it
   has cycled through all, one and off. Tap the artist and the album under
   the title: each opens its page in the Library.

   Swipe left over the cover for the next track, and right for the previous
   one. Tap or drag **Up next** to open the queue. Drag it up to full height,
   scroll the list, and drag down from the top of the list to lower it.

   Press Back once at each layer. It should close a menu or dialog, lower the
   queue from full height, close the queue, close Now Playing, and then leave
   an album page for the Library list at the same scroll position.

5. **Edit the queue and a test playlist.** Tap a queued track to play it.
   Hold the track to move or remove it. The bin button in the queue header
   asks before it clears the queue. With TalkBack on, open the queue, find
   **Close**, and double tap and hold a track to open its actions.
   In **Library → Playlists**, create a playlist
   named `Phone test`. Add two tracks, reorder them, and rename the playlist.
   Open it again to check that the change stuck, then delete the test playlist.

6. **Check reconnection.** While music plays, briefly disconnect the phone
   from the network it uses to reach the Pi. Playback should continue on the
   Pi. Reconnect and check that the title and position catch up.

7. **Check restart recovery.** Start another track, seek to a position and
   pause it. Reboot the Pi, then reopen the app. Check that the player starts
   automatically and that the queue, selected track and position are restored
   paused. Tap **Play** to resume.

If a test fails, note the step, the screen message and which output device
you used. Check the Pi service and recent logs:

```sh
systemctl status iglo-music-player
sudo journalctl -u iglo-music-player -n 50 --no-pager
aplay -L
```

## Personal releases

The test APK uses application ID `com.nickbevers.iglomusic.debug` and a debug
key. Use application ID `com.nickbevers.iglomusic` and a dedicated release
signing key for the private F-Droid repository. Keep the key outside this
repository and use it to sign each update.
