# Sourced by both proofs: where things are, on Linux, on Windows (Git Bash) and with Windows programs under Wine (PROOF_WINE=1).
#   PROOF_JARS   a folder with the engine's jars and slf4j-api (default: ~/.m2, at the version Maven would take)
#   ENGINE_LIBS  a folder with the engine's libraries, to use these instead of the ones in the jars
#   ENGINE_SDK   Open Mason's Cenda SDK (default: ../target/openmason-cenda-sdk)
#   PROOF_JAVA   the java that runs proof A (default: JAVA_HOME's, else the one on the PATH)
proofs=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
repo=$(cd "$proofs/../../.." && pwd)
case "$(uname -s)" in MINGW* | MSYS* | CYGWIN*) os=windows ;; *) os=linux ;; esac
host_os=$os
if [[ -n ${PROOF_WINE:-} ]]; then
  os=wine
  export WINEDLLOVERRIDES="mscoree=b;mshtml="   # Wine opens a C# assembly through its own mscoree
fi
build=$proofs/build/$os; mkdir -p "$build"
sdk=${ENGINE_SDK:-$proofs/../target/openmason-cenda-sdk}
[[ -f $sdk/native/kernels/include/cenda/kernels.h ]] || {
  echo "No Cenda SDK in $sdk: mvn -f stonebreak-game/native/pom.xml initialize" >&2; exit 1; }

# A path as the programs under test write it, and as the tools of this machine do.
native() { case $os in windows) cygpath -m "$1" ;; wine) echo "z:$1" ;; *) echo "$1" ;; esac; }
host() { if [[ $host_os == windows ]]; then cygpath -m "$1"; else echo "$1"; fi; }
if [[ $os == linux ]]; then separator=:; else separator=';'; fi
if [[ $host_os == linux ]]; then host_separator=:; else host_separator=';'; fi
lib_name() { if [[ $os == linux ]]; then echo "lib$1.so"; else echo "$1.dll"; fi; }
run=(); if [[ $os == wine ]]; then run=(wine); fi
java_run=("${run[@]}" "${PROOF_JAVA:-${JAVA_HOME:+$JAVA_HOME/bin/}java}")

# Runs a command with one more folder in which the loader looks for libraries by name.
library_path() {
  local folder=$1; shift
  case $os in
    linux) LD_LIBRARY_PATH=$folder "$@" ;;
    windows) PATH="$folder:$PATH" "$@" ;;
    wine) WINEPATH=$(native "$folder") "$@" ;;
  esac
}

version() {
  local v; v=$(sed -n 's/^-Dopenmason.version=//p' "$repo/.mvn/maven.config" 2> /dev/null || true)
  [[ -n $v ]] || v=$(sed -n 's:.*<openmason.version>\(.*\)</openmason.version>.*:\1:p' "$repo/pom.xml" | head -1)
  echo "$v"
}
engine_jar() { # core | ui | platform
  local v jar; v=$(version)
  jar=${PROOF_JARS:-$HOME/.m2/repository/com/openmason/openmason-engine-$1/$v}/openmason-engine-$1-$v.jar
  [[ -f $jar ]] || { echo "No $jar" >&2; return 1; }
  echo "$jar"
}
slf4j_jar() {
  local jar; jar=$(find "${PROOF_JARS:-$HOME/.m2/repository/org/slf4j/slf4j-api}" -name 'slf4j-api-2*.jar' ! -name '*sources*' | sort -V | tail -1)
  [[ -n $jar ]] || { echo "No slf4j-api" >&2; return 1; }
  echo "$jar"
}
engine_library() { # <module> <library> <folder>: a copy of the library in the folder
  local file; file=$(lib_name "$2"); mkdir -p "$3"
  if [[ -n ${ENGINE_LIBS:-} ]]; then cp -f "$ENGINE_LIBS/$file" "$3/$file"
  else unzip -oqj "$(engine_jar "$1")" "natives/$([[ $os == linux ]] && echo linux || echo windows)-x86_64/$file" -d "$3"; fi
}

compile() { # <proof> <cmake options>
  local to=$build/$1/cmake; shift
  cmake -S "$(host "$proofs")" -B "$(host "$to")" -DCMAKE_BUILD_TYPE=Release -DENGINE_SDK="$(host "$sdk")" ${PROOF_CMAKE:-} "$@" > "$to.log" 2>&1 \
    && cmake --build "$(host "$to")" --parallel 4 >> "$to.log" 2>&1 || { cat "$to.log"; return 1; }
}
