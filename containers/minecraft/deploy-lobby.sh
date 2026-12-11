#!/usr/bin/env bash
set -euo pipefail

source_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
paper_home=${PAPER_SERVER_HOME:-/var/lib/minecraft-event}
service=minecraft-event.service
stage=$(mktemp -d)
cleanup() { find "$stage" -depth -delete; }
trap cleanup EXIT

systemctl is-active --quiet "$service"
bash "$source_dir/winter-lobby/build.sh" "$stage/NexaWinterLobby.jar"
bash "$source_dir/nexa-extras/build.sh" "$stage/NexaExtras.jar"

backup=$(mktemp -d /var/backups/nexaplay-lobby.XXXXXXXX)
log=$paper_home/logs/latest.log
previous_log=$(stat -c '%d:%i' -- "$log")
for name in NexaWinterLobby.jar NexaExtras.jar; do
    cp -a -- "$paper_home/plugins/$name" "$backup/$name"
done

recover() {
    status=$?
    if [[ $status -ne 0 ]]; then
        set +e
        systemctl stop "$service"
        for name in NexaWinterLobby.jar NexaExtras.jar; do
            cp -a -- "$backup/$name" "$paper_home/plugins/$name"
        done
        if [[ -n ${started:-} && -d "$backup/world_lobby" && -d "$paper_home/world_lobby" ]]; then
            mv -- "$paper_home/world_lobby" "$backup/world_lobby.failed"
            cp -a --reflink=auto -- "$backup/world_lobby" "$paper_home/world_lobby"
        fi
        systemctl start "$service"
        printf 'Previous lobby restored from %s\n' "$backup" >&2
    fi
    cleanup
    exit "$status"
}
trap recover EXIT
systemctl stop "$service"
cp -a --reflink=auto -- "$paper_home/world_lobby" "$backup/world_lobby"
for name in NexaWinterLobby.jar NexaExtras.jar; do
    pending="$paper_home/plugins/$name.pending"
    install -- "$stage/$name" "$pending"
    chmod --reference="$backup/$name" -- "$pending"
    chown --reference="$backup/$name" -- "$pending"
    mv -- "$pending" "$paper_home/plugins/$name"
done
started=1
systemctl start "$service"
timeout 90 bash -c '
    until [[ -f "$1" && $(stat -c "%d:%i" -- "$1") != "$2" ]] &&
        grep -qF "Enabling NexaWinterLobby v1.2.3" "$1" &&
        grep -qF "Enabling NexaExtras v1.7.1" "$1" &&
        grep -qF "Chimes lobby NPC ready at" "$1" &&
        grep -qF "Chimes arena ready" "$1" &&
        grep -qE "Done \(.*For help" "$1"; do
        sleep 1
    done
' bash "$log" "$previous_log"
if grep -Ei 'Error occurred while enabling (NexaWinterLobby|NexaExtras|NexaChimes)|Could not load.*(NexaWinterLobby|NexaExtras|NexaChimes)' "$log"; then
    exit 1
fi
systemctl is-active --quiet "$service"
trap cleanup EXIT
printf 'NexaPlay lobby updated. Backup: %s\n' "$backup"
