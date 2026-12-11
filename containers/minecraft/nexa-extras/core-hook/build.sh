#!/usr/bin/env bash
set -euo pipefail

source_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
java_home=${PAPER_JAVA_HOME:-/opt/minecraft-event/java}
paper_home=${PAPER_SERVER_HOME:-/var/lib/minecraft-event}
input=${1:?Expected path to the original event-server-core JAR}
output=${2:?Expected an output path different from the input}
if [[ $(realpath -m -- "$input") == $(realpath -m -- "$output") ]]; then
    echo "Input and output must differ" >&2
    exit 1
fi
asm=${NEXA_ASM_JAR:-"$paper_home/plugins/LuckPerms/libs/asm-9.8.jar"}
classpath=$(find "$paper_home/libraries" -type f -name '*.jar' -printf '%p:')
build=$(mktemp -d)
trap 'rm -f -- "$build/ru/yourserver/events/MatchWonEvent.class"; rmdir -- "$build/ru/yourserver/events" "$build/ru/yourserver" "$build/ru" "$build"' EXIT
"$java_home/bin/javac" -proc:none -cp "$classpath" -d "$build" "$source_dir/MatchWonEvent.java"
"$java_home/bin/java" -cp "$asm" "$source_dir/AddMatchHooks.java" "$input" "$output" "$build/ru/yourserver/events/MatchWonEvent.class"
