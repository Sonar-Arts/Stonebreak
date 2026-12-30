package com.stonebreak.world.voxel;

import com.openmason.engine.voxel.stamp.BlockStamps;
import com.openmason.engine.voxel.stamp.BlockStamps.Binding;
import com.openmason.engine.voxel.stamp.BlockStamps.Look;
import com.stonebreak.rendering.sbo.StampFixtures;
import com.stonebreak.rendering.sbo.SboStamps;
import com.openmason.engine.voxel.world.CubeWorld;
import com.openmason.engine.voxel.world.CubeWorld.ModelQuad;
import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.slabs.HalfCell;
import com.stonebreak.blocks.stairs.StairState;
import com.stonebreak.blocks.stalagmite.Stalagmite;
import com.stonebreak.blocks.stalagmite.StalagmiteState;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Every shipped SBO stamp (default, SBO states, stair facings, stalagmite variants) converts into a host model
 * the native mesher accepts whole: corners inside {@code cv_model_define}'s range
 * ({@link CubeWorld#MODEL_CORNER_MIN}..{@link CubeWorld#MODEL_CORNER_MAX}), nothing clipped, and the real
 * {@code cv_model_define} takes every one of them. The size-3 stalagmites (anchor model y 0..3 / hanging -2..1)
 * used to be clipped at the old [-1, 2] range; they must now keep their tips.
 */
class CubeRenderAssetsStampCoverageTest {

    @Test
    void everyStampBecomesAModelTheEngineAccepts() {
        Map<BlockType, SBOParseResult> stamped = StampFixtures.shipped();
        BlockStamps stamps = SboStamps.of(stamped, StampFixtures.ONE_LAYER);

        List<String> problems = new ArrayList<>();
        List<Binding> bindings = new ArrayList<>();
        List<String> drift = new ArrayList<>();
        Map<String, List<ModelQuad>> models = new LinkedHashMap<>();
        for (Map.Entry<BlockType, SBOParseResult> e : stamped.entrySet()) {
            BlockType type = e.getKey();
            for (String key : variantKeys(type, e.getValue())) {
                int stamp = stamps.find(type.getId(), key);
                if (stamp == BlockStamps.NONE || (key != null && stamp == stamps.find(type.getId(), null))) {
                    continue;
                }
                String what = type + (key == null ? "" : " [" + key + "]");
                List<Look> looks = new ArrayList<>();
                if (type == BlockType.SNOW) {
                    for (int n = 1; n <= 8; n++) looks.add(CubeRenderAssets.snowLook(n));
                } else {
                    looks.add(CubeRenderAssets.look(type, null));
                }
                for (Look look : looks) {
                    List<ModelQuad> quads = stamps.quads(stamp, look);
                    float[] vertices = stamps.geometry(stamp).vertices();
                    String name = what + (type == BlockType.SNOW ? " x" + look.height() : "");
                    if (vertices.length > 0 && quads.isEmpty()) problems.add(name + ": no quads left");
                    models.put(name, quads);
                    bindings.add(new Binding(stamp, models.size(), look, -1, -1, 0));
                    if (type != BlockType.SNOW) checkSameSurface(name, quads, vertices, drift);
                }
            }
        }
        assertTrue(problems.isEmpty(), "models that lost geometry or left the range: " + problems);
        assertEquals(List.of(), drift, "models whose drawn triangles differ from their stamp's triangles");
        assertTrue(models.size() > 20, "too few models checked: " + models.size());
        checkSharedCells(models);
        // The three-cell stalagmites are the models that need the wide range: their tips reach past [-1, 2].
        boolean tallStalagmite = models.entrySet().stream()
            .filter(m -> m.getKey().startsWith(BlockType.LIMESTONE_STALAGMITE.name()))
            .flatMap(m -> m.getValue().stream())
            .anyMatch(q -> { for (float v : q.pos()) if (v > 2f || v < -1f) return true; return false; });
        assertTrue(tallStalagmite, "no stalagmite model reaches past [-1, 2] (size-3 tips missing?)");
        assertEquals(List.of(), spireCullProblems(models), "stalagmite spires culled against their own part cells");

        assumeTrue(com.openmason.engine.voxel.world.CendaVoxelWorld.isAvailable(), "Cenda voxel world unavailable");
        try (CubeWorld world = CubeWorld.create(WorldConfiguration.MIN_Y, WorldConfiguration.MAX_Y,
                BlockType.AIR.getId(), null)) {
            // Neither refused nor clipped to the range a world takes.
            for (BlockStamps.Problem p : stamps.bind(world, bindings)) problems.add(List.copyOf(models.keySet()).get(p.binding()));
        }
        assertEquals(List.of(), problems, "models the world does not take whole");
    }

    /** Two slabs or walls in one cell draw exactly the six whole faces of a block, with the whole texture on each. */
    private static void checkSharedCells(Map<String, List<ModelQuad>> models) {
        int full = 0;
        for (Map.Entry<String, List<ModelQuad>> m : models.entrySet()) {
            boolean shared = m.getKey().contains("[top=") || m.getKey().contains("[other=");
            if (!shared && !m.getKey().contains("[" + HalfCell.UPPER_ONLY)) continue;
            full++;
            float[] covered = new float[7];
            java.util.Set<String> textured = new java.util.HashSet<>();
            for (ModelQuad q : m.getValue()) {
                float[] u = range(q.uv(), 2, 0), v = range(q.uv(), 2, 1);
                covered[q.cullFace()] += (u[1] - u[0]) * (v[1] - v[0]);
                assertTrue(textured.add(q.cullFace() + "@" + (q.cullFace() == 6 ? textured.size() : u[0] + "," + v[0])),
                    m.getKey() + " repeats a part of its texture on face " + q.cullFace());
                float[] y = range(q.pos(), 3, 1);
                if (y[1] > y[0]) { // a side: the texture row matches the height it is drawn at
                    assertEquals(1f - y[1], v[0], 1e-3f, m.getKey());
                    assertEquals(1f - y[0], v[1], 1e-3f, m.getKey());
                }
            }
            float[] expected = shared ? new float[]{1, 1, 1, 1, 1, 1, 0} : new float[]{1, 0, 0, 0, 0, 0, 3};
            org.junit.jupiter.api.Assertions.assertArrayEquals(expected, covered, 1e-3f, m.getKey());
        }
        assertEquals(12 * 12 * 3 + 12, full);
        // Two of one kind look like one block: each face has one unbroken texture, whichever way they share the cell.
        for (BlockType type : BlockType.values()) {
            if (!type.fillsHalf()) continue;
            Map<String, String> seen = null;
            for (HalfCell.Axis axis : HalfCell.Axis.values()) {
                if (type.isSlab() != (axis == HalfCell.Axis.Y)) continue;
                String pair = type + " [" + BlockRenderState.meshVariantKey(new HalfCell(axis, type, type).state()) + "]";
                Map<String, String> map = textureMap(models.get(pair));
                for (int face = 0; face < 6; face++) {
                    String prefix = face + "@";
                    assertEquals(Set.of("0,0", "0,100", "100,0", "100,100"), map.entrySet().stream()
                        .filter(e -> e.getKey().startsWith(prefix)).map(Map.Entry::getValue)
                        .collect(java.util.stream.Collectors.toSet()), pair + " face " + face);
                }
                assertTrue(seen == null || seen.equals(map), pair);
                seen = map;
            }
        }
    }

    /** Where each face's texture coordinates run: (u, v) at the cell corners the quads span, per face. */
    private static Map<String, String> textureMap(List<ModelQuad> quads) {
        Map<String, String> out = new java.util.TreeMap<>();
        for (ModelQuad q : quads) {
            for (int c = 0; c < 4; c++) {
                float x = q.pos()[c * 3], y = q.pos()[c * 3 + 1], z = q.pos()[c * 3 + 2];
                if ((x == 0f || x == 1f) && (y == 0f || y == 1f) && (z == 0f || z == 1f)) {
                    out.put(q.cullFace() + "@" + x + "," + y + "," + z,
                        Math.round(q.uv()[c * 2] * 100) + "," + Math.round(q.uv()[c * 2 + 1] * 100));
                }
            }
        }
        return out;
    }

    private static float[] range(float[] values, int stride, int offset) {
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (int i = offset; i < values.length; i += stride) {
            lo = Math.min(lo, values[i]);
            hi = Math.max(hi, values[i]);
        }
        return new float[]{lo, hi};
    }

    /**
     * A size 2-3 stalagmite's anchor model reaches through its part cells (the same block, read as solid by the
     * native mesher): no quad of it may cull with the face along the spire axis, or the middle tiers vanish and the
     * tip floats (2026-11-22). Every size-2/3 variant must actually reach out, and size-1 variants keep their culls.
     */
    private static List<String> spireCullProblems(Map<String, List<ModelQuad>> models) {
        List<String> problems = new ArrayList<>();
        int tall = 0;
        for (Map.Entry<String, List<ModelQuad>> m : models.entrySet()) {
            String key = m.getKey();
            if (!key.startsWith(BlockType.LIMESTONE_STALAGMITE.name() + " [stalagmite:")) continue;
            boolean hanging = key.contains("hanging=true");
            boolean big = !key.contains("size=1;");
            int axis = hanging ? BlockStamps.BOTTOM
                : BlockStamps.TOP;
            boolean reaches = false;
            for (ModelQuad q : m.getValue()) {
                for (int c = 0; c < 4; c++) {
                    float y = q.pos()[c * 3 + 1];
                    reaches |= hanging ? y < -1e-3f : y > 1f + 1e-3f;
                }
                if (big && q.cullFace() == axis) {
                    problems.add(key + ": quad culls with face " + axis);
                    break;
                }
            }
            if (big) {
                tall++;
                if (!reaches) problems.add(key + ": does not reach its part cells");
            }
        }
        if (tall == 0) problems.add("no size-2/3 stalagmite variants checked");
        return problems;
    }

    /**
     * The model draws exactly the stamp's triangles: every quad is drawn (0,1,2) (0,2,3) by the native mesher
     * (and the shared stamp-quad element buffer), so pairing two triangles into a quad must keep their shared
     * edge as the 0-2 diagonal and their texture layer. A flipped diagonal folds a non-planar pair (stalagmite
     * facets) the other way: a malformed spire.
     */
    private static void checkSameSurface(String what, List<ModelQuad> quads, float[] vertices, List<String> drift) {
        List<String> source = new ArrayList<>();
        for (int t = 0; t < vertices.length; t += 27) { // three vertices of nine floats: position, normal, uv, layer
            float[] tri = new float[9];
            for (int k = 0; k < 9; k++) tri[k] = vertices[t + k / 3 * 9 + k % 3] + 0.5f;
            String key = triangleKey(tri, Math.max(0, Math.round(vertices[t + 8])));
            if (key != null) source.add(key);
        }
        List<String> drawn = new ArrayList<>();
        for (ModelQuad q : quads) {
            float[] p = q.pos();
            for (int[] t : new int[][]{{0, 1, 2}, {0, 2, 3}}) {
                float[] tri = new float[9];
                for (int c = 0; c < 3; c++) System.arraycopy(p, t[c] * 3, tri, c * 3, 3);
                String key = triangleKey(tri, q.textureLayer());
                if (key != null) drawn.add(key);
            }
        }
        java.util.Collections.sort(source);
        java.util.Collections.sort(drawn);
        if (!source.equals(drawn)) {
            drift.add(what);
        }
    }

    /** A winding-preserving key of one triangle (rotated to start at its smallest vertex); null if degenerate. */
    private static String triangleKey(float[] t, int layer) {
        float ux = t[3] - t[0], uy = t[4] - t[1], uz = t[5] - t[2];
        float vx = t[6] - t[0], vy = t[7] - t[1], vz = t[8] - t[2];
        float cx = uy * vz - uz * vy, cy = uz * vx - ux * vz, cz = ux * vy - uy * vx;
        if (cx * cx + cy * cy + cz * cz < 1e-12f) return null;
        String[] v = new String[3];
        for (int i = 0; i < 3; i++) {
            v[i] = String.format(java.util.Locale.ROOT, "%.4f,%.4f,%.4f",
                t[i * 3] + 0f, t[i * 3 + 1] + 0f, t[i * 3 + 2] + 0f);
        }
        int s = 0;
        for (int i = 1; i < 3; i++) if (v[i].compareTo(v[s]) < 0) s = i;
        return layer + ":" + v[s] + "|" + v[(s + 1) % 3] + "|" + v[(s + 2) % 3];
    }

    /** null = the default stamp, then every state key the game can store for this block. */
    private static Set<String> variantKeys(BlockType type, SBOParseResult sbo) {
        Set<String> keys = new LinkedHashSet<>();
        keys.add(null);
        if (sbo.manifest().states() != null) {
            for (SBOFormat.StateEntry s : sbo.manifest().states()) {
                keys.add(s.name());
            }
        }
        if (type.isStairs()) {
            for (com.openmason.engine.model.Facing f : com.openmason.engine.model.Facing.values()) {
                keys.add(BlockRenderState.meshVariantKey(StairState.climbing(f)));
            }
        }
        if (type.isSlab()) {
            keys.add(HalfCell.slabs(null, type).state());
        }
        for (BlockType other : BlockType.values()) {
            for (HalfCell.Axis axis : HalfCell.Axis.values()) {
                if (type.fillsHalf() && other.fillsHalf() && type.isSlab() == other.isSlab()
                        && type.isSlab() == (axis == HalfCell.Axis.Y)) {
                    keys.add(BlockRenderState.meshVariantKey(new HalfCell(axis, type, other).state()));
                }
            }
        }
        if (type == BlockType.LIMESTONE_STALAGMITE) {
            for (int size = 1; size <= Stalagmite.MAX_SIZE; size++) {
                for (boolean hang : new boolean[]{false, true}) {
                    for (com.openmason.engine.model.Facing f : com.openmason.engine.model.Facing.values()) {
                        keys.add(BlockRenderState.meshVariantKey(new StalagmiteState(size, hang, f).toStateString()));
                    }
                }
            }
            keys.add(Stalagmite.UPPER);
            keys.add(Stalagmite.LOWER);
        }
        return keys;
    }
}
