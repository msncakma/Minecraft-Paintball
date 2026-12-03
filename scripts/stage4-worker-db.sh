#!/usr/bin/env bash
# Worker-only harness. A private, user-owned MariaDB distribution is extracted alongside source/.
set -euo pipefail
base="$(cd -P -- "$(dirname -- "$0")/../.." && pwd -P)"
expected="$HOME/workspace/paintball-nightly-stage4"
[[ "$base" == "$expected" && "$(id -u)" != 0 ]]
umask 077
tools="$base/db-tools/usr"
data="$base/private-db"
socket="$base/stage4.sock"
pid="$base/stage4.pid"
scratch="$base/scratch"
source="$base/source"
token_file="$base/.stage4-package-token"

fail() {
    echo "$*" >&2
    exit 1
}
owned_dir() {
    [[ -d "$1" && ! -L "$1" && -O "$1" && "$(realpath -e -- "$1")" == "$1" ]] \
        || fail "Unsafe fixture directory $1"
    local writable
    writable="$(find -P "$1" -maxdepth 0 -perm /022 -print)" || fail "Could not inspect fixture directory $1"
    [[ -z "$writable" ]] \
        || fail "Fixture directory is writable by other users: $1"
}
safe_file() {
    [[ ! -L "$1" ]] || fail "Symlinked fixture path $1"
    if [[ -e "$1" ]]; then
        [[ -f "$1" && -O "$1" && "$(stat -c %h -- "$1")" == 1 ]] \
            || fail "Unsafe fixture file $1"
    fi
}
safe_tree() {
    owned_dir "$1"
    local unsafe
    unsafe="$(find -P "$1" \
        \( -type l -o ! -uid "$(id -u)" -o \( -type d -perm /022 \) -o \( -type f -links +1 \) \) -print -quit)" \
        || fail "Could not inspect fixture tree $1"
    [[ -z "$unsafe" ]] || fail "Unsafe writable fixture path $unsafe"
}

action="${1:-}"
case "$action" in start|stop|package) ;; *) exit 2 ;; esac
owned_dir "$base"
# Lock the directory inode without opening or truncating a named lock file.
exec 9<"$base"
if ! flock -n 9; then
    # Test subprocesses may control the daemon for outage coverage within the package run.
    [[ "$action" != package && -n "${PAINTBALL_STAGE4_CONTROL_TOKEN:-}" ]] \
        || fail "Another fixture run holds the lock."
    safe_file "$token_file"
    [[ -f "$token_file" && "$(<"$token_file")" == "$PAINTBALL_STAGE4_CONTROL_TOKEN" ]] \
        || fail "Fixture control is restricted to the active package run."
fi
owned_dir "$data"
# Serialize daemon control, including calls made by Maven's test subprocesses.
exec 8<"$data"
flock -n 8 || fail "Another fixture command is controlling MariaDB."

check_paths() {
    safe_tree "$data"
    [[ -d "$data/mysql" ]] || fail "Private MariaDB system tables are missing."
    if [[ -e "$scratch" || -L "$scratch" ]]; then safe_tree "$scratch"; fi
    for file in "$pid" "$base/mariadb.log" "$base/mariadb-console.log"; do
        safe_file "$file"
    done
    [[ ! -L "$socket" ]] || fail "Symlinked fixture socket $socket"
    if [[ -e "$socket" ]]; then
        [[ -S "$socket" && -O "$socket" ]] || fail "Unsafe fixture socket $socket"
    fi
}
export LD_LIBRARY_PATH="$tools/lib/x86_64-linux-gnu"
client() {
    "$tools/bin/mariadb" --no-defaults --protocol=SOCKET --socket="$socket" --user="$(id -un)" "$@"
}
fixture_running() {
    local identity
    identity="$(client -N -e 'SELECT @@datadir,@@port,@@bind_address' 2>/dev/null)" &&
        [[ "$identity" == "$data/"$'\t34641\t127.0.0.1' ]]
}
start() {
    check_paths
    if [[ ! -d "$scratch" ]]; then
        mkdir -- "$scratch"
        owned_dir "$scratch"
    fi
    if fixture_running; then return; fi
    if [[ -e "$socket" || -e "$pid" ]]; then
        echo "Private MariaDB socket or PID file exists but the fixture did not answer." >&2
        return 1
    fi
    env -u PAINTBALL_STAGE4_CONTROL_TOKEN -u PAINTBALL_TEST_PASSWORD nohup "$tools/sbin/mariadbd" --no-defaults --basedir="$tools" --datadir="$data" \
        --bind-address=127.0.0.1 --port=34641 --socket="$socket" --pid-file="$pid" \
        --tmpdir="$scratch" --log-error="$base/mariadb.log" 8<&- 9<&- </dev/null >"$base/mariadb-console.log" 2>&1 &
    local started=$!
    for ((attempt=0; attempt<50; attempt++)); do
        if fixture_running; then return; fi
        kill -0 "$started" 2>/dev/null || break
        sleep .1
    done
    echo "Private MariaDB startup failed. See $base/mariadb.log." >&2
    return 1
}
stop() {
    check_paths
    if ! fixture_running; then
        [[ ! -e "$socket" && ! -e "$pid" ]] || fail "Could not verify fixture identity for shutdown."
        return
    fi
    client -e 'SHUTDOWN'
    for ((attempt=0; attempt<50; attempt++)); do
        [[ -e "$pid" ]] || return 0
        sleep .1
    done
    return 1
}
case "$action" in
    start) start ;;
    stop) stop ;;
    package)
        owned_dir "$source"
        if [[ -e "$source/target" || -L "$source/target" ]]; then safe_tree "$source/target"; fi
        safe_file "$token_file"
        PAINTBALL_STAGE4_CONTROL_TOKEN="$(openssl rand -hex 24)"
        # noclobber rejects a stale token file and prevents overwriting an existing path.
        (set -o noclobber; printf '%s\n' "$PAINTBALL_STAGE4_CONTROL_TOKEN" >"$token_file")
        export PAINTBALL_STAGE4_CONTROL_TOKEN
        trap 'rm -- "$token_file"' EXIT
        start
        trap 'rm -- "$token_file"; flock -n 8 && stop' EXIT
        export PAINTBALL_TEST_URL=jdbc:mariadb://127.0.0.1:34641/paintball_stage4_test
        export PAINTBALL_TEST_USER=paintball_stage4
        PAINTBALL_TEST_PASSWORD="$(openssl rand -hex 24)"
        export PAINTBALL_TEST_PASSWORD
        export PAINTBALL_TEST_CONTROL="$base/source/scripts/stage4-worker-db.sh"
        client <<SQL
DROP DATABASE IF EXISTS paintball_stage4_test;
CREATE DATABASE paintball_stage4_test CHARACTER SET utf8mb4;
DROP USER IF EXISTS 'paintball_stage4'@'127.0.0.1';
CREATE USER 'paintball_stage4'@'127.0.0.1' IDENTIFIED BY '$PAINTBALL_TEST_PASSWORD';
GRANT SELECT, INSERT, CREATE, DROP, CREATE VIEW ON paintball_stage4_test.* TO 'paintball_stage4'@'127.0.0.1';
SQL
        flock -u 8
        cd "$source"
        JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=$scratch" mvn -B -ntp clean package 8<&- 9<&-
        ;;
    *) exit 2 ;;
esac
