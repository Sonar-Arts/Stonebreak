package com.stonebreak.rendering.gameWorld.clouds;

import com.openmason.engine.rendering.shaders.ShaderResourceLoader;
import com.openmason.engine.rendering.volume.ColumnCache;
import com.openmason.engine.rendering.volume.VolumeSources;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The clouds as a module of the engine's volumetrics pass ({@code clouds_module.glsl}, {@code clouds_entry.glsl};
 * Open Mason #112): the text the game hands the pass is complete, fills the module contract of
 * {@code /shaders/volume/volume_common.glsl}, and every program the pass links from it (three march variants,
 * the light bake, the temporal and composite stages) compiles. The splice is the native side's rule: a marker's
 * whole line is replaced. Compilation needs glslangValidator on the PATH and is skipped without it; a context
 * compiles the same text when the game starts.
 */
class CloudModuleTest {

    /** As CloudRenderer builds the pass. */
    private static final List<String> VARIANTS = List.of("#define NO_INVERSION", "", "#define DECK_FLIP");

    @SuppressWarnings("Convert2MethodRef")
    private static String load(String path) {
        return ShaderResourceLoader.load(path, p -> CloudRenderer.class.getResourceAsStream(p));
    }

    private static String splice(String stage, String marker, String text) {
        int at = stage.indexOf(marker);
        assertTrue(at >= 0, "the stage has a line '" + marker + "'");
        int line = stage.lastIndexOf('\n', at) + 1;
        int end = stage.indexOf('\n', at);
        end = end < 0 ? stage.length() : end + 1;
        return stage.substring(0, line) + text + (text.isEmpty() || text.endsWith("\n") ? "" : "\n") + stage.substring(end);
    }

    private static String march(String defines) {
        String stage = splice(VolumeSources.stage(VolumeSources.MARCH), "// @volume-defines", defines);
        return splice(stage, "// @volume-module", load("/shaders/clouds/clouds_module.glsl"));
    }

    @Test
    void theModuleFillsThePassesContract() {
        String module = load("/shaders/clouds/clouds_module.glsl");
        assertFalse(module.contains("#include"), "includes are resolved before the text goes native");
        for (String required : List.of(
                "struct VolSite {", "struct VolHostRay {", "float volEntry(float y, float dirY)",
                "VolSite volSite(vec3 p)",
                "VolSample volSample(inout VolSite v, vec3 p, float footprint, int quality, out bool covered)",
                "float volLightEntry(vec3 p, vec3 dir, int light)", "VolHostRay volRayBegin(VolRay ray)",
                "vec3 volShade(VolRay ray, VolHostRay host, VolSite v, VolSample vs, vec3 p, float t, vec3 depth, int quality)",
                "void volBefore(VolRay ray, VolHostRay host, inout VolGathered g)",
                "void volAfter(VolRay ray, VolHostRay host, inout VolGathered g)",
                "void volFinish(VolRay ray, VolHostRay host, inout VolGathered g)")) {
            assertTrue(module.contains(required), required);
        }
        // The shading half (and the fogs' samplers) stays out of the light bake.
        int shading = module.indexOf("#ifndef VOL_LIGHT_BAKE");
        assertTrue(shading > module.indexOf("float volLightEntry("), "the density half comes first");
        assertTrue(module.indexOf("uniform sampler2D u_keyLightLut") > shading
                && module.indexOf("VolHostRay volRayBegin") > shading);
        // One definition of the layers: the module takes them through the entry file.
        String entry = load("/shaders/clouds/clouds_entry.glsl");
        assertTrue(entry.contains("float cloudLayerEntry(float y, float dirY)"));
        assertEquals(module.indexOf("float cloudLayerEntry("), module.lastIndexOf("float cloudLayerEntry("));
        // The module never reads the stage's own inputs behind its back: the ray is handed to it.
        for (String gone : List.of("u_camPos", "u_invViewProj", "u_sceneDepth", "u_frame", "sunOpticalDepth(")) {
            assertFalse(module.contains(gone), gone + " belonged to the march this module replaced");
        }
    }

    @Test
    void everyProgramThePassLinksCompiles() throws IOException, InterruptedException {
        assumeTrue(validatorAvailable(), "glslangValidator not on the PATH");
        for (String defines : VARIANTS) {
            assertEquals("", validate(march(defines)), "march variant '" + defines + "'");
        }
        String bake = splice(VolumeSources.stage(VolumeSources.LIGHT_BAKE), "// @volume-defines", "");
        assertEquals("", validate(splice(bake, "// @volume-module", load("/shaders/clouds/clouds_module.glsl"))),
                "light bake");
        String entry = load("/shaders/clouds/clouds_entry.glsl");
        assertEquals("", validate(splice(VolumeSources.stage(VolumeSources.TEMPORAL), "// @volume-entry", entry)),
                "temporal");
        assertEquals("", validate(splice(VolumeSources.stage(VolumeSources.COMPOSITE), "// @volume-entry", entry)),
                "composite");
    }

    @Test
    void theColumnCachesModulesCompile() throws IOException, InterruptedException {
        assumeTrue(validatorAvailable(), "glslangValidator not on the PATH");
        for (String module : List.of("cloud_site_columns", "cloud_anvil_columns", "cloud_shadow_columns")) {
            String text = load("/shaders/clouds/" + module + ".glsl");
            assertEquals("", validate(splice(VolumeSources.stage(ColumnCache.STAGE), "// @volume-module", text)), module);
        }
    }

    private static boolean validatorAvailable() {
        try {
            Process p = new ProcessBuilder("glslangValidator", "--version").redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** "" when {@code source} compiles as a fragment stage, else the validator's output. */
    private static String validate(String source) throws IOException, InterruptedException {
        Path file = Files.createTempFile("stonebreak-clouds-", ".frag");
        try {
            Files.writeString(file, source, StandardCharsets.UTF_8);
            Process p = new ProcessBuilder("glslangValidator", file.toString()).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor(60, TimeUnit.SECONDS);
            return p.exitValue() == 0 ? "" : out;
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
