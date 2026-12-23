# Music download worker

Iglo-OS pins this module and builds `cmd/iglo-music` as `iglo-music`.
The worker runs as `iglo-music.service` in the Music container (CT 105).
The host agent reaches its HTTP API at `127.0.0.1:8788` inside the container.
For installation and the Music page, see the
[Iglo-OS Music guide](https://github.com/NickBevers/iglo-os/blob/main/docs/workers.md#music).

## Jobs and sources

Submit up to 50 HTTPS links at once. Each accepted link creates one job.
The worker reports errors per link and keeps the accepted links in order.
It treats audio and video as separate jobs for the same link.

| Source | What the worker downloads |
| --- | --- |
| YouTube or YouTube Music video | One video. The worker ignores the playlist of a `watch` link. |
| YouTube or YouTube Music album | A `playlist?list=OLAK5uy_…` link, downloaded like a Bandcamp album. |
| YouTube or YouTube Music playlist | A `playlist?list=PL…` link of up to 200 songs. See [Playlists](#playlists). |
| Archive.org | An item or one file from an item. Audio prefers original FLAC, then original MP3. |
| Bandcamp | One track or an album from an artist page. |

Audio keeps the best available source codec where supported. Video jobs
produce MP4 files with sound at up to 1080p. Each job has 90 minutes and
selects up to 50 tracks. A playlist has its own limits, below. Each track can last up to 3 hours, so DJ mixes fit, and use up to
512 MiB. The worker rejects live streams.

The worker runs one job at a time. By default the container has two CPU
cores and 1024 MiB of memory. systemd limits the service to 768 MiB.

## Playlists

A playlist link downloads each song as a single, into the folder of its own
artist. The worker then writes the playlist as `playlists/Name.m3u8` in the
same order, so it shows under Playlists in Iglo Music. A taken name gets a
suffix such as ` (2)`. The worker changes no playlist file but the one its
own job wrote.

The worker lists the playlist once, up to 200 songs, and saves the list with
the job. Mixes (`RD…`) are refused because they never end. Each song has the
limits of a single link, and the whole playlist has 12 hours. A playlist
downloads as audio only.

A song that fails on its own, like a removed, private or age-restricted
video, is skipped and marked failed with its reason. The job keeps the
title the playlist lists for each song, so a skipped song still has a name. **Retry** on the finished playlist tries the
skipped songs again and rewrites its own playlist file. Three songs in a
row that fail without a reason stop the playlist, because that is more
likely the network. Without the VPN, a rate limit or a sign in check also
stops it, since every song after it would fail the same way. A block, a VPN failure or a lost share stops the whole
playlist too. A
pause or a host hold waits until the current song is published. In every
case the songs on the share stay, and a retry or the next run goes on with
the next song. A song that the queue already downloaded in the same mode,
as a single or in another playlist, is used again when its file is still
on the share.

With a YouTube account, the worker uses it for the listing and for every
song, as for single videos. A song that fails with the account is tried
once without it; the songs after it keep the account.

## Queue and states

The worker saves the queue and pause setting in
`/var/lib/iglo-music/queue.json`. It keeps up to 100 jobs. When full, it
drops the oldest finished entry to make room. If none has finished, it
rejects new jobs. A link already active or successful in the same mode
counts as a duplicate while it remains in the queue.

| State | Meaning |
| --- | --- |
| `queued` | The job waits its turn. The queue must be active, the host must allow work and the Music share must be mounted. |
| `vpn` | Waiting for the media VPN and its proxy. |
| `running` | Downloading, checking files or publishing to the share. |
| `blocked` | The site refused the VPN request. The job waits for a decision. **Retry** tries the VPN again, for example after a new YouTube sign in. |
| `succeeded` | The job shows the path to the published single or album. |
| `failed` | The job shows a short reason. You can retry it. |
| `canceled` | The worker stopped the job. You can retry or remove it. |

Move queued jobs up or down to change their start order. A pause or a
host hold lets active work finish. The agent writes the host decision to
`/var/lib/iglo-music/admit-until`. A future Unix timestamp allows new work
until that time. A value of `-1` leaves control to the worker. A missing,
invalid or expired lease, or a value of `0`, holds new jobs.

Cancel stops the download process group and discards staged files.
You have 15 seconds to undo a cancellation or removal. Undoing a
cancellation queues the job again. Removing a finished entry or clearing
successful jobs leaves the media on the share.

On restart, the worker clears staging and marks interrupted jobs as failed.
It also fails queued jobs that had approval to run without the VPN.
Retry and undo start a fresh VPN attempt when they requeue a job.

## Waiting for the VPN

The worker reads `/run/iglo-music-vpn/connection` and uses the media proxy
on port `8878`. A new job gives the agent up to 30 seconds to refresh stale
connection details. Waiting jobs resume when the proxy is ready. Proxy
connection or credential failures allow up to three attempts, with a minute
to refresh between attempts. If the proxy refuses the destination, the job
fails immediately.

**Run without VPN** is available when the site blocks the VPN request or
the agent reports that no VPN is set up. A configured VPN outage keeps the
job waiting. Approval applies to one attempt for that job. The site can
see your public IP address. The worker logs the approval without job data.

## YouTube account

A YouTube Premium account gets YouTube Music's 256 kbps AAC stream, format
141, next to the Opus stream everyone gets. The account is the cookie export
of a signed-in browser session. Iglo-OS seals it on the host and passes it
as the systemd credential `youtube_cookies`, in RAM only. Without it the
worker runs as before.

- Only YouTube jobs use it. Each run gets a private copy, because yt-dlp
  rewrites its cookie file when it ends. The copy goes to the worker's
  `RuntimeDirectory` (`$RUNTIME_DIRECTORY`, a tmpfs under `/run`), never to
  staging on the SSD, and is removed as soon as yt-dlp exits. The worker
  clears leftovers at start. Without that folder it does not use the account.
- YouTube rotates the sign in cookies, and yt-dlp writes the rotated ones
  to its copy. The worker keeps them as the newest cookies in the same
  folder (`jar-current`, with the hash of the export in `jar-source`), and
  the next run starts from them. Starting each run from the export again
  showed YouTube an old cookie, and it ended the session within minutes. A
  new export starts a new jar, and refused cookies clear it. A restart of
  the worker empties the folder, so it starts from the export again.
- With the account, yt-dlp adds the `web_music` client and waits one second
  between requests.
- A YouTube job runs once more without the account when yt-dlp refuses the
  cookies, or when YouTube asks to sign in on a direct run. Over the VPN a
  sign in check is about the address. It stays a block, and **Run without
  VPN** still uses the account.
- When yt-dlp says the cookies are no longer valid, or cannot load them,
  the status shows `youtubeAccount: "renew"` and YouTube jobs run without
  the account. A new account comes with a restart of the worker, which
  clears it. `"signed-in"` means the account is in use. The field is left
  out without an account.

## PO token plugin

When `/usr/local/lib/iglo-music/yt-dlp-plugins` exists, yt-dlp loads its
plugins from there and nowhere else. Iglo-OS puts the bgutil PO token
plugin there, which asks a local token server on `127.0.0.1:4416`.

## Staging and publication

The worker runs yt-dlp in `/var/lib/iglo-music/staging/<job ID>` on SSD.
Allow extra space for temporary files. It embeds tags and cover art, checks
file sizes and uses ffprobe to check durations. Every selected album track
must be present before the worker copies files to the CIFS share.

Under `/data/music`, singles use `audio/Artist/Title.ext` and albums use
`audio/Artist/Album/NN Title.ext`. Videos follow the same layout under
`videos/`. Missing names fall back to `Unknown Artist` and a source name
or ID. The worker normalizes Unicode and replaces characters CIFS forbids.

The worker copies the files into a hidden folder on the share and checks
the mount again. One exclusive rename publishes the single or the whole
album. You can no longer cancel once the rename starts. If a name is
taken, the worker tries a suffix such as ` (2)` and keeps the existing
media. The worker never changes Jellyfin.

If publication fails or you cancel it, the worker removes the artist
folder it created for the job if that folder is still empty. At startup,
the worker removes hidden incoming folders older than 24 hours if the
share is mounted.

## Progress

`GET /jobs` returns the queue and live progress. `GET /events` signals
queue changes and track starts and finishes immediately. During a download,
the worker sends other progress updates at most once every five seconds.
Progress stays in memory. The worker saves metadata with job state changes.
