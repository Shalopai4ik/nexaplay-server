#!/usr/bin/env bash
set -euo pipefail

source_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
java_home=${PAPER_JAVA_HOME:-/opt/minecraft-event/java}
paper_home=${PAPER_SERVER_HOME:-/var/lib/minecraft-event}
output=${1:-"$source_dir/NexaWinterLobby.jar"}
build=$(mktemp -d)
trap 'rm -f -- "$build"/NexaWinterLobby*.class "$build"/WinterDecor*.class "$build"/ModeNpc*.class; rmdir -- "$build"' EXIT

classpath=$(find "$paper_home/libraries" -type f -name '*.jar' -printf '%p:')
citizens_jar=${CITIZENS_JAR:-$paper_home/plugins/Citizens.jar}
test -f "$citizens_jar"
classpath+="$citizens_jar:"
for plugin in AuthMe event-server-core; do
    jars=("$paper_home"/plugins/"$plugin"-*.jar)
    if [[ ${#jars[@]} -ne 1 || ! -f "${jars[0]}" ]]; then
        echo "Expected one $plugin jar in $paper_home/plugins" >&2
        exit 1
    fi
    jar=${jars[0]}
    if [[ $plugin == event-server-core && -n ${NEXA_EVENT_CORE_JAR:-} ]]; then jar=$NEXA_EVENT_CORE_JAR; fi
    classpath+="$jar:"
done

"$java_home/bin/javac" -encoding UTF-8 -proc:none -cp "${classpath%:}" -d "$build" "$source_dir/NexaWinterLobby.java" "$source_dir/WinterDecor.java" "$source_dir/ModeNpc.java"
"$java_home/bin/jar" cf "$output" -C "$build" . -C "$source_dir" plugin.yml
printf '%s\n' "$output"
