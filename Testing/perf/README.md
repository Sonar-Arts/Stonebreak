# Perf bench

Measures the real game in fixed scenes, on its own, so an agent can answer "what does this cost?" with a number.

```
Testing/perf.sh run vista,chests          # budget verdict (144 fps) + where the time goes
Testing/perf.sh ab storm -b cloudsEnabled=false        # setting
Testing/perf.sh ab vista -b -Dstonebreak.hiz=off       # JVM flag
Testing/perf.sh snapshot before                        # ... change code, compile ...
Testing/perf.sh ab chests -a build:before              # old build against the working tree
Testing/perf.sh features vista                         # what each feature costs, one at a time
Testing/perf.sh run chests --profile                   # + which methods the render thread spends its time in
Testing/perf.sh hot <result.json> WorldRenderer.drawLod   # + what is inside one of them
```

Compile first (`mvn -q compile`): the bench runs what is in `target/`. About 25 s per run; `ab` does 6 per scene.

## Working with it

1. `run` the scene that shows the feature. MEETS / MOSTLY / MISSES is the verdict against the target.
2. Look at the BOUND. **GPU**: only the `gpu ms` column matters; `tris`, `verts` and `frags/px` say whether it is
   geometry or shading (more than ~1.5 `frags/px` in one pass = hidden pixels are being shaded). **CPU**: only `cpu ms`;
   GPU times include waiting for commands and are upper bounds. Use `--profile`, then `hot` on the scope's method.
3. `snapshot`, change, `ab`. Believe a difference only when it says FASTER / SLOWER; one round is a hint.
4. Read the `picture` line, and open the two PNGs. Clouds, water, the arm and mobs move, so compare B against how much
   two runs of A differ. More than that = the change shows.

## What the numbers mean

- `frame` is the distance between two frames on the GPU clock, uncapped. `waits for the gpu` is time the CPU had to spare.
- `cpu ms` is wall time inside a scope, `busy` the time the thread ran. A scope with much CPU time that `--profile` cannot
  explain is waiting for the GPU inside a GL call - usually a buffer read back while the GPU still writes it.
- This machine's GPUs are power limited: near the cap the clock drops, so a GPU saving can show up as a higher clock
  in other passes. `power-capped` and `J/frame` show it.
- Offscreen runs (the default) have no compositor. `--windowed` checks that a result holds on the desktop.

## Extending

- A scene: `scenes.json` (camera `x:y:z:yaw:pitch`, weather, clock, optional world `seed`, optional `stage` of blocks or, with `@`, mobs (`@cow,@sheep:10x10`), camera `move`).
- A feature switch: `features.json` (settings and flags that turn it off).
- A scope: `Perf.begin("pass.part")` / `Perf.end(...)` in the game; frame graph passes are scopes by themselves.
- Settings are `settings.json`, never the player's; worlds live in `~/.cache/stonebreak/perf/home`, thrown away per run.

Pieces: `perf.py` (CLI) - `com.stonebreak.core.dev.PerfBench` / `PerfStage` / `Perf` (game) - the engine's native frame
profiler, `mason/profile.h` / `FrameProfiler` - `openmason.glfw.platform=headless`.
