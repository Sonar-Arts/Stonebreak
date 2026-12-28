package com.stonebreak.openmason.item;

import com.openmason.engine.format.omt.OMTArchive;
import com.openmason.engine.format.omt.OMTReader;
import com.openmason.engine.rendering.sprite.SpriteMesh;
import com.openmason.engine.rendering.sprite.SpriteMeshOmo;
import com.openmason.engine.rendering.sprite.SpriteMesher;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.format.sbo.SBOParser;
import com.stonebreak.format.sbo.SBOSerializer;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Turns a texture-only item SBO's sprites into real 3D meshes (SBO 1.13 {@code mesh.omo}): every sprite (the default
 * texture and each non-default state's) is composited (visible layers, source-over at
 * the layer opacity), extruded by the engine's native sprite mesher in the layout every item has
 * ({@link SpriteMesher.Params#voxelCompatible()}: the held grips are authored against it), and embedded as an OMO whose one material is the sprite.
 *
 * <p>Pure file work, no UI: {@link #plan} builds everything in memory, {@link #write} replaces the SBO atomically
 * (every other entry - textures, clips, sounds, game data - passes through the serializer unchanged).
 */
public final class ItemMeshConverter {

    /** What one sprite became. */
    public record SpriteResult(String state, int width, int height, int opaquePixels, int quads, int triangles,
                               int omoBytes) {
    }

    /** One SBO's conversion, ready to write. */
    public record Plan(Path sbo, String objectId, SBOParser.RawParse raw, byte[] meshBytes,
                       Map<String, byte[]> stateMeshBytes, List<SpriteResult> sprites) {

        /** True when the SBO already carries these meshes (nothing to write). */
        public boolean unchanged() {
            if (!sameMesh(raw.meshBytes(), meshBytes)) return false;
            // The parser lists the default state's mesh (= mesh.omo) among the states too; the plan does not.
            Map<String, byte[]> existing = new LinkedHashMap<>(raw.stateMeshBytes());
            existing.remove(raw.manifest().defaultStateName());
            if (existing.size() != stateMeshBytes.size()) return false;
            for (Map.Entry<String, byte[]> e : stateMeshBytes.entrySet()) {
                if (!sameMesh(raw.stateMeshBytes().get(e.getKey()), e.getValue())) return false;
            }
            return true;
        }
    }

    private final SpriteMesher.Params params;
    private final SBOParser parser = new SBOParser();

    public ItemMeshConverter(SpriteMesher.Params params) {
        this.params = params == null ? SpriteMesher.Params.voxelCompatible() : params;
    }

    /** True when the native mesher can run; otherwise {@link SpriteMesher#unavailableReason()} says why. */
    public static boolean isAvailable() {
        return SpriteMesher.isAvailable();
    }

    /**
     * Builds the meshes of {@code sbo} in memory.
     *
     * @throws IOException              the SBO or one of its sprites cannot be read
     * @throws IllegalArgumentException the SBO is not a texture-only item
     */
    public Plan plan(Path sbo) throws IOException {
        SBOParser.RawParse raw = parser.parseRaw(sbo);
        SBOFormat.Document doc = raw.manifest();
        if (!"item".equalsIgnoreCase(doc.objectType())) {
            throw new IllegalArgumentException(doc.objectId() + " is a " + doc.objectType() + ", not an item");
        }
        if (!doc.isTextureOnly()) {
            throw new IllegalArgumentException(doc.objectId() + " is model-bearing; only sprite items get a mesh");
        }
        List<SpriteResult> sprites = new ArrayList<>();
        byte[] mesh = meshOf(raw.defaultBytes(), doc.objectName(), doc.defaultStateName(), sprites);
        Map<String, byte[]> stateMeshes = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> e : raw.stateBytes().entrySet()) {
            if (e.getKey().equals(doc.defaultStateName())) continue; // mesh.omo is the default state's mesh
            byte[] m = meshOf(e.getValue(), doc.objectName() + " (" + e.getKey() + ")", e.getKey(), sprites);
            if (m != null) stateMeshes.put(e.getKey(), m);
        }
        return new Plan(sbo, doc.objectId(), raw, mesh, stateMeshes, List.copyOf(sprites));
    }

    /**
     * Writes {@code plan}'s meshes into its SBO: serialized to a sibling temp file, then moved over the original.
     *
     * @throws IOException the serializer refused or the move failed (the original is untouched)
     */
    public void write(Plan plan) throws IOException {
        SBOParser.RawParse raw = plan.raw();
        // The serializer forces the .sbo extension, so the temp name keeps it.
        String name = plan.sbo().getFileName().toString();
        String stem = name.toLowerCase(java.util.Locale.ROOT).endsWith(".sbo") ? name.substring(0, name.length() - 4) : name;
        Path tmp = plan.sbo().resolveSibling("." + stem + ".mesh-tmp.sbo");
        try {
            boolean ok = new SBOSerializer().exportFromDocument(raw.manifest(), raw.defaultBytes(), raw.stateBytes(),
                    raw.stateClipBytes(), raw.soundBytes(), plan.meshBytes(), plan.stateMeshBytes(), tmp.toString());
            if (!ok) throw new IOException("the SBO serializer refused " + plan.objectId() + " (see the log)");
            Files.move(tmp, plan.sbo(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** The OMO of one OMT sprite, or null when the sprite has no visible pixel. */
    private byte[] meshOf(byte[] omt, String name, String state, List<SpriteResult> out) throws IOException {
        if (omt == null || omt.length == 0) return null;
        BufferedImage sprite = composite(new OMTReader().read(omt));
        int w = sprite.getWidth();
        int h = sprite.getHeight();
        int[] argb = sprite.getRGB(0, 0, w, h, null, 0, w);
        SpriteMesh mesh = SpriteMesher.mesh(argb, w, h, params);
        if (mesh.isEmpty()) return null;
        byte[] omo = SpriteMeshOmo.build(mesh, SpriteMeshOmo.png(argb, w, h), name);
        out.add(new SpriteResult(state, w, h, mesh.opaquePixels(), mesh.quadCount(), mesh.triangleCount(),
                omo.length));
        return omo;
    }

    /**
     * True when two mesh OMOs hold the same mesh and the same pixels. Not a comparison of their bytes: how small a PNG
     * or a zip gets depends on the machine that packed it.
     */
    static boolean sameMesh(byte[] a, byte[] b) {
        if (Arrays.equals(a, b)) return true;
        if (a == null || b == null) return false;
        try {
            Map<String, byte[]> left = entries(a);
            Map<String, byte[]> right = entries(b);
            if (left.isEmpty() || !left.keySet().equals(right.keySet())) return false;
            for (Map.Entry<String, byte[]> e : left.entrySet()) {
                byte[] other = right.get(e.getKey());
                if (Arrays.equals(e.getValue(), other)) continue;
                if (!e.getKey().endsWith(".png") || !samePixels(e.getValue(), other)) return false;
            }
            return true;
        } catch (IOException unreadable) {
            return false; // a damaged mesh is replaced
        }
    }

    private static Map<String, byte[]> entries(byte[] zip) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                entries.put(e.getName(), in.readAllBytes());
            }
        }
        return entries;
    }

    private static boolean samePixels(byte[] pngA, byte[] pngB) throws IOException {
        BufferedImage a = ImageIO.read(new ByteArrayInputStream(pngA));
        BufferedImage b = ImageIO.read(new ByteArrayInputStream(pngB));
        if (a == null || b == null || a.getWidth() != b.getWidth() || a.getHeight() != b.getHeight()) return false;
        int w = a.getWidth();
        int h = a.getHeight();
        return Arrays.equals(a.getRGB(0, 0, w, h, null, 0, w), b.getRGB(0, 0, w, h, null, 0, w));
    }

    /** The layers of an item's sprite, flattened. */
    static BufferedImage composite(OMTArchive archive) throws IOException {
        int w = archive.canvasSize().width();
        int h = archive.canvasSize().height();
        BufferedImage result = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = result.createGraphics();
        try {
            for (OMTArchive.Layer layer : archive.layers()) {
                if (!layer.visible() || layer.opacity() <= 0f) continue;
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(layer.pngBytes()));
                if (img == null) continue;
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, layer.opacity()));
                g.drawImage(img, 0, 0, null);
            }
        } finally {
            g.dispose();
        }
        return result;
    }
}
