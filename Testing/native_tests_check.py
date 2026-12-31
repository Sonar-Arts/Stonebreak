#!/usr/bin/env python3
"""Checks the selection rules of native_tests.py on made-up projects: python3 Testing/native_tests_check.py"""

import shutil
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.dont_write_bytecode = True

import native_tests
from impact import Impact
from native_tests import NO_RECORD, CppTests, CsTests, Link


class Checkout(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name).resolve() / "game"
        self.root.mkdir()
        subprocess.run(["git", "init", "-q", self.root], check=True)
        self.plan = {"work": str(self.root.parent / "work"), "started": time.time_ns() + 10**12}

    def write(self, path, text):
        file = self.root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text)
        return file

    def impact(self):
        return Impact(self.root, [], self.root.parent / "state", {})


class CSharp(Checkout):
    def setUp(self):
        super().setUp()
        self.refers = {"A": [], "B": [], "A.Tests": ["A"], "B.Tests": ["B"]}
        for name in self.refers:
            self.write(f"{name}/{name}.csproj", "<IsTestProject>true" if name.endswith("Tests") else "")
            self.write(f"{name}/Code.cs", f"class {name[0]} {{}}")
            self.write(f"{name}/obj/project.assets.json", "")
        self.write("A.Tests/Code.cs", '''
            public class Quick { [Fact] public void One() {} [Fact, Trait("Category", "data")] public async Task Bulk() {} }
            [Category("slow")] [Other] public sealed class Waits { [Test] public void Long() {} }''')

    def fresh(self):
        """The tests, as each run of the harness takes one; MSBuild's answer is made up."""
        tests = CsTests(self.impact())
        tests._evaluate = lambda p: {"Compile": sorted(p.parent.glob("*.cs")), "None": sorted(p.parent.glob("*.txt")),
                                     "ProjectReference": [self.root / n / f"{n}.csproj" for n in self.refers[p.stem]]}
        tests._dotnet = lambda *_: subprocess.CompletedProcess([], 0, "11", "")
        tests.ready = True
        tests.projects = {f"cs/{n}": self.root / n / f"{n}.csproj" for n in self.refers if n.endswith("Tests")}
        tests.load()
        return tests

    def affected(self):
        return self.fresh().affected(["cs/A.Tests", "cs/B.Tests"])

    def test_a_project_follows_its_references(self):
        self.assertEqual(self.affected(), {"cs/A.Tests": [NO_RECORD], "cs/B.Tests": [NO_RECORD]})
        both = {"cs/A.Tests": "cs/A.Tests", "cs/B.Tests": "cs/B.Tests"}
        record = Path(self.plan["work"], "cs", "B.Tests", "1.rec")
        record.parent.mkdir(parents=True)
        data = self.write("data/list.json", "1")
        record.write_text(f"R {data}\nS {self.root}/data/none.json\nW {self.root}/data/out\nR {self.root}/data/out\n")
        self.assertEqual(self.fresh().store(both, set(), both, self.plan), [])
        self.assertEqual(self.affected(), {})
        self.write("A/Code.cs", "class A { int x; }")
        self.assertEqual(self.affected(), {"cs/A.Tests": ["f:game/A/Code.cs"]})
        self.write("A/Code.cs", "class A {}")
        self.write("A/README.md", "words")
        self.write("data/out", "what the test wrote")
        self.assertEqual(self.affected(), {})
        self.write("B/New.cs", "")
        data.write_text("2")
        self.write("data/none.json", "now it is there")
        self.assertEqual(set(self.affected()["cs/B.Tests"]),
                         {"f:game/B/New.cs", "f:game/data/list.json", "e:game/data/none.json"})
        self.fresh().store({}, {"cs/A.Tests"}, both, self.plan)
        self.assertEqual(self.affected()["cs/A.Tests"], [NO_RECORD])

    def test_an_edit_during_the_run_is_not_recorded(self):
        one = {"cs/A.Tests": "cs/A.Tests"}
        self.assertEqual(self.fresh().store(one, set(), one, {**self.plan, "started": 0}), ["cs/A.Tests"])

    def test_tags(self):
        self.assertEqual(self.fresh().on_method, {"data": {"cs/A.Tests": {"Quick.Bulk"}}, "slow": {"cs/A.Tests": {"Waits"}}})
        self.assertTrue(self.fresh().tagged("cs/A.Tests:Ns.Waits", "Long", "slow"))
        self.assertFalse(self.fresh().tagged("cs/A.Tests:Ns.Quick", "One", "data"))


@unittest.skipUnless(shutil.which("c++") and shutil.which("nm") and sys.platform == "linux", "needs a C++ compiler and nm")
class Cpp(Checkout):
    def test_only_code_that_main_reaches_counts(self):
        sources = {
            "main": "int used(); int main() { return used(); }",
            "used": "int far(int); int count; int used() { return far(1) + count; }",
            "far": "int far(int x) { return x; }",
            "unused": "int far(int); int unused() { return far(2); }",
            "table": "int size(); int table = size(); int size() { return 3; }",   # runs on loading, for itself only
            "registers": "extern int count; struct R { R() { count++; } } r;",
        }
        objects = {}
        for name, text in sources.items():
            objects[name] = str(self.root / f"{name}.o")
            subprocess.run(["c++", "-O2", "-c", self.write(f"{name}.cpp", text), "-o", objects[name]], check=True)
        tests = CppTests(self.impact(), {"source": self.root, "preset": "release", "jobs": 1, "systems": []})
        archive = str(self.root / "libcode.a")
        tests.links = {"program": Link(self.root, "program", [objects["main"], objects["table"], objects["registers"], archive], []),
                       archive: Link(self.root, "code", [objects[n] for n in ("used", "far", "unused")], [])}
        subprocess.run(["ar", "qc", archive, *tests.links[archive].files], check=True)
        reached, _outputs = tests._reached("program")
        self.assertEqual({Path(f).stem for f in reached}, {"main", "used", "far", "registers"})


if __name__ == "__main__":
    unittest.main()
