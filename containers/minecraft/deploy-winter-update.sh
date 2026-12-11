#!/usr/bin/env bash
set -euo pipefail

source_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
paper_home=${PAPER_SERVER_HOME:-/var/lib/minecraft-event}
export PAPER_SERVER_HOME="$paper_home"
service=minecraft-event.service
action=${1:---check}
case "$action" in --check|--apply) ;; *) echo "Usage: $0 [--check|--apply]" >&2; exit 2;; esac
systemctl is-active --quiet "$service"

stage=$(mktemp -d)
trap 'find "$stage" -depth -delete' EXIT
mkdir -p "$stage/plugins/TAB"
bash "$source_dir/build-add-on.sh" chimes "$stage/plugins/NexaChimes.jar"
bash "$source_dir/winter-lobby/build.sh" "$stage/plugins/NexaWinterLobby.jar"
NEXA_CHIMES_JAR="$stage/plugins/NexaChimes.jar" bash "$source_dir/nexa-extras/build.sh" "$stage/plugins/NexaExtras.jar"

via_paths=()
fetch_via() {
    local name=$1 version=$2 digest=$3
    local path="plugins/$name-$version.jar"
    curl --fail --silent --show-error --location --retry 2 --max-time 50 \
        "https://github.com/ViaVersion/$name/releases/download/$version/$name-$version.jar" --output "$stage/$path"
    printf '%s  %s\n' "$digest" "$stage/$path" | sha256sum -c
    via_paths+=("$path")
}
fetch_via ViaVersion 5.13.0 ee701c51831df6a3e448fcbd25524c44a91fda0f5ce43b05cc4fe384c44f0c6f
fetch_via ViaBackwards 5.13.0 29bf2a19ea4cb32029694053646fb4f60cddf71987394c1fd6e48444854bc0bf
fetch_via ViaRewind 4.2.1 6a3e948325025d521c881fc1be55aca4069ad58e1e8eca00aea90f0c2d4f74a6

python3 - "$paper_home" "$source_dir" "$stage" <<'PYTHON'
from pathlib import Path
import re
import sys
import yaml

paper, source, stage = map(Path, sys.argv[1:])
config_path = Path("plugins/TAB/config.yml")
config = (paper / config_path).read_text(encoding="utf-8")
board = (source / "tab/scoreboard.yml").read_text(encoding="utf-8")
current = yaml.safe_load(config)
expected = yaml.safe_load(board)["scoreboard"]
section = re.search(r"(?m)^scoreboard:[^\n]*\n(?:[ \t].*\n|\n)*", config)
if section is None:
    raise SystemExit("TAB scoreboard section is missing")
updated = config[:section.start()] + board.rstrip() + "\n\n" + config[section.end():]
order = ("op,admin,moderator,nexus-nexa,aether-nexa,zenith-nexa,eclipse-nexa,prism-nexa,"
         "vortex-nexa,surge-nexa,pulse-nexa,glow-nexa,spark-nexa,shard-nexa,"
         "support-legend,legend,support-mvp,mvp,support-vip,vip,default")
updated, changed = re.subn(r'(?m)^(\s*- "GROUPS:)[^"\n]+(")$', lambda m: m[1] + order + m[2], updated)
assert changed == 1
written = yaml.safe_load(updated)
assert written["scoreboard"] == expected
assert {k: v for k, v in written.items() if k not in {"scoreboard", "scoreboard-teams"}} == {
    k: v for k, v in current.items() if k not in {"scoreboard", "scoreboard-teams"}
}
(stage / config_path).write_text(updated, encoding="utf-8")

animations_path = Path("plugins/TAB/animations.yml")
animations = yaml.safe_load((paper / animations_path).read_text(encoding="utf-8")) or {}
animations.update(yaml.safe_load((source / "tab/animations.yml").read_text(encoding="utf-8")))
(stage / animations_path).write_text(yaml.safe_dump(animations, sort_keys=False, allow_unicode=True), encoding="utf-8")
groups_path = Path("plugins/TAB/groups.yml")
tab_groups = yaml.safe_load((paper / groups_path).read_text(encoding="utf-8")) or {}
for name, settings in yaml.safe_load((source / "tab/groups.yml").read_text(encoding="utf-8")).items():
    if name != "_DEFAULT_":
        tab_groups.setdefault(name, {}).update(settings)
(stage / groups_path).write_text(yaml.safe_dump(tab_groups, sort_keys=False, allow_unicode=True), encoding="utf-8")

wand_path = Path("plugins/FastAsyncWorldEdit/worldedit-config.yml")
wand = (paper / wand_path).read_text(encoding="utf-8")
wand, count = re.subn(r"(?m)^(navigation-wand:\n[ \t]+item: )[^\n]+", r"\g<1>minecraft:recovery_compass", wand)
assert count == 1 and yaml.safe_load(wand)["navigation-wand"]["item"] == "minecraft:recovery_compass"
(stage / wand_path).parent.mkdir(parents=True, exist_ok=True)
(stage / wand_path).write_text(wand, encoding="utf-8")

messages_path = Path("plugins/NexaChimes/messages.yml")
messages = (paper / messages_path).read_text(encoding="utf-8")
message_defaults = (source / "chimes/src/main/resources/messages.yml").read_text(encoding="utf-8")
messages = re.sub(r"(?m)^panel-[^\n]*\n?", "", messages).rstrip() + "\n"
messages += "".join(line for line in message_defaults.splitlines(keepends=True) if line.startswith("panel-"))
yaml.safe_load(messages)
(stage / messages_path).parent.mkdir(parents=True, exist_ok=True)
(stage / messages_path).write_text(messages, encoding="utf-8")
for key, scoreboard in expected["scoreboards"].items():
    references = re.findall(r"%animation:(\w+)%", "\n".join(scoreboard["lines"]))
    assert references and all(ref in animations for ref in references), key
    assert len({len(animations[ref]["texts"]) for ref in references}) == 1, key
print("TAB scoreboards and animation references verified")
PYTHON

[[ $action == --apply ]] || exit 0

backup=$(mktemp -d /var/backups/nexaplay-winter.XXXXXXXX)
paths=(plugins/NexaChimes.jar plugins/NexaWinterLobby.jar plugins/NexaExtras.jar "${via_paths[@]}"
    plugins/TAB/config.yml plugins/TAB/animations.yml plugins/TAB/groups.yml
    plugins/FastAsyncWorldEdit/worldedit-config.yml plugins/NexaChimes/messages.yml)
managed=("${paths[@]}" plugins/NexaChimes/config.yml)
for path in "${managed[@]}"; do
    mkdir -p -- "$backup/$(dirname -- "$path")"
    if [[ -f "$paper_home/$path" ]]; then cp -a -- "$paper_home/$path" "$backup/$path"; fi
done

log="$paper_home/logs/latest.log"
old_log=$(stat -c '%d:%i' -- "$log")
rollback() {
    status=$?
    trap - EXIT
    if (( status != 0 )); then
        set +e
        systemctl stop "$service"
        for path in "${managed[@]}"; do
            if [[ -f "$backup/$path" ]]; then
                cp -a -- "$backup/$path" "$paper_home/$path"
            else
                rm -f -- "$paper_home/$path"
            fi
        done
        if [[ -d "$backup/world_lobby" && -d "$paper_home/world_lobby" ]]; then
            mv -- "$paper_home/world_lobby" "$backup/world_lobby.failed"
            cp -a --reflink=auto -- "$backup/world_lobby" "$paper_home/world_lobby"
        fi
        systemctl start "$service"
        echo "Restored previous plugins and settings from $backup" >&2
    fi
    find "$stage" -depth -delete
    exit "$status"
}
trap rollback EXIT
systemctl stop "$service"
cp -a --reflink=auto -- "$paper_home/world_lobby" "$paper_home/world_chimes" "$backup/"
for path in "${paths[@]}"; do
    pending="$paper_home/$path.pending"
    install -- "$stage/$path" "$pending"
    reference="$backup/$path"
    if [[ ! -f "$reference" ]]; then reference="$backup/plugins/NexaExtras.jar"; fi
    chmod --reference="$reference" -- "$pending"
    chown --reference="$reference" -- "$pending"
    mv -- "$pending" "$paper_home/$path"
done
systemctl start "$service"
timeout 125 bash -c '
    until [[ -f "$1" && $(stat -c "%d:%i" -- "$1") != "$2" ]] &&
        grep -Fq "Enabling NexaChimes v1.4.8" "$1" &&
        grep -Fq "Enabling NexaExtras v1.7.2" "$1" &&
        grep -Fq "Enabling NexaWinterLobby v1.2.4" "$1" &&
        grep -Fq "Enabling ViaVersion v5.13.0" "$1" &&
        grep -Fq "Enabling ViaBackwards v5.13.0" "$1" &&
        grep -Fq "Enabling ViaRewind v4.2.1" "$1" &&
        grep -Fq "NexaPlay privilege hierarchy ready" "$1" &&
        grep -Fq "Enabling TAB v6.2.1" "$1" &&
        grep -Fq "Chimes arena ready" "$1" &&
        grep -Eq "Winter plaza garlands ready: [1-9][0-9]* suspended lights" "$1" &&
        grep -Fq "Blood Moon podium ready" "$1" &&
        grep -Fq "NexaPlay support hologram ready" "$1" &&
        grep -Fq "Plaza activities ready: 15 gifts, 3 photo zones, 22 parkour stations" "$1"; do sleep 2; done
' bash "$log" "$old_log"
if grep -Ei 'Error occurred while enabling (NexaChimes|NexaExtras|NexaWinterLobby|TAB)|Could not load.*(NexaChimes|NexaExtras|NexaWinterLobby|TAB)' "$log"; then
    exit 1
fi
systemctl is-active --quiet "$service"
trap 'find "$stage" -depth -delete' EXIT
printf 'NexaPlay winter update installed. Backup: %s\n' "$backup"
