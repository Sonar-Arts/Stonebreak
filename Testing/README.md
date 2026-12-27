# Tests

```
Testing/run-tests.sh                  # the tests your change affects (the default, and what to use)
Testing/run-tests.sh --explain        # only say which, and why
Testing/run-tests.sh <system>...      # whole systems, changed or not (--list shows them)
Testing/run-tests.sh --data [...]     # data-intensive tests too: only when you ask for them
Testing/run-tests.sh all              # the whole suite: rarely needed
```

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
6. **Native tests follow the same rule**: label them `data` in CMake. The ordinary `ctest` presets leave them out.

## How "affected" is worked out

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

Records and baseline live per machine in `~/.local/state/<repo>-tests/`; deleting `impact/` there makes the next run
record everything again. After adding, renaming or removing tests, repeat the command with `--update-baseline` once it
is green: it updates the classes that ran.

Every `*Test.java` belongs to exactly one system in `systems.map`; the runner stops on a class that has none.
