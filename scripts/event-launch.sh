#!/bin/bash
set +x +v
set -eu

fail() {
    printf 'event-launch: %s\n' "$1" >&2
    exit 1
}

[[ $UID -ne 0 && $EUID -eq $UID && $(id -un) == worker ]] ||
    fail 'run as the unprivileged worker account'

event_root=/home/worker/etkinlik
cd -P -- "$event_root" 2>/dev/null && [[ $PWD == "$event_root" ]] ||
    fail 'event root must resolve to /home/worker/etkinlik'

[[ ${HOME:-} == /* ]] || fail 'HOME must be an absolute path'
env_file=$HOME/.config/zurna-paintball.env
[[ -f "$env_file" && ! -L "$env_file" &&
    $(realpath -e -- "$env_file" 2>/dev/null) == "$env_file" &&
    $(stat -c '%u:%a' -- "$env_file" 2>/dev/null) == "$EUID:600" ]] ||
    fail 'DB environment must be a canonical worker-owned regular file with mode 600'

unset PAINTBALL_DB_URL PAINTBALL_DB_USER PAINTBALL_DB_PASSWORD PAINTBALL_DB_TLS
set -a
source "$env_file" >/dev/null 2>&1 || fail 'could not load the private DB environment'
set +a

[[ -n ${PAINTBALL_DB_URL:-} && -n ${PAINTBALL_DB_USER:-} &&
    -n ${PAINTBALL_DB_PASSWORD:-} && -n ${PAINTBALL_DB_TLS:-} ]] ||
    fail 'private DB environment is missing a required setting'

# This endpoint uses the verified encrypted event WireGuard path.
[[ $PAINTBALL_DB_URL == 'jdbc:mariadb://10.10.0.2:3306/paintball' &&
    $PAINTBALL_DB_TLS == disable ]] ||
    fail 'DB endpoint or TLS mode does not match the event deployment'

exec bash ./start.sh
