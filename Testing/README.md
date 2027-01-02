# Tests

```
Testing/run-tests.sh                  # the tests your change affects (the default, and what to use)
Testing/run-tests.sh --explain        # only say which, and why
Testing/run-tests.sh <system>...      # whole systems, changed or not (--list shows them)
Testing/run-tests.sh --data [...]     # data-intensive tests too: only when you ask for them
Testing/run-tests.sh all              # the whole suite: rarely needed
```

This runs the Java, the C++ (CTest) and the C# (`dotnet test`) tests; there is one table, one baseline and one exit code.

## The rules

1. **Run what the change affects, not everything.** A minor change does not call for `all`. A test that uses nothing you
   changed cannot tell you anything new.
2. **Data-intensive tests never run on CI, and never on their own locally.** They run when somebody asks for them with
   `--data`. The runner lists the affected ones it left out, so you know when asking is worth it.
3. **A new unit or integration test has a budget: 5 seconds on its own.** Use the smallest input that shows the behaviour:
   one chunk rather than a region, one model rather than all of them, a fixture rather than a shipped file. The runner
   prints `OVER BUDGET` for a test that takes twice that beside the others.
4. **A test that needs the volume is tagged `@Tag("data")`**, on the method, or on the class when all of its tests do.
   Data-intensive means: it generates or meshes terrain in bulk, sweeps every pose, model or asset, runs thousands of
   random rounds, or does not fit the budget for a similar reason. A test that waits out real time gets `@Tag("slow")`,
   which is left out in the same way (`--slow`). Give the behaviour a small test as well, so the ordinary run covers it.
5. **A test that asserts a wall-clock time is tagged `@Tag("timing")`, on the class.** It then runs with nothing beside it.
   Prefer counting work (calls, layouts, allocations) to measuring time.
6. **C++ and C# tests follow the same rules**: label them `data` or `slow` in CMake (the ordinary `ctest` presets leave
   `data` out too), or give them the category `data` or `slow` in C# (`[Trait("Category", "data")]` in xUnit).

## How "affected" is worked out

### Java

Each test class runs in a JVM of its own, with a recorder (`impact/`) that notes the functions it enters, the files,
folders and jar entries it reads and the native symbols it binds. When the class passes, the record is stored with a
digest of each of those things. The next run compiles, compares the digests and picks the classes for which one differs,
plus those without a record (new, or red last time).

- Functions are compared by what they do: comments, formatting and moved code affect nothing.
- A C++ change is followed through the object files each exported symbol links to, so a physics change does not run the
  audio tests. That needs the CMake build the library came from; for a library out of a published jar, any change counts
  for every test that uses that library.
- Upgrading a third-party jar affects the tests that load it; a new JDK or new surefire arguments affect everything.
- `NO TEST ENTERS ...` lists functions you changed that no recorded test reaches.

It cannot see: code that only looks for *new* methods by reflection, a file that was missing and is now there (unless the
test lists its folder), and environment variables or system properties you set by hand. Name the system for those.

### C++ and C#

`native_tests.py`; which CMake build and what its systems are called is in `harness.py` (`CPP_BUILD`).

- **C++**: the build is brought up to date first. A test counts as affected when an object file its program reaches from
  `main()` differs, also inside the libraries it is linked to, or its link options, command line or CTest properties.
  Comments change no object file, except in a file that uses `__LINE__` (most test sources do). An object file is the
  smallest unit: when every test calls the world generator, a change in the generator selects them all.
- **C#**: every project in the checkout that refers to `Microsoft.NET.Test.Sdk` runs or does not run as a whole, by the
  files of its project and of those it refers to; comments count.
- **Data files**: on Linux, `impact/files.c` is loaded into the tests and notes the files and folders they read or look
  for in this checkout and those next to it. Elsewhere the paths in the command line, environment and compile definitions
  count, with all that is in those folders.
- Skipped with one line, not failed: no cmake or no configured build, no dotnet, a project whose packages were never
  restored. A build that exists and does not compile is an error (exit 2). On CI the C++ tests have a step of their own.
- Without any records, Open Mason's tests that use nothing you have not pushed count as passed, because CI ran them
  (`pushed_is_tested`); the line `FIRST RUN` says so. It does not look whether CI was green.

It cannot see: system libraries and drivers, environment variables you set by hand, files outside the checkouts or read
other than by opening them (`glob`, `ftw`), and files a test reads only on another machine or path than last time.
`python3 Testing/native_tests_check.py` checks these rules after a change to them.

### Both

Records and baseline live per machine in `~/.local/state/<repo>-tests/`; deleting `impact/` there makes the next run
record everything again. After adding, renaming or removing tests, repeat the command with `--update-baseline` once it
is green: it updates the tests that ran.

Every `*Test.java` belongs to exactly one system in `systems.map`; the runner stops on a class that has none.

## Recordings: one build of the game against another

Not tests: programs that play something scripted and write down all that happens as text, every number as its bits. Two
builds that behave the same write the same files. Nothing of it runs on CI or by itself.

- `Testing/record.sh <folder> [scene...]`: the headless server. Scenes are in `network/server/recording/*Scenes.java`
  (creatures, bodies and things, fights, blocks).
- `Testing/replay.sh <folder> [scene...]`: plays the quiet ones of them (without creatures, abilities, spells and recipes) again
  on the C++ server and compares: all have to be the same. It needs `stonebreak-replay` from the native build. Generated land
  differs a little between compilers, so do it on the platform that recorded.
- `com.stonebreak.player.trace.PlayerTrace <folder> [course...]`: the local player at four frame times, keys and mouse from a script.
- `com.stonebreak.player.trace.BodyTrace <folder> [name...]`: how creatures and players are posed, with what they hold and wear.
- `Testing/recording.py compare A B` (files or folders), `show FILE [TICK]`, `seen FILE` (what a scene made happen: look
  there first when you write one).
- `com.stonebreak.network.server.recording.TickTimes`: how long a server tick takes with some 400 creatures.

The last three programs run on the class path `record.sh` uses. To compare with an older state of the game, export it
(`git archive`) next to the checkout and copy these test sources into it.
