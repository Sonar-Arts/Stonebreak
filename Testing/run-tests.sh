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

  affected           (default) the test classes that use something you changed
  all, <system>...   the whole suite, or whole systems (--list), changed or not

  --explain          only say what would run and why
  --data             also run data-intensive tests, @Tag("data"); never on CI
  --slow             also run tests that wait out real time, @Tag("slow"); never on CI
  --update-baseline  record the classes that ran as the new baseline (green runs only)
  --report FILE      also write the result as Markdown, even when the build fails
  --list             the system catalog
  --verbose          show Maven's output

  TEST_FORKS=<n>     test JVMs side by side (default: from the cores and the free memory)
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

# ── JDK ─────────────────────────────────────────────────────────────
CAND="${STONEBREAK_JDK:-}"
if [[ -z "$CAND" && -d "$HOME/.jdks/ms-25.0.3" ]]; then CAND="$HOME/.jdks/ms-25.0.3"; fi
CAND="${CAND:-${JAVA_HOME:-}}"
if [[ -z "$CAND" ]] || ! "$CAND/bin/java" -version 2>&1 | grep 'version "25' >/dev/null; then
  echo "No JDK 25 found. Set STONEBREAK_JDK to a JDK 25 installation." >&2
  exit 2
fi
export JAVA_HOME="$CAND"
export PATH="$JAVA_HOME/bin:$PATH"

cd "$ROOT"
# A local Open Mason override (scripts/openmason-local.sh --use) changes what this run tests against.
if grep -qs 'openmason.version' .mvn/maven.config; then
  echo "NOTE: .mvn/maven.config overrides Open Mason: $(grep -o 'openmason.version=[^ ]*' .mvn/maven.config)"
fi

WORK="$(mktemp -d "${TMPDIR:-/tmp}/run-tests-XXXXXX")"
MVN_LOG="$WORK/mvn.log"
PLAN="$WORK/plan.json"

# Test failures do not fail Maven (maven.test.failure.ignore), so a non-zero exit is always a build problem: a
# compile error or a test JVM that never booted. That must never be summarized as a pass.
maven() {
  local status=0
  if [[ "$VERBOSE" -eq 1 ]]; then
    mvn -q "$@" 2>&1 | tee -a "$MVN_LOG" || status=$?
  else
    mvn -q "$@" >>"$MVN_LOG" 2>&1 || status=$?
  fi
  [[ "$status" -eq 0 ]] && return
  tail -n 40 "$MVN_LOG"
  echo "build/infra failure (mvn exit $status), full log: $MVN_LOG"
  if [[ -n "$REPORT" ]]; then
    "${PY[@]}" "$HARNESS" infra-report --scope "$SCOPE" --report "$REPORT" --log "$MVN_LOG" --exit "$status"
  fi
  echo "RESULT: FAIL"
  exit 2
}

# ── Compile, then work out what the change affects ──────────────────
GOALS=(test-compile)
if "${PY[@]}" "$HARNESS" needs-classpath; then
  GOALS+=(dependency:build-classpath -Dmdep.outputFile=target/test-classpath.txt -Dmdep.includeScope=test)
fi
maven "${GOALS[@]}"
"${PY[@]}" "$HARNESS" plan --scope "$SCOPE" --out "$PLAN" ${PLAN_ARGS[@]+"${PLAN_ARGS[@]}"}
if [[ "$EXPLAIN" -eq 1 ]]; then exit 0; fi

# ── Run them, one JVM per test class ────────────────────────────────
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
  echo "mvn log: $MVN_LOG"
fi
exec "${PY[@]}" "$HARNESS" summarize --plan "$PLAN" ${SUMMARIZE_ARGS[@]+"${SUMMARIZE_ARGS[@]}"}
}
