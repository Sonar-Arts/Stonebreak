"""Maps for compare_scales (agent SC1, 2026-12-02): one PNG per window, rows = seeds, columns = sources' height view
(land hypsometric; OPEN OCEAN in blues by depth; INLAND water - not connected to the generator's world ocean - in
teal by depth) then the sources' biome views. Every panel is titled with source / seed / window / land share / inland
share of water."""
from __future__ import annotations

from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt  # noqa: E402
import numpy as np  # noqa: E402
from matplotlib.colors import LinearSegmentedColormap  # noqa: E402

from terrain_slm.eval import compare_scales as CS  # noqa: E402
from terrain_slm.eval import distill_scales as DSC  # noqa: E402

BIOME_RGB = {
    "PLAINS": (141, 182, 0), "MEADOW": (160, 200, 100), "DESERT": (238, 220, 150), "RED_SAND_DESERT": (205, 110, 60),
    "SNOWY_PLAINS": (235, 240, 245), "TUNDRA": (190, 200, 190), "TAIGA": (40, 80, 50), "STONY_PEAKS": (130, 130, 130),
    "BEACH": (250, 240, 190), "ICE_FIELDS": (200, 225, 240), "BADLANDS": (110, 90, 60), "OCEAN": (40, 90, 150),
    "SWAMP": (80, 100, 70), "SHADE": (60, 60, 60),
}
LAND_CM = LinearSegmentedColormap.from_list("land", [(0.0, (0.33, 0.55, 0.30)), (0.25, (0.55, 0.65, 0.35)),
                                                     (0.5, (0.65, 0.55, 0.38)), (0.8, (0.55, 0.50, 0.48)),
                                                     (1.0, (0.97, 0.97, 0.97))])
OCEAN_CM = LinearSegmentedColormap.from_list("ocean", [(0.0, (0.55, 0.75, 0.95)), (0.15, (0.25, 0.50, 0.85)),
                                                       (1.0, (0.03, 0.08, 0.30))])
INLAND_CM = LinearSegmentedColormap.from_list("inland", [(0.0, (0.55, 0.95, 0.85)), (1.0, (0.0, 0.45, 0.40))])


def height_rgb(h: np.ndarray, ocean: np.ndarray, water: np.ndarray | None = None) -> np.ndarray:
    land = h >= DSC.SEA
    out = np.zeros(h.shape + (3,))
    lv = np.clip((h - DSC.SEA) / 200.0, 0, 1)
    out[land] = LAND_CM(lv[land])[:, :3]
    d = np.clip((DSC.SEA - h) / 160.0, 0, 1) ** 0.6
    oc = ~land & ocean
    inl = ~land & ~ocean
    out[oc] = OCEAN_CM(d[oc])[:, :3]
    out[inl] = INLAND_CM(np.clip((DSC.SEA - h[inl]) / 60.0, 0, 1))[:, :3]
    if water is not None:                                   # rivers / pools standing above sea level: bright blue
        out[land & (water > h)] = (0.05, 0.35, 1.0)
    return out


def biome_rgb(b: np.ndarray) -> np.ndarray:
    u, inv = np.unique(b.astype(str), return_inverse=True)
    lut = np.array([BIOME_RGB.get(x, (255, 0, 255)) for x in u], np.float64) / 255.0
    return lut[inv].reshape(b.shape + (3,))


def _panel(ax, rgb, d, title):
    n0, n1 = rgb.shape[:2]
    x0, z0, s = d["x0"], d["z0"], d["step"]
    k = 1000.0 if s * n0 >= 8000 else 1.0
    ax.imshow(np.transpose(rgb, (1, 0, 2)), origin="lower", interpolation="nearest",
              extent=[x0 / k, (x0 + n0 * s) / k, z0 / k, (z0 + n1 * s) / k])
    ax.set_title(title, fontsize=7)
    ax.tick_params(labelsize=6)
    ax.set_xlabel("x (k blocks)" if k > 1 else "x (blocks)", fontsize=6)


def render_window(out: Path, name: str, srcs: list[str], seeds: list[int]) -> Path | None:
    hsrcs = [s for s in srcs if s != "layout" or name not in ("world",)]
    if name == "world":
        hsrcs = ["exp2"] + [s for s in srcs if s not in ("exp2", "layout")]
    bsrcs = [] if name == "world" else [s for s in srcs if s != "layout"]
    cols = len(hsrcs) + len(bsrcs)
    fig, axes = plt.subplots(len(seeds), cols, figsize=(2.9 * cols, 3.0 * len(seeds)), squeeze=False)
    any_panel = False
    wx0, wstep, _, _ = CS.WINDOWS["world"]
    for r, seed in enumerate(seeds):
        for c, src in enumerate(hsrcs + bsrcs):
            ax = axes[r][c]
            d = CS.load_window(src, name, seed)
            biome_col = c >= len(hsrcs)
            if d is None or (biome_col and d["biome"] is None):
                ax.axis("off")
                ax.set_title(f"{CS.SOURCES.get(src, src)}: not sampled", fontsize=7)
                continue
            any_panel = True
            wsrc = "exp2" if src in ("exp2", "layout") else src
            wo = DSC.world_ocean(CS.world_plane(wsrc, seed), wstep)
            ocean = wo if name == "world" else DSC.ocean_for_window(d["height"], d["step"], wo, wx0, wx0, wstep,
                                                                     d["x0"], d["z0"])
            land = DSC.land_mask(d["height"], d["step"])
            sea = ~land
            inl = (sea & ~ocean).sum() / max(sea.sum(), 1)
            lbl = d["label"] + (" (LAYOUT)" if src == "layout" or (src == "exp2" and name == "world") else "")
            ctr = f" c=({(d['x0'] + d['step'] * d['height'].shape[0] // 2) / 1000:.0f}k," \
                  f"{(d['z0'] + d['step'] * d['height'].shape[1] // 2) / 1000:.0f}k)" if name == "interior" else ""
            if biome_col:
                t = f"{lbl} biome\ns{seed} {name}{ctr}\nOCEAN-biome {np.isin(d['biome'], ['OCEAN']).mean():.0%}"
                _panel(ax, biome_rgb(d["biome"]), d, t)
            else:
                t = f"{lbl}\ns{seed} {name}{ctr}\nland {land.mean():.0%}, inland {inl:.0%} of water"
                _panel(ax, height_rgb(d["height"], ocean, d.get("water")), d, t)
    if not any_panel:
        plt.close(fig)
        return None
    fig.suptitle(f"{name}: land green-white, OPEN OCEAN blue (depth), INLAND water teal (not linked to the generator's "
                 f"world ocean), rivers / pools above sea bright blue", fontsize=9)
    fig.tight_layout()
    out.mkdir(parents=True, exist_ok=True)
    f = out / f"{name}.png"
    fig.savefig(f, dpi=90)
    plt.close(fig)
    return f


def render_all(out: Path, srcs: list[str], seeds: list[int]) -> None:
    for name in CS.WINDOWS:
        f = render_window(out, name, srcs, seeds)
        print("map", f, flush=True)
