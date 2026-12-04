package com.stonebreak.facingstd;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openmason.engine.model.ModelFacing;
import com.stonebreak.blocks.BlockType;
import com.openmason.engine.model.Facing;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Parity of the model-facing standard (2026-12-04: every model's front is -Z, no per-model corrections) against the
 * game from before it. Re-authored assets under the new rules - one yaw rule for every mob ({@link ModelFacing}),
 * {@link Facing} counting turns from the -Z front, a torch facing away from its wall - must stand, pose, collide and
 * draw in the world exactly as before.
 * <ul>
 *   <li>Mobs and torches: against {@code facing-std/frozen.json}, captured by {@link FacingStdProbe} on the old code
 *       and assets (world-space posed vertices).</li>
 *   <li>Spiked wall, stalagmites, furnace: the frozen OLD asset files ({@code facing-std/old/}) under the old turn
 *       numbering, against the shipped assets through the game's own paths - full triangle lists, boxes, materials
 *       per side.</li>
 * </ul>
 */
class FacingStdParityTest {

    private static final float EPS = 2e-3f;
    private static JsonNode frozen;

    @BeforeAll
    static void load() throws Exception {
        try (InputStream in = FacingStdParityTest.class.getResourceAsStream("/facing-std/frozen.json")) {
            assertNotNull(in, "frozen capture missing");
            frozen = new ObjectMapper().readTree(in);
        }
        SbeEntityRegistry.scanAndLoad();
    }

    @Test
    void mobsAndTorchesStandAndPoseAsBefore() throws Exception {
        Map<String, Object> root = new TreeMap<>();
        for (EntityType t : new EntityType[]{EntityType.CHICKEN, EntityType.GOOSE}) {
            root.putAll(FacingStdProbe.mobs(t, ModelFacing::yawToward));
        }
        root.putAll(FacingStdProbe.torch());
        JsonNode got = new ObjectMapper().valueToTree(root);
        List<String> problems = new ArrayList<>();
        int compared = 0;
        for (Iterator<String> it = frozen.fieldNames(); it.hasNext(); ) {
            String key = it.next();
            compared++;
            JsonNode want = frozen.get(key);
            JsonNode have = got.get(torchKeyNow(key));
            if (key.contains("state=Ground")) want = halfTurnAboutTheCell(want);
            if (have == null || !same(want, have)) problems.add(key);
        }
        assertTrue(compared > 90, "cases compared: " + compared);
        assertTrue(problems.isEmpty(), problems.size() + " cases differ from the frozen game: "
                + problems.subList(0, Math.min(12, problems.size())));
    }

    /**
     * The frozen torch keys name the WALL a side torch hung from; a torch's facing is now its front, the way it
     * points away from that wall.
     */
    private static String torchKeyNow(String frozenKey) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(torch/torch:state=Side;facing=)(\\w+)$")
                .matcher(frozenKey);
        return m.matches() ? m.group(1) + Facing.valueOf(m.group(2)).opposite().name() : frozenKey;
    }

    /**
     * A ground torch is now drawn as authored (front -Z, no correction); the old game drew the +Z-authored art
     * unturned. So it is the old capture turned half a turn about the cell's vertical axis (x, z) -> (1 - x, 1 - z);
     * its box and ember are symmetric about that axis and stay.
     */
    private static JsonNode halfTurnAboutTheCell(JsonNode entry) {
        com.fasterxml.jackson.databind.node.ObjectNode out = entry.deepCopy();
        StringBuilder sb = new StringBuilder();
        for (String v : entry.get("vertices").asText().split(" ")) {
            String[] c = v.split(",");
            float x = 1f - Float.parseFloat(c[0]);
            float z = 1f - Float.parseFloat(c[2]);
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(String.format(java.util.Locale.ROOT, "%.4f,%s,%.4f", x, c[1], z));
        }
        out.put("vertices", sb.toString());
        return out;
    }

    @Test
    void theSpikedWallDrawsAndCollidesAsBefore() throws Exception {
        Map<String, FacingStdProbe.Wall> old = FacingStdProbe.oldPalisade();
        Map<String, FacingStdProbe.Wall> now = FacingStdProbe.newPalisade();
        assertEquals(old.keySet(), now.keySet());
        List<String> problems = new ArrayList<>();
        for (String k : old.keySet()) {
            if (!sameTriangles(old.get(k).triangles(), now.get(k).triangles())) problems.add(k + " (mesh)");
            if (!old.get(k).boxes().equals(now.get(k).boxes())) problems.add(k + " (boxes)");
        }
        assertTrue(old.values().stream().allMatch(w -> !w.triangles().isEmpty()), "every case draws something");
        assertTrue(problems.isEmpty(), problems.size() + " wall cases differ: " + problems);
    }

    @Test
    void stalagmitesDrawAsBefore() throws Exception {
        Map<String, List<String>> old = FacingStdProbe.oldStalagmite();
        Map<String, List<String>> now = FacingStdProbe.newStalagmite();
        assertEquals(old.keySet(), now.keySet());
        List<String> problems = new ArrayList<>();
        for (String k : old.keySet()) if (!sameTriangles(old.get(k), now.get(k))) problems.add(k);
        assertTrue(problems.isEmpty(), problems.size() + " stalagmite cases differ: " + problems);
    }

    /**
     * A furnace from before the standard (its mouth authored on +Z, never turned) is the re-authored furnace facing
     * SOUTH: the same material on every side, in every state.
     */
    @Test
    void aSouthFacingFurnaceShowsEverySideAsBefore() throws Exception {
        Map<String, String> old = FacingStdProbe.furnaceSides(FacingStdProbe.oldSbo("SB_Furnace"), 0);
        Map<String, String> now = FacingStdProbe.furnaceSides(FacingStdProbe.newSbo(BlockType.FURNACE),
                Facing.SOUTH.quarterTurns());
        assertTrue(old.size() >= 12, "sides read: " + old);
        assertEquals(old, now);
        assertTrue(old.get("Lit/+Z").contains("Lit"), "the lit mouth was on +Z (south): " + old);
    }

    /**
     * ...and draws as before, as does the bedroll (also given "Faces placer"): every triangle of every state, with
     * the material the game puts on it.
     */
    @Test
    void southFacingBlocksWithAFrontDrawAsBefore() throws Exception {
        for (BlockType type : new BlockType[]{BlockType.FURNACE, BlockType.BEDROLL}) {
            String file = type == BlockType.FURNACE ? "SB_Furnace" : "SB_Bedroll";
            Map<String, List<String>> old = FacingStdProbe.drawn(type, FacingStdProbe.oldSbo(file), 0);
            Map<String, List<String>> now = FacingStdProbe.drawn(type, FacingStdProbe.newSbo(type),
                    Facing.SOUTH.quarterTurns());
            assertEquals(old.keySet(), now.keySet(), file);
            for (String k : old.keySet()) {
                assertTrue(!old.get(k).isEmpty() && sameTriangles(old.get(k), now.get(k)), file + " " + k);
            }
        }
    }

    /**
     * The re-authored files are the old ones turned half a turn and nothing else: every vertex (x, z) negated, and
     * the cube face ids relabelled 0<->1, 2<->3 (triangles and mappings alike) so a face on the cell boundary - which
     * takes its texture by SIDE from the engine's cube face-id convention - keeps showing the material of
     * the side its geometry came from (the spiked wall's side-named states swapped with their sides).
     */
    @Test
    void theTurnedFilesKeepEveryFacesMaterial() throws Exception {
        for (BlockType type : new BlockType[]{BlockType.PALISADE, BlockType.LIMESTONE_STALAGMITE, BlockType.FURNACE,
                BlockType.BEDROLL}) {
            String file = switch (type.name()) {
                case "PALISADE" -> "SB_Palisade";
                case "LIMESTONE_STALAGMITE" -> "SB_Limestone_Stalagmite";
                case "BEDROLL" -> "SB_Bedroll";
                default -> "SB_Furnace";
            };
            com.stonebreak.format.sbo.SBOParseResult old = FacingStdProbe.oldSbo(file);
            com.stonebreak.format.sbo.SBOParseResult now = FacingStdProbe.newSbo(type);
            assertTurned(file + " root", old.meshData(), old.faceMappings(), now.meshData(), now.faceMappings());
            for (Map.Entry<String, com.openmason.engine.format.omo.OMOReader.ReadResult> e : old.stateOmoData().entrySet()) {
                String swapped = type == BlockType.PALISADE ? sideSwapped(e.getKey()) : e.getKey();
                var turned = now.stateOmoData().get(swapped);
                assertNotNull(turned, file + " state " + swapped);
                assertTurned(file + " " + e.getKey(), e.getValue().meshData(), e.getValue().faceMappings(),
                        turned.meshData(), turned.faceMappings());
            }
        }
    }

    private static String sideSwapped(String state) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(.*_)(N|S|E|W|NE|SW|NW|SE)$").matcher(state);
        if (!m.matches()) return state;
        String s = switch (m.group(2)) {
            case "N" -> "S"; case "S" -> "N"; case "E" -> "W"; case "W" -> "E";
            case "NE" -> "SW"; case "SW" -> "NE"; case "NW" -> "SE"; default -> "NW";
        };
        return m.group(1) + s;
    }

    private static void assertTurned(String what, com.openmason.engine.format.mesh.ParsedMeshData a,
                                     List<com.openmason.engine.format.mesh.ParsedFaceMapping> fa,
                                     com.openmason.engine.format.mesh.ParsedMeshData b,
                                     List<com.openmason.engine.format.mesh.ParsedFaceMapping> fb) {
        assertEquals(fa.size(), fb.size(), what + ": face mappings");
        for (int i = 0; i < fa.size(); i++) {
            var x = fa.get(i);
            var y = fb.get(i);
            assertEquals(cubeRelabel(x.faceId()), y.faceId(), what + ": mapping " + i);
            assertEquals(x.materialId(), y.materialId(), what + ": mapping " + i);
        }
        int[] ta = a.triangleToFaceId();
        int[] tb = b.triangleToFaceId();
        assertEquals(ta.length, tb.length, what + ": triangles");
        for (int t = 0; t < ta.length; t++) assertEquals(cubeRelabel(ta[t]), tb[t], what + ": triangle " + t);
        assertEquals(a.vertices().length, b.vertices().length, what + ": vertex count");
        for (int i = 0; i < a.vertices().length; i += 3) {
            assertEquals(-a.vertices()[i], b.vertices()[i], 1e-6f, what + " x" + i / 3);
            assertEquals(a.vertices()[i + 1], b.vertices()[i + 1], 1e-6f, what + " y" + i / 3);
            assertEquals(-a.vertices()[i + 2], b.vertices()[i + 2], 1e-6f, what + " z" + i / 3);
        }
        assertTrue(java.util.Arrays.equals(a.indices(), b.indices()), what + ": indices");
        assertTrue(java.util.Arrays.equals(a.texCoords(), b.texCoords()), what + ": texture coordinates");
    }

    private static int cubeRelabel(int faceId) {
        return switch (faceId) {
            case 0 -> 1; case 1 -> 0; case 2 -> 3; case 3 -> 2;
            default -> faceId;
        };
    }

    // ---- comparison ----------------------------------------------------------------------------------------

    /** Equal structure; numbers (in strings of space/comma/pipe separated values) equal within {@link #EPS}. */
    private static boolean same(JsonNode a, JsonNode b) {
        if (a.isTextual() && b.isTextual()) {
            return sameNumbers(a.asText(), b.asText());
        }
        if (a.isArray() && b.isArray()) {
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) if (!same(a.get(i), b.get(i))) return false;
            return true;
        }
        if (a.isObject() && b.isObject()) {
            if (a.size() != b.size()) return false;
            for (Iterator<String> it = a.fieldNames(); it.hasNext(); ) {
                String k = it.next();
                if (!b.has(k) || !same(a.get(k), b.get(k))) return false;
            }
            return true;
        }
        return a.equals(b);
    }

    private static boolean sameNumbers(String a, String b) {
        if (a.equals(b)) return true;
        String[] x = a.split("[ ,|]+");
        String[] y = b.split("[ ,|]+");
        if (x.length != y.length) return false;
        for (int i = 0; i < x.length; i++) {
            if (x[i].equals(y[i])) continue;
            try {
                if (Math.abs(Float.parseFloat(x[i]) - Float.parseFloat(y[i])) > EPS) return false;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return true;
    }

    /** Triangle lists equal within EPS, whatever order rounding put them in. */
    private static boolean sameTriangles(List<String> a, List<String> b) {
        if (a.size() != b.size()) return false;
        List<String> x = canonical(a);
        List<String> y = canonical(b);
        for (int i = 0; i < x.size(); i++) if (!sameNumbers(x.get(i), y.get(i))) return false;
        return true;
    }

    /** Each triangle started from its smallest corner, snapped to a 1/1024 grid for ORDERING only, then sorted. */
    private static List<String> canonical(List<String> tris) {
        List<String[]> keyed = new ArrayList<>();
        for (String t : tris) {
            String[] corners = t.split(" ");
            String[] snapped = new String[corners.length];
            for (int c = 0; c < corners.length; c++) snapped[c] = snap(corners[c]);
            int min = 0;
            for (int c = 1; c < snapped.length; c++) if (snapped[c].compareTo(snapped[min]) < 0) min = c;
            StringBuilder key = new StringBuilder();
            StringBuilder raw = new StringBuilder();
            for (int c = 0; c < corners.length; c++) {
                key.append(snapped[(min + c) % corners.length]).append(' ');
                raw.append(corners[(min + c) % corners.length]).append(' ');
            }
            keyed.add(new String[]{key.toString(), raw.toString().trim()});
        }
        keyed.sort((p, q) -> p[0].compareTo(q[0]));
        List<String> out = new ArrayList<>();
        for (String[] k : keyed) out.add(k[1]);
        return out;
    }

    private static String snap(String corner) {
        StringBuilder sb = new StringBuilder();
        for (String part : corner.split("[,|]")) {
            if (!part.isEmpty()) sb.append(Math.round(Float.parseFloat(part) * 1024f)).append(',');
        }
        return sb.toString();
    }
}
