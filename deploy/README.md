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

The installer asks for the library origin, such as `http://iglo-os:8790`.
Use a host and an optional port, without a path, query, fragment or user
credentials. It also asks for the ALSA device and optional token file paths.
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
keeps it on later runs. To change the library, device, listen address, token
paths or state path, edit it and restart the service:

```sh
sudo systemctl restart iglo-music-player
sudo systemctl status iglo-music-player
sudo journalctl -u iglo-music-player
```

The API listens on `:8791`. The saved queue lives at
`/var/lib/iglo-music-player/state.json`. Keep a custom state path within
`/var/lib/iglo-music-player`, which is the service's writable folder.
The service has a 256 MB memory limit and access to ALSA through the `audio`
group. It restarts after a failure. The installer replaces the binary and
unit, reloads systemd, enables the service at boot and restarts it.
