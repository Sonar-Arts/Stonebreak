"""distill_scales (SC1, 2026-12-02): window metrics on synthetic planes."""
import numpy as np

from terrain_slm.eval import distill_scales as DSC


def _plane():
    h = np.full((200, 200), 80, np.int32)
    h[:, :40] = 20                       # ocean along one edge (touches the window edge)
    h[100:130, 100:130] = 50             # enclosed lake 30 x 30
    return h


def test_window_water_classes():
    h = _plane()
    m = DSC.window_metrics(h, 1.0)
    sea = 200 * 40 + 30 * 30
    assert abs(m["land"] - (1 - sea / 40000)) < 1e-9
    assert abs(m["enclosed_share"] - 900 / sea) < 1e-9
    # without a world ocean mask, edge-connected water is the ocean
    assert abs(m["inland_share"] - 900 / sea) < 1e-9
    assert abs(m["inland_of_continent"] - 900 / (40000 - 8000)) < 1e-9
    assert m["largest_land"] == 1.0
    assert m["coast_per_1e6"] > 0


def test_world_ocean_and_window_ocean():
    h = _plane()
    wo = DSC.world_ocean(h, 1.0)
    assert wo[:, :40].all() and not wo[110, 110]
    # a window inside the plane: the edge water reaches the world ocean, the lake does not
    win = h[50:150, 20:140]
    oc = DSC.ocean_for_window(win, 1.0, wo, 0, 0, 1.0, 50, 20)
    assert oc[0, 0] and not oc[60, 90]


def test_rivers_and_ranges():
    h = np.full((300, 300), 90, np.int32)
    h[:, :20] = 30                                  # sea
    water = np.where(h < 64, 64, -1)
    flow = np.full(h.shape, -1, np.int32)
    flow[150:153, 20:300] = 0                       # a 3-wide river into the sea
    h[150:153, 20:300] = 85
    water[150:153, 20:300] = 88
    m = DSC.river_metrics(h, water, flow, 1.0, None)
    assert m["river_end"][0] > 0.99                 # reaches the sea
    assert 2.5 <= m["river_width"][1] <= 3.5
    assert m["river_sinuosity"] < 1.2
    h2 = np.full((200, 200), 90, np.int32)
    h2[50:150, 90:110] = 200                        # one massif 20 wide
    r = DSC.range_metrics(h2, 1.0)
    assert 10 <= r["massif_width"][1] <= 22 and r["high_largest"] == 1.0


def test_distance_zero_on_self():
    m = DSC.window_metrics(_plane(), 1.0)
    assert DSC.distance(m, m)["total"] == 0.0
