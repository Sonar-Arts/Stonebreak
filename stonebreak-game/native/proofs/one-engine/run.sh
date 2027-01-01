#!/usr/bin/env bash
# Proof A: Java and a C++ library use one loaded engine. Each line is a process of its own.
set -euo pipefail
. "$(dirname "${BASH_SOURCE[0]}")/../shared/setup.sh"
work=$build/one-engine; mkdir -p "$work/classes" "$work/copy" "$work/empty"

core=$(engine_jar core); slf4j=$(slf4j_jar)
engine_library core cenda_kernels "$work/copy"          # the second copy, where the loader looks by name
if [[ -n ${ENGINE_LIBS:-} ]]; then
  engine_library core cenda_kernels "$work/own"
  source=(-Dcenda.kernels.path="$(native "$work/own/$(lib_name cenda_kernels)")"); real=$work/own/$(lib_name cenda_kernels)
else
  source=(-Dcenda.natives.cache="$(native "$work/cache")")   # Java takes it out of the jar, as in a shipped game
fi

compile one-engine -DENGINE_LIBRARY="$(native "$work/copy/$(lib_name cenda_kernels)")"
javac -d "$(host "$work/classes")" -cp "$(host "$core")$host_separator$(host "$slf4j")" "$(host "$proofs/one-engine/OneEngine.java")"

cd "$work/empty"   # no build folder near, where the engine's loader would look first
classes=$(native "$work/classes")$separator$(native "$core")$separator$(native "$slf4j")
one() { # <folder the loader looks in> <order> <way> <library> <what>
  library_path "$1" "${java_run[@]}" --enable-native-access=ALL-UNNAMED -Dslf4j.internal.verbosity=ERROR "${source[@]}" -cp "$classes" \
    OneEngine "$2" "$3" "$(native "$build/one-engine/cmake/$(lib_name "$4")")" "$5"
}

failed=0
try() { # <expected verdict, ? = only note it> <what it is> <args of one>
  local want=$1 title=$2 out got; shift 2
  out=$(one "$@" 2>&1 | tr -d '\r') || true
  got=$(sed -n 's/^VERDICT //p' <<< "$out")
  if [[ $want == "?" ]]; then printf 'note  %-10s %s\n' "${got:-CRASH}" "$title"
  elif [[ $got == "$want" ]]; then printf 'ok    %-10s %s\n' "$got" "$title"
  else printf 'FAIL  %-10s %s (expected %s)\n' "${got:-CRASH}" "$title" "$want"; failed=1; echo "$out"; fi
  if [[ -n ${VERBOSE:-} ]]; then grep -v '^VERDICT' <<< "$out" || true; fi
}

name=$(lib_name cenda_kernels); copy=$(native "$work/copy/$name")
echo "Java loads the engine first; a copy of it lies where the loader looks by name:"
try ONE "by the address of an engine function"             "$work/copy" java-first address game -
try ONE "by path, only if loaded already"                  "$work/copy" java-first loaded  game -
try ONE "by path, opened again"                            "$work/copy" java-first open    game -
try ONE "by name"                                          "$work/copy" java-first open    game "$name"
try ONE "as a dependency of the library"                   "$work/copy" java-first linked  game_linked -
echo "Ways to get it wrong:"
try TWO "by the path of a copy"                            "$work/empty" java-first open   game "$copy"
try TWO "by name, before Java loads its own"               "$work/copy"  game-first open   game "$name"
try TWO "as a dependency, before Java loads its own"       "$work/copy"  game-first linked game_linked -
echo "Mistakes that are refused:"
try REFUSED "the address of something else"                "$work/copy"  java-first foreign game -
try REFUSED "the path of a copy, only if loaded already"   "$work/empty" java-first loaded  game "$copy"
try REFUSED "by path, only if loaded, before Java loads it" "$work/empty" game-first loaded game "$copy"
try REFUSED "by name, with nothing where the loader looks" "$work/empty" game-first open    game "$name"
try NOT-LOADED "as a dependency, with nothing where the loader looks" "$work/empty" game-first linked game_linked -
if [[ -z ${ENGINE_LIBS:-} ]]; then real=$(find "$work/cache" -name "$name" | head -1); fi
rm -f "$work/empty/other-name-$name"
if ln "$real" "$work/empty/other-name-$name" 2> /dev/null; then
  try "?" "by a second name of the same file (hard link)"  "$work/empty" java-first open game "$(native "$work/empty/other-name-$name")"
fi
[[ $failed == 0 ]] && echo "proof A passed" || { echo "proof A FAILED"; exit 1; }
