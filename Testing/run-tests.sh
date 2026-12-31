#!/usr/bin/env bash
# Runs the tests a change affects (see Testing/README.md). Same file in Stonebreak and OpenMason.
set -euo pipefail

# In braces, so that bash has read the whole script before it starts: editing it during a run does no harm.
{
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$HERE/.." && pwd)"
HARNESS="$HERE/harness.py"
export PYTHONDONTWRITEBYTECODE=1
# shellcheck source=python.sh
source "$HERE/python.sh"

usage() {
  cat <<'EOF'
Usage: Testing/run-tests.sh [options] [affected | all | integration | regression | <system>...]

  affected           (default) the Java, C++ and C# tests that use something you changed
  all, <system>...   the whole suite, or whole systems (--list), changed or not

  --explain          only say what would run and why
  --data             also run data-intensive tests (tagged or labelled data); never on CI
  --slow             also run tests that wait out real time (tagged slow); never on CI
  --update-baseline  record the tests that ran as the new baseline (green runs only)
  --report FILE      also write the result as Markdown, even when the build fails
  --list             the system catalog
  --verbose          show the output of Maven, CMake and dotnet

  TEST_FORKS=<n>     test processes side by side (default: from the cores and the free memory)
EOF
}

# ── Arguments ───────────────────────────────────────────────────────
VERBOSE=0
EXPLAIN=0
DATA=0
SLOW=0
REPORT=""
PLAN_ARGS=()
SUMMARIZE_ARGS=()
SCOPE_WORDS=()
while [[ $# -gt 0 ]]; do
  case "$1" in
    -h|--help)         usage; exit 0 ;;
    --list)            exec "${PY[@]}" "$HARNESS" list ;;
    --explain)         EXPLAIN=1; PLAN_ARGS+=(--explain); shift ;;
    --data)            DATA=1; PLAN_ARGS+=(--data); shift ;;
    --slow)            SLOW=1; PLAN_ARGS+=(--slow); shift ;;
    --update-baseline) SUMMARIZE_ARGS+=(--update-baseline); shift ;;
    --verbose)         VERBOSE=1; shift ;;
    --report)
      if [[ $# -lt 2 || "$2" == -* ]]; then echo "--report needs a file path" >&2; exit 2; fi
      REPORT="$2"; shift 2 ;;
    --report=*)        REPORT="${1#--report=}"; shift ;;
    -*)                echo "Unknown flag: $1" >&2; usage >&2; exit 2 ;;
    *)                 SCOPE_WORDS+=("$1"); shift ;;
  esac
done
if [[ "${CI:-}" == true && $((DATA + SLOW)) -gt 0 ]]; then
  echo "--data and --slow are for a developer's machine: CI never runs those tests" >&2
  exit 2
fi
if [[ "$SLOW" -eq 1 && " ${SUMMARIZE_ARGS[*]-} " == *" --update-baseline "* ]]; then
  echo "--update-baseline records the default run; drop --slow" >&2
  exit 2
fi
SCOPE="$(IFS=','; echo "${SCOPE_WORDS[*]:-affected}")"
if [[ -n "$REPORT" ]]; then
  [[ "$REPORT" == /* ]] || REPORT="$PWD/$REPORT"
  SUMMARIZE_ARGS+=(--report "$REPORT")
fi

HAS_JAVA="$("${PY[@]}" "$HARNESS" has-java --scope "$SCOPE")"   # yes | no

# ── JDK ─────────────────────────────────────────────────────────────
if [[ "$HAS_JAVA" == yes ]]; then
  CAND="${STONEBREAK_JDK:-}"
  if [[ -z "$CAND" && -d "$HOME/.jdks/ms-25.0.3" ]]; then CAND="$HOME/.jdks/ms-25.0.3"; fi
  CAND="${CAND:-${JAVA_HOME:-}}"
  if [[ -z "$CAND" ]] || ! "$CAND/bin/java" -version 2>&1 | grep 'version "25' >/dev/null; then
    echo "No JDK 25 found. Set STONEBREAK_JDK to a JDK 25 installation." >&2
    exit 2
  fi
  export JAVA_HOME="$CAND"
  export PATH="$JAVA_HOME/bin:$PATH"
fi

cd "$ROOT"
# A local Open Mason override (scripts/openmason-local.sh --use) changes what this run tests against.
if grep -qs 'openmason.version' .mvn/maven.config; then
  echo "NOTE: .mvn/maven.config overrides Open Mason: $(grep -o 'openmason.version=[^ ]*' .mvn/maven.config)"
fi

WORK="$(mktemp -d "${TMPDIR:-/tmp}/run-tests-XXXXXX")"
LOG="$WORK/build.log"
: > "$LOG"
PLAN="$WORK/plan.json"

# Test failures fail neither Maven (maven.test.failure.ignore) nor the harness's own runs, so a non-zero exit is always
# a build problem: a compile error or a test process that never started. That must never be summarized as a pass.
broken() {   # <command> <its exit status>
  tail -n 40 "$LOG"
  echo "build/infra failure ($1 exit $2), full log: $LOG"
  if [[ -n "$REPORT" ]]; then
    "${PY[@]}" "$HARNESS" infra-report --scope "$SCOPE" --report "$REPORT" --log "$LOG" --what "$1" --exit "$2"
  fi
  echo "RESULT: FAIL"
  exit 2
}
maven() {
  local status=0
  if [[ "$VERBOSE" -eq 1 ]]; then
    mvn -q "$@" 2>&1 | tee -a "$LOG" || status=$?
  else
    mvn -q "$@" >>"$LOG" 2>&1 || status=$?
  fi
  [[ "$status" -eq 0 ]] || broken mvn "$status"
}
TOLD=()
if [[ "$VERBOSE" -eq 1 ]]; then TOLD+=(--verbose); fi
other_tests() {   # build | run: the C++ and C# side
  local status=0
  "${PY[@]}" "$HARNESS" "$@" --log "$LOG" ${TOLD[@]+"${TOLD[@]}"} || status=$?
  [[ "$status" -eq 0 ]] || broken "native $1" "$status"
}

# ── Compile, then work out what the change affects ──────────────────
# The C++ libraries first: Maven copies them and the Java tests load them. Once more after Maven, which may have
# unpacked new engine headers (when nothing changed that takes under a second).
other_tests build --scope "$SCOPE"
if [[ "$HAS_JAVA" == yes ]]; then
  GOALS=(test-compile)
  if "${PY[@]}" "$HARNESS" needs-classpath; then
    GOALS+=(dependency:build-classpath -Dmdep.outputFile=target/test-classpath.txt -Dmdep.includeScope=test)
  fi
  maven "${GOALS[@]}"
  other_tests build --scope "$SCOPE"
fi
"${PY[@]}" "$HARNESS" plan --scope "$SCOPE" --out "$PLAN" ${PLAN_ARGS[@]+"${PLAN_ARGS[@]}"}
if [[ "$EXPLAIN" -eq 1 ]]; then exit 0; fi

# ── Run them: C++ and C# first, they are quick; then Java, one JVM per test class ──
other_tests run --plan "$PLAN"
MODULES="$("${PY[@]}" "$HARNESS" plan-field "$PLAN" modules)"
if [[ -n "$MODULES" ]]; then
  for m in $MODULES; do rm -rf "${ROOT:?}/$m/target/surefire-reports"; done
  EXCLUDED=()
  if [[ "$SLOW" -eq 0 ]]; then EXCLUDED+=(slow); fi
  if [[ "$DATA" -eq 0 ]]; then EXCLUDED+=(data); fi
  run_classes() {   # <plan field> <test JVMs side by side>
    local classes
    classes="$("${PY[@]}" "$HARNESS" plan-field "$PLAN" "$1")"
    [[ -n "$classes" ]] || return 0
    maven test -pl "${MODULES// /,}" -am -Dmaven.test.failure.ignore=true \
      -Dtest="$classes" -Dsurefire.failIfNoSpecifiedTests=false -DreuseForks=false -DforkCount="$2" \
      -Dtest.jvm.args="$("${PY[@]}" "$HARNESS" jvm-args)" -DexcludedGroups="$(IFS=','; echo "${EXCLUDED[*]-}")"
  }
  run_classes together "$("${PY[@]}" "$HARNESS" forks)"
  run_classes alone 1   # @Tag("timing")
fi
echo "log: $LOG"
exec "${PY[@]}" "$HARNESS" summarize --plan "$PLAN" ${SUMMARIZE_ARGS[@]+"${SUMMARIZE_ARGS[@]}"}
}
