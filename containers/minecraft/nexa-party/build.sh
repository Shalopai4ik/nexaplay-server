#!/usr/bin/env bash
set -euo pipefail

source_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
java_home=${PAPER_JAVA_HOME:-/opt/minecraft-event/java}
paper_home=${PAPER_SERVER_HOME:-/var/lib/minecraft-event}
core=${NEXA_EVENT_CORE_JAR:?Expected the staged event-server-core JAR}
output=${1:?Expected the destination JAR}
build=$(mktemp -d)
trap 'find "$build" -depth -delete' EXIT
auth=("$paper_home"/plugins/AuthMe-*.jar)
if [[ ${#auth[@]} != 1 || ! -f "${auth[0]}" ]]; then
    echo "Expected one AuthMe JAR" >&2
    exit 1
fi
classpath=$(find "$paper_home/libraries" -type f -name '*.jar' -printf '%p:')
"$java_home/bin/javac" --release 21 -encoding UTF-8 -proc:none -cp "$classpath$core:${auth[0]}" -d "$build" "$source_dir/NexaParty.java"
"$java_home/bin/jar" cf "$output" -C "$build" . -C "$source_dir" plugin.yml
