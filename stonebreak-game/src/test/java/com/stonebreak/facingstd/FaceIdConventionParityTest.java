package com.stonebreak.facingstd;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.rendering.sbo.SBOBlockRegistry;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Parity of the cube face-id renumbering (OMO 1.10, 2026-12-04: face 0 is the -Z front, face 1 the +Z back; before
 * it 0 was +Z). Every shipped block's face ids were relabelled 0 <-> 1 on disk as the engine's convention changed, so
 * nothing may draw differently: for every SBO block and each of its states, every triangle the stamp path draws
 * (position + the material the game resolves for it, flush faces by side through the convention, interior faces by
 * their own id) and the material each world side shows (icons, drops, the cube path) must equal the capture frozen
 * on the old convention with the old assets ({@code facing-std/face-ids-frozen.json}, SHA-256 per case).
 *
 * <p>Re-freeze ONLY on the old convention: {@code -Dstonebreak.faceids.freeze=true} writes the capture into the
 * source tree.
 */
class FaceIdConventionParityTest {

    private static final String RESOURCE = "/facing-std/face-ids-frozen.json";

    /**
     * Blocks whose art was changed or added AFTER the renumbering: the capture proves the relabelling drew nothing
     * differently, and these have no old-convention picture to compare with (their new look is intended). Each
     * entry names why; a block listed here that no longer differs from (or is missing in) the capture fails the
     * test, so the list never outlives its reason.
     */
    private static final Map<String, String> AUTHORED_AFTER = Map.of(
            "CHEST", "remodelled lid (4ead5ec7c) + its two top faces' UVs rebaked into their mapping region",
            "BED", "new block (788c175e9)",
            "VULTURE_NEST", "new block (the Dire Vulture's nest, 2026-12-21)",
            "OAK_SAPLING", "new block (2026-12-26)",
            "ELM_SAPLING", "new block (2026-12-26)",
            "PINE_SAPLING", "new block (2026-12-26)",
            "SEAWEED", "new block (2026-12-26)",
            "KELP", "new block (2026-12-26)",
            "TILLED_DIRT", "new block (2026-12-27)",
            "WHEAT_CROP", "new block (2026-12-27)");

    @Test
    void everyBlockDrawsEveryStateExactlyAsBeforeTheRenumbering() throws Exception {
        Map<String, String> raw = new TreeMap<>();
        Map<String, String> now = capture(raw);
        if (Boolean.getBoolean("stonebreak.faceids.freeze")) {
            Path out = Path.of("src/test/resources" + RESOURCE);
            Files.createDirectories(out.getParent());
            new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValue(out.toFile(), now);
            System.out.println("[face-ids] froze " + now.size() + " cases to " + out.toAbsolutePath());
            return;
        }
        Map<String, String> frozen;
        try (InputStream in = getClass().getResourceAsStream(RESOURCE)) {
            assertNotNull(in, "frozen capture missing");
            @SuppressWarnings("unchecked")
            Map<String, String> read = new ObjectMapper().readValue(in, TreeMap.class);
            frozen = read;
        }
        assertTrue(frozen.size() > 100, "cases frozen: " + frozen.size());
        List<String> problems = new ArrayList<>();
        java.util.Set<String> excused = new java.util.TreeSet<>();
        for (Map.Entry<String, String> e : frozen.entrySet()) {
            String have = now.get(e.getKey());
            if (e.getValue().equals(have) || samePictureNorthSouth(e.getKey(), e.getValue(), raw)) continue;
            if (have != null && AUTHORED_AFTER.containsKey(block(e.getKey()))) {
                excused.add(block(e.getKey()));
                continue;
            }
            problems.add(e.getKey() + (have == null ? " (missing)" : ""));
        }
        for (String k : now.keySet()) {
            if (frozen.containsKey(k)) continue;
            if (BlockType.valueOf(block(k)).isPartialBlock()) continue; // new blocks (the slabs and walls, 2026-12-25)
            if (AUTHORED_AFTER.containsKey(block(k))) excused.add(block(k));
            else problems.add(k + " (new)");
        }
        for (String b : AUTHORED_AFTER.keySet()) {
            if (!excused.contains(b)) problems.add(b + " is listed as authored after the renumbering but matches the capture");
        }
        assertTrue(problems.isEmpty(), problems.size() + " of " + frozen.size() + " cases differ: "
                + problems.subList(0, Math.min(20, problems.size())));
    }

    private static String block(String key) {
        return key.substring(0, key.indexOf('/'));
    }

    /**
     * A model whose faces 0 and 1 show the same picture under two material ids was not relabelled (its parts could
     * not swap faces 0 and 1 - cross-plane plants); its north and south sides now name the other id. The game draws
     * the picture, not the id ({@code BlockTextureArray} interns identical tiles into one layer), so the case holds
     * iff swapping north and south gives the frozen capture AND those two materials' pictures are byte-identical.
     */
    private static boolean samePictureNorthSouth(String key, String frozenHash, Map<String, String> raw) throws Exception {
        String sides = raw.get(key);
        if (sides == null || !key.endsWith("/sides")) return false;
        Map<String, String> side = new TreeMap<>();
        for (String kv : sides.split(" ")) side.put(kv.substring(0, kv.indexOf('=')), kv.substring(kv.indexOf('=') + 1));
        String swapped = sides.replace("north=" + side.get("north"), "north=#").replace("south=" + side.get("south"),
                "south=" + side.get("north")).replace("north=#", "north=" + side.get("south"));
        if (!sha(swapped).equals(frozenHash)) return false;
        BlockType type = BlockType.valueOf(key.substring(0, key.indexOf('/')));
        SBOParseResult sbo = BlockRegistry.getInstance().getById(type.getId()).orElseThrow().sboData();
        byte[] a = picture(sbo, Integer.parseInt(side.get("north")));
        byte[] b = picture(sbo, Integer.parseInt(side.get("south")));
        return a != null && java.util.Arrays.equals(a, b);
    }

    private static byte[] picture(SBOParseResult sbo, int materialId) {
        for (var m : sbo.materials()) if (m.materialId() == materialId) return m.texturePng();
        return null;
    }

    private static Map<String, String> capture(Map<String, String> raw) throws Exception {
        SBOBlockRegistry registry = new SBOBlockRegistry();
        registry.scanAndLoad();
        BlockRegistry.getInstance().loadFrom(registry);
        Map<String, String> out = new TreeMap<>();
        for (BlockType type : BlockType.values()) {
            SBOParseResult sbo = BlockRegistry.getInstance().getById(type.getId())
                    .map(e -> e.sboData()).orElse(null);
            if (sbo == null || sbo.meshData() == null) continue;
            for (Map.Entry<String, List<String>> e : FacingStdProbe.drawn(type, sbo, 0).entrySet()) {
                out.put(type.name() + "/" + e.getKey() + "/drawn", sha(String.join("\n", e.getValue())));
            }
            for (Map.Entry<String, String> e : FacingStdProbe.sideMaterials(type, sbo).entrySet()) {
                out.put(type.name() + "/" + e.getKey() + "/sides", sha(e.getValue()));
                raw.put(type.name() + "/" + e.getKey() + "/sides", e.getValue());
            }
        }
        return out;
    }

    private static String sha(String s) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    }
}
