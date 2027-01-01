#!/usr/bin/env bash
#
# Builds Stonebreak's own native libraries from the CURRENT sources: libstonebreak (the game itself,
# moving to C++ part by part, #477) and libstonebreak_worldgen (the world generator, #386).
#
# Wired into the "Stonebreak" IntelliJ run configuration as a before-launch step (this directory's
# glue POM: `initialize exec:exec@worldgen-natives`; initialize unpacks Open Mason's Cenda SDK into
# target/openmason-cenda-sdk, #388), so launching the game always runs against a lib built from the
# checked-out tree. Also safe to run by hand (after one `mvn -f stonebreak-game/native/pom.xml
# initialize` from the repository root):
#
#     stonebreak-game/native/build-worldgen.sh [debug|release|asan]
#
# A missing toolchain or a compile error prints a warning and exits 0: the game then starts with the
# libraries of the last good build, if there are any. Without libstonebreak it does not start at all
# (blocks, items and settings have no Java version); without the worldgen library no world does.

set -uo pipefail

PRESET="${1:-release}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BUILD_DIR="$HERE/build/$PRESET"
case "$(uname -s)" in
  Darwin) LIB_NAME=libstonebreak_worldgen.dylib ;;
  MINGW*|MSYS*|CYGWIN*) LIB_NAME=stonebreak_worldgen.dll ;;
  *) LIB_NAME=libstonebreak_worldgen.so ;;
esac
LIB="$BUILD_DIR/$LIB_NAME"

warn() { echo "[worldgen] WARNING: $*" >&2; }

# Compilers side by side: a bare --parallel starts one for every file.
JOBS="$(getconf _NPROCESSORS_ONLN 2>/dev/null || echo 4)"

# `cmake --preset` resolves CMakePresets.json against the CWD.
cd "$HERE" || { warn "cannot enter $HERE — skipping worldgen natives."; exit 0; }

CMAKE="${CMAKE_BIN:-}"
if [[ -z "$CMAKE" ]]; then
  for c in "$(command -v cmake 2>/dev/null || true)" \
           "/c/Program Files/CMake/bin/cmake.exe" \
           "/opt/homebrew/bin/cmake" "/usr/local/bin/cmake" "/snap/bin/cmake"; do
    [[ -n "$c" && -x "$c" ]] && CMAKE="$c" && break
  done
fi
if [[ -z "$CMAKE" ]]; then
  warn "cmake not found — skipping worldgen natives; the game uses the last good build, if there is one."
  warn "install CMake 3.25+ and a C++23 compiler (Open Mason's openmason-engine/cenda/setup-cenda.sh does both)."
  exit 0
fi

# The engine-side inputs (Open Mason's Cenda SDK) must be unpacked first, unless a configured cache
# already points STONEBREAK_ENGINE_CENDA_DIR somewhere else (the dev loop's checkout override).
if [[ ! -f "$BUILD_DIR/CMakeCache.txt" && ! -f "$HERE/target/openmason-cenda-sdk/cmake/CendaFastNoise2.cmake" ]]; then
  warn "Open Mason's Cenda SDK is not unpacked — skipping worldgen natives; the game uses the last good build, if there is one."
  warn "run 'mvn -f stonebreak-game/native/pom.xml initialize' from the repository root (the run configuration does)."
  exit 0
fi

if [[ ! -f "$BUILD_DIR/CMakeCache.txt" ]]; then
  echo "[worldgen] configuring '$PRESET' preset..."
  if ! "$CMAKE" --preset "$PRESET" >/dev/null; then
    warn "cmake configure failed — skipping worldgen natives; the game uses the last good build, if there is one."
    exit 0
  fi
fi

# Incremental: a no-op in well under a second when nothing changed.
# The two libraries first and on their own: optional targets (libstonebreak_terrain) must never take them down.
if ! "$CMAKE" --build --preset "$PRESET" --parallel "$JOBS" --target stonebreak stonebreak_worldgen >/dev/null; then
  warn "the game's native libraries failed to build — the game uses the last good build, if there is one."
  warn "re-run '$0 $PRESET' without redirection, or 'cmake --build --preset $PRESET', to see the errors."
  exit 0
fi

# Then everything else (tests, the DaedalusTGM terrain pipeline when the Cenda SDK carries cenda/infer.h): best effort.
if ! "$CMAKE" --build --preset "$PRESET" --parallel "$JOBS" >/dev/null 2>&1; then
  warn "optional native targets (terrain pipeline / tests) failed to build; the libraries the game needs are fine."
fi

if [[ ! -f "$LIB" ]]; then
  for CONFIG in Release Debug; do
    [[ -f "$BUILD_DIR/$CONFIG/$LIB_NAME" ]] && LIB="$BUILD_DIR/$CONFIG/$LIB_NAME" && break
  done
fi
if [[ ! -f "$LIB" ]]; then
  warn "build reported success but $LIB is missing — the game uses the last good build, if there is one."
  exit 0
fi

echo "[worldgen] natives ready: $LIB"
