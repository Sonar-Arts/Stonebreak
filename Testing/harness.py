#!/usr/bin/env python3
"""Stonebreak test harness core: system registry, test plan, surefire summarizer.

Driven by run-tests.sh; stdlib only. Which tests a change affects is worked out by impact.py (Java) and
native_tests.py (C++ and C#).

Subcommands:
  list                          print the system catalog (validates the registry)
  modules                       print every test module, in build order
  has-java  --scope SCOPE       print yes when the scope has Java tests, else no
  build     --scope SCOPE --log FILE [--verbose]
                                bring the C++ build up to date; exit 1 when it fails
  needs-classpath               exit 0 when Maven has to write the test class paths again
  jvm-args / forks              what run-tests.sh passes to surefire
  plan      --scope SCOPE --out FILE [--data] [--slow] [--explain]
                                after the compile: work out which test classes run, say why, write the plan
  run       --plan FILE --log FILE [--verbose]
                                run the C++ and C# tests of the plan; exit 1 when they could not be built or started
  summarize --plan FILE [--update-baseline] [--report FILE]
                                parse the reports, keep the records of what each test used, print the
                                stats table, diff against the baseline, set the exit code (0 green,
                                1 failures/regressions, 2 infra error)
  infra-report --scope SCOPE --report FILE --log LOG --what COMMAND --exit N
                                write the Markdown report for a run whose build failed before any test ran

SCOPE is "affected" (what the change touches), "all", "integration", "regression", or comma-separated system names
from systems.map, CPP_BUILD below or "csharp". Data-intensive tests (@Tag("data") on a class or a method, the CTest label
"data", the C# category "data") are left out of every scope unless --data is given.

The baseline and the impact records live OUTSIDE the repo, in the per-user state dir
(Linux: $XDG_STATE_HOME/stonebreak-tests, Windows: %APPDATA%\\stonebreak-tests,
macOS: ~/Library/Application Support/stonebreak-tests). The baseline is only written via --update-baseline on a green
run, for the classes that ran.
"""

import argparse
import json
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from collections import Counter
from datetime import date
from pathlib import Path

import impact
import native_tests

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
PROJECT = "Stonebreak"
STATE_NAME = "stonebreak-tests"
MODULES = ["stonebreak-formats",
           "stonebreak-game",
           "openmason-plugin-stonebreak"]
# Where the native libraries the tests load were built: {CMake target: folders to look in, first match wins}. Only a
# build of the very library in use counts, so an outdated checkout does no harm.
_OPENMASON = [ROOT.parent / "OpenMason", Path.home() / ".cache/stonebreak/openmason/main"]
NATIVE_BUILDS = {
    "stonebreak": [ROOT / "stonebreak-game/native/build/release/src/game"],
    "stonebreak_worldgen": [ROOT / "stonebreak-game/native/build/release"],
    "stonebreak_terrain": [ROOT / "stonebreak-game/native/build/release/src/terrain"],
    "cenda_kernels": [p / "openmason-engine/cenda/build/release/native/kernels" for p in _OPENMASON],
    "mason_paint": [p / "openmason-engine/cenda/build/release/native/paint" for p in _OPENMASON],
}
# The CMake build whose CTest tests run too: {preset, compilers side by side (a number, or a script that prints one),
# systems: (name, pattern of its test names), first match wins}.
CPP_BUILD = {
    "source": ROOT / "stonebreak-game/native", "preset": "release", "jobs": 6,
    "systems": [("native-terrain", "terrain_"), ("native-worldgen", "worldgen"), ("native", "")],
}
TAG_SCOPES = ("integration", "regression")
# Tests that only run when asked for (--data, --slow), and never on CI.
LEFT_OUT_TAGS = ("data", "slow")
# A test has 5 seconds on its own (Testing/README.md). It is reported at twice that, because here others run beside it.
TEST_BUDGET_SECONDS = 5.0
REGISTRY = HERE / "systems.map"
SKIP_IGNORE = HERE / "skip-ignore.list"


def fail(msg, code=2):
    print(f"harness: {msg}", file=sys.stderr)
    sys.exit(code)


# ---------------------------------------------------------------- registry

def glob_to_regex(pattern):
    """Translate a systems.map glob (no .java suffix) to a regex.

    `**/` matches zero or more directory levels, a trailing/inner `**`
    matches anything, `*` stays within one path segment.
    """
    out, i = [], 0
    while i < len(pattern):
        c = pattern[i]
        if c == "*":
            if pattern[i : i + 3] == "**/":
                out.append(r"(?:.*/)?")
                i += 3
            elif pattern[i : i + 2] == "**":
                out.append(r".*")
                i += 2
            else:
                out.append(r"[^/]*")
                i += 1
        else:
            out.append(re.escape(c))
            i += 1
    return re.compile("".join(out) + r"$")


def parse_registry():
    """Return ordered [(system, module, includes, excludes)] rows."""
    if not REGISTRY.is_file():
        fail(f"registry not found: {REGISTRY}")
    rows = []
    for lineno, raw in enumerate(REGISTRY.read_text().splitlines(), 1):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) != 3:
            fail(f"systems.map:{lineno}: expected 3 tab-separated fields, got {len(parts)}")
        system, module, patterns = parts
        if module not in MODULES:
            fail(f"systems.map:{lineno}: unknown module '{module}'")
        includes, excludes = [], []
        for pat in patterns.split(","):
            pat = pat.strip()
            if not pat:
                continue
            if pat.startswith("!"):
                excludes.append(glob_to_regex(pat[1:]))
            else:
                includes.append(glob_to_regex(pat))
        if not includes:
            fail(f"systems.map:{lineno}: no positive pattern")
        rows.append((system, module, includes, excludes))
    return rows


def scan_test_classes(module):
    """All *Test.java under the module's test root, as ext-less posix relpaths."""
    root = ROOT / module / "src" / "test" / "java"
    if not root.is_dir():
        return []
    return sorted(
        p.relative_to(root).with_suffix("").as_posix()
        for p in root.rglob("*Test.java")
    )


def resolve_registry():
    """Map every test class to exactly one system; abort loudly on drift.

    Returns (ordered system names, {system: {module: [fqcn, ...]}}).
    """
    rows = parse_registry()
    systems = list(dict.fromkeys(r[0] for r in rows))
    assignment = {}  # (module, relpath) -> system
    errors = []
    for module in MODULES:
        for rel in scan_test_classes(module):
            owners = [
                system
                for system, mod, inc, exc in rows
                if mod == module
                and any(rx.match(rel) for rx in inc)
                and not any(rx.match(rel) for rx in exc)
            ]
            if len(owners) == 1:
                assignment[(module, rel)] = owners[0]
            elif not owners:
                errors.append(f"unmapped test class: {module}:{rel} — add it to systems.map")
            else:
                errors.append(f"test class in multiple systems ({', '.join(owners)}): {module}:{rel}")
    if errors:
        fail("registry validation failed:\n  " + "\n  ".join(errors))
    by_system = {s: {} for s in systems}
    for (module, rel), system in assignment.items():
        by_system[system].setdefault(module, []).append(rel.replace("/", "."))
    for buckets in by_system.values():
        for fqcns in buckets.values():
            fqcns.sort()
    return systems, by_system


def scan_tags(by_system):
    """({tag: {fqcn}}, {tag: {fqcn: {method}}}): the tags on classes, and those on single methods, from the sources."""
    on_class, on_method = {}, {}
    for buckets in by_system.values():
        for module, fqcns in buckets.items():
            for fqcn in fqcns:
                text = (ROOT / module / "src/test/java" / (fqcn.replace(".", "/") + ".java")).read_text()
                for tag in re.finditer(r'^([ \t]*)@Tag\("([\w-]+)"\)', text, re.M):
                    name = tag.group(2)
                    if not tag.group(1):
                        on_class.setdefault(name, set()).add(fqcn)
                        continue
                    target = re.search(r"\b(?:void|(class|record|interface))\s+(\w+)", text[tag.end():])
                    if target is None or target.group(1):
                        if name in LEFT_OUT_TAGS:
                            fail(f'@Tag("{name}") goes on the top-level class or on a test method: {fqcn}')
                        continue
                    on_method.setdefault(name, {}).setdefault(fqcn, set()).add(target.group(2))
    return on_class, on_method


def scope_systems(scope, systems, others):
    """(the Java systems of a scope, {kind: the systems of the C++ or C# tests}); a kind without any is left out."""
    if scope in TAG_SCOPES:
        return systems, {}
    if scope in ("all", "affected"):
        return systems, {o.kind: o.systems for o in others}
    names = [s.strip() for s in scope.split(",") if s.strip()]
    unknown = [n for n in names if n not in systems and not any(n in o.systems for o in others)]
    if unknown:
        fail(f"unknown system(s): {', '.join(unknown)} - run with --list to see the catalog")
    return [n for n in names if n in systems], {
        o.kind: found for o in others if (found := [n for n in names if n in o.systems])}


def scope_classes(scope, wanted, by_system, tags):
    """{fqcn: module} of a scope, data-intensive classes included ("affected" starts from everything)."""
    found = {f: module for system in wanted for module, fqcns in by_system[system].items() for f in fqcns}
    if scope in TAG_SCOPES:
        on_class, on_method = tags
        found = {f: m for f, m in found.items() if f in on_class.get(scope, ()) or f in on_method.get(scope, ())}
    return found


def test_impact():
    return impact.Impact(ROOT, MODULES, state_dir(), NATIVE_BUILDS)


def other_tests(imp):
    """The C++ and the C# tests."""
    return [native_tests.CppTests(imp, CPP_BUILD), native_tests.CsTests(imp)]


def pick(wanted, affected, on_class, on_method, asked, scope):
    """(the tests of a scope that run, those left out as data-intensive or slow). Adds to affected why the former run."""
    chosen, left_out = set(), []
    for f in wanted:
        whole = [t for t in LEFT_OUT_TAGS if f in on_class.get(t, ())]
        if all(asked[t] for t in whole) and (scope != "affected" or (not whole and f in affected)):
            chosen.add(f)
        for t in LEFT_OUT_TAGS:
            if t not in whole and f not in on_method.get(t, {}):
                continue
            if scope == "affected" and f"{f}@{t}" not in affected:
                continue
            if asked[t] and all(asked[w] for w in whole):
                chosen.add(f)
                affected.setdefault(f, affected.get(f"{f}@{t}", []))
            else:
                left_out += [f"{t}: {f}" + (f"#{m}" if m else "")
                             for m in ([""] if t in whole else sorted(on_method[t][f]))]
    return chosen, sorted(left_out)


def record_names(tests, on_class, on_method):
    """{record: test}: each test's own, and "<test>@<tag>" for a run with its left-out tests, if it has any."""
    return {**{f: f for f in tests}, **{f"{f}@{t}": f for t in LEFT_OUT_TAGS for f in tests
                                        if f in on_class.get(t, ()) or f in on_method.get(t, {})}}


def outcomes(ran, red, on_class, on_method, asked):
    """({record: test} of what passed, the records that failed)."""
    passed = {}
    for f in ran:
        if f in red:
            continue
        # A run with the left-out tests also stands for the ordinary one: it used at least as much.
        if not any(f in on_class.get(t, ()) for t in LEFT_OUT_TAGS):
            passed[f] = f
        for t in LEFT_OUT_TAGS:
            if asked[t] and (f in on_class.get(t, ()) or f in on_method.get(t, {})):
                passed[f"{f}@{t}"] = f
    return passed, red | {f"{f}@{t}" for f in red for t in LEFT_OUT_TAGS if asked[t]}


def test_of(cls):
    """The test that a reported class belongs to: the top-level Java class, the C++ test or the C# project."""
    return cls.split(":")[0] if cls.startswith(("cpp/", "cs/")) else cls.split("$")[0]


def case_name(cls, method):
    return f"{cls}#{method}" if method else cls


# ---------------------------------------------------------------- baseline

def state_dir():
    if sys.platform.startswith("win"):
        base = os.environ.get("APPDATA", str(Path.home() / "AppData" / "Roaming"))
    elif sys.platform == "darwin":
        base = str(Path.home() / "Library" / "Application Support")
    else:
        base = os.environ.get("XDG_STATE_HOME", str(Path.home() / ".local" / "state"))
    return Path(base) / STATE_NAME


def baseline_path():
    return state_dir() / "baseline.tsv"


def load_baseline():
    """{(class, method): (invocations, skipped)} or None when absent."""
    path = baseline_path()
    if not path.is_file():
        return None
    entries = {}
    for raw in path.read_text().splitlines():
        if not raw or raw.startswith("#"):
            continue
        cls, method, inv, skip = raw.split("\t")
        entries[(cls, method)] = (int(inv), int(skip))
    return entries


def write_baseline(cases, ran, gone, not_asked):
    """Replaces the entries of the tests that ran and drops the tests that no longer exist."""
    path = baseline_path()
    path.parent.mkdir(parents=True, exist_ok=True)
    entries = {k: v for k, v in (load_baseline() or {}).items()
               if not gone(k[0]) and (test_of(k[0]) not in ran or not_asked(*k))}
    entries.update({k: (rec["runs"], rec["skipped"]) for k, rec in cases.items()})
    lines = [f"# {PROJECT} test baseline - written {date.today().isoformat()} by run-tests.sh --update-baseline"]
    lines += [f"{cls}\t{method}\t{inv}\t{skip}" for (cls, method), (inv, skip) in sorted(entries.items())]
    path.write_text("\n".join(lines) + "\n")
    return path


def load_skip_ignore():
    if not SKIP_IGNORE.is_file():
        return set()
    return {
        line.strip()
        for line in SKIP_IGNORE.read_text().splitlines()
        if line.strip() and not line.startswith("#")
    }


# ---------------------------------------------------------------- reports

FRAME_RX = re.compile(r"at .*(?:stonebreak|openmason)[^(]*\((\w+\.java:\d+)\)")


def normalize_method(name):
    """Collapse parameterized/repeated invocation names to the base method."""
    for sep in ("(", "["):
        idx = name.find(sep)
        if idx > 0:
            name = name[:idx]
    return name.strip()


def parse_reports(modules):
    """Aggregate testcases from in-scope surefire reports.

    Returns ({(class, method): {runs, skipped, failed, time}}, [failure dicts], {class: seconds}).
    """
    cases, failures, times = {}, [], {}
    found_any = False
    for module in modules:
        reports = ROOT / module / "target" / "surefire-reports"
        for xml_file in sorted(reports.glob("TEST-*.xml")):
            try:
                suite = ET.parse(xml_file).getroot()
            except ET.ParseError as e:
                fail(f"unparseable report {xml_file}: {e}")
            found_any = True
            top = suite.get("name", "?").split("$")[0]
            times[top] = times.get(top, 0.0) + float((suite.get("time") or "0").replace(",", ""))
            for tc in suite.iter("testcase"):
                cls = tc.get("classname", "?")
                method = normalize_method(tc.get("name", "?"))
                rec = cases.setdefault(
                    (cls, method), {"runs": 0, "skipped": 0, "failed": 0, "time": 0.0}
                )
                rec["runs"] += 1
                rec["time"] += float(tc.get("time") or 0.0)
                problem = tc.find("failure")
                if problem is None:
                    problem = tc.find("error")
                if problem is not None:
                    rec["failed"] += 1
                    text = problem.get("message") or (problem.text or "")
                    first_line = next(
                        (l.strip() for l in text.splitlines() if l.strip()), "(no message)"
                    )
                    frame = FRAME_RX.search(problem.text or "")
                    where = f" ({frame.group(1)})" if frame else ""
                    failures.append(
                        {"case": f"{cls}#{method}", "msg": first_line[:140] + where}
                    )
                elif tc.find("skipped") is not None:
                    rec["skipped"] += 1
    return (cases, failures, times) if found_any else (None, None, None)


# ---------------------------------------------------------------- markdown

def git_revision():
    """`<short sha>` plus ` (+N uncommitted)` for a dirty tree; '?' outside git."""
    def git(*argv):
        return subprocess.run(
            ["git", *argv], cwd=ROOT, capture_output=True, text=True, check=True
        ).stdout
    try:
        sha = git("rev-parse", "--short", "HEAD").strip()
        branch = git("rev-parse", "--abbrev-ref", "HEAD").strip()
        dirty = len([l for l in git("status", "--porcelain").splitlines() if l.strip()])
    except (OSError, subprocess.CalledProcessError):
        return "?"
    return f"`{branch}` @ `{sha}`" + (f" (+{dirty} uncommitted)" if dirty else "")


def md_escape(text):
    """Keep a free-form message from breaking a table cell or list item."""
    return (text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("|", "\\|").replace("`", "'").replace("\n", " "))


def md_list_block(title, items, limit=200):
    """A collapsed <details> list; GitHub renders it, and long lists stay short."""
    if not items:
        return []
    shown = items[:limit]
    lines = ["", f"<details><summary>{title} ({len(items)})</summary>", ""]
    lines += [f"- `{item}`" for item in shown]
    if len(items) > limit:
        lines.append(f"- ... and {len(items) - limit} more")
    lines += ["", "</details>"]
    return lines


def write_markdown(path, result):
    """Render one run as a PR-comment-sized Markdown document."""
    verdict = "PASS" if result["exit_code"] == 0 else "FAIL"
    icon = "\u2705" if verdict == "PASS" else "\u274c"
    t = result["totals"]
    lines = [
        f"## {icon} {PROJECT} tests: {verdict}",
        "",
        f"**Scope:** `{result['scope']}` &nbsp; **Revision:** {git_revision()}"
        f" &nbsp; **Date:** {date.today().isoformat()}",
        "",
    ]
    if result.get("infra"):
        lines += [
            f"The build failed before tests could run ({result['infra']['what']} exit {result['infra']['exit']}).",
            "",
            "```",
            *result["infra"]["tail"],
            "```",
        ]
    else:
        lines += [
            f"**{t['runs']}** tests &middot; **{t['passed']}** passed &middot;"
            f" **{t['failed']}** failed &middot; **{t['skipped']}** skipped"
            f" &middot; {t['time']:.1f}s &middot; {result['counts']}",
            "",
            "| System | Tests | Pass | Fail | Skip | Time |",
            "|---|--:|--:|--:|--:|--:|",
        ]
        for name, row in result["rows"]:
            mark = " \u274c" if row["failed"] else ""
            lines.append(
                f"| {name}{mark} | {row['runs']} | {row['passed']} | {row['failed']}"
                f" | {row['skipped']} | {row['time']:.1f}s |"
            )
        if result["failures"]:
            lines += ["", f"### Failures ({len(result['failures'])})", ""]
            lines += [f"- `{f['case']}`: {md_escape(f['msg'])}" for f in result["failures"]]
        diff = result.get("baseline")
        if diff is not None:
            lines += ["", "### Baseline diff", ""]
            if diff.get("missing"):
                lines.append("No baseline recorded on this machine yet.")
            else:
                lines.append(
                    f"new failures: **{len(result['failures'])}** &middot;"
                    f" newly skipped: **{len(diff['newly_skipped'])}** &middot;"
                    f" disappeared: **{len(diff['disappeared'])}** &middot;"
                    f" new tests: **+{diff['new_tests']}**"
                )
                lines += md_list_block("Newly skipped", diff["newly_skipped"])
                lines += md_list_block("Disappeared", diff["disappeared"])
        lines += md_list_block("Not run (data-intensive or slow)", result["left_out"])
        lines += md_list_block("Skipped tests", result["skipped_cases"])
    lines += ["", f"<sub>Generated by `Testing/run-tests.sh {result['scope']}`</sub>", ""]
    out = Path(path)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text("\n".join(lines))
    return out


# ---------------------------------------------------------------- commands

def cmd_list(_args):
    systems, by_system = resolve_registry()
    total = 0
    print(f"{'SYSTEM':<14} {'MODULES':<38} CLASSES")
    for system in systems:
        buckets = by_system[system]
        count = sum(len(v) for v in buckets.values())
        total += count
        print(f"{system:<14} {', '.join(buckets):<38} {count:>7}")
    print(f"{'TOTAL':<14} {'':<38} {total:>7}")
    notes = []
    for tests in other_tests(test_impact()):
        notes += tests.notes
        if tests.ready:
            tests.load()
            counts = Counter(tests.every.values())
            print(f"\n{'SYSTEM':<54}{tests.noun.upper()}")
            for system in tests.systems:
                if counts[system]:
                    print(f"{system:<54}{counts[system]:>7}")
    for note in notes:
        print(f"\n{note}")
    print(f"\ncategories (via @Tag): {', '.join(TAG_SCOPES)}")


def cmd_modules(_args):
    print(" ".join(MODULES))


def cmd_needs_classpath(_args):
    sys.exit(0 if test_impact().needs_classpath() else 1)


def cmd_jvm_args(_args):
    print(test_impact().jvm_args())


def cmd_forks(_args):
    print(test_impact().forks())


def cmd_has_java(args):
    systems, _by_system = resolve_registry()
    print("yes" if scope_systems(args.scope, systems, other_tests(test_impact()))[0] else "no")


def cmd_build(args):
    systems, _by_system = resolve_registry()
    others = other_tests(test_impact())
    wanted = scope_systems(args.scope, systems, others)[1]
    sys.exit(1 if any(o.build(args.log, args.verbose) for o in others if o.kind in wanted and o.ready) else 0)


def print_affected(noun, chosen, every, affected, describe, more, explain):
    """Which tests were chosen and why; returns how many have no record."""
    new = sum(1 for f in chosen if affected[f] == ["no record yet"])
    print(f"AFFECTED: {len(chosen)} of {len(every)} {noun}"
          + (f" ({new} without a record: new, or not green last time)" if new else "") + more)
    words = {f: list(dict.fromkeys(describe(c) for c in affected[f])) for f in chosen}
    causes = Counter(w for reasons in words.values() for w in reasons if w != "no record yet")
    for cause, count in causes.most_common(None if explain else 6):
        print(f"  {count:>4}  {cause}")
    if len(causes) > 6 and not explain:
        print(f"        ... and {len(causes) - 6} more (--explain lists them)")
    if explain:
        for f in sorted(chosen):
            why = words[f]
            print(f"  {f}: {', '.join(why[:4])}" + (f" and {len(why) - 4} more" if len(why) > 4 else ""))
    return new


def plan_java(imp, scope, wanted, by_system, asked, explain):
    """The Java part of a plan."""
    tags = on_class, on_method = scan_tags(by_system)
    every = {f: m for buckets in by_system.values() for m, fqcns in buckets.items() for f in fqcns}
    wanted = scope_classes(scope, wanted, by_system, tags)
    if imp.needs_classpath():
        imp.classpath_written()   # the compile that just ran wrote them
    imp.snapshot()
    # A class with left-out tests has two records: its ordinary run's, and "<class>@<tag>" of a run with them.
    records = {r: every[f] for r, f in record_names(every, on_class, on_method).items()}
    affected, unreached, changed = imp.select(records)
    chosen, left_out = pick(wanted, affected, on_class, on_method, asked, scope)
    if scope == "affected":
        new = print_affected("test classes", chosen, every, affected, impact.describe,
                             f"; {changed} functions changed" if changed else "", explain)
        if unreached and not new:   # a class without a record may well enter them
            print(f"NO TEST ENTERS {len(unreached)} changed function(s):")
            for u in unreached[: None if explain else 6]:
                print(f"        {impact.describe('m:' + u)}")
            if len(unreached) > 6 and not explain:
                print(f"        ... and {len(unreached) - 6} more")
    return {"modules": [m for m in MODULES if any(every[f] == m for f in chosen)],
            "classes": {f: every[f] for f in sorted(chosen)},
            "together": sorted(chosen - on_class.get("timing", set())),
            "alone": sorted(chosen & on_class.get("timing", set()))}, left_out   # they measure time: nothing beside them


def plan_others(tests, scope, wanted, asked, explain):
    """The C++ or the C# part of a plan: (the tests to run, those left out)."""
    tests.load()
    in_scope = [t for t, system in tests.every.items() if system in wanted]
    if scope == "affected":
        ordinary = [t for t in in_scope if not any(t in tests.on_class.get(tag, ()) for tag in LEFT_OUT_TAGS)]
        if line := tests.adopt(ordinary, keep=not explain):
            print(line)
    affected = tests.affected(record_names(in_scope, tests.on_class, tests.on_method)) if scope == "affected" else {}
    chosen, left_out = pick(in_scope, affected, tests.on_class, tests.on_method, asked, scope)
    if scope == "affected":
        print_affected(tests.noun, chosen, tests.every, affected, tests.describe, "", explain)
    return sorted(chosen), left_out


def cmd_plan(args):
    systems, by_system = resolve_registry()
    asked = {"data": args.data, "slow": args.slow}
    imp = test_impact()
    others = other_tests(imp)
    java, wanted = scope_systems(args.scope, systems, others)
    plan = {"scope": args.scope, "java": bool(java), "modules": [], "classes": {}, "together": [], "alone": [], "others": {}, "left_out": [],
            "work": str(Path(args.out).resolve().parent), "started": time.time_ns(), **asked}
    if java:
        part, plan["left_out"] = plan_java(imp, args.scope, java, by_system, asked, args.explain)
        plan.update(part)
    for tests in others:
        if tests.kind in wanted:
            for note in tests.notes:
                print(note)
            if tests.ready:
                plan["others"][tests.kind], left_out = plan_others(
                    tests, args.scope, wanted[tests.kind], asked, args.explain)
                plan["left_out"] += left_out
    if plan["left_out"]:
        print(f"NOT RUN ({len(plan['left_out'])}); ask for them with --data / --slow:")
        for f in plan["left_out"]:
            print(f"        {f}")
    imp.hashes.save()
    if args.explain:
        return
    imp.forget_raw_records()
    Path(args.out).write_text(json.dumps(plan))


def cmd_run(args):
    plan = json.loads(Path(args.plan).read_text())
    for tests in other_tests(test_impact()):
        if chosen := plan["others"].get(tests.kind):
            if tests.run(chosen, plan, args.log, args.verbose):
                sys.exit(1)


def cmd_plan_field(args):
    plan = json.loads(Path(args.plan).read_text())
    value = plan[args.field]
    print((" " if args.field == "modules" else ",").join(value) if not isinstance(value, str) else value)


def cmd_summarize(args):
    plan = json.loads(Path(args.plan).read_text())
    scope, ran = plan["scope"], plan["classes"]
    if args.update_baseline and plan["slow"]:
        fail("--update-baseline records the default run; drop --slow")
    systems, by_system = resolve_registry()
    class_to_system = {
        fqcn: system
        for system, buckets in by_system.items()
        for classes in buckets.values()
        for fqcn in classes
    }
    every = {f: m for buckets in by_system.values() for m, fqcns in buckets.items() for f in fqcns}
    on_class, on_method = scan_tags(by_system)
    not_asked_java = {(f, m) for tag in LEFT_OUT_TAGS if not plan[tag]
                      for f, methods in on_method.get(tag, {}).items() for m in methods}

    cases, failures, times = parse_reports(plan["modules"]) if ran else ({}, [], {})
    if cases is None:
        fail("no surefire reports found - the maven run produced nothing (see the mvn log)")
    counts = [f"{len(ran)} of {len(every)} test classes"] if plan["java"] else []
    imp = test_impact()
    others = {tests.kind: tests for tests in other_tests(imp) if tests.kind in plan["others"]}
    for kind, tests in others.items():
        tests.load()
        chosen = plan["others"][kind]
        if chosen:
            more = tests.results(chosen, plan)
            cases.update(more[0])
            failures += more[1]
            times.update(more[2])
        class_to_system.update(tests.every)
        systems += tests.systems
        counts.append(f"{len(chosen)} of {len(tests.every)} {tests.noun}")
    all_ran = {*ran, *(t for chosen in plan["others"].values() for t in chosen)}

    def other(cls):
        return others.get(cls.split("/")[0]) if cls.startswith(("cpp/", "cs/")) else None

    def gone(cls):
        """True for a test that no longer exists (as far as this run has looked)."""
        if cls.startswith(("cpp/", "cs/")):
            return other(cls) is not None and test_of(cls) not in other(cls).every
        return test_of(cls) not in every

    def not_asked(cls, method):
        if other(cls):
            return any(other(cls).tagged(cls, method, t) for t in LEFT_OUT_TAGS if not plan[t])
        return (cls, method) in not_asked_java
    # Every planned class has to have reported: a test JVM that died must not read as a pass.
    lost = sorted(f for f in all_ran if f not in times)
    failures += [{"case": f, "msg": "produced no report: its test process died or never started"} for f in lost]

    # Per-system rollup.
    stats = {}
    for (cls, _method), rec in cases.items():
        system = class_to_system.get(test_of(cls), "(unmapped)")
        row = stats.setdefault(system, {"runs": 0, "skipped": 0, "failed": 0, "time": 0.0})
        for key in row:
            row[key] += rec[key]

    print(f"{'SYSTEM':<18} {'TESTS':>6} {'PASS':>6} {'FAIL':>6} {'SKIP':>6} {'TIME':>8}")
    totals = {"runs": 0, "skipped": 0, "failed": 0, "time": 0.0}
    rows = []
    for system in [s for s in systems if s in stats] + (
        ["(unmapped)"] if "(unmapped)" in stats else []
    ):
        row = stats[system]
        row["passed"] = row["runs"] - row["failed"] - row["skipped"]
        rows.append((system, row))
        print(
            f"{system:<18} {row['runs']:>6} {row['passed']:>6} {row['failed']:>6}"
            f" {row['skipped']:>6} {row['time']:>7.1f}s"
        )
        for key in totals:
            totals[key] += row[key]
    totals["passed"] = totals["runs"] - totals["failed"] - totals["skipped"]
    print(
        f"{'TOTAL':<18} {totals['runs']:>6} {totals['passed']:>6} {totals['failed']:>6}"
        f" {totals['skipped']:>6} {totals['time']:>7.1f}s"
    )

    if failures:
        print(f"\nFAILURES ({len(failures)})")
        for f in failures:
            print(f"  {f['case']} — {f['msg']}")

    # Keep what each green test used; a red one is selected again next time.
    red = {test_of(f["case"].split("#")[0]) for f in failures}
    unrecorded = []
    if ran:
        imp.snapshot()
        passed, failed = outcomes(ran, red & ran.keys(), on_class, on_method, plan)
        records = {r: every[f] for r, f in record_names(every, on_class, on_method).items()}
        unrecorded += imp.store(passed, failed, records)
    for kind, tests in others.items():
        if chosen := plan["others"][kind]:
            passed, failed = outcomes(chosen, red & set(chosen), tests.on_class, tests.on_method, plan)
            unrecorded += tests.store(passed, failed, record_names(tests.every, tests.on_class, tests.on_method), plan)
    if unrecorded:
        print(f"\nNOT RECORDED ({len(unrecorded)}), they run again next time: {', '.join(unrecorded[:5])}"
              + (" ..." if len(unrecorded) > 5 else ""))

    def left_out_test(cls, method):
        if other(cls):
            return any(other(cls).tagged(cls, method, t) for t in LEFT_OUT_TAGS)
        top = test_of(cls)
        return any(top in on_class.get(t, ()) or method in on_method.get(t, {}).get(top, ()) for t in LEFT_OUT_TAGS)

    over = sorted(((rec["time"] / rec["runs"], case_name(cls, m)) for (cls, m), rec in cases.items()
                   if rec["time"] / rec["runs"] > 2 * TEST_BUDGET_SECONDS and not left_out_test(cls, m)), reverse=True)
    if over:
        print(f'\nOVER BUDGET ({TEST_BUDGET_SECONDS:.0f} s for a test on its own). Make it smaller or mark it as data (README.md):')
        for t, f in over:
            print(f"  {t:6.1f}s  {f}")

    exit_code = 1 if failures else 0
    green = not failures

    # Baseline: per class, so any scope can be compared (a class that did not run says nothing).
    ignore = load_skip_ignore()
    baseline = load_baseline()
    if baseline is None:
        diff = {"missing": True}
        print(f"\nBASELINE: none yet at {baseline_path()}"
              + (" - writing one now" if args.update_baseline and green else
                 " - run with --update-baseline on a green run to create it"))
    else:
        newly_skipped = [
            case_name(cls, m)
            for (cls, m), rec in cases.items()
            if cls not in ignore
            and rec["skipped"] > baseline.get((cls, m), (0, 0))[1]
        ]
        disappeared = [
            case_name(cls, m)
            for (cls, m), (inv, _s) in baseline.items()
            if (test_of(cls) in all_ran and not not_asked(cls, m) and cases.get((cls, m), {"runs": 0})["runs"] < inv)
            or gone(cls)
        ]
        new_tests = sum(1 for key in cases if key not in baseline)
        diff = {"newly_skipped": sorted(newly_skipped),
                "disappeared": sorted(disappeared), "new_tests": new_tests}
        print(f"\nBASELINE vs {baseline_path()}")
        print(
            f"  new failures: {len(failures)}   newly skipped: {len(newly_skipped)}"
            f"   disappeared: {len(disappeared)}   new tests: +{new_tests}"
        )
        for label, items in (("newly skipped", newly_skipped), ("disappeared", disappeared)):
            for item in items:
                print(f"  {label}: {item}")
        if newly_skipped or disappeared:
            exit_code = 1
        if (new_tests or disappeared) and green and not args.update_baseline:
            print("  hint: once these are intended, repeat the command with --update-baseline")
    if args.update_baseline:
        if not green:
            print("BASELINE NOT UPDATED: run is not green")
        else:
            print(f"baseline written: {write_baseline(cases, all_ran, gone, not_asked)}")

    if args.report:
        result = {
            "scope": scope, "exit_code": exit_code, "totals": totals, "rows": rows,
            "failures": failures, "baseline": diff, "left_out": plan["left_out"],
            "counts": ", ".join(counts),
            "skipped_cases": sorted(
                case_name(cls, m) for (cls, m), rec in cases.items() if rec["skipped"]
            ),
        }
        print(f"report: {write_markdown(args.report, result)}")

    print(f"RESULT: {'PASS' if exit_code == 0 else 'FAIL'}")
    sys.exit(exit_code)


def cmd_infra_report(args):
    """Markdown for a run that died in the build: the reviewer still gets a verdict."""
    try:
        tail = Path(args.log).read_text(errors="replace").splitlines()[-40:]
    except OSError:
        tail = [f"(log unavailable: {args.log})"]
    result = {"scope": args.scope, "exit_code": 2, "totals": None,
              "infra": {"what": args.what, "exit": args.exit, "tail": tail}}
    print(f"report: {write_markdown(args.report, result)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("list")
    sub.add_parser("modules")
    sub.add_parser("needs-classpath")
    sub.add_parser("jvm-args")
    sub.add_parser("forks")
    p_java = sub.add_parser("has-java")
    p_java.add_argument("--scope", required=True)
    p_build = sub.add_parser("build")
    p_build.add_argument("--scope", required=True)
    p_run = sub.add_parser("run")
    p_run.add_argument("--plan", required=True)
    for p in (p_build, p_run):
        p.add_argument("--log", required=True)
        p.add_argument("--verbose", action="store_true")
    p_plan = sub.add_parser("plan")
    p_plan.add_argument("--scope", required=True)
    p_plan.add_argument("--out", required=True)
    p_plan.add_argument("--data", action="store_true")
    p_plan.add_argument("--slow", action="store_true")
    p_plan.add_argument("--explain", action="store_true")
    p_field = sub.add_parser("plan-field")
    p_field.add_argument("plan")
    p_field.add_argument("field")
    p_sum = sub.add_parser("summarize")
    p_sum.add_argument("--plan", required=True)
    p_sum.add_argument("--update-baseline", action="store_true")
    p_sum.add_argument("--report", metavar="FILE", help="also write the result as Markdown")
    p_infra = sub.add_parser("infra-report")
    p_infra.add_argument("--scope", required=True)
    p_infra.add_argument("--report", metavar="FILE", required=True)
    p_infra.add_argument("--log", required=True)
    p_infra.add_argument("--what", default="mvn")
    p_infra.add_argument("--exit", type=int, required=True)
    args = parser.parse_args()
    {
        "list": cmd_list,
        "modules": cmd_modules,
        "needs-classpath": cmd_needs_classpath,
        "jvm-args": cmd_jvm_args,
        "forks": cmd_forks,
        "has-java": cmd_has_java,
        "build": cmd_build,
        "run": cmd_run,
        "plan": cmd_plan,
        "plan-field": cmd_plan_field,
        "summarize": cmd_summarize,
        "infra-report": cmd_infra_report,
    }[args.command](args)


if __name__ == "__main__":
    main()
