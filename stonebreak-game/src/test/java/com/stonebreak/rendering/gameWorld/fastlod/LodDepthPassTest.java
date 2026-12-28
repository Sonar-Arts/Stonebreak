package com.stonebreak.rendering.gameWorld.fastlod;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The depth pass draws terrain with the shaded pass's vertex shader and must place every vertex alike. An input it
 * is not given stays zero: without the sway time, seaweed, kelp and wheat were cut up by their own depth.
 */
class LodDepthPassTest {

    /** Read by world.vert for items and UI only, never for terrain. */
    private static final Set<String> NOT_FOR_TERRAIN = Set.of("u_atlasUVOffset", "u_atlasUVScale", "u_isUIElement");

    @Test
    void theDepthPassKnowsEveryInputOfTheVertexShader() throws IOException {
        Set<String> missing = new TreeSet<>();
        try (InputStream in = LodDepthPass.class.getResourceAsStream("/shaders/world/world.vert")) {
            assertNotNull(in);
            Matcher m = Pattern.compile("(?m)^uniform\\s+\\w+\\s+(\\w+)\\s*;")
                    .matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            while (m.find()) {
                missing.add(m.group(1));
            }
        }
        assertTrue(missing.contains("u_swayTime"), "read from the shader: " + missing);
        missing.removeAll(NOT_FOR_TERRAIN);
        missing.removeAll(LodDepthPass.UNIFORMS);
        assertEquals(Set.of(), missing, "world.vert inputs the depth pass does not set");
    }
}
