#!/usr/bin/env bash
# Records scripted scenes on the headless Java server, tick by tick, as text: the reference a ported system is held against.
#   Testing/record.sh <folder> [scene...]      all scenes without names (they are in network/server/recording/Scenes.java)
#   Testing/recording.py compare <a> <b>       where two recordings part
#   Testing/recording.py seen <file>           what happened in one
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [[ $# -lt 1 || "$1" == -* ]]; then sed -n '2,5s/^# *//p' "${BASH_SOURCE[0]}"; exit 2; fi
mkdir -p "$1"; OUT="$(cd "$1" && pwd)"; shift
JDK="${STONEBREAK_JDK:-$HOME/.jdks/ms-25.0.3}"; [[ -d "$JDK" ]] || JDK="${JAVA_HOME:?No JDK 25 found. Set STONEBREAK_JDK.}"
export JAVA_HOME="$JDK"
cd "$ROOT"
mvn -q test-compile dependency:build-classpath -Dmdep.outputFile=target/test-classpath.txt -Dmdep.includeScope=test \
  -pl stonebreak-game -am
SEP=:; case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) SEP=";" ;; esac
cd stonebreak-game   # the native libraries are found from here
exec "$JDK/bin/java" --enable-native-access=ALL-UNNAMED \
  -cp "target/test-classes${SEP}target/classes${SEP}$(cat target/test-classpath.txt)" \
  com.stonebreak.network.server.recording.RecordScene "$OUT" "$@"
