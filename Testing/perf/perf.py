#!/usr/bin/env python3
"""Frame-time benchmarks of the real game in fixed scenes, for agents.

  perf.sh scenes                         what can be measured
  perf.sh run <scene,...>                measure: budget verdict + where the time goes
  perf.sh ab <scene,...> -b <change>...  is B faster than A? interleaved rounds, noise-checked, pictures compared
  perf.sh features <scene> [name,...]    what each feature costs (everything on, minus one at a time)
  perf.sh snapshot <name>                keep the current build, to compare a later one with: ab ... -a build:<name>
  perf.sh show <result.json>             print a stored result again
  perf.sh hot <result.json> [Class.method]  the method profile of a --profile run, or what is inside one method

A <change> is a JVM flag (-Dstonebreak.hiz=off), a setting (ambientOcclusionEnabled=false) or a build
(build:<name> from `snapshot`; build:now is the working tree). -a sets A the same way; default: the tree as it is.

Options: --rounds N (ab 3, else 1)   --seconds S (time window)   --target FPS (144)   --size WxH (3440x1440)
         --profile (also: which methods the render thread spends its CPU time in; costs a little speed)
         --windowed (a real window on the desktop instead of offscreen)   --out DIR   --json (raw results on stdout)

Reads: frame = GPU cadence between frames, what a player would see uncapped. BOUND says which side to optimise. In a
CPU-bound scene GPU times are upper bounds. busy = CPU time really used; a scope with much cpu but little busy waits
for the GPU inside a GL call. Runs are offscreen on the display GPU: close games and GPU jobs first.
"""
import argparse, json, os, re, shutil, signal, statistics, subprocess, sys, time
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
CACHE = Path(os.environ.get("XDG_CACHE_HOME", Path.home() / ".cache")) / "stonebreak" / "perf"
SEED = 640231
BUSY_CORES = 2.0  # more than this used by other programs is reported beside the result
NATIVES = "org.lwjgl.natives,org.lwjgl.opengl.natives,org.lwjgl.stb.natives"


def die(text):
    sys.exit("[perf] " + text)


def load(name):
    return json.loads((HERE / name).read_text())


# ---- builds --------------------------------------------------------------------------------------

def jdk():
    for cand in (os.environ.get("STONEBREAK_JDK"), str(Path.home() / ".jdks/ms-25.0.3"), os.environ.get("JAVA_HOME")):
        if cand and (Path(cand) / "bin/java").exists():
            return Path(cand)
    die("no JDK 25: set STONEBREAK_JDK")


def tree_classpath():
    """The working tree's module path; asks Maven again only when a pom or the engine version changed."""
    cp = CACHE / "classpath"
    inputs = [ROOT / "pom.xml", ROOT / "stonebreak-game/pom.xml", ROOT / ".mvn/maven.config"]
    if not cp.exists() or any(p.exists() and p.stat().st_mtime > cp.stat().st_mtime for p in inputs):
        CACHE.mkdir(parents=True, exist_ok=True)
        r = subprocess.run(["mvn", "-q", "-o", "compile", "dependency:build-classpath", "-pl", "stonebreak-game", "-am",
                            "-Dmdep.includeScope=runtime", f"-Dmdep.outputFile={cp}"],
                           cwd=ROOT, env=dict(os.environ, JAVA_HOME=str(jdk())), capture_output=True, text=True)
        if r.returncode:
            die("Maven could not resolve the class path:\n" + (r.stdout + r.stderr)[-2000:])
    return [str(ROOT / "stonebreak-game/target/classes")] + cp.read_text().strip().split(":")


# The game's own libraries: {property that names the file: where a build has it}.
NATIVE_LIBS = {"worldgen.path": ("", "stonebreak_worldgen"), "game.path": ("src/game", "stonebreak")}


def native_libs(folder=None):
    """{property: file} in the tree, or in a snapshot's folder."""
    out = {}
    for prop, (sub, name) in NATIVE_LIBS.items():
        d = folder or ROOT / "stonebreak-game/native/build/release" / sub
        lib = next((d / n for n in (f"lib{name}.so", f"lib{name}.dylib") if (d / n).exists()), None)
        if lib:
            out[prop] = lib
    return out


def build(name):
    """(module path entries, {property: native library}) of a build by name."""
    if name == "now":
        return tree_classpath(), native_libs()
    d = CACHE / "builds" / name
    if not d.is_dir():
        die(f"no build '{name}'; have: {', '.join(p.name for p in (CACHE / 'builds').glob('*')) or 'none'}")
    return (d / "path").read_text().split(":"), native_libs(d)


def snapshot(name):
    if not re.fullmatch(r"[A-Za-z0-9._-]+", name) or name == "now":
        die("a build name is letters, digits, . _ - (and not 'now')")
    d = CACHE / "builds" / name
    if d.exists():
        shutil.rmtree(d)
    d.mkdir(parents=True)
    entries = []
    for i, src in enumerate(tree_classpath()):
        p = Path(src)
        # What a rebuild replaces is copied: class folders and local (engine) artifacts. Released jars stay where they are.
        if p.is_dir():
            shutil.copytree(p, d / f"m{i}")
            entries.append(str(d / f"m{i}"))
        elif "SNAPSHOT" in p.name:
            shutil.copy2(p, d / p.name)
            entries.append(str(d / p.name))
        else:
            entries.append(src)
    (d / "path").write_text(":".join(entries))
    for lib in native_libs().values():
        shutil.copy2(lib, d)
    print(f"[perf] build '{name}' kept: compare with  perf.sh ab <scene> -a build:{name} -b build:now")


# ---- one run -------------------------------------------------------------------------------------

class GpuWatch:
    """Power, clock and the power-cap flag of the display GPU while the time window runs."""

    FIELDS = "power.draw.instant,clocks.gr,utilization.gpu,clocks_event_reasons.sw_power_cap,enforced.power.limit"

    def __init__(self):
        self.samples = []
        self.proc = None
        if shutil.which("nvidia-smi"):
            self.proc = subprocess.Popen(["nvidia-smi", "-i", "0", f"--query-gpu={self.FIELDS}",
                                          "--format=csv,noheader,nounits", "-lms", "100"],
                                         stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
            os.set_blocking(self.proc.stdout.fileno(), False)
        self.rest = ""

    def poll(self, keep):
        if not self.proc:
            return
        try:
            self.rest += os.read(self.proc.stdout.fileno(), 1 << 16).decode()
        except BlockingIOError:
            return
        lines = self.rest.split("\n")
        self.rest = lines.pop()
        if keep:
            self.samples += [[c.strip() for c in l.split(",")] for l in lines if l.count(",") == 4]

    def close(self):
        if self.proc:
            self.proc.kill()
            self.proc.wait()

    def result(self):
        try:
            s = [(float(a), float(b), float(c), d == "Active", float(e)) for a, b, c, d, e in self.samples]
        except ValueError:
            return None
        if not s:
            return None
        n = len(s)
        return {"watts": sum(x[0] for x in s) / n, "mhz": sum(x[1] for x in s) / n, "util": sum(x[2] for x in s) / n,
                "capped": sum(x[3] for x in s) / n, "limit_watts": s[0][4]}


def cpu_seconds(pid):
    """(CPU seconds the whole machine has spent working, the same of one process); zeros where /proc is missing."""
    try:
        whole = [int(v) for v in Path("/proc/stat").read_text().split("\n", 1)[0].split()[1:]]
        mine = Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()
        tick = os.sysconf("SC_CLK_TCK")
        return (sum(whole[:8]) - whole[3] - whole[4]) / tick, (int(mine[11]) + int(mine[12])) / tick
    except (OSError, ValueError, IndexError):
        return 0.0, 0.0


def process_name(pid):
    """What runs as `pid`; a shell whose command line only mentions the game is not the game. "java" where /proc is missing."""
    try:
        return Path(f"/proc/{pid}/comm").read_text().strip()
    except OSError:
        return "" if Path("/proc/self/comm").exists() else "java"


def refuse_if_busy():
    r = subprocess.run(["pgrep", "-fa", "com.stonebreak.core.Main"], capture_output=True, text=True)
    if any(process_name(l.split()[0]) == "java" for l in r.stdout.splitlines()):
        die("the game is running: close it first (two games share the GPU and ruin both numbers)")


def measure(scene_name, changes, tag, opt):
    """Plays one scene once; returns its result (raises SystemExit with the log's tail when the game fails)."""
    refuse_if_busy()
    scenes = load("scenes.json")
    if scene_name not in scenes:
        die(f"no scene '{scene_name}': {', '.join(scenes)}")
    scene = scenes[scene_name]
    settings, flags, name = load("settings.json"), [], "now"
    settings["windowWidth"], settings["windowHeight"] = opt.size
    for c in changes:
        if c.startswith("build:"):
            name = c[6:]
        elif c.startswith("-"):
            flags.append(c)
        else:
            key, _, value = c.partition("=")
            if key not in settings:
                die(f"no setting '{key}' in Testing/perf/settings.json (flags start with -D)")
            settings[key] = json.loads(value) if re.fullmatch(r"true|false|-?[\d.]+", value) else value
    path, natives = build(name)
    home = CACHE / "home"  # the game's folder and data home: never the player's settings or worlds
    shutil.rmtree(home, ignore_errors=True)
    home.mkdir(parents=True)
    (home / "settings.json").write_text(json.dumps(settings))
    base = opt.out / f"{scene_name}-{tag}"
    result = base.with_suffix(".json")
    seconds = opt.seconds or scene.get("seconds", 8)
    props = {"perf": result, "perf.seconds": seconds, "perf.shot": base.with_suffix(".png"),
             "autoworld": f"perf:{scene.get('seed', SEED)}", "autogen": "standard", "autoview": scene["view"], "autotime": scene["time"],
             "autoweather": scene["weather"], "weatherclock": 3000, "uncapped": "true", "skip_intro": "true", "showcase": "off",
             "modelSetup": "off", "hotReload": "off"}
    for key in ("stage", "move"):
        if key in scene:
            props["perf." + key] = scene[key]
    props.update(natives)
    cmd = [str(jdk() / "bin/java"), "-XX:+UseZGC", "-Xms2g", "-Xmx8g", "-XX:SoftMaxHeapSize=3g",
           "-XX:+UnlockDiagnosticVMOptions", "-XX:-ReduceAllocationMerges",
           "--enable-native-access=ALL-UNNAMED,openmason.engine.core,openmason.engine.ui,openmason.engine.voxel,openmason.engine.platform",
           "--add-exports=java.base/sun.nio.ch=ALL-UNNAMED", "--add-exports=java.base/sun.security.util=ALL-UNNAMED",
           *([f"-XX:StartFlightRecording=filename={base.with_suffix('.jfr')},settings=none,"
              "+jdk.CPUTimeSample#enabled=true,+jdk.CPUTimeSample#throttle=1ms,+jdk.CPUTimeSample#stackTrace=true"]
             if opt.profile else []),
           *([] if opt.windowed else ["-Dopenmason.glfw.platform=headless"]),
           *(f"-Dstonebreak.{k}={v}" for k, v in props.items()), *flags,
           # Snapshots from before 2026-12-26 drew their UI with Skija.
           "--add-modules", NATIVES + (",io.github.humbleui.skija.linux.x64" if any("skija-linux" in e for e in path) else ""),
           "-p", ":".join(path), "-m", "stonebreak.game/com.stonebreak.core.Main"]
    log = base.with_suffix(".log")
    watch, started, measuring, others = GpuWatch(), time.time(), False, 0.0
    with open(log, "w") as out:
        game = subprocess.Popen(cmd, cwd=home, env=dict(os.environ, XDG_DATA_HOME=str(home / "data"), __GL_YIELD="USLEEP"),
                                stdout=out, stderr=subprocess.STDOUT)
    try:
        with open(log) as tail:
            while game.poll() is None:
                text = tail.read()
                if "[perf] TIME" in text:
                    measuring, since, before = True, time.time(), cpu_seconds(game.pid)
                if "[perf] WORK" in text and measuring:
                    measuring, after = False, cpu_seconds(game.pid)
                    others = ((after[0] - before[0]) - (after[1] - before[1])) / max(0.1, time.time() - since)
                watch.poll(measuring)
                if time.time() - started > 150 + seconds:
                    die(f"{scene_name}: no result after {time.time() - started:.0f} s, see {log}")
                time.sleep(0.05)
    finally:
        watch.close()
        if game.poll() is None:
            game.send_signal(signal.SIGTERM)
            try:
                game.wait(10)
            except subprocess.TimeoutExpired:
                game.kill()
    if not result.exists():
        die(f"{scene_name}: the game wrote no result (exit {game.returncode}). Log {log}, last lines:\n"
            + "\n".join(log.read_text().splitlines()[-15:]))
    r = json.loads(result.read_text())
    r.update(scene=scene_name, tag=tag, changes=changes, gpu=watch.result(), others_cores=round(others, 1), wall_s=round(time.time() - started, 1))
    r["errors"] = [l[:200] for l in log.read_text().splitlines() if re.search(r"\bERROR\b|Exception|GL error", l)][:5]
    result.write_text(json.dumps(r, indent=1))
    return r


def hot_methods(r, base, under=None, top=22):
    """Where the render thread's CPU time went in the time window, from the flight recording; only inside the method
    `under` (Class.name) when given."""
    epochs = {m[1]: int(m[2]) / 1000 for m in re.finditer(r"\[perf\] (\w+) after .* epoch ms (\d+)", base.with_suffix(".log").read_text())}
    p = subprocess.run([str(jdk() / "bin/jfr"), "print", "--json", "--stack-depth", "48", "--events", "jdk.CPUTimeSample",
                        str(base.with_suffix(".jfr"))], capture_output=True, text=True)
    from datetime import datetime
    leaf, inside, total = {}, {}, 0
    for e in json.loads(p.stdout)["recording"]["events"]:
        v = e["values"]
        if not v.get("stackTrace") or (v.get("eventThread") or {}).get("javaName") != "main":
            continue
        at = datetime.fromisoformat(re.sub(r"(\.\d{6})\d*", r"\1", v["startTime"])).timestamp()
        if not epochs["TIME"] <= at <= epochs["WORK"]:
            continue
        total += 1
        names = []
        for f in v["stackTrace"]["frames"]:
            m = f["method"]
            names.append(m["type"]["name"].replace("/", ".").split(".")[-1] + "." + m["name"])
        frames = v["stackTrace"]["frames"]
        if under:
            if under not in names:
                continue
            names = names[:names.index(under)] or [under]
            frames = frames[:len(names)]
        leaf[names[0]] = leaf.get(names[0], 0) + 1
        ours = [n for n, f in zip(names, frames) if re.match(r"com.(stonebreak|openmason)", f["method"]["type"]["name"])]
        for n in set(ours):
            inside[n] = inside.get(n, 0) + 1
    if not total:
        return "  (no samples: " + p.stderr[-200:] + ")"
    ms = r["time"]["busy_ms"]["mean"] / total
    out = [f"  render thread, {total} samples; ms per frame (whole = with callees, self = the method alone)", f"  {'whole':>32}{'self':>48}"]
    a = sorted(inside.items(), key=lambda kv: -kv[1])
    b = sorted(leaf.items(), key=lambda kv: -kv[1])[:top]
    a = [kv for kv in a if under or kv[1] < 0.9 * total][:top]
    for i in range(max(len(a), len(b))):
        l = f"{a[i][1] * ms:6.3f} {a[i][0][:46]}" if i < len(a) else ""
        q = f"{b[i][1] * ms:6.3f} {b[i][0][:56]}" if i < len(b) else ""
        out.append(f"  {l:<56}{q}")
    return "\n".join(out)


# ---- reading results -----------------------------------------------------------------------------

def frame(r):
    return r["time"]["frame_ms"]


def bound(r):
    """Which side limits the frame: a render thread that waits for the GPU at the start of its frames is not it."""
    return "GPU" if r["time"]["wait_ms"]["mean"] > 0.03 * frame(r)["mean"] else "CPU"


def headline(r, target):
    f, budget = frame(r), 1000 / target
    size = f"{r['width']}x{r['height']}"
    verdict = "MEETS" if f["p95"] <= budget else "MOSTLY" if f["mean"] <= budget else "MISSES"
    out = [f"{r['scene']} [{r['tag']}] {size}: {1000 / f['mean']:.0f} fps, frame {f['mean']:.2f} ms "
           f"(p50 {f['p50']:.2f} p95 {f['p95']:.2f} p99 {f['p99']:.2f} max {f['max']:.1f})  {verdict} {target:g} fps "
           f"({budget:.2f} ms)  {bound(r)}-BOUND"]
    t = r["time"]
    line = f"  cpu work {t['cpu_ms']['mean']:.2f} ms (thread busy {t['busy_ms']['mean']:.2f}), then waits {t['wait_ms']['mean']:.2f} for the gpu; gpu passes {t['gpu_ms']['mean']:.2f} ms"
    if r.get("gpu"):
        g = r["gpu"]
        line += (f"; {g['watts']:.0f} W of {g['limit_watts']:.0f} at {g['mhz']:.0f} MHz, power-capped {g['capped']:.0%} of the time, "
                 f"{g['watts'] * f['mean'] / 1000:.2f} J/frame")
    out.append(line)
    if not r["settled"]:
        out.append("  ! the world never settled, last: " + r.get("last_busy", "?")[:300])
    if r.get("others_cores", 0) > BUSY_CORES:
        out.append(f"  ! other programs kept {r['others_cores']:.1f} CPU cores busy: expect a slow, noisy number")
    out += ["  ! " + e for e in r.get("errors", [])]
    return "\n".join(out)


def table(r, floor=0.02):
    """The scopes as a tree, most expensive first; what costs under `floor` ms on both sides is summed up."""
    work = {s["name"]: s for s in r["work"].get("scopes", [])}
    children = {}
    for s in r["time"]["scopes"]:
        children.setdefault(s["parent"], []).append(s)
    side = "gpu" if bound(r) == "GPU" else "cpu"
    out = [f"  {'scope':<26}{'gpu ms':>8}{'p95':>7}{'cpu ms':>8}{'busy':>7}{'tris':>9}{'verts':>9}{'frags/px':>9}"]
    pixels = r["width"] * r["height"]

    def kilo(n):
        return "" if n < 1 else f"{n / 1e6:.2f}M" if n >= 1e6 else f"{n / 1e3:.1f}k" if n >= 1e3 else f"{n:.0f}"

    def walk(parent, depth):
        hidden = 0
        for s in sorted(children.get(parent, []), key=lambda s: -s[side]["mean"]):
            if max(s["cpu"]["mean"], s["gpu"]["mean"]) < floor:
                hidden += 1
                continue
            w = work.get(s["name"], {})
            out.append(f"  {'  ' * depth + s['name']:<26}{s['gpu']['mean']:>8.3f}{s['gpu']['p95']:>7.2f}{s['cpu']['mean']:>8.3f}"
                       f"{s['busy']:>7.3f}{kilo(w.get('primitives', 0)):>9}{kilo(w.get('vs', 0)):>9}"
                       f"{(f'''{w['fs'] / pixels:.2f}''' if w.get('fs', 0) >= pixels * 0.005 else ''):>9}")
            walk(s["name"], depth + 1)
        if hidden and depth == 0:
            out.append(f"  ({hidden} more under {floor} ms)")

    walk(None, 0)
    spikes = [w for w in r["time"]["worst"] if w["frame_ms"] > 1.5 * frame(r)["p50"]][:3]
    means = {s["name"]: s for s in r["time"]["scopes"]}
    for w in spikes:
        blame = sorted(((max(s["cpu"] - means[s["name"]]["cpu"]["mean"], s["gpu"] - means[s["name"]]["gpu"]["mean"]), s["name"])
                        for s in w["scopes"]), reverse=True)[:3]
        out.append(f"  spike: frame {w['frame']} took {w['frame_ms']:.1f} ms, over the mean by "
                   + ", ".join(f"{n} +{d:.1f}" for d, n in blame if d > 0.2))
    out.append("  vram MiB: " + ", ".join(f"{k} {v / 1024:.0f}" for k, v in sorted(r["vram_kib"].items(), key=lambda kv: -kv[1]) if v >= 1024)
               + f"; heap {r['heap_used_mib']} MiB")
    return "\n".join(out)


def picture_difference(a, b):
    """(mean, share of pixels off by more than 8/255) between two screenshots; None without Pillow + NumPy."""
    try:
        import numpy as np
        from PIL import Image
    except ImportError:
        return None
    x, y = (np.asarray(Image.open(p).convert("RGB"), dtype=np.int16) for p in (a, b))
    if x.shape != y.shape:
        return None
    d = np.abs(x - y).max(axis=2)
    return float(d.mean()), float((d > 8).mean())


def spread(values):
    return (max(values) - min(values)) / 2


def compare(scene, a, b, opt):
    """A/B verdict from interleaved rounds: a difference counts when the rounds' ranges do not overlap."""
    fa, fb = [frame(r)["mean"] for r in a], [frame(r)["mean"] for r in b]
    ma, mb = statistics.median(fa), statistics.median(fb)
    noise = max(spread(fa), spread(fb))
    apart = max(fa) < min(fb) or max(fb) < min(fa)
    sure = len(fa) > 1 and apart and abs(mb - ma) > 0.01 * ma
    word = ("B FASTER" if mb < ma else "B SLOWER") if sure else "NO DIFFERENCE beyond noise"
    if len(fa) == 1:
        word = "one round: a hint, not a verdict (--rounds 3)"
    print(f"{scene}: A {ma:.2f} ms ({1000 / ma:.0f} fps)  B {mb:.2f} ms ({1000 / mb:.0f} fps)  B-A {mb - ma:+.2f} ms "
          f"({(mb - ma) / ma:+.1%}), noise +-{noise:.2f}  => {word}")
    disturbed = [f"{r['tag']} ({r['others_cores']:.1f} cores)" for r in a + b if r.get("others_cores", 0) > BUSY_CORES]
    if disturbed:
        print("  ! other programs were busy during " + ", ".join(disturbed))
    p = [statistics.median(frame(r)["p99"] for r in s) for s in (a, b)]
    line = f"  p99 {p[0]:.2f} -> {p[1]:.2f} ms; vram {a[0]['vram_kib']['total'] >> 10} -> {b[0]['vram_kib']['total'] >> 10} MiB; bound {bound(a[0])} -> {bound(b[0])}"
    if a[0].get("gpu") and b[0].get("gpu"):
        w = [statistics.median(r["gpu"]["watts"] for r in s) for s in (a, b)]
        line += f"; {w[0]:.0f} -> {w[1]:.0f} W"
    print(line)

    def scopes(runs, side):
        names = {s["name"] for r in runs for s in r["time"]["scopes"]}
        return {n: [next((s[side]["mean"] for s in r["time"]["scopes"] if s["name"] == n), 0.0) for r in runs] for n in names}

    movers = []
    for side in ("gpu", "cpu"):
        sa, sb = scopes(a, side), scopes(b, side)
        for n in sa.keys() | sb.keys():
            va, vb = sa.get(n, [0.0]), sb.get(n, [0.0])
            d = statistics.median(vb) - statistics.median(va)
            if abs(d) > max(0.03, spread(va) + spread(vb)):
                movers.append((abs(d), f"{n} {side} {statistics.median(va):.2f} -> {statistics.median(vb):.2f}"))
    if movers:
        print("  moved: " + "; ".join(t for _, t in sorted(movers, reverse=True)[:8]))
    shot = lambda r: opt.out / f"{r['scene']}-{r['tag']}.png"

    def same_age(xs, ys):
        """The first two different runs photographed at the same age of the world (clouds, water and the arm move)."""
        return next(((x, y) for x in xs for y in ys if x is not y and x.get("shot_age_s") is not None
                     and x["shot_age_s"] == y.get("shot_age_s")), None)

    pair, twins = same_age(a, b), same_age(a, a)
    if not pair:
        print("  picture: no A and B were taken at the same age of the world: look at the PNGs, or add rounds")
        return
    ab, aa = picture_difference(*map(shot, pair)), picture_difference(*map(shot, twins)) if twins else None
    if ab:
        base = f", two A runs differ by {aa[0]:.2f}/255 and {aa[1]:.2%}" if aa else ""
        print(f"  picture: B differs from A by {ab[0]:.2f}/255 on average, {ab[1]:.2%} of pixels visibly{base}"
              f"  ({shot(pair[0]).name} / {shot(pair[1]).name})")


# ---- commands ------------------------------------------------------------------------------------

def main():
    ap = argparse.ArgumentParser(prog="perf.sh", usage=__doc__, add_help=False)
    ap.add_argument("command", nargs="?", default="help")
    ap.add_argument("what", nargs="?")
    ap.add_argument("names", nargs="?")
    ap.add_argument("-a", nargs="+", action="extend", default=[])
    ap.add_argument("-b", nargs="+", action="extend", default=[])
    ap.add_argument("--rounds", type=int)
    ap.add_argument("--seconds", type=float)
    ap.add_argument("--target", type=float, default=144)
    ap.add_argument("--size", default="3440x1440", type=lambda s: tuple(int(v) for v in s.split("x")))
    ap.add_argument("--profile", action="store_true")
    ap.add_argument("--windowed", action="store_true")
    ap.add_argument("--out", type=Path)
    ap.add_argument("--json", action="store_true")
    # A change may start with a dash, which argparse would take for an option: protect it.
    argv = [("\0" + v) if v.startswith("-D") else v for v in sys.argv[1:]]
    opt = ap.parse_args(argv)
    opt.a, opt.b = ([v.lstrip("\0") for v in s] for s in (opt.a, opt.b))
    if opt.command == "scenes":
        for name, s in load("scenes.json").items():
            print(f"  {name:<9} {s['what']}")
        return
    if opt.command == "snapshot" and opt.what:
        return snapshot(opt.what)
    if opt.command == "show" and opt.what:
        r = json.loads(Path(opt.what).read_text())
        return print(headline(r, opt.target) + "\n" + table(r))
    if opt.command == "hot" and opt.what:
        return print(hot_methods(json.loads(Path(opt.what).read_text()), Path(opt.what).with_suffix(""), opt.names))
    if opt.command not in ("run", "ab", "features") or not opt.what:
        sys.exit(__doc__)
    opt.out = opt.out or CACHE / "results" / time.strftime("%m%d-%H%M%S")
    opt.out.mkdir(parents=True, exist_ok=True)
    results = []
    scenes = list(load("scenes.json")) if opt.what == "all" else opt.what.split(",")
    if opt.command == "run":
        for scene in scenes:
            for i in range(opt.rounds or 1):
                r = measure(scene, opt.a + opt.b, f"r{i}", opt)
                results.append(r)
                print(headline(r, opt.target) + "\n" + table(r), flush=True)
                if opt.profile:
                    print(hot_methods(r, opt.out / f"{r['scene']}-{r['tag']}"), flush=True)
    elif opt.command == "ab":
        if not opt.a and not opt.b:
            die("ab needs a change: -b <flag, setting or build>")
        for scene in scenes:
            a, b = [], []
            for i in range(opt.rounds or 3):  # A B, B A, A B: drift hits both alike
                for side in ("ab" if i % 2 == 0 else "ba"):
                    (a if side == "a" else b).append(measure(scene, opt.a if side == "a" else opt.b, f"{side}{i}", opt))
            results += a + b
            compare(scene, a, b, opt)
            sys.stdout.flush()
    else:
        features = load("features.json")
        names = opt.names.split(",") if opt.names else list(features)
        for scene in scenes:
            for n in names:
                if n not in features:
                    die(f"no feature '{n}': {', '.join(features)}")
            base, rows = [measure(scene, opt.a, "all0", opt)], {n: [] for n in names}
            for i in range(opt.rounds or 1):
                for n in names:
                    rows[n].append(measure(scene, opt.a + features[n], f"{n}{i}", opt))
                base.append(measure(scene, opt.a, f"all{i + 1}", opt))
            results += base + [r for runs in rows.values() for r in runs]
            whole = [frame(r)["mean"] for r in base]
            mean = statistics.median(whole)
            # Single runs of the same thing have been seen up to a tenth apart; two that agree prove little.
            noise = max(2 * spread(whole), 0.1 * mean if (opt.rounds or 1) < 3 else 0.03 * mean)
            print(headline(base[0], opt.target))
            print(f"  everything on: {', '.join(f'{w:.2f}' for w in whole)} ms; differences under {noise:.2f} ms are noise"
                  + ("" if (opt.rounds or 1) >= 3 else " (--rounds 3 tells smaller ones apart)"))
            costs = {n: mean - statistics.median(frame(r)["mean"] for r in runs) for n, runs in rows.items()}
            for n, cost in sorted(costs.items(), key=lambda kv: -kv[1]):
                word = (f"costs {cost:+.2f} ms  ({1000 / (mean - cost):.0f} fps without it)" if cost > noise
                        else f"no cost above noise ({cost:+.2f} ms)" if cost > -noise
                        else f"SLOWER without it ({cost:+.2f} ms): a disturbed run, or it saves work elsewhere - repeat")
                busy = max(r.get("others_cores", 0) for r in rows[n])
                print(f"  {n:<14} {word}" + (f"  ! other programs used {busy:.1f} cores" if busy > BUSY_CORES else ""))
    if opt.json:
        print(json.dumps(results))
    print(f"[perf] details, logs and pictures: {opt.out}")


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(143))  # so a killed run closes its game too
    main()
