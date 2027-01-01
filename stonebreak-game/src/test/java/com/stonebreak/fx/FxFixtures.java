package com.stonebreak.fx;

import com.openmason.engine.format.fx.FxData;
import com.openmason.engine.format.fx.FxDef;
import com.openmason.engine.format.fx.FxParamValue;
import com.openmason.engine.rendering.particles.FxHost;
import com.openmason.engine.rendering.particles.FxSystem;
import com.stonebreak.fx.sbfx.Sbfx;
import com.stonebreak.fx.sbfx.ShippedFx;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Shared FX test fixtures: shipped FX plus a "probe" whose one particle sits where it was played. */
public final class FxFixtures {

    /** One motionless particle per play, living 10 s: where it sits is where the FX was played. */
    private static final String PROBE = """
            {"format": "openmason.fx", "version": 2, "id": "test:probe", "system": {
              "effects": [{"name": "probe-dot", "rate": 0, "lifetime": 10, "speed": 0, "spread": 0}],
              "emitters": [{"name": "dot", "effect": "probe-dot", "burst": 1, "duration": 0}],
              "parameters": [{"name": "tint", "type": "color"}, {"name": "intensity", "type": "float", "default": 1},
                             {"name": "amount", "type": "float", "default": 1}, {"name": "density", "type": "float", "default": 1}],
              "bindings": [{"parameter": "tint", "target": "tint"}]}}""";

    /** An endless FX for ambient bindings; %s: more parameters, %s: more bindings. */
    private static final String GLOW = """
            {"format": "openmason.fx", "version": 2, "id": "%s", "system": {
              "effects": [{"name": "glow-specks", "rate": 20, "lifetime": 0.5, "speed": 0, "spread": 0}],
              "emitters": [{"name": "specks", "effect": "glow-specks"}],
              "parameters": [{"name": "density", "type": "float", "default": 1}%s],
              "bindings": [{"parameter": "density", "target": "rate"}%s]}}""";

    private FxFixtures() {
    }

    /** The first shipped FX plus {@code test:probe}, {@code test:glow} and {@code test:pulse-glow}. */
    public static FxLibrary library() {
        ShippedFx.LoadResult shipped = ShippedFx.load(Stream.of("Block_Debris", "Leaf_Litter", "Torch_Flame", "Furnace_Smoke", "Water_Splash",
                "Footstep_Dust").map(name -> "/sbfx/SB_" + name + Sbfx.FILE_EXTENSION).toList());
        if (!shipped.failures().isEmpty()) throw new IllegalStateException(shipped.failures().toString());
        List<FxSystem> all = new ArrayList<>(shipped.systems());
        all.add(shipped(PROBE));
        all.add(shipped(GLOW.formatted("test:glow", "", "")));
        // Breathes with its source's animation: pulse -> size.
        all.add(shipped(GLOW.formatted("test:pulse-glow", ", {\"name\": \"pulse\", \"type\": \"float\", \"default\": 0.5}",
                ", {\"parameter\": \"pulse\", \"target\": \"size\", \"scale\": 0.5, \"bias\": 0.75}")));
        return new FxLibrary(all);
    }

    /** An FX written as text, as if the game shipped it: through an {@code .sbfx}. */
    private static FxSystem shipped(String json) {
        try {
            byte[] file = FxSystem.read(json.getBytes(StandardCharsets.UTF_8)).write(Sbfx.container());
            return Sbfx.read(new ByteArrayInputStream(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static FxRuntime runtime() {
        return new FxRuntime(library(), 8192, FxHost.NONE);
    }

    public static FxDef def(String event, String fx) {
        return FxDef.of(event, fx);
    }

    public static FxDef def(String event, String fx, float ox, float oy, float oz,
                            Map<String, FxParamValue> params, boolean tint) {
        return new FxDef(event, fx, ox, oy, oz, params, tint);
    }

    public static FxData data(FxDef... defs) {
        return new FxData(List.of(defs));
    }

    /** Steps {@code runtime} a few small frames. */
    public static void step(FxRuntime runtime, int frames) {
        for (int i = 0; i < frames; i++) {
            runtime.update(1f / 60f, 0, 64, 0, 0, 0, 0);
        }
    }
}
