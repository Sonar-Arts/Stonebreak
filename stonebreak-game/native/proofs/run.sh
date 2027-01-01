#!/usr/bin/env bash
# Both proofs, or the one named: run.sh [one-engine | dotnet-host]
set -euo pipefail
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
for proof in ${1:-one-engine dotnet-host}; do echo "== $proof"; bash "$here/$proof/run.sh"; done
