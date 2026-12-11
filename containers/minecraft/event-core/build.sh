#!/usr/bin/env bash
set -euo pipefail

source_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
java_home=${PAPER_JAVA_HOME:-/opt/minecraft-event/java}
paper_home=${PAPER_SERVER_HOME:-/var/lib/minecraft-event}
base=${1:?Usage: build.sh existing-event-server-core.jar output.jar}
output=${2:?Usage: build.sh existing-event-server-core.jar output.jar}
source_root="$source_dir/src"
if [[ ${3:-} == --desert-only ]]; then
    source_root="$source_root/ru/yourserver/events/desertbr"
fi
build=$(mktemp -d)
trap 'find "$build" -depth -delete' EXIT
mapfile -t sources < <(find "$source_root" -type f -name '*.java' | sort)
classpath=$(find "$paper_home/libraries" -type f -name '*.jar' -printf '%p:')
test -n "$classpath"
test -s "$base"
if [[ $(realpath -m -- "$base") == "$(realpath -m -- "$output")" ]]; then
    echo "Use a separate output path for the staged JAR" >&2
    exit 1
fi

"$java_home/bin/javac" --release 21 -encoding UTF-8 -proc:none -cp "$classpath$base" -d "$build" "${sources[@]}"
python3 - "$base" "$build" "$output" <<'PY'
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import sys

base, build, output = map(Path, sys.argv[1:])
game = "ru/yourserver/events/desertbr/"
required = [
    game + "DesertBrGame.class",
    "ru/yourserver/events/MatchWonEvent.class",
    "plugin.yml",
]
with ZipFile(base) as old:
    if any(entry not in old.namelist() for entry in required):
        raise SystemExit("Expected the deployed event-server-core with MatchWonEvent")
    classes = {entry.relative_to(build).as_posix(): entry for entry in build.rglob("*.class")}
    with ZipFile(output, "w", ZIP_DEFLATED) as updated:
        for entry in old.infolist():
            if entry.filename not in classes and not (entry.filename.startswith(game) and entry.filename.endswith(".class")):
                updated.writestr(entry, old.read(entry))
        for name, entry in sorted(classes.items()):
            updated.write(entry, name)
PY
printf '%s\n' "$output"
