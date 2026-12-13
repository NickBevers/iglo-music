# Install the player

Use Raspberry Pi OS Lite, 64 bit. Install `alsa-utils` first:

```sh
sudo apt-get install alsa-utils
```

Build the binary on your development machine:

```sh
CGO_ENABLED=0 GOOS=linux GOARCH=arm64 go build -o iglo-music-player ./cmd/iglo-music-player
```

Copy the binary and the `deploy` folder to the Pi. Keep `install.sh` and
`iglo-music-player.service` together. On the Pi, run:

```sh
sudo bash deploy/install.sh ./iglo-music-player
```

The installer asks for the library origin, such as
`https://<music-container>:8792`. Use a host and an optional port, without a
path, query, fragment or user credentials. For HTTPS, the installer asks for
the library's public key fingerprint.
Run `iglo-music-library -fingerprint` as the library service user with the
same `-data` setting as the service. Paste the printed fingerprint. You can
also use 64 hex digits or separate the groups with colons. Uppercase and
lowercase both work.

The installer also asks for the ALSA device and optional token file paths.
HDMI defaults to `plughw:CARD=vc4hdmi0,DEV=0`. Use `aplay -L` to list other
devices, including a USB DAC or the headphone jack.

If the library or player needs a token, create its file before installing.
Use a location such as `/etc/iglo-music-tokens/library.token`. Its parent
folders must allow the `iglo-music-player` user to traverse them. Give that
user read access to the file, with no access for other users. The installer
creates the service user before it asks for paths, so you can set permissions
in another terminal. Keep token files outside home and temporary folders.
The service cannot read those folders. Each token needs at least 16 characters
on one line. The installer never reads or prints the token contents.

Settings live in `/etc/iglo-music-player/player.conf`. Only root can read or
write this file. It holds token file paths, never token values. The installer
keeps it on later runs and asks for a missing fingerprint when the library
uses HTTPS. To change the library, fingerprint, device, listen addresses,
token paths or state path, edit it and restart the service:

```sh
sudo systemctl restart iglo-music-player
sudo systemctl status iglo-music-player
sudo journalctl -u iglo-music-player
```

The API listens on `:8791` for HTTP and `:8793` for HTTPS. Set `LISTEN_TLS`
to a different address or to an empty value to turn HTTPS off. If the Pi
uses a firewall, allow TCP port 8793 from the Android device.
The saved queue lives at
`/var/lib/iglo-music-player/state.json`. Keep a custom state path within
`/var/lib/iglo-music-player`, which is the service's writable folder.
The player keeps its HTTPS key pair in `tls/` beside the state file. Updates
and reinstalls keep this folder.
The service has a 256 MB memory limit and access to ALSA through the `audio`
group. It restarts after a failure. The installer replaces the binary and
unit, reloads systemd, enables the service at boot and restarts it.

The installer prints the player fingerprint when HTTPS is on. Compare it
with the fingerprint in the Android app when pairing. The service creates
the key on its first start with HTTPS enabled. After it has started, run
the following command as the service user to read the fingerprint:

```sh
sudo -u iglo-music-player /usr/local/bin/iglo-music-player -fingerprint -state /var/lib/iglo-music-player/state.json
```

Use the service's `STATE` value if you changed it.

## Pair with a QR code

iglo-home shows a QR code for pairing. Scan it in the Android app while
HTTPS is enabled on the player. Set `-pair-host` on the player to put a
reachable name first, such as the Pi's Tailscale name.

## Connect the services

| From | Connect to | Token |
| --- | --- | --- |
| Pi player | `https://<music-container>:8792` | Library token if configured |
| Android app | `https://<pi-address>:8793` | Player token if configured |
| Phone browser | `http://<pi-address>:8791` | Player token if configured |
| iglo-home on the Pi | `http://127.0.0.1:8791` | Player token if configured |

Use the Music container address that the Pi can reach. The library indexes
the songs and serves PCM over HTTPS on port 8792. The Pi plays that PCM and
serves its phone page and library proxy on port 8791. The Android app pairs
with the Pi over HTTPS on port 8793. Both connections control the same
queue as the TV. Only the player needs the library token for requests
through the Pi.

Choose **Play on…**, then **Iglo Pi**, in the Android app. Use the player
token if you configured one. Compare the fingerprint with the one the
installer prints after starting the player. To see it again, run:

```sh
sudo -u iglo-music-player /usr/local/bin/iglo-music-player -fingerprint -state /var/lib/iglo-music-player/state.json
```

Use the service's state path if you changed it. Browsers can still open
the phone page at `http://<pi-address>:8791`.

Iglo-OS must expose port 8792 so the Pi and phone can reach the library over
HTTPS. Existing HTTP settings keep working. If a library token is set, the
player warns at startup that HTTP sends it in plain text.

To move the Pi's library connection to HTTPS, first run
`iglo-music-library -fingerprint` on the library host.
Edit `/etc/iglo-music-player/player.conf` and set `LIBRARY="https://<music-container>:8792"`
using your library host. Add `LIBRARY_FINGERPRINT="..."` with the full
fingerprint inside the quotes. Restart the player and check its log.

The library keeps its HTTPS key in `tls/` under its data folder
(`-data`, by default `/var/lib/iglo-music-library`). Iglo-OS must keep that
folder between updates and rebuilds of the Music container. If it is lost,
the Pi and phone refuse the new key. Check the new fingerprint on the
library host before updating `LIBRARY_FINGERPRINT` and restarting the Pi
player. Check the key on the phone before trusting it there too.

Start the library first. Confirm the Pi player can browse the library and
play through the intended output. Use the Android app to test the player
before adding iglo-home. The TV can join when its Music screen is available.
Then start a track on the TV, pause it from the phone, and confirm both show
the same track, queue and position.
