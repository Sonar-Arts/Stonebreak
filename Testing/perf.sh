#!/usr/bin/env bash
# Frame-time benchmarks of the running game, made for agents to drive (see Testing/perf/README.md, or run it bare).
set -euo pipefail
source "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/python.sh"
exec "${PY[@]}" "$(dirname "${BASH_SOURCE[0]}")/perf/perf.py" "$@"
