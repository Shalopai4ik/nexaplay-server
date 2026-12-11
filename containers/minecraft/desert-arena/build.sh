#!/usr/bin/env bash
set -euo pipefail

source_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
java_home=${PAPER_JAVA_HOME:-/opt/minecraft-event/java}
paper_home=${PAPER_SERVER_HOME:-/var/lib/minecraft-event}
output=${1:-"$source_dir/DesertArena.jar"}
build=$(mktemp -d)
trap 'rm -f -- "$build/plugin.yml" "$build"/DesertArena*.class "$build/ArenaPlans.class"; rmdir -- "$build"' EXIT

classpath=$(find "$paper_home/libraries" -type f -name '*.jar' -printf '%p:')
if [[ -z "$classpath" ]]; then
    echo "Paper libraries are missing under $paper_home/libraries" >&2
    exit 1
fi

"$java_home/bin/javac" -encoding UTF-8 -proc:none -cp "$classpath" -d "$build" "$source_dir/DesertArena.java" "$source_dir/ArenaPlans.java"
cp -- "$source_dir/plugin.yml" "$build/"
"$java_home/bin/jar" cf "$output" -C "$build" .
printf '%s\n' "$output"
