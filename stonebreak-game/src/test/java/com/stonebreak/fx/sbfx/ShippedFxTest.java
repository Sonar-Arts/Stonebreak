package com.stonebreak.fx.sbfx;

import com.openmason.engine.format.fx.FxData;
import com.openmason.engine.format.fx.FxDef;
import com.stonebreak.format.sbe.SBEFormat;
import com.stonebreak.format.sbo.SBOFormat;
import com.openmason.engine.format.fx.FxParamValue;
import com.openmason.engine.rendering.particles.FxParameter;
import com.openmason.engine.rendering.particles.FxSystem;
import com.openmason.engine.rendering.particles.FxWorld;
import com.openmason.engine.rendering.particles.ParticleSystem;
import com.stonebreak.fx.FxLibrary;
import com.stonebreak.fx.FxParams;
import com.stonebreak.fx.FxRuntime;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shipped FX and the assets that bind them (Stonebreak#435/#437): every {@code sbfx/*.sbfx} loads the way the
 * game loads it at start-up and compiles in the engine runtime; every {@code fx[]} binding in a shipped SBO/SBE
 * names a shipped FX and only parameters that FX declares — a typo in asset data fails here, not silently in game.
 */
class ShippedFxTest {

    private static final Path RESOURCES = Path.of("src/main/resources");
    private static FxLibrary library;

    @BeforeAll
    static void load() {
        ShippedFx.LoadResult result = ShippedFx.load(ShippedFx.discover());
        assertEquals(List.of(), result.failures(), "every shipped .sbfx loads");
        library = new FxLibrary(result.systems());
    }

    @Test
    void theFirstContentShips() {
        for (String id : List.of("stonebreak:block_debris", "stonebreak:leaf_litter", "stonebreak:torch_flame",
                "stonebreak:furnace_smoke", "stonebreak:water_splash", "stonebreak:footstep_dust")) {
            assertNotNull(library.find(id), id + " is shipped");
        }
        assertNotNull(library.find("block_debris"), "bare system ids resolve too");
    }

    @Test
    void theEffectsThatReplacedRenderingEffectsShip() {
        // Stonebreak#441: the fire bolt trail/impact, the decoy smoke and the swimmer's ripples.
        for (String id : List.of("stonebreak:fire_trail", "stonebreak:fire_burst", "stonebreak:illusion_smoke",
                "stonebreak:water_ripple")) {
            assertNotNull(library.find(id), id + " is shipped");
        }
    }

    @Test
    void thePlacedTorchsFlameBreathesWithItsEmber() {
        FxSystem fire = library.find("stonebreak:torch_fire");
        assertNotNull(fire, "stonebreak:torch_fire is shipped");
        FxParameter pulse = FxParams.find(fire, FxRuntime.PARAM_PULSE);
        assertNotNull(pulse, "declares the pulse the game feeds from the flicker clip");
        assertEquals(FxParameter.Type.FLOAT, pulse.type());
        assertTrue(fire.text().contains("\"parameter\" : \"" + FxRuntime.PARAM_PULSE + "\""),
                "the pulse drives something");
        assertTrue(fire.endless(), "ambient FX run until their torch leaves the selection");
    }

    /** Changed in place it is another system with the same ids: what hot reload hands on. (Its pictures and particles: ctest fx_documents.) */
    @Test
    void anFxGoesThroughItsOwnFileFormat() throws IOException {
        FxSystem leaves = library.find("stonebreak:leaf_litter");
        FxSystem back = Sbfx.read(new ByteArrayInputStream(leaves.write(Sbfx.container())));
        assertEquals("stonebreak:leaf_litter", back.objectId());
        assertEquals("leaf_litter", back.id());
        assertEquals("Sonar Arts", back.author());
        assertEquals(leaves.text(), back.text());
        IOException e = assertThrows(IOException.class, () -> Sbfx.read(new ByteArrayInputStream(leaves.write(null))));
        assertTrue(e.getMessage().contains("'format' must be"), e.getMessage());
    }

    @Test
    void everyShippedFxCompilesInTheRuntime() {
        try (FxWorld world = new FxWorld(new ParticleSystem(256))) {
            for (FxSystem fx : library.systems()) {
                world.register(fx);
            }
        }
    }

    @Test
    void everyBindingNamesAShippedFxAndItsParameters() throws IOException {
        List<String> problems = new ArrayList<>();
        int bindings = 0;
        for (Map.Entry<Path, FxData> asset : boundAssets().entrySet()) {
            for (FxDef def : asset.getValue().fx()) {
                bindings++;
                String where = RESOURCES.relativize(asset.getKey()) + " " + def.event() + "->" + def.fx();
                FxSystem system = library.find(def.fx());
                if (system == null) {
                    problems.add(where + ": no shipped FX has that id");
                    continue;
                }
                for (Map.Entry<String, FxParamValue> p : def.params().entrySet()) {
                    FxParameter declared = FxParams.find(system, p.getKey());
                    if (declared == null || components(declared.type()) != p.getValue().size()) {
                        problems.add(where + ": parameter '" + p.getKey() + "' is not a "
                                + p.getValue().size() + "-component parameter of the FX");
                    }
                }
                if (def.tintFromTexture()) {
                    FxParameter tint = FxParams.find(system, FxRuntime.PARAM_TINT);
                    if (tint == null || tint.type() != FxParameter.Type.COLOR) {
                        problems.add(where + ": tintFromTexture but the FX has no 'tint' colour parameter");
                    }
                }
                if (def.event().equals(FxData.EVENT_AMBIENT) && !system.endless()) {
                    problems.add(where + ": an ambient binding needs an endless FX (it would stop on its own)");
                }
            }
        }
        assertEquals(List.of(), problems);
        assertTrue(bindings >= 28, "first-content bindings are present (found " + bindings + ")");
    }

    @Test
    void firstContentBindingsAreWhereTheGameLooksForThem() throws IOException {
        Map<Path, FxData> bound = boundAssets();
        assertFalse(events(bound, "sbo/blocks/SB_Stone.sbo").isEmpty());
        assertTrue(events(bound, "sbo/blocks/SB_Stone.sbo").containsAll(List.of("break", "hit")));
        assertTrue(events(bound, "sbo/blocks/SB_Dirt.sbo").contains("step"));
        assertTrue(events(bound, "sbo/blocks/SB_Torch_Placed.sbo").contains("ambient"));
        assertTrue(events(bound, "sbo/blocks/SB_Furnace.sbo").contains("ambient"));
        assertTrue(events(bound, "sbe/Mobs/SB_Player.sbe").containsAll(List.of("splash", "ripple")));
    }

    private static List<String> events(Map<Path, FxData> bound, String asset) {
        FxData data = bound.get(RESOURCES.resolve(asset));
        return data == null ? List.of() : data.fx().stream().map(FxDef::event).toList();
    }

    private static int components(FxParameter.Type type) {
        return switch (type) {
            case FLOAT -> 1;
            case VECTOR -> 3;
            case COLOR -> 4;
        };
    }

    /** Every shipped SBO/SBE (source tree, not target/classes) with an fx[] section. */
    static Map<Path, FxData> boundAssets() throws IOException {
        Map<Path, FxData> out = new java.util.TreeMap<>();
        for (String folder : List.of("sbo", "sbe")) {
            try (Stream<Path> files = Files.walk(RESOURCES.resolve(folder))) {
                for (Path file : files.filter(p -> p.toString().endsWith(".sbo") || p.toString().endsWith(".sbe"))
                        .toList()) {
                    boolean sbo = folder.equals("sbo");
                    FxData data = (sbo ? SBOFormat.format() : SBEFormat.format()).read(Files.readAllBytes(file), file.toString(), !sbo).fx();
                    if (data != null) out.put(file, data);
                }
            }
        }
        return out;
    }
}
