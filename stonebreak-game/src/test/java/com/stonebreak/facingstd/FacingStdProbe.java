package com.stonebreak.facingstd;

import com.openmason.engine.voxel.stamp.BlockStamps;
import com.stonebreak.rendering.sbo.SboStamps;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.format.oma.OMAReader;
import com.openmason.engine.format.oma.ParsedAnimClip;
import com.openmason.engine.rendering.model.draw.ClipLayers;
import com.openmason.engine.rendering.model.draw.ModelPoseSolver;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.RigModel;
import com.openmason.engine.rig.Skin;
import com.openmason.engine.entity.model.EntityModelLoader;
import com.openmason.engine.format.omo.OMOReader;
import com.stonebreak.blocks.BlockFacing;
import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockType;
import com.openmason.engine.model.Facing;
import com.stonebreak.blocks.multipart.MultipartRegistry;
import com.stonebreak.blocks.multipart.MultipartShape;
import com.stonebreak.blocks.palisade.PalisadeState;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.blocks.stalagmite.Stalagmite;
import com.stonebreak.blocks.stalagmite.StalagmiteState;
import com.stonebreak.blocks.torch.TorchState;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.rendering.sbo.SBOBlockBridge;
import com.stonebreak.rendering.sbo.SBOBlockRegistry;
import com.stonebreak.rendering.sbo.StampVariants;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * World-space measurements of every model the facing standard re-authors, taken through the game's own paths
 * (posing, stamp registration, facing turns, torch tables). The capture runs it on the code from before the change,
 * {@link FacingStdParityTest} on the code after; only the mob yaw rule is handed in, because that is what changes.
 */
final class FacingStdProbe {

    private FacingStdProbe() {
    }

    /** The headings mobs are posed toward: the four cardinals and one off-axis. */
    static final float[][] HEADINGS = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}, {0.6f, 0.8f}};

    @FunctionalInterface
    interface YawRule {
        float yawToward(float dx, float dz);
    }

    /** The rule before the standard: per-type offsets (chicken/goose 0, cow/sheep/goblin/vestige 180). */
    static final class Old {
        float offset(EntityType t) {
            return switch (t) {
                case COW, SHEEP, GOBLIN, VESTIGE -> 180f;
                default -> 0f;
            };
        }
    }

    /** SHA-256 of a sorted triangle list: exact data (quarter turns and negation are exact in float). */
    static String hash(List<String> sortedTriangles) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            for (String t : sortedTriangles) md.update((t + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(md.digest()) + " (" + sortedTriangles.size() + " triangles)";
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String n(float v) {
        return String.format(Locale.ROOT, "%.4f", Math.abs(v) < 5e-5f ? 0f : v);
    }

    // ---- mobs ----------------------------------------------------------------------------------------------

    static Map<String, Object> mobs(EntityType type, YawRule rule) {
        EntityAsset asset = SbeEntityRegistry.get(type.descriptor().modelId());
        if (asset == null) throw new IllegalStateException("no SBE for " + type);
        EntityGeometry geometry = asset.geometryFor(EntityAsset.DEFAULT_VARIANT);
        Map<String, Object> out = new TreeMap<>();
        for (Map.Entry<String, ParsedAnimClip> e : asset.clips().entrySet()) {
            ParsedAnimClip clip = e.getValue();
            for (int k = 0; k < 3; k++) {
                float t = clip.duration() * k / 3f;
                float[] posed = pose(geometry, clip, t);
                for (float[] h : HEADINGS) {
                    float yaw = rule.yawToward(h[0], h[1]);
                    Matrix4f m = new Matrix4f().rotateY((float) Math.toRadians(yaw));
                    StringBuilder sb = new StringBuilder();
                    Vector3f v = new Vector3f();
                    for (int i = 0; i + 2 < posed.length; i += 3) {
                        m.transformPosition(v.set(posed[i], posed[i + 1], posed[i + 2]));
                        sb.append(n(v.x)).append(',').append(n(v.y)).append(',').append(n(v.z)).append(' ');
                    }
                    out.put("mob/" + type.name() + "/" + e.getKey() + "/t" + k + "/" + n(h[0]) + ":" + n(h[1]),
                            sb.toString().trim());
                }
            }
        }
        return out;
    }

    /** Model-space vertices posed by {@code clip} at {@code t} (the renderer's skinning path). */
    static float[] pose(EntityGeometry geometry, ParsedAnimClip clip, float t) {
        JointPalette palette = ModelPoseSolver.pose(geometry, ClipLayers.single(clip, t),
                new Matrix4f(), 0f, 0f, null, new JointPalette());
        RigModel rig = geometry.rig();
        if (rig.influences().isEmpty()) {
            return Skin.deform(null, rig.partJointOfVertex(), geometry.vertices(), palette, null);
        }
        try (Skin skin = rig.newSkin()) {
            return Skin.deform(skin, rig.partJointOfVertex(), geometry.vertices(), palette, null);
        }
    }

    // ---- stamped blocks ------------------------------------------------------------------------------------

    /**
     * The game's texture-array path ({@code BlockTextureArray}) with SBO MATERIAL IDS
     * standing in for layers: every face spans the unit square, a flush face takes the material of the cube face-id
     * its SIDE names ({@code mbs_cube_face}; a state's
     * own mapping first, then the base model's), an interior face the material of its own authored face id. So a
     * capture tracks which material lands where, exactly as the game resolves it.
     */
    private static final class Textures {
        private final Map<Integer, SBOParseResult> byId = new java.util.HashMap<>();

        Textures(Map<BlockType, SBOParseResult> stamped) {
            stamped.forEach((t, sbo) -> byId.put(t.getId(), sbo));
        }

        int side(BlockType type, String stateName, int side) {
            SBOParseResult sbo = byId.get(type.getId());
            var state = sbo == null || stateName == null ? null : sbo.stateOmoData().get(stateName);
            int faceId = BlockStamps.cubeFace(side);
            int base = sbo == null ? -1 : material(sbo.faceMappings(), faceId, -1);
            return state == null ? base : material(state.faceMappings(), faceId, base);
        }

        BlockStamps.FaceLayers layers(BlockType type, String stateName) {
            SBOParseResult sbo = byId.get(type.getId());
            var state = sbo == null || stateName == null ? null : sbo.stateOmoData().get(stateName);
            List<com.openmason.engine.format.mesh.ParsedFaceMapping> mappings =
                    state != null ? state.faceMappings() : sbo == null ? null : sbo.faceMappings();
            int[] sides = new int[6];
            for (int side = 0; side < 6; side++) sides[side] = side(type, stateName, side);
            if (mappings == null) return new BlockStamps.FaceLayers(sides);
            return new BlockStamps.FaceLayers(sides, mappings.stream().mapToInt(m -> m.faceId()).toArray(),
                    mappings.stream().mapToInt(m -> m.materialId()).toArray());
        }

        /** The LAST mapping of a face wins, as in {@code BlockTextureArray}. */
        private static int material(List<com.openmason.engine.format.mesh.ParsedFaceMapping> mappings, int faceId,
                                    int fallback) {
            int out = fallback;
            if (mappings != null) {
                for (var fm : mappings) if (fm.faceId() == faceId) out = fm.materialId();
            }
            return out;
        }
    }

    private static BlockStamps stampsFor(BlockType... types) {
        SBOBlockRegistry registry = new SBOBlockRegistry();
        registry.scanAndLoad();
        BlockRegistry.getInstance().loadFrom(registry);
        SBOBlockBridge bridge = new SBOBlockBridge();
        bridge.initialize(registry);
        Map<BlockType, SBOParseResult> stamped = new LinkedHashMap<>();
        for (BlockType t : types) stamped.put(t, bridge.getSBODefinition(t));
        BlockStamps stamps = rawStamps(stamped);
        StampVariants.registerAll(stamps, stamped.keySet());
        return stamps;
    }

    /** Stamps of the given SBOs as authored (no derived variants registered). */
    static BlockStamps rawStamps(Map<BlockType, SBOParseResult> stamped) {
        BlockStamps stamps = new BlockStamps();
        Textures tx = new Textures(stamped);
        stamped.forEach((type, sbo) -> SboStamps.bake(stamps, type, sbo,
                (s, mesh, t, state) -> s.bake(mesh, tx.layers(t, state))));
        return stamps;
    }

    /** An SBO from a test resource (the frozen pre-standard copies under facing-std/old/). */
    static SBOParseResult oldSbo(String name) throws Exception {
        java.nio.file.Path tmp = java.nio.file.Files.createTempFile("facing-std-", ".sbo");
        try (java.io.InputStream in = FacingStdProbe.class.getResourceAsStream("/facing-std/old/" + name + ".sbo")) {
            if (in == null) throw new IllegalStateException("missing frozen " + name);
            java.nio.file.Files.copy(in, tmp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        try {
            return new com.stonebreak.format.sbo.SBOParser().parse(tmp);
        } finally {
            java.nio.file.Files.deleteIfExists(tmp);
        }
    }

    /** Quarter turns of each facing in the OLD numbering (counted from +Z, SOUTH 0), the old models' frame. */
    static int oldTurns(Facing f) {
        return switch (f) {
            case SOUTH -> 0;
            case EAST -> 1;
            case NORTH -> 2;
            case WEST -> 3;
        };
    }

    /** Neighbour layouts the spiked wall is measured in (bits over {@link #AROUND}). */
    static final int[][] AROUND = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}, {1, -1}, {1, 1}, {-1, 1}, {-1, -1}};
    static final int[] LAYOUTS = {0, 0b1, 0b10, 0b100, 0b1000, 0b101, 0b1010, 0b11, 0b110, 0b1111, 0b10000,
            0b100000, 0b11110000, 0b10001, 0b100010, 0b11111111};

    static MultipartShape.Neighbours layout(int layout) {
        return (x, y, z) -> {
            if (y != 0) return BlockType.AIR;
            for (int i = 0; i < AROUND.length; i++) {
                if ((layout >> i & 1) != 0 && x == AROUND[i][0] && z == AROUND[i][1]) return BlockType.PALISADE;
            }
            return BlockType.AIR;
        };
    }

    /** One spiked-wall cell as drawn and collided: its turned part stamps' triangles, and its boxes. */
    record Wall(List<String> triangles, List<String> boxes) {
    }

    static Wall wall(MultipartShape shape, BlockStamps stamps, int turns, int layout) {
        int mask = shape.evaluate(layout(layout), 0, 0, 0, turns);
        List<String> tris = new ArrayList<>();
        for (int p = 0; p < shape.parts().size(); p++) {
            if ((mask & shape.partCare(p)) != shape.partWant(p)) continue;
            int stamp = stamps.find(BlockType.PALISADE.getId(), shape.parts().get(p).state());
            if (stamp != BlockStamps.NONE) tris.addAll(triangles(stamps, stamps.turned(stamp, turns)));
        }
        tris.sort(null);
        float[] boxes = shape.boxes(mask, turns);
        List<String> bs = new ArrayList<>();
        for (int b = 0; b + 5 < boxes.length; b += 6) {
            bs.add(n(boxes[b]) + " " + n(boxes[b + 1]) + " " + n(boxes[b + 2]) + " "
                    + n(boxes[b + 3]) + " " + n(boxes[b + 4]) + " " + n(boxes[b + 5]));
        }
        bs.sort(null);
        return new Wall(tris, bs);
    }

    /** The spiked wall as the OLD game drew it: frozen old SBO, old turn numbering. */
    static Map<String, Wall> oldPalisade() throws Exception {
        SBOParseResult sbo = oldSbo("SB_Palisade");
        MultipartShape shape = new MultipartShape(BlockType.PALISADE,
                com.stonebreak.gameplay.SboGameplay.of(sbo.manifest()).multipart(), t -> false, t -> List.of());
        BlockStamps stamps = rawStamps(Map.of(BlockType.PALISADE, sbo));
        Map<String, Wall> out = new TreeMap<>();
        for (Facing f : Facing.values()) {
            for (int layout : LAYOUTS) out.put(f.name() + "/" + layout, wall(shape, stamps, oldTurns(f), layout));
        }
        return out;
    }

    /** The spiked wall as the game draws it now: shipped SBO, the game's own turn ({@code BlockFacing}). */
    static Map<String, Wall> newPalisade() {
        BlockStamps stamps = stampsFor(BlockType.PALISADE);
        MultipartShape shape = MultipartRegistry.of(BlockType.PALISADE);
        Map<String, Wall> out = new TreeMap<>();
        for (Facing f : Facing.values()) {
            int turns = BlockFacing.quarterTurns(BlockType.PALISADE, PalisadeState.stateStringFor(f));
            for (int layout : LAYOUTS) out.put(f.name() + "/" + layout, wall(shape, stamps, turns, layout));
        }
        return out;
    }

    /** Stalagmites as the OLD game drew them: each size's old stamp, flipped for hanging, old turns. */
    static Map<String, List<String>> oldStalagmite() throws Exception {
        BlockType type = BlockType.LIMESTONE_STALAGMITE;
        BlockStamps stamps = rawStamps(Map.of(type, oldSbo("SB_Limestone_Stalagmite")));
        Map<String, List<String>> out = new TreeMap<>();
        for (int size = 1; size <= Stalagmite.MAX_SIZE; size++) {
            int upright = stamps.get(type.getId(), new StalagmiteState(size, false, null).sboStateName());
            for (boolean hang : new boolean[]{false, true}) {
                int base = hang ? stamps.flipped(upright) : upright;
                for (Facing f : Facing.values()) {
                    out.put(size + (hang ? "h" : "u") + "/" + f.name(), triangles(stamps, stamps.turned(base, oldTurns(f))));
                }
            }
        }
        return out;
    }

    /** Stalagmites as the game draws them now: the variants the game registers under each state string. */
    static Map<String, List<String>> newStalagmite() {
        BlockType type = BlockType.LIMESTONE_STALAGMITE;
        BlockStamps stamps = stampsFor(type);
        Map<String, List<String>> out = new TreeMap<>();
        for (int size = 1; size <= Stalagmite.MAX_SIZE; size++) {
            for (boolean hang : new boolean[]{false, true}) {
                for (Facing f : Facing.values()) {
                    String key = BlockRenderState.meshVariantKey(new StalagmiteState(size, hang, f).toStateString());
                    int s = stamps.get(type.getId(), key);
                    out.put(size + (hang ? "h" : "u") + "/" + f.name(), s == BlockStamps.NONE ? List.of("MISSING") : triangles(stamps, s));
                }
            }
        }
        return out;
    }

    /**
     * The furnace's material on each world side ({@code +X,-X,+Y,-Y,+Z,-Z}) per state, read from its models' face
     * mappings and turned by {@code turns} - what a player sees where, whatever the atlas slots are.
     */
    static Map<String, String> furnaceSides(SBOParseResult sbo, int turns) {
        Map<String, String> out = new TreeMap<>();
        for (Map.Entry<String, String> side : FacingStdSides.of(sbo.meshData(), sbo.faceMappings(), sbo.materials(), turns).entrySet()) {
            out.put("default/" + side.getKey(), side.getValue());
        }
        for (Map.Entry<String, OMOReader.ReadResult> e : sbo.stateOmoData().entrySet()) {
            if (e.getValue() == null) continue;
            for (Map.Entry<String, String> side : FacingStdSides.of(e.getValue(), turns).entrySet()) {
                out.put(e.getKey() + "/" + side.getKey(), side.getValue());
            }
        }
        return out;
    }

    /** The shipped furnace's SBO. */
    static SBOParseResult newSbo(BlockType type) {
        SBOBlockRegistry registry = new SBOBlockRegistry();
        registry.scanAndLoad();
        BlockRegistry.getInstance().loadFrom(registry);
        return BlockRegistry.getInstance().getById(type.getId()).orElseThrow().sboData();
    }

    /**
     * Every drawn triangle of a block's stamps - the default and each SBO state - turned {@code turns} quarter turns
     * like a facing cell is, with the game's material resolution ({@link Textures}).
     */
    static Map<String, List<String>> drawn(BlockType type, SBOParseResult sbo, int turns) {
        BlockStamps stamps = rawStamps(Map.of(type, sbo));
        Map<String, List<String>> out = new java.util.TreeMap<>();
        out.put("default", triangles(stamps, stamps.turned(stamps.find(type.getId(), null), turns)));
        for (String name : stateNames(sbo)) {
            out.put(name, triangles(stamps, stamps.turned(stamps.get(type.getId(), name), turns)));
        }
        return out;
    }

    /** The state names an SBO declares, in order (none: empty). */
    static List<String> stateNames(SBOParseResult sbo) {
        var states = sbo.manifest().states();
        return states == null ? List.of() : states.stream().map(st -> st.name()).toList();
    }

    /**
     * The material each world side shows for the block's default and every SBO state, as the game resolves it by
     * side (block icons, drops, the cube path): {@code "<state>" -> "top=m bottom=m north=m south=m east=m west=m"}.
     */
    static Map<String, String> sideMaterials(BlockType type, SBOParseResult sbo) {
        Textures tx = new Textures(Map.of(type, sbo));
        Map<String, String> out = new java.util.TreeMap<>();
        List<String> states = new ArrayList<>();
        states.add(null);
        states.addAll(stateNames(sbo));
        for (String state : states) {
            StringBuilder sb = new StringBuilder();
            for (int mms = 0; mms < 6; mms++) {
                sb.append(List.of("top", "bottom", "north", "south", "east", "west").get(mms)).append('=')
                        .append(tx.side(type, state, mms)).append(' ');
            }
            out.put(state == null ? "default" : state, sb.toString().trim());
        }
        return out;
    }

    /** Every drawn triangle (position + uv + layer per corner), each from its smallest corner, sorted. */
    static List<String> triangles(BlockStamps stamps, int stamp) {
        float[] p = stamps.geometry(stamp).vertices(); // nine floats each: position, normal, uv, layer
        List<String> out = new ArrayList<>();
        for (int t = 0; t < p.length; t += 27) {
            String[] v = new String[3];
            for (int k = 0; k < 3; k++) {
                int i = t + k * 9;
                v[k] = n(p[i]) + "," + n(p[i + 1]) + "," + n(p[i + 2]) + "|" + n(p[i + 6]) + "," + n(p[i + 7])
                        + "|" + n(p[i + 8]);
            }
            int min = 0;
            for (int k = 1; k < 3; k++) if (v[k].compareTo(v[min]) < 0) min = k;
            out.add(v[min] + " " + v[(min + 1) % 3] + " " + v[(min + 2) % 3]);
        }
        out.sort(null);
        return out;
    }

    // ---- torch ---------------------------------------------------------------------------------------------

    /** Torches on the ground and on each wall: posed world geometry, the targeting box and the ember point. */
    static Map<String, Object> torch() throws Exception {
        BlockType type = com.stonebreak.blocks.torch.TorchBlock.block();
        SBOBlockRegistry registry = new SBOBlockRegistry();
        registry.scanAndLoad();
        BlockRegistry.getInstance().loadFrom(registry);
        SBOParseResult sbo = BlockRegistry.getInstance().getById(type.getId()).orElseThrow().sboData();
        OMOReader.ReadResult omo = sbo.stateOmoData().get(sbo.defaultStateName());
        EntityGeometry geometry = EntityModelLoader.buildGeometry(omo);
        Map<String, Object> out = new TreeMap<>();
        List<TorchState> states = new ArrayList<>();
        states.add(TorchState.ground());
        for (com.openmason.engine.model.Facing f : com.openmason.engine.model.Facing.values()) states.add(TorchState.side(f));
        for (TorchState st : states) {
            byte[] bytes = sbo.clipBytesFor(st.renderState());
            ParsedAnimClip clip = bytes != null ? new OMAReader().read(bytes) : null;
            float[] posed = pose(geometry, clip, 0f);
            Matrix4f m = new Matrix4f().translate(0.5f, 0f, 0.5f).rotateY((float) Math.toRadians(st.yawDegrees()));
            StringBuilder sb = new StringBuilder();
            Vector3f v = new Vector3f();
            for (int i = 0; i + 2 < posed.length; i += 3) {
                m.transformPosition(v.set(posed[i], posed[i + 1], posed[i + 2]));
                sb.append(n(v.x)).append(',').append(n(v.y)).append(',').append(n(v.z)).append(' ');
            }
            float[] box = st.worldAabb(0, 0, 0);
            Vector3f ember = st.emberPosition(0, 0, 0, new Vector3f());
            Map<String, Object> e = new TreeMap<>();
            e.put("vertices", sb.toString().trim());
            e.put("box", n(box[0]) + " " + n(box[1]) + " " + n(box[2]) + " " + n(box[3]) + " " + n(box[4]) + " " + n(box[5]));
            e.put("ember", n(ember.x) + " " + n(ember.y) + " " + n(ember.z));
            out.put("torch/" + st.toStateString(), e);
        }
        return out;
    }
}
