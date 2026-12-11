#!/usr/bin/env bash
set -euo pipefail

mode=${1:-all}
if [[ $# -gt 1 || ( $mode != all && $mode != --chat-only && $mode != --chimes-only ) ]]; then
    echo "Usage: deploy-chimes-ui.sh [--chat-only|--chimes-only]" >&2
    exit 2
fi

source_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
paper_home=${PAPER_SERVER_HOME:-/var/lib/minecraft-event}
java_home=${PAPER_JAVA_HOME:-/opt/minecraft-event/java}
export PAPER_SERVER_HOME="$paper_home" PAPER_JAVA_HOME="$java_home"
service=minecraft-event.service
stage=$(mktemp -d)
cleanup() { find "$stage" -depth -delete; }
trap cleanup EXIT

systemctl is-active --quiet "$service"
mkdir -p "$stage/plugins"
paths=()
if [[ $mode != --chimes-only ]]; then
    core=("$paper_home"/plugins/event-server-core-*.jar)
    test "${#core[@]}" -eq 1 && test -f "${core[0]}"
    mkdir -p "$stage/chat"
    classpath=$(find "$paper_home/libraries" -type f -name '*.jar' -printf '%p:')
    classpath+="$paper_home/plugins/NexaPrefixes.jar:"
    "$java_home/bin/javac" --release 21 -encoding UTF-8 -proc:none -cp "$classpath${core[0]}" \
        -d "$stage/chat" "$source_dir/event-chat/EventChat.java"
    "$java_home/bin/jar" cf "$stage/plugins/EventChat.jar" -C "$stage/chat" . -C "$source_dir/event-chat" plugin.yml
    paths+=(plugins/EventChat.jar)
fi
if [[ $mode != --chat-only ]]; then
    bash "$source_dir/build-add-on.sh" chimes "$stage/plugins/NexaChimes.jar"
    config=plugins/NexaChimes/config.yml
    mkdir -p "$stage/plugins/NexaChimes"
    python3 - "$paper_home/$config" "$source_dir/chimes/src/main/resources/config.yml" "$stage/$config" <<'PY'
from pathlib import Path
import sys
import yaml

current_path, default_path, output = map(Path, sys.argv[1:])
current = yaml.safe_load(current_path.read_text(encoding="utf-8"))
defaults = yaml.safe_load(default_path.read_text(encoding="utf-8"))

def supply_defaults(current, defaults):
    for key, value in defaults.items():
        if key not in current:
            current[key] = value
        elif isinstance(value, dict) and isinstance(current[key], dict):
            supply_defaults(current[key], value)

for section, keys in (
    (current["match"], ("warning-seconds", "intervals-seconds")),
    (current["arena"].get("shrink", {}), ("start-strike", "layers")),
    (current["events"], ("circle", "finale", "swap", "beacons", "balance", "runes", "jump")),
):
    for key in keys:
        section.pop(key, None)
for event in current["events"].values():
    event.pop("duration-ticks", None)
ice = current["events"].get("ice", {})
if ice.get("delay-ticks") == 20:
    ice["delay-ticks"] = defaults["events"]["ice"]["delay-ticks"]
if current.get("chimes-revision", 0) < defaults["chimes-revision"]:
    # The plugin migrates saved settings and messages on first enable.
    defaults.pop("chimes-revision")
current["events"].setdefault("freeze", {})["duration-seconds"] = 5
for key, obsolete in {
    "freeze": ("damage", "damage-interval-ticks", "knockback"),
    "hail": ("delay-ticks", "count", "knockback"),
    "ice": ("restore-seconds", "restore-ticks"),
    "fireworks": ("delay-ticks", "count", "knockback", "boosted-multiplier"),
}.items():
    for option in obsolete:
        current["events"].get(key, {}).pop(option, None)
supply_defaults(current, defaults)
enabled = sum(
    current["events"][key].get("enabled", True)
    and current["events"][key].get("weight", 0) > 0
    for key in defaults["events"]
)
if enabled < 12:
    raise SystemExit("Chimes needs at least 12 enabled trials with positive weights")
output.write_text(yaml.safe_dump(current, allow_unicode=True, sort_keys=False), encoding="utf-8")
PY
    paths+=(plugins/NexaChimes.jar "$config")
    if [[ $mode == --chimes-only ]]; then
        messages=plugins/NexaChimes/messages.yml
        cp -- "$paper_home/$messages" "$stage/$messages"
        paths+=("$messages")
    fi
fi

if [[ $mode == all ]]; then
    mkdir -p "$stage/plugins/NexaChimes" "$stage/plugins/TAB"
    paths+=(plugins/TAB/config.yml plugins/NexaChimes/messages.yml)
    python3 - "$paper_home" "$source_dir" "$stage" <<'PY'
from pathlib import Path
import re
import sys
import yaml

paper, source, stage = map(Path, sys.argv[1:])
tab = Path("plugins/TAB/config.yml")
actual = (paper / tab).read_text(encoding="utf-8")
template = (source / "tab/header-footer.yml").read_text(encoding="utf-8")
chimes_pattern = r"(?ms)^    chimes:\n.*?(?=^    \S|^\S|\Z)"
design = re.search(chimes_pattern, template).group()
section = re.search(r"(?ms)^header-footer:\n.*?(?=^\S|\Z)", actual)
if not section:
    raise SystemExit("TAB header-footer is missing")
header = section.group()
if re.search(chimes_pattern, header):
    updated = re.sub(chimes_pattern, lambda _: design, header)
else:
    updated, changes = re.subn(r"(?m)^    default:", lambda _: design + "    default:", header)
    if changes != 1:
        raise SystemExit("TAB needs one default header design")
result = actual[:section.start()] + updated + actual[section.end():]
expected = yaml.safe_load(actual)
expected["header-footer"]["designs"]["chimes"] = yaml.safe_load(template)["header-footer"]["designs"]["chimes"]
if yaml.safe_load(result) != expected:
    raise SystemExit("TAB update changed settings outside Chimes")
(stage / tab).write_text(result, encoding="utf-8")

messages = Path("plugins/NexaChimes/messages.yml")
saved = yaml.safe_load((paper / messages).read_text(encoding="utf-8"))
defaults = yaml.safe_load((source / "chimes/src/main/resources/messages.yml").read_text(encoding="utf-8"))
keys = (
    "prefix", "status", "joined", "left", "not-queued", "unavailable", "full",
    "countdown", "warning", "strike-subtitle", "bar", "score-title", "eliminated", "placement", "winner",
)
saved.update({key: defaults[key] for key in keys})
(stage / messages).write_text(yaml.safe_dump(saved, allow_unicode=True, sort_keys=False), encoding="utf-8")
PY
fi

backup=$(mktemp -d /var/backups/nexaplay-chimes-ui.XXXXXXXX)
log=$paper_home/logs/latest.log
previous_log=$(stat -c '%d:%i' -- "$log")
for path in "${paths[@]}"; do
    mkdir -p "$backup/${path%/*}"
    cp -a -- "$paper_home/$path" "$backup/$path"
done

recover() {
    status=$?
    if [[ $status -ne 0 ]]; then
        set +e
        systemctl stop "$service"
        for path in "${paths[@]}"; do cp -a -- "$backup/$path" "$paper_home/$path"; done
        systemctl start "$service"
        printf 'Previous configuration restored from %s\n' "$backup" >&2
    fi
    cleanup
    exit "$status"
}
trap recover EXIT
systemctl stop "$service"
for path in "${paths[@]}"; do
    pending="$paper_home/$path.pending"
    install -- "$stage/$path" "$pending"
    chmod --reference="$backup/$path" -- "$pending"
    chown --reference="$backup/$path" -- "$pending"
    mv -- "$pending" "$paper_home/$path"
done
systemctl start "$service"
timeout 90 bash -c '
    until [[ -f "$1" && $(stat -c "%d:%i" -- "$1") != "$2" ]] &&
        grep -qF "Enabling NexaChimes" "$1" &&
        grep -qF "Chimes and global chat routing enabled" "$1" &&
        grep -qF "Chimes arena ready" "$1" &&
        grep -qE "Done \(.*For help" "$1"; do
        sleep 1
    done
' bash "$log" "$previous_log"
if [[ $mode != --chat-only ]]; then
    chimes_version=$(sed -n 's/^version: //p' "$source_dir/chimes/src/main/resources/plugin.yml")
    test -n "$chimes_version"
    grep -qF "Enabling NexaChimes v$chimes_version" "$log"
fi
if [[ $mode != --chimes-only ]]; then grep -qF "Enabling EventChat v1.2.2" "$log"; fi
if grep -Ei 'Error occurred while enabling (NexaChimes|EventChat|TAB)|Could not load.*(NexaChimes|EventChat|TAB)' "$log"; then
    exit 1
fi
systemctl is-active --quiet "$service"
trap cleanup EXIT
printf 'NexaPlay updated. Backup: %s\n' "$backup"
