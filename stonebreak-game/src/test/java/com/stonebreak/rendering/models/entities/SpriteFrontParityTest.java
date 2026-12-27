package com.stonebreak.rendering.models.entities;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.format.omo.OMOReader;
import com.openmason.engine.rendering.sprite.VoxelData;
import com.openmason.engine.rig.SocketSet;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.held.HeldGrip;
import com.stonebreak.items.held.HeldGrips;
import com.stonebreak.items.registry.ItemRegistry;
import com.stonebreak.mobs.entities.combat.MobWeapon;
import com.stonebreak.mobs.sbe.GameSbeAssets;
import com.stonebreak.mobs.sbe.HostSockets;
import com.stonebreak.rendering.player.items.ItemMeshes;
import com.stonebreak.rendering.player.items.voxelization.SpriteVoxelizer;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Parity of the item-sprite front standard (2026-12-04): sprite meshes and voxelized sprites face -Z like every
 * model - each is EXACTLY the old +Z-front layout turned half a turn about +Y ({@link #TURN}) - and the canonical
 * held frame turned with them, so every placement of a sprite item was re-authored to {@code old · TURN}. Nothing may
 * draw differently:
 * <ul>
 *   <li>meshes: every item mesh and voxelized sprite (positions, UVs, colours) equals the frozen old one turned;</li>
 *   <li>placements (player grips, item points, goblin weapon sockets, meat-rack hooks, campfire spots, arrows in
 *       flight): {@code placement_new · SPRITE_new · TURN == placement_old · SPRITE_old}, so every vertex lands
 *       where it did; item points (frames in the held frame) land where they did.</li>
 * </ul>
 * Captured on the old code and assets ({@code facing-std/sprite-front-frozen.json}). Re-freeze ONLY there:
 * {@code -Dstonebreak.spritefront.freeze=true}.
 */
class SpriteFrontParityTest {

    private static final String RESOURCE = "/facing-std/sprite-front-frozen.json";
    /** Half a turn about +Y: the old sprite layout onto the new. */
    static final Matrix4fc TURN = new Matrix4f().rotationY((float) Math.PI);
    private static final float EPS = 1e-4f;
    /** Items added after the capture: they have no old picture to compare with. */
    private static final java.util.Set<String> ADDED_AFTER =
            java.util.Set.of("BONE", "VULTURE_FEATHER", "RAW_VULTURE", "COOKED_VULTURE",
                    "WOODEN_HOE", "STONE_HOE", "WHEAT_SEEDS", "WHEAT", "TINKERING_TOOLS");

    @Test
    void everySpriteItemDrawsWhereItDidEverywhereItIsDrawn() throws Exception {
        assumeTrue(CendaKernels.isAvailable(), "Cenda native kernels unavailable");
        boolean freeze = Boolean.getBoolean("stonebreak.spritefront.freeze");
        Map<String, String> now = capture(freeze);
        if (freeze) {
            Path out = Path.of("src/test/resources" + RESOURCE);
            Files.createDirectories(out.getParent());
            new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValue(out.toFile(), now);
            System.out.println("[sprite-front] froze " + now.size() + " cases to " + out.toAbsolutePath());
            return;
        }
        Map<String, String> frozen;
        try (InputStream in = getClass().getResourceAsStream(RESOURCE)) {
            assertNotNull(in, "frozen capture missing");
            @SuppressWarnings("unchecked")
            Map<String, String> read = new ObjectMapper().readValue(in, TreeMap.class);
            frozen = read;
        }
        assertTrue(frozen.size() > 50, "cases frozen: " + frozen.size());
        List<String> problems = new ArrayList<>();
        for (Map.Entry<String, String> e : frozen.entrySet()) {
            String have = now.get(e.getKey());
            if (have == null) problems.add(e.getKey() + " (missing)");
            else if (!sameNumbers(e.getValue(), have)) problems.add(e.getKey());
        }
        for (String k : now.keySet()) {
            if (!frozen.containsKey(k) && !ADDED_AFTER.contains(k.split("/")[1])) problems.add(k + " (new)");
        }
        assertTrue(problems.isEmpty(), problems.size() + " of " + frozen.size() + " cases differ: "
                + problems.subList(0, Math.min(25, problems.size())));
    }

    /**
     * {@code old}: the frozen side - meshes turned by {@link #TURN} (what the new ones must be), placements as they
     * were. Otherwise the live side - meshes as they are, placements times {@link #TURN} (what the old ones were).
     */
    private static Map<String, String> capture(boolean old) throws Exception {
        Map<String, String> out = new TreeMap<>();
        Matrix4f sprite = new Matrix4f(HeldItemFrames.SPRITE);
        Matrix4f m = new Matrix4f();
        for (ItemType type : ItemType.values()) {
            if (!SpriteVoxelizer.isVoxelizable(type)) continue;
            List<String> states = new ArrayList<>();
            states.add(null);
            String id = SpriteVoxelizer.sboItemId(type);
            if (id != null) {
                ItemRegistry.getInstance().get(id).ifPresent(e -> states.addAll(new java.util.TreeSet<>(e.stateNames())));
            }
            for (String state : states) {
                String key = type.name() + (state == null ? "" : "#" + state);
                byte[] mesh = ItemMeshes.meshBytes(type, state);
                if (mesh != null && mesh.length > 0) out.put("mesh/" + key, meshHash(mesh, old));
                var voxels = SpriteVoxelizer.voxelizeSpriteWithPalette(type, state);
                if (voxels != null && voxels.isValid()) out.put("voxels/" + key, voxelHash(voxels.getVoxels(), old));
            }
            HeldGrip grip = HeldGrips.of(type);
            com.stonebreak.items.held.HeldKind kind = com.stonebreak.items.held.HeldKind.of(type);
            boolean spriteKind = kind != com.stonebreak.items.held.HeldKind.MODEL
                    && kind != com.stonebreak.items.held.HeldKind.BLOCK && kind != com.stonebreak.items.held.HeldKind.NONE;
            if (grip != null && spriteKind) {
                out.put("grip/" + type.name(), placed(grip.local(), sprite, old, m));
                for (Map.Entry<String, Matrix4fc> p : grip.points().entrySet()) {
                    out.put("point/" + type.name() + "/" + p.getKey(), numbers(new Matrix4f(grip.local()).mul(p.getValue())));
                }
            }
        }
        EntityAsset goblin = GameSbeAssets.load("/sbe/Mobs/SB_Goblin.sbe");
        SocketSet sockets = HostSockets.of(goblin, EntityAsset.DEFAULT_VARIANT);
        for (MobWeapon w : MobWeapon.values()) {
            int s = sockets.find(w.socket());
            assertTrue(s >= 0, "goblin socket " + w.socket());
            out.put("goblin/" + w.socket(), placed(sockets.info(s).local(), sprite, old, m));
        }
        for (int i = 0; i < MeatRackItemRenderer.hookCount(); i++) {
            out.put("rack/" + i, placed(MeatRackItemRenderer.hookFrame(i, new Matrix4f()), sprite, old, m));
        }
        for (int i = 0; i < CampfireFoodRenderer.spotCount(); i++) {
            out.put("campfire/" + i, placed(CampfireFoodRenderer.spotFrame(i, new Matrix4f()), sprite, old, m));
        }
        float[][] headings = {{1, 0, 0}, {0, 0, -1}, {0.3f, -0.4f, 0.86f}, {-0.7f, 0.2f, 0.1f}, {0.01f, 0.999f, 0.02f}};
        for (float[] h : headings) {
            Vector3f heading = new Vector3f(h[0], h[1], h[2]).normalize();
            Matrix4f flight = ArrowRenderer.flightFrame(heading, new Vector3f(), new Matrix4f());
            String k = String.format(Locale.ROOT, "%.2f,%.2f,%.2f", h[0], h[1], h[2]);
            out.put("arrow/" + k + "/flight", placed(flight, sprite, old, m));
            out.put("arrow/" + k + "/cross", placed(ArrowRenderer.crossPlane(flight, new Matrix4f()), sprite, old, m));
        }
        return out;
    }

    /** {@code placement · SPRITE}, times {@link #TURN} on the live side. */
    private static String placed(Matrix4fc placement, Matrix4fc sprite, boolean old, Matrix4f m) {
        m.set(placement).mul(sprite);
        if (!old) m.mul(TURN);
        return numbers(m);
    }

    private static String meshHash(byte[] omo, boolean turn) throws Exception {
        var mesh = new OMOReader().read(omo).meshData();
        float[] v = mesh.vertices();
        float[] t = mesh.texCoords();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i * 3 + 2 < v.length; i++) {
            float x = v[i * 3], z = v[i * 3 + 2];
            if (turn) { x = -x; z = -z; }
            sb.append(n(x)).append(',').append(n(v[i * 3 + 1])).append(',').append(n(z));
            if (t != null && t.length >= i * 2 + 2) sb.append('|').append(n(t[i * 2])).append(',').append(n(t[i * 2 + 1]));
            sb.append('\n');
        }
        for (int i : mesh.indices()) sb.append(i).append(' ');
        return sha(sb.toString());
    }

    private static String voxelHash(List<VoxelData> voxels, boolean turn) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (VoxelData d : voxels) {
            Vector3f p = d.getPosition();
            float x = turn ? -p.x : p.x, z = turn ? -p.z : p.z;
            sb.append(n(x)).append(',').append(n(p.y)).append(',').append(n(z)).append('|').append(d.getOriginalRGBA())
                    .append('|').append(d.getTextureX()).append(',').append(d.getTextureY()).append('\n');
        }
        return sha(sb.toString());
    }

    private static String numbers(Matrix4fc m) {
        float[] a = m.get(new float[16]);
        StringBuilder sb = new StringBuilder();
        for (float f : a) sb.append(String.format(Locale.ROOT, "%.6f", Math.abs(f) < 5e-7f ? 0f : f)).append(' ');
        return sb.toString().trim();
    }

    private static String n(float v) {
        return String.format(Locale.ROOT, "%.4f", Math.abs(v) < 5e-5f ? 0f : v);
    }

    private static String sha(String s) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    /** Hashes equal, or matrices equal within {@link #EPS}. */
    private static boolean sameNumbers(String a, String b) {
        if (a.equals(b)) return true;
        String[] x = a.split(" ");
        String[] y = b.split(" ");
        if (x.length != y.length || x.length != 16) return false;
        for (int i = 0; i < x.length; i++) {
            if (Math.abs(Float.parseFloat(x[i]) - Float.parseFloat(y[i])) > EPS) return false;
        }
        return true;
    }
}
