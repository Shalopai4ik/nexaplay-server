#!/usr/bin/env bash
set -euo pipefail

root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
module=${1:?Usage: build-add-on.sh chimes|background-music output.jar}
output=${2:?Supply an output JAR path}
case "$module" in
    chimes) release=21 ;;
    background-music) release=17 ;;
    *) echo "Unknown Minecraft add-on: $module" >&2; exit 2 ;;
esac
java_home=${PAPER_JAVA_HOME:-/opt/minecraft-event/java}
paper_home=${PAPER_SERVER_HOME:-/var/lib/minecraft-event}
stage=$(mktemp -d)
trap 'find "$stage" -depth -delete' EXIT
classpath=$(find "$paper_home/libraries" -type f -name '*.jar' -printf '%p:')
test -n "$classpath"
mapfile -t sources < <(find "$root/$module/src/main/java" -type f -name '*.java' | sort)
"$java_home/bin/javac" --release "$release" -encoding UTF-8 -proc:none -cp "$classpath" -d "$stage" "${sources[@]}"
"$java_home/bin/jar" --create --file "$output" -C "$stage" . -C "$root/$module/src/main/resources" .
printf '%s\n' "$output"
