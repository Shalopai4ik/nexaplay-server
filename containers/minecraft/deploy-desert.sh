#!/usr/bin/env bash
set -euo pipefail

source_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
paper_home=${PAPER_SERVER_HOME:-/var/lib/minecraft-event}
java_home=${PAPER_JAVA_HOME:-/opt/minecraft-event/java}
service=minecraft-event.service
if [[ $# -gt 1 || ( $# -eq 1 && $1 != --arena-only && $1 != --all-modes ) ]]; then
    echo "Usage: deploy-desert.sh [--arena-only|--all-modes]" >&2
    exit 2
fi
arena_only=${1:-}
stage=$(mktemp -d)
cleanup() { find "$stage" -depth -delete; }
trap cleanup EXIT
core_jars=("$paper_home"/plugins/event-server-core-*.jar)
if [[ ${#core_jars[@]} != 1 || ! -f "${core_jars[0]}" ]]; then
    echo "Expected one event-server-core JAR in $paper_home/plugins" >&2
    exit 1
fi
core=${core_jars[0]##*/}
systemctl is-active --quiet "$service"
export PAPER_SERVER_HOME="$paper_home" PAPER_JAVA_HOME="$java_home"

if [[ -n "$arena_only" ]]; then
    config=plugins/event-server-core/config.yml
    paths=("plugins/$core" "plugins/DesertArena.jar" "$config")
    mkdir -p "$stage/plugins/event-server-core"
    bash "$source_dir/event-core/build.sh" "${core_jars[0]}" "$stage/plugins/$core" --desert-only
    bash "$source_dir/desert-arena/build.sh" "$stage/plugins/DesertArena.jar"
    python3 - "$paper_home/$config" "$source_dir/desert-arena/desert-br.yml" "$stage/$config" <<'PY'
from pathlib import Path
import re
import sys

current, profile, staged = map(Path, sys.argv[1:])
contents = current.read_text(encoding="utf-8")
desired = profile.read_text(encoding="utf-8").rstrip()
starts = list(re.finditer(r"(?m)^desert-br:[ \t]*(?:#[^\n]*)?$", contents))
if len(starts) != 1:
    raise SystemExit("Expected one top-level desert-br section")
start = starts[0].start()
end = starts[0].end()
while end < len(contents) and contents[end] == "\n":
    next_line = contents.find("\n", end + 1)
    if next_line == -1:
        next_line = len(contents)
    line = contents[end + 1:next_line]
    if line and not line[0].isspace():
        break
    end = next_line
staged.write_text(contents[:start] + desired + "\n" + contents[end:], encoding="utf-8")
PY
else
chat_jars=("$paper_home"/plugins/EventChat*.jar)
if [[ ${#chat_jars[@]} != 1 || ! -f "${chat_jars[0]}" ]]; then
    echo "Expected one EventChat JAR in $paper_home/plugins" >&2
    exit 1
fi
chat=${chat_jars[0]##*/}
bash "$source_dir/event-core/build.sh" "${core_jars[0]}" "$stage/$core"
bash "$source_dir/desert-arena/build.sh" "$stage/DesertArena.jar"
NEXA_EVENT_CORE_JAR="$stage/$core" bash "$source_dir/nexa-extras/build.sh" "$stage/NexaExtras.jar"
NEXA_EVENT_CORE_JAR="$stage/$core" bash "$source_dir/nexa-party/build.sh" "$stage/NexaParty.jar"
NEXA_EVENT_CORE_JAR="$stage/$core" bash "$source_dir/winter-lobby/build.sh" "$stage/NexaWinterLobby.jar"
classpath=$(find "$paper_home/libraries" -type f -name '*.jar' -printf '%p:')
mkdir "$stage/chat"
"$java_home/bin/javac" --release 21 -encoding UTF-8 -proc:none -cp "$classpath$stage/$core" \
    -d "$stage/chat" "$source_dir/event-chat/EventChat.java"
"$java_home/bin/jar" cf "$stage/$chat" -C "$stage/chat" . -C "$source_dir/event-chat" plugin.yml

paths=("plugins/$core" "plugins/DesertArena.jar" "plugins/NexaExtras.jar" "plugins/NexaParty.jar" "plugins/NexaWinterLobby.jar" "plugins/$chat" "plugins/TAB/config.yml" "plugins/TAB/groups.yml")
mkdir -p "$stage/plugins/TAB"
for name in "$core" DesertArena.jar NexaExtras.jar NexaParty.jar NexaWinterLobby.jar "$chat"; do
    mv -- "$stage/$name" "$stage/plugins/$name"
done
python3 - "$paper_home" "$source_dir" "$stage" <<'PY'
from pathlib import Path
import re
import sys

paper, source, stage = map(Path, sys.argv[1:])
tab = Path("plugins/TAB")
config = (paper / tab / "config.yml").read_text()
header = (source / "tab/header-footer.yml").read_text().strip()
config, changes = re.subn(r"(?ms)^header-footer:\s*\n.*?(?=^\S|\Z)", lambda _: header + "\n\n", config)
if changes != 1:
    raise SystemExit("Expected one header-footer block in TAB config")
(stage / tab / "config.yml").write_text(config)

groups = (paper / tab / "groups.yml").read_text()
ranks = (source / "tab/groups.yml").read_text()
for block in re.findall(r"(?ms)^[a-z]+-nexa:\n.*?(?=^\S|\Z)", ranks):
    name = block.partition(":")[0]
    pattern = rf"(?ms)^{name}:\n.*?(?=^\S|\Z)"
    if re.search(pattern, groups):
        # Keep existing customization for a group already installed.
        continue
    groups = groups.rstrip() + "\n\n" + block.strip() + "\n"
(stage / tab / "groups.yml").write_text(groups)
PY
fi

if [[ $arena_only == --all-modes ]]; then
    bash "$source_dir/build-add-on.sh" chimes "$stage/plugins/NexaChimes.jar"
    bash "$source_dir/build-add-on.sh" background-music "$stage/plugins/NexaBackgroundMusic.jar"
    pack=plugins/NexaBackgroundMusic/NexaPlay-Music-1.21.4.zip
    mkdir -p "$stage/plugins/NexaBackgroundMusic"
    cp -- "$source_dir/background-music/tracks/NexaPlay-Music-1.21.4.zip" "$stage/$pack"
    paths+=("plugins/NexaChimes.jar" "plugins/NexaBackgroundMusic.jar" "$pack")
fi

backup=$(mktemp -d /var/backups/nexaplay-desert.XXXXXXXX)
for path in "${paths[@]}"; do
    mkdir -p -- "$(dirname -- "$backup/$path")"
    case "$path" in
        plugins/NexaParty.jar|plugins/NexaChimes.jar|plugins/NexaBackgroundMusic.jar|plugins/NexaBackgroundMusic/NexaPlay-Music-1.21.4.zip)
            if [[ ! -e "$paper_home/$path" ]]; then continue; fi
            ;;
    esac
    cp -a -- "$paper_home/$path" "$backup/$path"
done

recover() {
    status=$?
    if [[ $status -ne 0 ]]; then
        set +e
        systemctl stop "$service"
        for path in "${paths[@]}"; do
            if [[ -f "$backup/$path" ]]; then
                cp -p -- "$backup/$path" "$paper_home/$path"
            else
                rm -f -- "$paper_home/$path"
            fi
        done
        if [[ -d "$backup/world_desert" && -n "${arena_started:-}" ]]; then
            mv -- "$paper_home/world_desert" "$backup/world_desert.failed"
            cp -a --reflink=auto "$backup/world_desert" "$paper_home/world_desert"
        fi
        systemctl start "$service"
        printf 'Previous JARs and configuration restored from %s\n' "$backup" >&2
    fi
    cleanup
    exit "$status"
}
trap recover EXIT
systemctl stop "$service"
log=$paper_home/logs/latest.log
previous_log=$(stat -c '%d:%i' -- "$log" 2>/dev/null || true)
cp -a --reflink=auto "$paper_home/world_desert" "$backup/world_desert"
for path in "${paths[@]}"; do
    if [[ ! -d "$paper_home/${path%/*}" ]]; then
        install -d -m 0755 -o "$(stat -c %u "$paper_home/plugins")" \
            -g "$(stat -c %g "$paper_home/plugins")" -- "$paper_home/${path%/*}"
    fi
    install -m 0644 -- "$stage/$path" "$paper_home/$path.pending"
    reference="$backup/$path"
    if [[ ! -f "$reference" ]]; then reference="$backup/plugins/$core"; fi
    chmod --reference="$reference" -- "$paper_home/$path.pending"
    chown --reference="$reference" -- "$paper_home/$path.pending"
    mv -- "$paper_home/$path.pending" "$paper_home/$path"
done
arena_started=1
systemctl start "$service"
timeout 180 bash -c '
    until [[ -f "$1" && $(stat -c "%d:%i" -- "$1") != "$2" ]] &&
        grep -qE "Done \(.*For help" "$1" && grep -qF "Storm refuges ready: 8" "$1" && grep -qF "Desert BR v2 ready" "$1" &&
        grep -qF "Desert wind flags ready" "$1"; do
        sleep 1
    done
' bash "$log" "$previous_log"
if [[ -z "$arena_only" ]]; then
    grep -q 'Enabling NexaExtras v1.5.1' "$log"
    grep -q 'Enabling NexaParty v1.0.0' "$log"
    grep -q 'Enabling EventChat v1.2.2' "$log"
fi
grep -q 'Enabling DesertArena v1.10.0' "$log"
if [[ $arena_only == --all-modes ]]; then
    timeout 90 bash -c 'until grep -qF "Chimes arena ready" "$1"; do sleep 1; done' bash "$log"
    grep -qF 'Enabling NexaBackgroundMusic v1.0.0' "$log"
fi
if grep -Ei 'Error occurred while enabling (NexaParty|NexaExtras|NexaWinterLobby|EventChat|event-server-core|DesertArena|NexaChimes|NexaBackgroundMusic)|Could not load.*(NexaParty|NexaExtras|NexaWinterLobby|EventChat|event-server-core|DesertArena|NexaChimes|NexaBackgroundMusic)' "$log"; then
    exit 1
fi
systemctl is-active --quiet "$service"
trap cleanup EXIT
printf 'NexaPlay updated. Backup: %s\n' "$backup"
