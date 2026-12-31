#!/usr/bin/env python3
"""Which tests does a change affect? Test selection for run-tests.sh (used by harness.py). Stdlib only.

Every test class runs in its own JVM with the recorder (impact/ImpactAgent.java), which writes down what the test
really used:
  * each project function it entered (the game's, the plugin's, the engine's);
  * each file, folder and jar entry it read;
  * each native symbol it bound.
The record is stored with a digest of every one of those things. A test is affected when a digest no longer matches,
and when it has no record (new, or its last run failed). A static class graph is no use here: through Game and World
it ties four fifths of the suite to any one class.

What the digests mean:
  function       its compiled code (impact/ClassDigests.java): comments, formatting and moved code change nothing
  test class     all of its code, nested classes included
  class shape    fields, parents, annotations, and which inherited code it overrides
  native symbol  the object files that symbol links to, found with nm in the CMake build the library came from;
                 without that build (a library from a published jar) the whole library
  file / folder  content / names; third-party jar: its version and size

C++ and C# tests: native_tests.py. This file, that one and impact/ are the same in Stonebreak and OpenMason; what
differs is in harness.py.
"""

import hashlib
import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import zipfile
import zlib
from collections import defaultdict
from pathlib import Path

HERE = Path(__file__).resolve().parent
SOURCES = HERE / "impact"
FORMAT = 2
CLASSPATH_FILE = "target/test-classpath.txt"
PROJECT_PREFIXES = ("com/stonebreak/", "com/openmason/")
# Outside types without inherited code worth overriding (Object's own methods are handled by name).
PLAIN_PARENTS = {"", "java/lang/Object", "java/lang/Record", "java/lang/Enum", "java/lang/Runnable",
                 "java/lang/AutoCloseable", "java/io/Closeable", "java/io/Serializable", "java/lang/Comparable",
                 "java/util/function/Supplier", "java/util/concurrent/Callable", "java/lang/Cloneable"}
OBJECT_METHODS = {"toString()Ljava/lang/String;", "hashCode()I", "equals(Ljava/lang/Object;)Z",
                  "clone()Ljava/lang/Object;", "finalize()V"}


def sha(data):
    if isinstance(data, str):
        data = data.encode()
    return hashlib.sha256(data).hexdigest()[:20]


def run(argv, **kw):
    return subprocess.run([str(a) for a in argv], capture_output=True, text=True, **kw)


class FileHashes:
    """Content digests remembered by size and modification time."""

    def __init__(self, path):
        self.path = path
        try:
            self.known = json.loads(path.read_text())
        except (OSError, ValueError):
            self.known = {}
        self.used = {}

    def of(self, file):
        try:
            st = os.stat(file)
        except OSError:
            return "absent"
        key, stamp = str(file), [st.st_size, st.st_mtime_ns]
        hit = self.used.get(key) or self.known.get(key)
        if not hit or hit[0] != stamp:
            h = hashlib.sha256()
            with open(file, "rb") as f:
                while block := f.read(1 << 20):
                    h.update(block)
            hit = [stamp, h.hexdigest()[:20]]
        self.used[key] = hit
        return hit[1]

    def save(self):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.path.write_text(json.dumps({**self.known, **self.used}))


class Impact:
    def __init__(self, root, modules, state, native_builds):
        self.root, self.modules = Path(root), modules
        self.dir = Path(state) / "impact"
        self.native_builds = native_builds
        self.map_file = self.dir / "map.json.z"
        self.records = self.dir / "records"
        self.hashes = FileHashes(self.dir / "file-hashes.json")
        self.java_home = Path(os.environ.get("JAVA_HOME", ""))
        self._git = {}
        self.now = {}

    # ------------------------------------------------------------ tools

    def tools(self):
        """Builds the recorder and the digest tool when their sources changed; returns their folder."""
        stamp = sha("".join(p.read_text() for p in sorted(SOURCES.glob("*.java"))) + str(self.java_home))
        out = self.dir / f"tools-{stamp}"
        if (out / "agent.jar").is_file():
            return out
        for old in self.dir.glob("tools-*"):
            shutil.rmtree(old, ignore_errors=True)
        tmp = self.dir / f"tools-{stamp}.tmp"
        shutil.rmtree(tmp, ignore_errors=True)
        (tmp / "probe").mkdir(parents=True)
        (tmp / "agent").mkdir()
        (tmp / "manifest").write_text(
            "Premain-Class: testimpact.ImpactAgent\nBoot-Class-Path: probe.jar\n"
            "Can-Retransform-Classes: true\nCan-Redefine-Classes: true\n")
        javac, jar = self.java_home / "bin" / "javac", self.java_home / "bin" / "jar"
        for argv in (
            [javac, "--add-exports", "java.base/jdk.internal.loader=ALL-UNNAMED", "-d", tmp / "probe",
             SOURCES / "Probe.java"],
            [javac, "-cp", tmp / "probe", "-d", tmp / "agent", SOURCES / "ImpactAgent.java",
             SOURCES / "ClassDigests.java"],
            [jar, "cf", tmp / "probe.jar", "-C", tmp / "probe", "."],
            [jar, "cfm", tmp / "agent.jar", tmp / "manifest", "-C", tmp / "agent", "."],
        ):
            r = run(argv)
            if r.returncode:
                sys.exit(f"impact: building the recorder failed:\n{r.stdout}{r.stderr}")
        tmp.rename(out)
        return out

    def jvm_args(self):
        """What run-tests.sh hands to surefire as -Dtest.jvm.args."""
        # One small collector per JVM. Not C1 only: it saves little on short tests and tripled the long ones.
        return (f'"-javaagent:{self.tools() / "agent.jar"}={self.records}" '
                "-XX:+UseSerialGC")

    def forks(self):
        """Test JVMs side by side: half the cores, and never more than free memory carries."""
        asked = os.environ.get("TEST_FORKS")
        if asked:
            return max(1, int(asked))
        count = max(1, (os.cpu_count() or 2) // 2) if (os.cpu_count() or 2) > 4 else (os.cpu_count() or 2)
        try:
            info = dict(l.split(":") for l in Path("/proc/meminfo").read_text().splitlines())
            free_mb = int(info["MemAvailable"].split()[0]) // 1024
            count = min(count, max(1, (free_mb - 2048) // 600))
        except (OSError, KeyError, ValueError):
            count = min(count, 4)
        return count

    # ------------------------------------------------------------ the build as it is now

    def pom_stamp(self):
        files = [self.root / "pom.xml", *(self.root / m / "pom.xml" for m in self.modules),
                 self.root / ".mvn" / "maven.config"]
        return sha("".join(f.read_text() if f.is_file() else "-" for f in files))

    def needs_classpath(self):
        """True when Maven has to write the test class paths again (a POM changed)."""
        stamp = self.dir / "classpath.stamp"
        return (not stamp.is_file() or stamp.read_text() != self.pom_stamp()
                or any(not (self.root / m / CLASSPATH_FILE).is_file() for m in self.modules))

    def classpath_written(self):
        self.dir.mkdir(parents=True, exist_ok=True)
        (self.dir / "classpath.stamp").write_text(self.pom_stamp())

    def jars(self):
        """{jar path} on any module's test class path."""
        found = set()
        for m in self.modules:
            f = self.root / m / CLASSPATH_FILE
            if f.is_file():
                found.update(p for p in f.read_text().strip().split(os.pathsep) if p.endswith(".jar"))
        # Sibling modules show up as folders or as their own packaged jars; both are read from target/classes.
        return {p for p in found if not Path(p).is_relative_to(self.root)}

    def snapshot(self):
        """Digests everything that is cheap to digest up front; files and folders are asked for one by one."""
        self.now = {}
        jars = self.jars()
        self.project_jars = {j for j in jars if Path(j).name.startswith("openmason-")}
        self._functions([d for m in self.modules for k in ("classes", "test-classes")
                         if (d := self.root / m / "target" / k).is_dir()] + sorted(self.project_jars))
        for j in jars - self.project_jars:
            self.now["j:" + jar_id(j)] = f"{Path(j).name} {os.stat(j).st_size if os.path.exists(j) else 'absent'}"
        self._entries = {}
        for j in self.project_jars:
            with zipfile.ZipFile(j) as z:
                self._entries[jar_id(j)] = {i.filename: f"{i.CRC:08x}{i.file_size}" for i in z.infolist()}
        self._natives()
        release = run([self.java_home / "bin" / "java", "-version"]).stderr
        self.now["env"] = sha(release + sys.platform + "".join(sorted(self.libraries)))
        for m in self.modules:
            pom = self.root / m / "pom.xml"
            args = re.findall(r"maven-surefire-plugin</artifactId>.*?</plugin>", pom.read_text(), re.S)
            self.now["env:" + m] = sha("".join(args))

    def _functions(self, roots):
        r = run([self.java_home / "bin" / "java", "-XX:+UseSerialGC", "-cp", self.tools() / "agent.jar",
                 "testimpact.ClassDigests", *roots])
        if r.returncode:
            sys.exit(f"impact: digesting the classes failed:\n{r.stderr[-2000:]}")
        classes, name = {}, None
        for line in r.stdout.splitlines():
            f = line.split("\t")
            if f[0] == "C":
                name = f[1]
                classes[name] = (f[2], [f[3]] + ([i for i in f[4].split(",") if i] if len(f) > 4 else []), {})
            else:
                classes[name][2][f[1]] = f[2]
                self.now[f"m:{name}#{f[1]}"] = f[3]
        built = {k: {f.relative_to(d).with_suffix("").as_posix() for m in self.modules
                     if (d := self.root / m / "target" / k).is_dir() for f in d.rglob("*.class")}
                 for k in ("classes", "test-classes")}
        self.own_classes, self.test_classes = built["classes"], built["test-classes"]

        inherited = {}

        def ancestors(cls):
            """(methods with code in project ancestors, whether an outside ancestor may have code too)"""
            if cls in inherited:
                return inherited[cls]
            inherited[cls] = (frozenset(), False)
            methods, outside = set(), False
            for parent in classes[cls][1]:
                if parent in classes:
                    up, out = ancestors(parent)
                    methods |= up
                    methods.update(m for m, kind in classes[parent][2].items() if kind == "v")
                    outside |= out
                elif parent not in PLAIN_PARENTS:
                    outside = True
            inherited[cls] = (frozenset(methods), outside)
            return inherited[cls]

        for cls, (shape, _parents, methods) in classes.items():
            up, outside = ancestors(cls)
            # A new override runs where the inherited code ran before, so it is part of the class's shape. Any other
            # new function can only be reached from code that changed as well.
            overriding = sorted(m for m, kind in methods.items()
                                if kind == "v" and (outside or m in up or m in OBJECT_METHODS))
            self.now["s:" + cls] = sha(shape + "\n".join(overriding))
            self.now["w:" + cls] = sha(shape + "".join(self.now[f"m:{cls}#{m}"] for m in sorted(methods)))
        # JUnit finds test methods and nested classes by reflection, so test code counts as a whole: a new test in an
        # existing class was never entered before, and still has to run.
        whole = defaultdict(list)
        for cls in sorted(self.test_classes & classes.keys()):
            whole[cls.split("$")[0]].append(cls + self.now["w:" + cls])
        self.now.update(("t:" + outer, sha("".join(parts))) for outer, parts in whole.items())

    # ------------------------------------------------------------ native libraries

    def _natives(self):
        """Fills self.libraries: {library file name: {symbol: digest} or the library's own digest}."""
        self.libraries = {}
        in_use = {}
        for j in self.project_jars:
            with zipfile.ZipFile(j) as z:
                for i in z.infolist():
                    if i.filename.startswith(f"natives/{platform_dir()}/") and not i.is_dir():
                        in_use[Path(i.filename).name] = hashlib.sha256(z.read(i)).hexdigest()[:20]
        for m in self.modules:
            for f in (self.root / m / "target/classes/natives" / platform_dir()).glob("*"):
                in_use.setdefault(f.name, self.hashes.of(f))
        for target, folders in self.native_builds.items():
            for folder in folders:
                lib = next((p for p in Path(folder).glob(f"*{target}.*") if p.suffix in (".so", ".dylib", ".dll")), None)
                if lib is not None:
                    digest = self.hashes.of(lib)
                    # Only a build of the library the tests load says anything about it.
                    if in_use.setdefault(lib.name, digest) == digest and self._symbols(lib, digest, Path(folder), target):
                        break
        for name, digest in in_use.items():
            self.libraries[name] = self._known_symbols(digest) or digest

    def _known_symbols(self, digest):
        """The symbol digests worked out for this very library, also after its build folder moved on."""
        try:
            return json.loads((self.dir / f"symbols-{digest}.json").read_text())
        except (OSError, ValueError):
            return None

    def _symbols(self, lib, digest, folder, target):
        """{exported symbol: digest of the object files it needs}, or None when the build is not there."""
        if known := self._known_symbols(digest):
            return known
        link = folder / "CMakeFiles" / f"{target}.dir" / "link.txt"
        if not link.is_file() or not shutil.which("nm"):
            return None
        parts = [folder / p for p in shlex.split(link.read_text()) if p.endswith((".o", ".a"))]
        if not parts or not all(p.is_file() for p in parts):
            return None
        own = {str(p): self.hashes.of(p) for p in parts}
        defines, needs, where = {}, {}, defaultdict(set)
        for p in own:
            defines[p], needs[p] = symbols_of(p)
        for p, names in defines.items():
            for n in names:
                where[n].add(p)
        edges = {p: {q for n in needs[p] - defines[p].keys() for q in where.get(n, ())} - {p} for p in own}
        exported = {l.split()[0] for l in run(["nm", "-D", "--defined-only", "-P", lib]).stdout.splitlines() if l}
        closure = {}
        symbols = {}
        for n in exported:
            homes = frozenset(where.get(n, ()))
            if homes not in closure:
                seen, todo = set(homes), list(homes)
                while todo:
                    for q in edges[todo.pop()]:
                        if q not in seen:
                            seen.add(q)
                            todo.append(q)
                closure[homes] = sha("".join(sorted(own[p] for p in seen))) if homes else self.hashes.of(lib)
            symbols[n] = closure[homes]
        self.dir.mkdir(parents=True, exist_ok=True)
        (self.dir / f"symbols-{digest}.json").write_text(json.dumps(symbols))
        for old in sorted(self.dir.glob("symbols-*.json"), key=lambda p: p.stat().st_mtime)[:-20]:
            old.unlink()
        return symbols

    # ------------------------------------------------------------ files

    def _tracked(self, repo):
        """(files, {folder: names}) git would commit in a checkout: tracked, or new and not ignored."""
        if repo not in self._git:
            r = run(["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard"], cwd=repo)
            files = {f for f in r.stdout.split("\0") if f}
            folders = defaultdict(set)
            for f in files:
                parts = f.split("/")
                for i in range(len(parts)):
                    folders["/".join(parts[:i])].add(parts[i])
            self._git[repo] = (files, folders)
        return self._git[repo]

    def _place(self, path):
        """(checkout, path inside it) for a path in this checkout or one next to it, else None."""
        path = os.path.normpath(path if os.path.isabs(path) else self.root / path)
        try:
            rel = Path(path).relative_to(self.root.parent)
        except ValueError:
            return None
        if len(rel.parts) < 1 or not (self.root.parent / rel.parts[0] / ".git").exists():
            return None
        return self.root.parent / rel.parts[0], "/".join(rel.parts[1:])

    @staticmethod
    def _built(inside):
        return "/target/classes/" in f"/{inside}/" or "/target/test-classes/" in f"/{inside}/"

    def digest(self, unit):
        """The unit's digest now, or None when it is nothing a change of the project could touch."""
        kind, _, what = unit.partition(":")
        if kind in "mswt" or kind == "env" or kind == "j":
            return self.now.get(unit, "absent")
        if unit in self.now:
            return self.now[unit]
        if kind == "z":
            jar, _, entry = what.partition("!")
            value = self._entries.get(jar, {}).get(entry, "absent")
        elif kind == "n":
            lib, _, symbol = what.partition("!")
            known = self.libraries.get(lib, "absent")
            value = known.get(symbol, "absent") if isinstance(known, dict) else known
        else:
            repo, inside = self.root.parent / what.split("/")[0], what.partition("/")[2]
            files, folders = self._tracked(repo)
            if kind == "f":
                value = self.hashes.of(repo / inside)
            elif self._built(inside):
                value = sha("\n".join(sorted(os.listdir(repo / inside)))) if (repo / inside).is_dir() else "absent"
            else:
                value = sha("\n".join(sorted(folders.get(inside, ()))))
        self.now[unit] = value
        return value

    # ------------------------------------------------------------ records

    def units_of(self, record, module):
        """The dependencies in one record file, as units."""
        units = {"env", "env:" + module}
        for line in record.read_text().splitlines():
            kind, what = line[0], line[2:]
            if kind == "M":
                if what.partition("#")[0] not in self.test_classes:   # test code: see "L"
                    units.add("m:" + what)
            elif kind == "L":
                units.add("t:" + what.split("$")[0] if what in self.test_classes else "s:" + what)
            elif kind == "W":
                units.add("w:" + what)
            elif kind == "J":
                if not Path(what).name.startswith("openmason-") and not Path(what).is_relative_to(self.root):
                    units.add("j:" + jar_id(what))
            elif kind == "N":
                lib, _, symbol = what.partition("\t")
                units.add(f"n:{Path(lib).name}!{symbol}")
            elif kind == "Z":
                jar, _, entry = what.rpartition("!")
                name = Path(jar).name
                # The native libraries are followed symbol by symbol.
                if name.startswith("openmason-") and not entry.startswith(("natives/", "META-INF/MANIFEST")):
                    units.add(f"z:{jar_id(jar)}!{entry}")
            elif place := self._place(what):
                repo, inside = place
                files, folders = self._tracked(repo)
                if "/natives/" in inside or inside.endswith((".so", ".dll", ".dylib", ".jar")):
                    continue
                if self._built(inside) or (inside in files if kind == "F" else inside in folders):
                    units.add(f"{kind.lower()}:{repo.name}/{inside}")
        return units

    def load(self):
        try:
            data = json.loads(zlib.decompress(self.map_file.read_bytes()))
            if data["format"] == FORMAT:
                return data
        except (OSError, ValueError, KeyError, zlib.error):
            pass
        return {"format": FORMAT, "units": [], "tests": {}, "functions": {}}

    def select(self, tests):
        """({affected test: reasons}, [changed functions no test enters]) among {test class: module}."""
        data = self.load()
        units = data["units"]
        stale = [self.digest(u) != d for u, d in units]
        affected = {}
        for test in tests:
            deps = data["tests"].get(test)
            if deps is None:
                affected[test] = ["no record yet"]
            else:
                changed = [units[i][0] for i in deps if stale[i]]
                if changed:
                    affected[test] = changed
        entered = {units[i][0] for deps in data["tests"].values() for i in deps}
        functions = data["functions"]
        changed = [u for u, d in self.now.items() if u.startswith("m:") and u[2:].partition("#")[0] in self.own_classes
                   and functions and functions.get(u) != d]
        unreached = [u[2:] for u in changed if u not in entered]
        return affected, sorted(unreached), len(changed)

    def forget_raw_records(self):
        """Before a run: a record an earlier run left must not stand in for one this run failed to write."""
        shutil.rmtree(self.records, ignore_errors=True)

    def store(self, passed, failed, tests):
        """Keeps the records of what passed, forgets what failed or is gone.

        passed: {record name: the test class whose run it is}; tests: {every record name: module}.
        """
        before = {k: v for k, v in self.now.items() if k[0] in "mswt"}
        self.snapshot()
        moved = {k for k in set(before) | {k for k in self.now if k[0] in "mswt"} if before.get(k) != self.now.get(k)}
        data = self.load()
        index, units = {}, []

        def ref(unit, digest):
            key = (unit, digest)
            if key not in index:
                index[key] = len(units)
                units.append([unit, digest])
            return index[key]

        kept = {t: [ref(*data["units"][i]) for i in deps] for t, deps in data["tests"].items()
                if t in tests and t not in failed and t not in passed}
        missing = []
        for t, ran in passed.items():
            record = self.records / f"{ran}.rec"
            found = self.units_of(record, tests[t]) if record.is_file() else None
            if found is None or found & moved:
                missing.append(t)   # no record, or the sources changed under the run: it stays selected
            else:
                kept[t] = [ref(u, self.digest(u)) for u in sorted(found)]
        data.update(units=units, tests=kept)
        if not failed:
            data["functions"] = {k: v for k, v in self.now.items() if k.startswith("m:")}
        self.dir.mkdir(parents=True, exist_ok=True)
        tmp = self.map_file.with_suffix(".tmp")
        tmp.write_bytes(zlib.compress(json.dumps(data, separators=(",", ":")).encode(), 6))
        tmp.replace(self.map_file)
        self.hashes.save()
        return missing


def symbols_of(file):
    """({name an object file or archive defines: nm's letter for it}, {names it needs})."""
    defines, needs = {}, set()
    for line in run(["nm", "-P", *(["-g"] if str(file).endswith(".a") else []), file]).stdout.splitlines():
        f = line.split()
        if len(f) < 2 or len(f[1]) != 1:
            continue
        if f[1] == "U" or (f[1] in "wv" and len(f) == 2):
            needs.add(f[0])
        else:
            defines[f[0]] = f[1]
    return defines, needs


def jar_id(path):
    """A jar's name without its version, so that an upgrade changes the digest and not the name."""
    return re.sub(r"-\d[\w.]*(?:-(?:SNAPSHOT|local-SNAPSHOT|Final|\d[\w.-]*))*", "", Path(path).name)


def platform_dir():
    import platform
    system = {"linux": "linux", "darwin": "macos"}.get(sys.platform, "windows")
    machine = platform.machine().lower()
    return f"{system}-{'aarch64' if machine in ('arm64', 'aarch64') else 'x86_64'}"


def describe(unit):
    """A dependency in words, for the report."""
    kind, _, what = unit.partition(":")
    if kind == "m":
        cls, _, method = what.partition("#")
        return f"{cls.rsplit('/', 1)[-1]}.{method.split('(')[0]}()"
    if kind == "t":
        return f"{what.rsplit('/', 1)[-1]} (test code)"
    if kind in ("s", "w"):
        return f"{what.rsplit('/', 1)[-1]} (class shape)"
    if kind == "n":
        return f"native {what.partition('!')[2].split('_')[0]}_* functions"
    if kind in ("f", "d", "z"):
        return what.rsplit("/", 1)[-1] or what
    if kind == "j":
        return what
    return "JDK, test JVM arguments or native libraries present" if kind.startswith("env") else unit
