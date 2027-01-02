#!/usr/bin/env bash
# Plays what Testing/record.sh recorded of the Java server on the C++ server, and compares.
#   Testing/replay.sh <folder of recordings> [scene...]   quiet scenes only: those without creatures, abilities, spells and recipes
# The results are in <folder>/replayed. Exit 0: all of them are the same. PROCS=<n>: so many at once (4).
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [[ $# -lt 1 || "$1" == -* ]]; then sed -n '2,4s/^# *//p' "${BASH_SOURCE[0]}"; exit 2; fi
IN="$(cd "$1" && pwd)"; shift
GAME="$ROOT/stonebreak-game"; BUILD="${STONEBREAK_NATIVE_BUILD:-$GAME/native/build/release}"; OUT="$IN/replayed"; mkdir -p "$OUT"
REPLAY="$BUILD/tests/replay/stonebreak-replay"
[[ -x "$REPLAY" ]] || { echo "not built: $REPLAY (cmake --build --preset release --target stonebreak-replay)"; exit 2; }
SDK="$(sed -n 's/^STONEBREAK_ENGINE_CENDA_DIR:[A-Z]*=//p' "$BUILD/CMakeCache.txt")"
ENGINE="$(find "$SDK/lib" "$SDK/build/release" \( -name 'libcenda_kernels.so' -o -name 'cenda_kernels.dll' \) 2>/dev/null | head -1)"
WORLDGEN="$(find "$BUILD" -maxdepth 2 \( -name 'libstonebreak_worldgen.so' -o -name 'stonebreak_worldgen.dll' \) | head -1)"
FILES=()
if [[ $# -gt 0 ]]; then for s in "$@"; do FILES+=("$IN/$s.txt"); done
else while IFS= read -r f; do FILES+=("$f"); done < <(grep -l -m1 '^quiet 1' "$IN"/*.txt | xargs -d '\n' ls -S); fi
# The long ones first, each in a process of its own.
printf '%s\0' "${FILES[@]}" | xargs -0 -P "${PROCS:-4}" -I{} "$REPLAY" "$ENGINE" "$WORLDGEN" "$GAME/src/main/resources" \
  "$GAME/src/test/resources/network/rules.json" "$OUT" {} > "$OUT/log.txt" 2>&1
grep FAILED "$OUT/log.txt"; BAD=0
for f in "${FILES[@]}"; do
  n="$(basename "$f")"; printf '%s: ' "$n"
  python3 "$ROOT/Testing/recording.py" compare "$f" "$OUT/$n" || BAD=1
done
exit "$BAD"
