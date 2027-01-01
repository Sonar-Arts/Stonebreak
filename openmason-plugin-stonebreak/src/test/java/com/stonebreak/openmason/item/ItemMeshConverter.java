package com.stonebreak.openmason.item;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.openmason.engine.rendering.sprite.SpriteMesh;
import com.openmason.engine.rendering.sprite.SpriteMeshOmo;
import com.openmason.engine.rendering.sprite.SpriteMesher;
import com.openmason.engine.format.container.AssetFile;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.format.sbo.SBOParseResult;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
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
 * <p>What the {@code sbo_item_mesh} tool of the C++ editor writes, made here again to tell a stale mesh from a current one.
 */
public final class ItemMeshConverter {

    /** What one sprite became. */
    public record SpriteResult(String state, int width, int height, int opaquePixels, int quads, int triangles,
                               int omoBytes) {
    }

    /** One SBO's meshes, beside those it has. */
    public record Plan(Path sbo, String objectId, SBOParseResult item, byte[] meshBytes,
                       Map<String, byte[]> stateMeshBytes, List<SpriteResult> sprites) {

        /** True when the SBO already carries these meshes (nothing to write). */
        public boolean unchanged() {
            if (!sameMesh(item.meshBytesFor(null), meshBytes)) return false;
            for (AssetFile.State state : item.states()) {
                boolean usual = state.name().equals(item.defaultStateName()); // its mesh is the item's
                if (!sameMesh(item.meshBytesFor(state.name()), usual ? meshBytes : stateMeshBytes.get(state.name()))) return false;
            }
            return true;
        }
    }

    private final SpriteMesher.Params params;

    public ItemMeshConverter(SpriteMesher.Params params) {
        this.params = params == null ? SpriteMesher.Params.voxelCompatible() : params;
    }

    /**
     * Builds the meshes of {@code sbo} in memory.
     *
     * @throws IOException              the SBO or one of its sprites cannot be read
     * @throws IllegalArgumentException the SBO is not a texture-only item
     */
    public Plan plan(Path sbo) throws IOException {
        SBOParseResult item = SBOParseResult.read(sbo);
        if (!SBOFormat.ITEM.equalsIgnoreCase(item.getObjectType())) {
            throw new IllegalArgumentException(item.getObjectId() + " is a " + item.getObjectType() + ", not an item");
        }
        if (!item.isTextureOnly()) {
            throw new IllegalArgumentException(item.getObjectId() + " is model-bearing; only sprite items get a mesh");
        }
        List<SpriteResult> sprites = new ArrayList<>();
        byte[] mesh = meshOf(item.embeddedOmtBytes(), item.getObjectName(), item.defaultStateName(), sprites);
        Map<String, byte[]> stateMeshes = new LinkedHashMap<>();
        for (AssetFile.State state : item.states()) {
            if (state.name().equals(item.defaultStateName())) continue; // mesh.omo is the default state's mesh
            byte[] m = meshOf(state.content().bytes(), item.getObjectName() + " (" + state.name() + ")", state.name(), sprites);
            if (m != null) stateMeshes.put(state.name(), m);
        }
        return new Plan(sbo, item.getObjectId(), item, mesh, stateMeshes, List.copyOf(sprites));
    }

    /** The OMO of one OMT sprite, or null when the sprite has no visible pixel. */
    private byte[] meshOf(byte[] omt, String name, String state, List<SpriteResult> out) throws IOException {
        if (omt == null || omt.length == 0) return null;
        BufferedImage sprite = composite(omt);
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

    /** The layers of an item's sprite ({@code .omt}: a manifest and a PNG a layer), flattened. */
    static BufferedImage composite(byte[] omt) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(omt))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) entries.put(e.getName(), in.readAllBytes());
        }
        JsonNode manifest = new ObjectMapper().readTree(entries.get("manifest.json"));
        JsonNode size = manifest.get("canvasSize");
        BufferedImage result = new BufferedImage(size.get("width").asInt(), size.get("height").asInt(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = result.createGraphics();
        try {
            for (JsonNode layer : manifest.get("layers")) {
                float opacity = (float) layer.path("opacity").asDouble(1);
                if (!layer.path("visible").asBoolean(true) || opacity <= 0f) continue;
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(entries.get(layer.get("dataFile").asText())));
                if (img == null) continue;
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, opacity));
                g.drawImage(img, 0, 0, null);
            }
        } finally {
            g.dispose();
        }
        return result;
    }
}
