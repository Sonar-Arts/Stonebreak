#!/usr/bin/env bash
# Proof B: C# in a C++ program, with a runtime folder of its own and the engine's libraries in the same process.
#   PROOF_DOTNET  a folder with the runtime to copy (default: the installed .NET's)
set -euo pipefail
. "$(dirname "${BASH_SOURCE[0]}")/../shared/setup.sh"
work=$build/dotnet-host
rm -rf "${work:?}/run"
mkdir -p "$work/run/runtime/host/fxr" "$work/run/runtime/shared/Microsoft.NETCore.App"
export DOTNET_CLI_TELEMETRY_OPTOUT=1 DOTNET_NOLOGO=1

# The installed .NET 11: its folder and version.
line=$(dotnet --list-runtimes | tr -d '\r' | grep '^Microsoft\.NETCore\.App 11\.' | sort -V | tail -1) || { echo "No .NET 11 is installed" >&2; exit 1; }
v=$(cut -d' ' -f2 <<< "$line"); installed=${line#*[}; installed=${installed%]}
if [[ $host_os == windows ]]; then installed=$(cygpath -u "$installed"); fi
installed=$(cd "$installed/../.." && pwd)
headers=$(find "$installed"/packs/Microsoft.NETCore.App.Host.*/ -name hostfxr.h | sort -V | tail -1)
[[ -n $headers ]] || { echo "No hostfxr.h in $installed/packs" >&2; exit 1; }

from=${PROOF_DOTNET:-$installed}
cp -r "$from/host/fxr/$v" "$work/run/runtime/host/fxr/"
cp -r "$from/shared/Microsoft.NETCore.App/$v" "$work/run/runtime/shared/Microsoft.NETCore.App/"
engine_library core cenda_kernels "$work/run/engine"
engine_library ui mason_paint "$work/run/engine"
engine_library platform mason_platform "$work/run/engine"

compile dotnet-host -DHOSTFXR_INCLUDE="$(host "$(dirname "$headers")")"
cs() { # <project> <folder> <options>
  local project=$1 to=$2; shift 2
  dotnet build "$(host "$proofs/dotnet-host/$project")" -c Release -o "$(host "$to")" -v q -nodeReuse:false -p:UseSharedCompilation=false "$@" > "$work/$project.log" 2>&1 \
    || { cat "$work/$project.log"; exit 1; }
}
cs host "$work/host"
cp "$work/host/Host.dll" "$work/host/Host.runtimeconfig.json" "$work/run/"
cs content "$work/run/v1" -p:ContentVersion=1
cs content "$work/run/v2" -p:ContentVersion=2

if [[ $os == linux ]]; then program=$work/cmake/dotnet_host; else program=$work/cmake/dotnet_host.exe; fi
echo ".NET $v, $(du -sm "$work/run/runtime" | cut -f1) MB of runtime"
export DOTNET_ROOT=/nowhere   # an installed .NET must not matter
cd "$work"
"${run[@]}" "$program" "$(native "$work/run")" || { echo "proof B FAILED (exit code $?)"; exit 1; }
echo "ok    the process ends with exit code 0"

bad=0; codes=
for _ in 1 2 3 4 5 6 7 8 9 10; do
  code=0; "${run[@]}" "$program" "$(native "$work/run")" leave-running > "$work/leave.log" 2>&1 || code=$?
  if [[ $code != 0 ]]; then bad=$((bad + 1)); codes+=" $code"; fi
done
echo "note  leaving with the engine's workers still running: $((10 - bad)) of 10 ended with 0${codes:+, the others with$codes}"
echo "proof B passed"
