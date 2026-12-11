#!/usr/bin/env bash
set -euo pipefail

source_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
java_home=${PAPER_JAVA_HOME:-/opt/minecraft-event/java}
paper_home=${PAPER_SERVER_HOME:-/var/lib/minecraft-event}
output=${1:-"$source_dir/NexaExtras.jar"}
build=$(mktemp -d)
trap 'find "$build" -depth -delete' EXIT

classpath=$(find "$paper_home/libraries" -type f -name '*.jar' -printf '%p:')
for plugin in AuthMe event-server-core LuckPerms NexaChimes; do
    jars=("$paper_home"/plugins/"$plugin"*.jar)
    if [[ ${#jars[@]} -ne 1 || ! -f "${jars[0]}" ]]; then
        echo "Expected one $plugin jar in $paper_home/plugins" >&2
        exit 1
    fi
    jar="${jars[0]}"
    if [[ $plugin == event-server-core && -n ${NEXA_EVENT_CORE_JAR:-} ]]; then jar=$NEXA_EVENT_CORE_JAR; fi
    if [[ $plugin == NexaChimes && -n ${NEXA_CHIMES_JAR:-} ]]; then jar=$NEXA_CHIMES_JAR; fi
    classpath+="$jar:"
done

"$java_home/bin/javac" --release 21 -encoding UTF-8 -proc:none -cp "${classpath}$paper_home/plugins/SkinsRestorer.jar" \
    -d "$build" "$source_dir/NexaExtras.java" "$source_dir/DesertLobby.java" "$source_dir/RankGroups.java" "$source_dir/NexaCases.java" "$source_dir/PlazaActivities.java"
"$java_home/bin/jar" cf "$output" -C "$build" . -C "$source_dir" plugin.yml -C "$source_dir" config.yml
printf '%s\n' "$output"
