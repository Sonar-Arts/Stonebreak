#!/usr/bin/env python3
"""The C++ (CTest) and C# (dotnet test) tests of run-tests.sh (used by harness.py). Stdlib only.

A test is affected when something it used has another digest than when it last passed, and when it has no record of a
pass. What it used:
  C++   code   the object files its program reaches from main(), also those inside the static and shared libraries of the
               same build, found with nm and CMake's link.txt; the link options; its command line and CTest properties.
               Without link.txt (Ninja, Visual Studio) the whole program and every shared library of the build.
  C#    code   the sources and other items of its project and of every project that one refers to, as MSBuild lists them
  both  data   the files and folders it read or looked for in a checkout, written down by impact/files.c while it ran.
               Where that is not possible (not Linux): the files and folders its command line, environment and compile
               definitions name (without link.txt: everything in the native source folder).

This file is the same in Stonebreak and OpenMason; what differs is in harness.py (CPP_BUILD).
"""

import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import xml.etree.ElementTree as ET
import zlib
from collections import defaultdict, namedtuple
from concurrent.futures import ThreadPoolExecutor
from functools import cache
from pathlib import Path

from impact import run, sha, symbols_of

HERE = Path(__file__).resolve().parent
FORMAT = 1
TAGS = ("data", "slow")   # left out unless asked for
NO_RECORD = "no record yet"
# CTest properties that say how a test is run, not what it does.
SCHEDULING = {"TIMEOUT", "LABELS", "COST", "PROCESSORS", "PROCESSOR_AFFINITY", "RUN_SERIAL", "RESOURCE_LOCK"}
Link = namedtuple("Link", "folder target files options")


def logged(argv, log, verbose=False, cwd=None, env=None):
    """Runs a command with its output in the log; returns the exit status."""
    with open(log, "a") as out:
        out.write("$ " + shlex.join(map(str, argv)) + "\n")
        out.flush()
        if not verbose:
            return subprocess.run([str(a) for a in argv], stdout=out, stderr=subprocess.STDOUT, cwd=cwd, env=env).returncode
        p = subprocess.Popen([str(a) for a in argv], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, cwd=cwd, env=env,
                             text=True, errors="replace")
        for line in p.stdout:
            print(line, end="", flush=True)
            out.write(line)
        return p.wait()


class Tests:
    """One kind of tests and their records. A test is named "<kind>/<name>", its cases "<kind>/<name>[:<class>]"."""

    kind = noun = ""

    def __init__(self, impact):
        self.impact, self.root = impact, impact.root
        self.file = impact.dir / f"{self.kind}.json.z"
        self.notes = []      # what was skipped, and why
        self.systems = []    # their names, known without a build
        self.every = {}      # {test: system}, filled by load()
        self.on_class, self.on_method = {}, {}   # as scan_tags() in harness.py: {tag: {test}}, {tag: {test: {case}}}
        self._digests, self._changes = {}, {}

    # ------------------------------------------------------------ records

    def _load_records(self):
        try:
            data = json.loads(zlib.decompress(self.file.read_bytes()))
            if data["format"] == FORMAT:
                units = data["units"]
                return {t: {**r, "code": dict(units[i] for i in r["code"]), "data": dict(units[i] for i in r["data"])}
                        for t, r in data["tests"].items()}
        except (OSError, ValueError, KeyError, zlib.error):
            pass
        return {}

    def _save_records(self, records):
        index, units = {}, []

        def refs(used):
            for unit in used.items():
                if unit not in index:
                    index[unit] = len(units)
                    units.append(unit)
            return [index[u] for u in used.items()]

        tests = {t: {**r, "code": refs(r["code"]), "data": refs(r["data"])} for t, r in records.items()}
        self.impact.dir.mkdir(parents=True, exist_ok=True)
        tmp = self.file.with_suffix(".tmp")
        tmp.write_bytes(zlib.compress(json.dumps({"format": FORMAT, "units": units, "tests": tests}).encode(), 6))
        tmp.replace(self.file)
        self.impact.hashes.save()

    def affected(self, names):
        """{test: the units that changed}. A name may end in "@data" or "@slow": the record of a run with those tests."""
        records = self._load_records()
        found = {}
        for name in names:
            why = self._changed(name.split("@")[0], records[name]) if name in records else [NO_RECORD]
            if why:
                found[name] = why
        return found

    def _changed(self, test, record):
        why = [u for u, d in record["data"].items() if self.digest(u) != d]
        built = self._built(test)
        if built is None or built != record["built"]:
            now = self._code(test)
            why += [u for u in sorted(now.keys() | record["code"].keys()) if now.get(u) != record["code"].get(u)]
        return why

    def store(self, passed, failed, names, plan):
        """Keeps what each passed test used, forgets what failed or is gone. passed: {record: test}."""
        records = {t: r for t, r in self._load_records().items() if t in names and t not in failed and t not in passed}
        missing = []
        for name, test in passed.items():
            code, data = self._code(test), self._data(test, plan)
            # Something was edited after the tests were chosen: which version passed is anybody's guess.
            if any(self._modified(u) > plan["started"] for u in (*code, *data)):
                missing.append(name)
            else:
                records[name] = {"built": self._built(test), "code": code, "data": data}
        self._save_records(records)
        return missing

    def tagged(self, cls, method, tag):
        """True for a reported case that is left out unless its tag is asked for."""
        return cls in self.on_class.get(tag, ())

    # ------------------------------------------------------------ units: "<kind>:<checkout>/<path>", or "k:<words>"

    def _path(self, unit):
        return self.root.parent / unit[2:]

    def _modified(self, unit):
        try:
            return 0 if unit[0] in "ktd" else os.stat(self._path(unit)).st_mtime_ns
        except OSError:
            return 0

    def digest(self, unit):
        """f: a file's content; d: a folder's names; t: everything in a folder; e: whether something is there."""
        if unit[0] in "fd":
            return self.impact.digest(unit)
        if unit not in self._digests:
            if unit[0] == "e":
                value = "there" if self._path(unit).exists() else "absent"
            else:
                repo, _, inside = unit[2:].partition("/")
                files, _folders = self.impact._tracked(self.root.parent / repo)
                value = sha("\n".join(f"{f} {self.digest(f'f:{repo}/{f}')}" for f in sorted(files)
                                      if not inside or f.startswith(inside + "/")))
            self._digests[unit] = value
        return self._digests[unit]

    def _unit(self, kind, path):
        """The unit of a path in this checkout or one next to it, else None."""
        place = self.impact._place(str(path))
        return f"{kind}:{place[0].name}/{place[1]}".rstrip("/") if place else None

    def _is_output(self, path):
        """True for what a build or a test run leaves behind."""
        return False

    def _read(self, records):
        """The data units in what files.c wrote."""
        seen = defaultdict(set)
        for record in records:
            for line in record.read_text(errors="surrogateescape").splitlines():
                seen[line[:1]].add(os.path.normpath(line[2:]))
        units = set()
        for path in seen["R"] - seen["W"]:
            if os.path.isdir(path):
                place = self.impact._place(path)
                if place and place[1] in self.impact._tracked(place[0])[1]:
                    units.add(self._unit("d", path))
            elif os.path.exists(path) or not self._is_output(path):
                units.add(self._unit("f", path))
        for path in seen["S"] - seen["R"] - seen["W"]:
            if not os.path.isdir(path) and not self._is_output(path):
                units.add(self._unit("e", path))
        units.update(self._unit("f", path) for path in seen["L"] if self._foreign_library(path))
        return {u: self.digest(u) for u in units - {None}}

    def _foreign_library(self, path):
        """True for a loaded library or program that _code() does not cover."""
        return True

    def recorder(self, folder):
        """The environment that makes files.c write its records into a folder; {} where it cannot."""
        compiler = shutil.which("cc") or shutil.which("gcc") or shutil.which("clang")
        source = HERE / "impact" / "files.c"
        library = self.impact.dir / f"files-{sha(source.read_text())}.so"
        if sys.platform != "linux" or not compiler or re.search(r"[\s:]", str(library)):   # LD_PRELOAD splits at both
            return {}
        if not library.is_file():
            self.impact.dir.mkdir(parents=True, exist_ok=True)
            for old in self.impact.dir.glob("files-*.so"):
                old.unlink()
            r = run([compiler, "-shared", "-fPIC", "-O2", "-o", library, source, "-ldl"])
            if r.returncode:
                print(f"the file recorder does not build ({r.stderr.strip()[:200]}): tests count as reading all they name")
                return {}
        folder.mkdir(parents=True, exist_ok=True)
        return {"LD_PRELOAD": str(library), "TEST_FILES_DIR": str(folder), "TEST_FILES_UNDER": f"{self.root.parent}/"}

    @staticmethod
    def describe(unit):
        if unit == NO_RECORD:
            return unit
        name = unit[2:].rsplit("/", 1)[-1]
        if unit[0] == "k":
            return unit[2:]
        if unit[0] in "dt":
            return f"{name}/ (folder)"
        return re.sub(r"\.o(bj)?$", "", name) if unit[0] == "o" else name


class CppTests(Tests):
    kind, noun = "cpp", "C++ tests"

    def __init__(self, impact, declared):
        super().__init__(impact)
        self.source, self.declared = declared["source"], declared
        self.build_dir = self.source / "build" / declared["preset"]
        self.systems = [name for name, _pattern in declared["systems"]]
        self._symbols, self._loading, self._where, self._targets = {}, {}, {}, {}
        self._codes, self._libraries = {}, {}
        if os.environ.get("CI") == "true":
            self.notes = ["C++ tests: not run here, CI has a ctest step for them"]
        elif not (self.build_dir / "CMakeCache.txt").is_file():
            where = self.source.relative_to(self.root).as_posix()
            self.notes = [f"C++ tests: skipped, no build is configured (cd {where} && cmake --preset {declared['preset']})"]
        elif not shutil.which("cmake") or not shutil.which("ctest"):
            self.notes = ["C++ tests: skipped, cmake is not installed"]
        self.ready = not self.notes

    def build(self, log, verbose):
        jobs = self.declared["jobs"]
        if not isinstance(jobs, int):
            jobs = int(run(["bash", jobs]).stdout.strip() or 4)
        return logged(["cmake", "--build", self.build_dir, "--config", "Release", "--parallel", jobs], log, verbose)

    def load(self):
        r = run(["ctest", "--test-dir", self.build_dir, "-C", "Release", "--show-only=json-v1"])
        if r.returncode:
            print(f"harness: ctest cannot list the tests:\n{r.stderr[-2000:]}", file=sys.stderr)
            sys.exit(2)
        self.tests = {}
        for t in json.loads(r.stdout)["tests"]:
            test = f"cpp/{t['name']}"
            self.tests[test] = (t.get("command", []), {p["name"]: p["value"] for p in t.get("properties", [])})
            self.every[test] = next(s for s, pattern in self.declared["systems"] if re.match(pattern, t["name"]))
            for label in self.tests[test][1].get("LABELS", []):
                self.on_class.setdefault(label, set()).add(test)
        self._read_links()

    # ------------------------------------------------------------ what a program is linked from

    def _read_links(self):
        """{program, library or archive of this build: Link}, from the commands CMake wrote for make."""
        self.links = {}
        for file in self.build_dir.rglob("link.txt"):
            folder, target = file.parents[2], file.parent.name.removesuffix(".dir")
            words = shlex.split(file.read_text().splitlines()[0])
            if any(w.startswith("@") for w in words):
                continue   # a response file (MinGW)
            at = words.index("-o") + 1 if "-o" in words else 2   # else: ar qc <archive> <objects>
            files, options = [], []
            for i, w in enumerate(words):
                if i != at and not w.startswith("-") and re.search(r"\.(o|obj|a|dylib|so[\d.]*)$", w):
                    files.append(os.path.normpath(folder / w))
                elif i != at:
                    options.append(w)
            self.links[os.path.normpath(folder / words[at])] = Link(folder, target, files, options)

    def _names(self, file):
        """({name an object file defines: its kind}, names it needs from others)"""
        if file not in self._symbols:
            defines, needs = symbols_of(file)
            self._symbols[file] = (defines, needs - defines.keys())
        return self._symbols[file]

    def _on_load(self, file):
        """(functions, variables) by which the static constructors of an object file could change something outside it."""
        if file not in self._loading:
            content = Path(file).read_bytes()
            if b".init_array" not in content and b"__mod_init_func" not in content:
                self._loading[file] = (set(), set())
            else:
                defines, needs = self._names(file)
                r = run(["objdump", "-r", "-j", ".text.startup", "-j", ".init_array", file]) if shutil.which("objdump") else None
                used = set(re.findall(r"^[0-9a-f]+ R_\S+ +(\S+?)(?:[+-]0x[0-9a-f]+)?$", r.stdout, re.M)) if r else set()
                if not used or ".text" in used or any(defines.get(n, "?") in "tTwWi" and not re.search(r"D[012]Ev$", n)
                                                      for n in used):
                    used = needs | defines.keys()   # they call other code of the file, which may do all that the file does
                self._loading[file] = (used & needs, {n for n in used if defines.get(n, "?") in "uVvBDRGSC"})
        return self._loading[file]

    def _index(self, archive, files):
        """{name: the object files that define it}"""
        if archive not in self._where:
            with ThreadPoolExecutor() as side_by_side:
                list(side_by_side.map(self._names, files))
            self._where[archive] = defaultdict(set)
            for f in files:
                for name in self._names(f)[0]:
                    self._where[archive][name].add(f)
        return self._where[archive]

    def _walk(self, start, direct, archives):
        """Every object file reached from some, through the names they need."""
        seen, todo = set(start), list(start)
        while todo:
            f = todo.pop()
            if (f, archives) not in self._targets:
                self._targets[f, archives] = {q for n in self._names(f)[1] for a in archives
                                              for q in self._where[a].get(n, ())}
            for q in self._targets[f, archives].union(*(direct[n] for n in self._names(f)[1] if n in direct)) - seen:
                seen.add(q)
                todo.append(q)
        return seen

    def _reached(self, output, wanted=None):
        """({object files and outside archives}, {outputs}) that a program runs from main(), or a library for the
        wanted names. None when the build does not say."""
        link = self.links.get(output)
        if link is None or not shutil.which("nm") or not self._is_whole(output):
            return None
        objects = [f for f in link.files if f.endswith((".o", ".obj"))]
        archives = tuple(f for f in link.files if f.endswith(".a") and f in self.links)
        libraries = [f for f in link.files if f in self.links and f not in archives]
        # Archives from elsewhere (third party) count as a whole; system libraries do not count.
        outside = {f for f in link.files if f.endswith(".a") and f not in self.links and not f.startswith(("/usr/", "/lib"))}
        for a in archives:
            self._index(a, self.links[a].files)
        direct = self._index(output, objects)
        if wanted is None:
            own = os.path.normpath(link.folder / "CMakeFiles" / f"{link.target}.dir") + os.sep
            start = {f for f in objects if f.startswith(own)} | direct.get("main", set()) | direct.get("_main", set())
        else:
            start = {f for n in wanted for w in (direct, *(self._where[a] for a in archives)) for f in w.get(n, ())}
        reached, outputs = self._walk(start, direct, archives), {output}
        # An object nobody calls can still register itself with what is reached, in a static constructor.
        linked = {f for f in self._walk(objects, direct, archives) if any(self._on_load(f))}
        while more := {f for f in linked - reached if self._registers(f, reached, direct, archives)}:
            reached |= self._walk(more, direct, archives)
        needed = set().union(*(self._names(f)[1] for f in reached))
        reached |= outside
        for library in libraries:
            if library not in self._libraries:
                self._libraries[library] = {l.split()[0].split("@")[0] for l in
                                            run(["nm", "-D", "--defined-only", "-P", library]).stdout.splitlines() if l}
            if used := needed & self._libraries[library]:
                more = self._reached(library, used)
                if more is None:
                    return None
                reached |= more[0]
                outputs |= more[1]
        return reached, outputs

    @cache
    def _is_whole(self, output):
        """True when everything a program, library or archive is linked from is still there."""
        return all(os.path.isfile(f) and (not f.endswith(".a") or f not in self.links or self._is_whole(f))
                   for f in self.links[output].files)

    def _registers(self, file, reached, direct, archives):
        functions, variables = self._on_load(file)
        if any(n in self._names(f)[0] or n in self._names(f)[1] for n in variables for f in reached):
            return True
        called = {f for n in functions for w in (direct, *(self._where[a] for a in archives)) for f in w.get(n, ())}
        return not reached.isdisjoint(self._walk(called, direct, archives))

    def _loaded(self, output):
        """A program and the libraries of this build it is linked to, or all of them when that is not known."""
        if output not in self.links:
            return [output, *(str(f) for f in sorted(self.build_dir.rglob("*"))
                              if re.search(r"\.(so[\d.]*|dylib|dll)$", f.name) and f.is_file())]
        found, todo = set(), [output]
        while todo:
            f = todo.pop()
            if f not in found:
                found.add(f)
                todo += [l for l in self.links[f].files if l in self.links and not l.endswith(".a")]
        return sorted(found)

    def _program(self, test):
        return os.path.normpath((self.tests[test][0] or [self.build_dir / "not built"])[0])

    def _command(self, test):
        command, properties = self.tests[test]
        return sha(json.dumps([command, {k: v for k, v in sorted(properties.items()) if k not in SCHEDULING}]))

    def _built(self, test):
        """Changes whenever anything in _code() may have changed."""
        outputs = self._loaded(self._program(test))
        return sha(self._command(test) + "".join(self.impact.hashes.of(f) for f in outputs)
                   + repr([self.links[f].options for f in outputs if f in self.links]))

    def _code(self, test):
        if test not in self._codes:
            program = self._program(test)
            found = self._reached(program)
            files, outputs = found or (self._loaded(program), ())
            units = {self._object(f): self.impact.hashes.of(f) for f in files}
            units.update((f"k:link options of {Path(o).name}", sha("\n".join(self.links[o].options))) for o in outputs)
            units["k:command line or test properties"] = self._command(test)
            self._codes[test] = units
        return self._codes[test]

    def _object(self, file):
        return f"o:{os.path.relpath(file, self.root.parent)}"

    def _is_output(self, path):
        return Path(path).is_relative_to(self.build_dir)

    def _foreign_library(self, path):
        return path not in self._loaded_now

    # ------------------------------------------------------------ data

    def _data(self, test, plan):
        if not hasattr(self, "_records"):
            self._records = defaultdict(list)
            for cmd in Path(plan["work"], "cpp").glob("*.cmd"):
                if cmd.with_suffix(".rec").is_file():
                    self._records[cmd.read_bytes()].append(cmd.with_suffix(".rec"))
        records = self._records.get(b"".join(os.fsencode(w) + b"\0" for w in self.tests[test][0]))
        if not records:
            return self._declared(test)
        self._loaded_now = set(self._loaded(self._program(test)))
        return self._read(records)

    def _declared(self, test):
        """The files and folders a test's command line, environment and compile definitions name."""
        command, properties = self.tests[test]
        words = [*command[1:], *(e.partition("=")[2] for e in properties.get("ENVIRONMENT", []))]
        if link := self.links.get(self._program(test)):
            flags = link.folder / "CMakeFiles" / f"{link.target}.dir" / "flags.make"
            for line in flags.read_text().splitlines() if flags.is_file() else []:
                if "_DEFINES = " in line:
                    words += [w.partition("=")[2].strip('"') for w in shlex.split(line.partition(" = ")[2])]
        else:
            words.append(str(self.source))
        units = set()
        for path in (os.path.normpath(w) for w in words if os.path.isabs(w) and os.path.exists(w)):
            if not self._is_output(path):
                units.add(self._unit("t" if os.path.isdir(path) else "f", path))
        return {u: self.digest(u) for u in units - {None}}

    # ------------------------------------------------------------ the first time

    def adopt(self, names, keep):
        """Without any records yet, every test would run. Where CI runs them on each push, those that use nothing that
        differs from what is pushed get a record without a run. Returns a line that says so, or None."""
        upstream = run(["git", "rev-parse", "--abbrev-ref", "@{upstream}"], cwd=self.root).stdout.strip()
        if self.file.exists() or not self.declared.get("pushed_is_tested") or not upstream:
            return None
        listed = (run(["git", *a], cwd=self.root).stdout for a in (
            ["diff", "--name-only", "-z", "@{upstream}"], ["ls-files", "-z", "--others", "--exclude-standard"]))
        changed = {self.root / f for text in listed for f in text.split("\0") if f}
        in_code = {f for f in changed if f.is_relative_to(self.source) and f.suffix != ".md"}
        uses = {}   # {object file: the changed files it was compiled from}, told by name: that finds too many, not too few
        for d in self.build_dir.rglob("*.d") if in_code else ():
            text = d.read_text(errors="replace")
            uses[str(d)[:-2]] = {f for f in in_code if f"/{f.name}".replace(" ", "\\ ") in text}
        unexplained = in_code - set().union(*uses.values())
        records = {}
        for test in names:
            code, data = self._code(test), self._declared(test)
            places = [self._path(u) for u in data]
            unexplained -= {f for f in changed for p in places if f.is_relative_to(p)}
            if not any(uses.get(str(self._path(u))) for u in code if u[0] == "o") \
                    and not any(f.is_relative_to(p) for f in changed for p in places):
                records[test] = {"built": self._built(test), "code": code, "data": data}
        if unexplained:   # a CMake file, say: it may concern any test
            return None
        self._adopted = records
        if keep:
            self._save_records(records)
        return (f"FIRST RUN: {len(records)} of {len(names)} C++ tests use nothing that differs from {upstream}, where CI "
                f"runs them, and count as passed. To run them here: Testing/run-tests.sh {' '.join(self.systems)}")

    def _load_records(self):
        return getattr(self, "_adopted", None) or super()._load_records()

    # ------------------------------------------------------------ running

    def run(self, tests, plan, log, verbose):
        out = Path(plan["work"], "cpp")
        out.mkdir(parents=True, exist_ok=True)
        names = "|".join(re.sub(r"([^\w/-])", r"\\\1", t[4:]) for t in tests)
        logged(["ctest", "--test-dir", self.build_dir, "-C", "Release", "-j", min(6, self.impact.forks()),
                "-R", f"^({names})$", "--output-on-failure", "--no-tests=error", "--output-junit", out / "results.xml"],
               log, verbose, env={**os.environ, **self.recorder(out)})
        return 0 if (out / "results.xml").is_file() else 1

    def results(self, tests, plan):
        """({(test, case): counts}, [failures], {test: seconds})"""
        cases, failures, times = {}, [], {}
        for tc in ET.parse(Path(plan["work"], "cpp", "results.xml")).getroot().iter("testcase"):
            test, seconds = f"cpp/{tc.get('name')}", float(tc.get("time") or 0)
            # "Skipped" is also what CTest calls a test whose program it did not find.
            problem = tc.find("failure") if tc.find("skipped") is None else tc.find("skipped")
            skipped = tc.get("status") == "disabled" or (problem is not None and problem.get("message", "").startswith("SKIP_"))
            failed = problem is not None and not skipped
            cases[test, ""] = {"runs": 1, "skipped": int(skipped), "failed": int(failed), "time": seconds}
            times[test] = seconds
            if failed:
                said = [l.strip() for l in (tc.findtext("system-out") or "").splitlines() if l.strip()]
                line = next((l for l in said if re.search(r"fail|error|expected|assert|mismatch", l, re.I)),
                            said[-1] if said else "")
                failures.append({"case": test, "msg": f"{problem.get('message') or 'Failed'}: {line}"[:180]})
        return cases, failures, times


class CsTests(Tests):
    kind, noun = "cs", "C# test projects"
    QUIET = {"DOTNET_CLI_TELEMETRY_OPTOUT": "1", "DOTNET_NOLOGO": "1", "DOTNET_CLI_USE_MSBUILD_SERVER": "0",
             "MSBUILDDISABLENODEREUSE": "1"}
    ITEMS = ("Compile", "Content", "None", "EmbeddedResource", "AdditionalFiles", "ProjectReference")
    ABOVE = ("Directory.Build.props", "Directory.Build.targets", "Directory.Packages.props", "global.json", "nuget.config",
             "NuGet.Config")
    TEST_PROJECT = re.compile(r"Microsoft\.NET\.Test\.Sdk|<IsTestProject>\s*true", re.I)
    TAGGED = re.compile(r'\[[^\]\n]*\b(?:Trait\s*\(\s*"Category"\s*,|(?:Test)?Category\s*\()\s*"(data|slow)"\s*\)[^\]\n]*\]')

    def __init__(self, impact):
        super().__init__(impact)
        self.projects, self._items = {}, {}
        files = impact._tracked(self.root)[0] if (self.root / ".git").exists() else ()
        found = [self.root / f for f in sorted(files) if f.endswith(".csproj") and (self.root / f).is_file()
                 and self.TEST_PROJECT.search((self.root / f).read_text())]
        if found:
            self.systems = ["csharp"]
            if not shutil.which("dotnet"):
                self.notes.append(f"C# tests: skipped, dotnet is not installed ({len(found)} test projects)")
                found = []
        for p in found:
            if (p.parent / "obj" / "project.assets.json").is_file():
                self.projects[f"cs/{p.stem}"] = p
            else:
                self.notes.append(f"C# tests: {p.stem} skipped, its packages are not restored "
                                  f"(dotnet restore {p.relative_to(self.root).as_posix()})")
        self.ready = bool(self.projects)

    def _dotnet(self, *argv):
        return run(["dotnet", *argv], cwd=self.root, env={**os.environ, **self.QUIET})

    def build(self, log, verbose):
        return 0   # sources are compared, so only what runs is built: run()

    def load(self):
        self.version = self._dotnet("--version").stdout.strip()
        for test, project in self.projects.items():
            self.every[test] = "csharp"
            for file in self._files(project, projects=False):
                if file.suffix == ".cs":
                    self._scan_tags(test, file.read_text(errors="replace"))

    def _scan_tags(self, test, text):
        """Test classes and methods with [Trait("Category", "data")], [Category("data")] or [TestCategory("data")]."""
        for tag in self.TAGGED.finditer(text):
            target = re.match(r"(?:\s*\[[^\]]*\])*[^{(;]*?(?:\b(?:class|record)\s+(\w+)|\b(\w+)\s*(?:<[^>(]*>)?\s*(?=\())",
                              text[tag.end():])
            if target is None:
                continue
            name = target.group(1)
            if name is None:
                around = re.findall(r"\b(?:class|record)\s+(\w+)", text[:tag.start()])
                name = f"{around[-1] if around else '?'}.{target.group(2)}"
            self.on_method.setdefault(tag.group(1), {}).setdefault(test, set()).add(name)

    def tagged(self, cls, method, tag):
        test, _, name = cls.partition(":")
        names = self.on_method.get(tag, {}).get(test, ())
        return any(n in names or f"{n}.{method}" in names for n in re.split(r"[.+]", name))

    def _evaluate(self, project):
        """{item type: [paths]} of one project."""
        if project not in self._items:
            r = self._dotnet("msbuild", project, "-nologo", "-nodeReuse:false", *(f"-getItem:{i}" for i in self.ITEMS))
            try:
                items = json.loads(r.stdout)["Items"]
            except (ValueError, KeyError):
                print(f"harness: MSBuild cannot read {project}:\n{(r.stdout + r.stderr)[-2000:]}", file=sys.stderr)
                sys.exit(2)
            self._items[project] = {k: [Path(os.path.normpath(i["FullPath"])) for i in v] for k, v in items.items()}
        return self._items[project]

    def _files(self, project, projects=True):
        """The files a project is made from, with those of the projects it refers to."""
        found, todo, done = set(), [project], set()
        while todo:
            p = todo.pop()
            if p in done:
                continue
            done.add(p)
            items = self._evaluate(p)
            found.update([p], *(v for k, v in items.items() if k != "ProjectReference"))
            found.update(f for folder in p.parents if folder.is_relative_to(self.root)
                         for n in self.ABOVE if (f := folder / n).is_file())
            todo += items.get("ProjectReference", []) if projects else []
        return {f for f in found if f.suffix != ".md" and not self._is_output(f) and f.is_file()}

    def _built(self, test):
        return None

    def _code(self, test):
        units = {self._unit("f", f) for f in self._files(self.projects[test])} - {None}
        return {**{u: self.digest(u) for u in units}, "k:.NET SDK": self.version}

    def _is_output(self, path):
        return not {"bin", "obj"}.isdisjoint(Path(path).parts)

    def _foreign_library(self, path):
        return not self._is_output(path)

    def _data(self, test, plan):
        folder = Path(plan["work"], "cs", test[3:])
        return {u: d for u, d in self._read(folder.glob("*.rec")).items() if not self._is_output(self._path(u))}

    def adopt(self, names, keep):
        return None

    def run(self, tests, plan, log, verbose):
        env = {**os.environ, **self.QUIET}
        left_out = [t for t in TAGS if not plan[t]]
        for test in tests:
            project, out = self.projects[test], Path(plan["work"], "cs", test[3:])
            status = logged(["dotnet", "build", project, "-nodeReuse:false", "-p:UseSharedCompilation=false",
                             "-maxcpucount:6"], log, verbose, self.root, env)
            if status:
                return status
            argv = ["dotnet", "test", project, "--no-build", "--logger", "trx;LogFileName=results.trx",
                    "--results-directory", out]
            if left_out:
                argv += ["--filter", "&".join(f"{p}!={t}" for t in left_out for p in ("Category", "TestCategory"))]
            for variable in self.recorder(out).items():   # for the test process alone, not for dotnet and MSBuild
                argv += ["-e", "=".join(variable)]
            logged(argv, log, verbose, self.root, env)
        return 0

    def results(self, tests, plan):
        cases, failures, times = {}, [], {}
        for test in tests:
            file = Path(plan["work"], "cs", test[3:], "results.trx")
            if not file.is_file():
                continue   # reported as "produced no report"
            root = ET.parse(file).getroot()
            ns = {"t": root.tag[1:].partition("}")[0]}
            methods = {u.get("id"): u.find("t:TestMethod", ns) for u in root.iterfind(".//t:UnitTest", ns)}
            times[test] = 0.0
            for r in root.iterfind(".//t:UnitTestResult", ns):
                method = methods[r.get("testId")]
                h, m, s = (r.get("duration") or "0:0:0").split(":")
                key = (f"{test}:{method.get('className')}", re.split(r"[(\[]", method.get("name").rsplit(".", 1)[-1])[0])
                rec = cases.setdefault(key, {"runs": 0, "skipped": 0, "failed": 0, "time": 0.0})
                seconds, outcome = int(h) * 3600 + int(m) * 60 + float(s), r.get("outcome")
                rec["runs"] += 1
                rec["time"] += seconds
                times[test] += seconds
                rec["skipped"] += outcome == "NotExecuted"
                if outcome not in ("Passed", "NotExecuted"):
                    rec["failed"] += 1
                    text = (r.findtext(".//t:Message", "", ns) or "(no message)").split("\n")[0].strip()
                    where = re.search(r"([^/\\]+\.cs):line (\d+)", r.findtext(".//t:StackTrace", "", ns) or "")
                    failures.append({"case": f"{key[0]}#{key[1]}",
                                     "msg": text[:140] + (f" ({where.group(1)}:{where.group(2)})" if where else "")})
            summary = root.find(".//t:ResultSummary", ns)
            if summary is not None and summary.get("outcome") == "Failed" and not any(
                    f["case"].startswith(f"{test}:") for f in failures):
                text = summary.findtext(".//t:Text", "", ns).strip().split("\n")[0]
                failures.append({"case": test, "msg": f"the test run was aborted: {text}"[:180]})
        return cases, failures, times
