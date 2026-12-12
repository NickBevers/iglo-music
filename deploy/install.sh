#!/usr/bin/env bash
set -euo pipefail

fail() {
    printf '%s\n' "$1" >&2
    exit 1
}

valid_origin() {
    local origin=$1 port
    local pattern='^https?://(\[[0-9A-Fa-f:.]+\]|[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?)(:([0-9]{1,5}))?$'
    [[ $origin =~ $pattern ]] || return 1
    port=${BASH_REMATCH[4]}
    [[ -z $port ]] || ((10#$port >= 1 && 10#$port <= 65535))
}

valid_fingerprint() {
    local plain='^[0-9A-Fa-f]{64}$'
    local spaced='^[0-9A-Fa-f]{4}( [0-9A-Fa-f]{4}){15}$'
    local colon='^[0-9A-Fa-f]{4}(:[0-9A-Fa-f]{4}){15}$'
    [[ $1 =~ $plain || $1 =~ $spaced || $1 =~ $colon ]]
}

ask_fingerprint() {
    local fingerprint
    [[ -t 0 ]] || fail 'Run the installer in a terminal to enter the library fingerprint.'
    printf '%s\n' 'On the library host, run iglo-music-library -fingerprint as the library service user. Use the same -data setting as the service.'
    while true; do
        read -r -p 'Library fingerprint: ' fingerprint || fail 'No library fingerprint was entered.'
        if valid_fingerprint "$fingerprint"; then
            library_fingerprint=$fingerprint
            return
        fi
        printf '%s\n' 'Use 64 hex digits or 16 groups of 4 hex digits separated by spaces or colons.' >&2
    done
}

read_setting() {
    local assignment="^[[:blank:]]*$1[[:blank:]]*=(.*)$"
    local line number=0
    setting_value=
    setting_line=
    while IFS= read -r line || [[ -n $line ]]; do
        number=$((number + 1))
        if [[ $line =~ $assignment ]]; then
            setting_line=$number
            setting_value=${BASH_REMATCH[1]}
            setting_value=${setting_value#"${setting_value%%[![:blank:]]*}"}
            setting_value=${setting_value%"${setting_value##*[![:blank:]]}"}
            case $setting_value in
                \"*\") setting_value=${setting_value:1:${#setting_value}-2} ;;
                \'*\') setting_value=${setting_value:1:${#setting_value}-2} ;;
            esac
        fi
    done < "$config"
}

ask_token_path() {
    local prompt=$1 path
    while true; do
        read -r -p "$prompt" path
        if [[ -z $path ]]; then
            printf '\n'
            return
        fi
        if [[ $path != /* || $path == *[[:cntrl:]]* ]]; then
            printf '%s\n' 'Use an absolute file path.' >&2
            continue
        fi
        case $path in
            /home/*|/root/*|/run/user/*|/tmp/*|/var/tmp/*)
                printf '%s\n' 'Use a file outside home and temporary folders, such as /etc/iglo-music-player/library.token.' >&2
                continue
                ;;
        esac
        if [[ ! -f $path ]] || ! runuser -u iglo-music-player -- test -r "$path"; then
            printf '%s\n' 'The file must exist and be readable by iglo-music-player. No file contents were read.' >&2
            continue
        fi
        printf '%s\n' "$path"
        return
    done
}

write_setting() {
    local key=$1 value=$2
    value=${value//\\/\\\\}
    value=${value//\"/\\\"}
    printf '%s="%s"\n' "$key" "$value"
}

[[ $EUID -eq 0 ]] || fail 'Run this installer as root.'
[[ $# -eq 1 ]] || fail 'Usage: sudo bash deploy/install.sh /path/to/iglo-music-player'
[[ $(uname -m) == aarch64 || $(uname -m) == arm64 ]] || fail 'This installer needs 64 bit Raspberry Pi OS on arm64.'
[[ -f $1 && -r $1 ]] || fail 'The binary must be a readable file.'

# ELF64, little endian, AArch64. Do not execute an unverified input file.
elf_header=$(od -An -tx1 -N6 "$1" | tr -d ' \n')
elf_machine=$(od -An -tx1 -j18 -N2 "$1" | tr -d ' \n')
[[ $elf_header == 7f454c460201 && $elf_machine == b700 ]] || fail 'Provide a Linux arm64 binary built with CGO_ENABLED=0.'

script_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
unit="$script_dir/iglo-music-player.service"
[[ -f $unit ]] || fail 'Keep iglo-music-player.service beside install.sh.'
for command in systemctl journalctl useradd usermod groupadd getent runuser install aplay; do
    command -v "$command" >/dev/null || fail "Missing command: $command. Install alsa-utils if aplay is missing."
done

getent group audio >/dev/null || groupadd --system audio
if ! getent passwd iglo-music-player >/dev/null; then
    useradd --system --user-group --home-dir /var/lib/iglo-music-player \
        --no-create-home --shell /usr/sbin/nologin iglo-music-player
fi
usermod --append --groups audio iglo-music-player
install -d -o iglo-music-player -g iglo-music-player -m 0700 /var/lib/iglo-music-player
install -d -o root -g iglo-music-player -m 0750 /etc/iglo-music-player

config=/etc/iglo-music-player/player.conf
if [[ ! -e $config ]]; then
    [[ -t 0 ]] || fail 'Run the first install in a terminal to answer the configuration prompts.'
    while true; do
        read -r -p 'Library origin (for example https://iglo-os:8792): ' library
        valid_origin "$library" && break
        printf '%s\n' 'Use http:// or https:// and a host, with an optional port. Leave out paths, credentials, queries and fragments.' >&2
    done
    library_fingerprint=
    if [[ $library == https://* ]]; then
        ask_fingerprint
    fi
    while true; do
        read -r -p 'ALSA device [plughw:CARD=vc4hdmi0,DEV=0]: ' device
        device=${device:-plughw:CARD=vc4hdmi0,DEV=0}
        [[ $device != *[[:cntrl:]]* ]] && break
        printf '%s\n' 'The device must fit on one line.' >&2
    done
    library_token_file=$(ask_token_path 'Library token file, optional absolute path [none]: ')
    token_file=$(ask_token_path 'Player token file, optional absolute path [none]: ')
    config_tmp=$(mktemp /etc/iglo-music-player/.player.conf.XXXXXX)
    trap 'rm -f -- "$config_tmp"' EXIT
    {
        write_setting LIBRARY "$library"
        write_setting LIBRARY_FINGERPRINT "$library_fingerprint"
        write_setting LIBRARY_TOKEN_FILE "$library_token_file"
        write_setting DEVICE "$device"
        write_setting LISTEN ':8791'
        write_setting LISTEN_TLS ':8793'
        write_setting STATE '/var/lib/iglo-music-player/state.json'
        write_setting TOKEN_FILE "$token_file"
    } > "$config_tmp"
    chmod 0600 "$config_tmp"
    chown root:root "$config_tmp"
    mv -T -- "$config_tmp" "$config"
    trap - EXIT
else
    printf '%s\n' 'Keeping /etc/iglo-music-player/player.conf.'
    read_setting LIBRARY
    if [[ $setting_value == [Hh][Tt][Tt][Pp][Ss]://* ]]; then
        read_setting LIBRARY_FINGERPRINT
        if [[ -z $setting_value ]]; then
            ask_fingerprint
            config_tmp=$(mktemp /etc/iglo-music-player/.player.conf.XXXXXX)
            trap 'rm -f -- "$config_tmp"' EXIT
            {
                if [[ -n $setting_line ]]; then
                    sed "${setting_line}d" "$config"
                else
                    cat -- "$config"
                fi
                printf '\n'
                write_setting LIBRARY_FINGERPRINT "$library_fingerprint"
            } > "$config_tmp"
            chmod 0600 "$config_tmp"
            chown root:root "$config_tmp"
            mv -T -- "$config_tmp" "$config"
            trap - EXIT
        fi
    fi
fi

# Replace the binary by rename so an existing process can keep using it.
binary_tmp=$(mktemp /usr/local/bin/.iglo-music-player.XXXXXX)
trap 'rm -f -- "$binary_tmp"' EXIT
install -o root -g root -m 0755 -- "$1" "$binary_tmp"
mv -T -- "$binary_tmp" /usr/local/bin/iglo-music-player
trap - EXIT
install -o root -g root -m 0644 -- "$unit" /etc/systemd/system/iglo-music-player.service
systemctl daemon-reload
systemctl enable iglo-music-player.service
if ! systemctl restart iglo-music-player.service || ! { sleep 3; systemctl is-active --quiet iglo-music-player.service; }; then
    journalctl -u iglo-music-player.service -n 20 --no-pager >&2 || true
    fail 'The Iglo music player service did not stay active.'
fi
printf '%s\n' 'Iglo music player is running. Edit /etc/iglo-music-player/player.conf to change its settings.'
read_setting LISTEN_TLS
if [[ -z $setting_line || -n $setting_value ]]; then
    read_setting STATE
    # Give the service time to create its TLS key.
    for attempt in 1 2 3 4 5; do
        if fingerprint=$(runuser -u iglo-music-player -- /usr/local/bin/iglo-music-player \
            -fingerprint -state "$setting_value" 2>&1); then
            break
        fi
        [[ $attempt -lt 5 ]] || fail "$fingerprint"
        sleep 1
    done
    printf 'Player fingerprint: %s\n' "$fingerprint"
    printf '%s\n' 'Compare this fingerprint in the Android app when pairing.'
fi
