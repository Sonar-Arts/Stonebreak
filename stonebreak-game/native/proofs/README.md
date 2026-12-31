# Two proofs for the port to C++ and C# (#478)

    stonebreak-game/native/proofs/run.sh [one-engine | dotnet-host]

**Shown on Linux, and with Microsoft's compiler, JDK and .NET for Windows under Wine. Not yet on a real Windows machine.** There, run the same
script in Git Bash from a Visual Studio x64 prompt, with `CC=cl CXX=cl CMAKE_GENERATOR=Ninja`.

Needs CMake, a C++20 compiler, JDK 25, the .NET 11 SDK, the unpacked Cenda SDK (`mvn -f stonebreak-game/native/pom.xml initialize`) and the
engine's jars in `~/.m2`. Everything it makes is in `build/`. `VERBOSE=1` shows every check of `one-engine`.
Under Wine: `PROOF_WINE=1`, with `ENGINE_LIBS`, `PROOF_JAVA` and `PROOF_DOTNET` naming the Windows files and `CC=cl` (see `shared/setup.sh`).

## one-engine: Java and a C++ library use the same loaded engine

`game.cpp` stands for `libstonebreak`; Java uses the engine's own classes. Compared are the engine's GL table (one per process), its last error (one per
thread), the address of a function and the number of engine images in the process. The results are the same on Linux and under Wine:

| How the library gets the engine | Java loaded it first | The library comes first |
|---|---|---|
| address of an engine function, from Java | one | - |
| path, only if loaded already | one | refused |
| path, opened | one; **two** with the path of a copy | - |
| name | one | **two** if a copy lies where the loader looks, else refused |
| linked against it | one | **two** if a copy lies there, else it does not load |

**With two copies a world made by Java still works when C++ fills it.** Only what the engine keeps for itself differs, so nobody would notice.

**Recommendation: Java hands `libstonebreak` the address of one engine function.** The library takes all its functions from the image that address lies in
(`libs::holding`: `GetModuleHandleEx` with `FROM_ADDRESS`, `dladdr` and `dlopen` with `RTLD_NOLOAD`), and checks the ABI versions.
- It cannot load a second copy, whatever the order, the search path or the file's name.
- A wrong address is refused with a message.
- No path is passed, so no encoding can go wrong. `src/terrain/core/ci.hpp` gives a UTF-8 path to `LoadLibraryA`, which fails under Wine for a
  folder like `Jörg-Łukasz`.

Linking is more comfortable, but right only if the engine is loaded first. It suits the native game, where one program loads both.

## dotnet-host: C# in a C++ program, beside the engine

`cenda_kernels`, `mason_paint` and `mason_platform` are loaded before .NET starts, and two engine workers generate and mesh land until the end.
C# gets engine functions as pointers. Noise, 65,536 blocks and an error the engine throws and catches inside must give the same hash in C++ before
.NET, in C++ beside it, in C#, on a second thread and after each of 20 reloads.

| | Linux | Wine |
|---|--:|--:|
| Private runtime folder | 77 MB | 84 MB |
| Start to first script | 28-37 ms | 69-103 ms |
| 10,000 calls into C#, typical | 0.05-0.06 ms | 0.04 ms |
| the same, worst of 200 ticks | 0.17 ms | 0.16 ms |
| 10,000 calls back into C++ | 0.04 ms | 0.03 ms |
| One reload | 0.5-0.6 ms | 1.3-2.0 ms |

2,000,000 calls allocate nothing, and neither do the engine calls. On a single busy core the worst tick reached 5.3 ms, over the limit of 5 ms.

- On Linux .NET takes the handlers of SEGV, BUS, FPE, ILL, ABRT, TRAP, INT, TERM, QUIT and PIPE. The host must set its own (SIGTERM) after starting it.
- The host stops the engine's workers before it returns. Leaving them running also ended with 0 in 10 of 10 tries, which proves little.
- The scripts are tiny; a real game's garbage is not measured here.
