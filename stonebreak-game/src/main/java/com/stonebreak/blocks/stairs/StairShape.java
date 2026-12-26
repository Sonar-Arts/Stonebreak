package com.stonebreak.blocks.stairs;

import com.openmason.engine.format.mesh.ParsedMeshData;
import com.stonebreak.format.sbo.SBOParseResult;
import com.openmason.engine.voxel.stamp.StampNormalComputer;
import com.openmason.engine.voxel.stamp.render.StampFaceConventions;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Model-derived step profile of a stair, slab or wall block ({@link BlockType#collidesByModel()}), as a
 * height field over the cell footprint.
 *
 * <p>Nothing here is hardcoded to a particular asset: the profile is every
 * upward-facing surface of the block's SBO model — the same triangles the
 * renderer buckets into {@code MMS_TOP}, classified by
 * {@link StampNormalComputer}. Re-export the asset with four steps instead of
 * three and collision, ground height and targeting all follow.
 *
 * <p>Queries are in <em>cell space</em>: both horizontal coordinates in
 * {@code [0,1]} relative to the block's min corner, and the returned height is
 * the surface's distance above the cell floor, also in {@code [0,1]}. The
 * facing is applied by rotating the query back into the authored model's
 * frame, so only one profile is ever built per block type.
 *
 * <p>Models are assumed to be authored in block-local space
 * ({@code [-0.5, 0.5]} on every axis) — the same assumption the SBO stamp
 * emitter makes when it stamps geometry at a cell's centre. A block whose
 * model cannot be read falls back to a full cube, which is safe (solid, just
 * not climbable) and logged once.
 */
public final class StairShape {

    private static final Logger logger = LoggerFactory.getLogger(StairShape.class);

    /** Fallback profile: one plate covering the whole cell at full height. */
    private static final StairShape FULL_CUBE =
            new StairShape(List.of(new Plate(0f, 0f, 1f, 1f, 1f)));

    private static final Map<BlockType, StairShape> CACHE = new ConcurrentHashMap<>();

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.SBO, CACHE::clear);
    }

    /** One upward-facing surface: its footprint in cell space and its height. */
    private record Plate(float minX, float minZ, float maxX, float maxZ, float top) {}

    private final List<Plate> plates;

    private StairShape(List<Plate> plates) {
        this.plates = plates;
    }

    /** The cached profile for a stair, slab or wall block type. Never null. */
    public static StairShape of(BlockType type) {
        return CACHE.computeIfAbsent(type, StairShape::build);
    }

    /**
     * Collision height of the stair at a world cell over a world-space XZ
     * rectangle — the single entry point every physics and targeting caller
     * uses, so they all agree on the profile and its orientation.
     *
     * <p>Pass the leading edge of a horizontal sweep to get the step the body
     * is about to walk into (which the caller's step-up rule then lifts it
     * onto), or the body's whole footprint to get what it stands on.
     *
     * @return height above the cell floor in {@code [0,1]}, 0 where the cell is open
     */
    public static float stepHeight(com.stonebreak.world.World world, long x, long y, long z,
                                   BlockType type,
                                   double minWorldX, double minWorldZ,
                                   double maxWorldX, double maxWorldZ) {
        // Clip to the cell in world space first: a body's footprint usually
        // spans several cells, and only the part inside this one rests on it.
        // In double, then cell-local (small) floats: exact at any distance from the origin.
        double clippedMinX = Math.max(minWorldX, x);
        double clippedMaxX = Math.min(maxWorldX, x + 1.0);
        double clippedMinZ = Math.max(minWorldZ, z);
        double clippedMaxZ = Math.min(maxWorldZ, z + 1.0);
        if (clippedMinX > clippedMaxX || clippedMinZ > clippedMaxZ) {
            return 0f;
        }
        // The generic facing (block meta); a stair without one is unturned.
        com.openmason.engine.model.Facing facing = facingAt(world, x, y, z);
        return of(type).maxHeightIn(facing,
                (float) (clippedMinX - x), (float) (clippedMinZ - z), (float) (clippedMaxX - x), (float) (clippedMaxZ - z));
    }

    /**
     * Height of the step directly under a point of the cell floor, or 0 where
     * the stair leaves the cell open.
     *
     * @param facing the placed stair's facing
     * @param cellX  X within the cell, {@code [0,1]}
     * @param cellZ  Z within the cell, {@code [0,1]}
     */
    public float heightAt(com.openmason.engine.model.Facing facing, float cellX, float cellZ) {
        return maxHeightIn(facing, cellX, cellZ, cellX, cellZ);
    }

    /**
     * Highest step overlapping an axis-aligned footprint of the cell floor —
     * what a body standing on (or walking into) the stair actually rests on.
     * The rectangle is clamped to the cell, so callers can pass a player AABB
     * that spills into neighbouring cells.
     *
     * @param facing the placed stair's facing
     * @return height above the cell floor in {@code [0,1]}, 0 when nothing overlaps
     */
    public float maxHeightIn(com.openmason.engine.model.Facing facing,
                             float minCellX, float minCellZ, float maxCellX, float maxCellZ) {
        int turns = facing == null ? 0 : facing.quarterTurns();
        float[] a = toModelCell(turns, clampToCell(minCellX), clampToCell(minCellZ));
        float[] b = toModelCell(turns, clampToCell(maxCellX), clampToCell(maxCellZ));
        // Quarter turns keep the rectangle axis-aligned; the corners may swap.
        float qMinX = Math.min(a[0], b[0]);
        float qMaxX = Math.max(a[0], b[0]);
        float qMinZ = Math.min(a[1], b[1]);
        float qMaxZ = Math.max(a[1], b[1]);

        float height = 0f;
        for (Plate plate : plates) {
            if (qMinX <= plate.maxX() && qMaxX >= plate.minX()
                    && qMinZ <= plate.maxZ() && qMaxZ >= plate.minZ()
                    && plate.top() > height) {
                height = plate.top();
            }
        }
        return height;
    }

    /**
     * The stair's steps as solid boxes in cell space ({@code [0,1]}, 6 floats each: min x/y/z, max
     * x/y/z) for a placed facing — each step plate from the cell floor up to its top. Physics
     * collides with these, so a body meets exactly the treads {@link #maxHeightIn} describes.
     */
    public List<float[]> cellBoxes(com.openmason.engine.model.Facing facing) {
        int turns = facing == null ? 0 : facing.quarterTurns();
        List<float[]> out = new ArrayList<>(plates.size());
        for (Plate plate : plates) {
            float[] a = fromModelCell(turns, plate.minX(), plate.minZ());
            float[] b = fromModelCell(turns, plate.maxX(), plate.maxZ());
            out.add(new float[]{Math.min(a[0], b[0]), 0f, Math.min(a[1], b[1]),
                    Math.max(a[0], b[0]), plate.top(), Math.max(a[1], b[1])});
        }
        return out;
    }

    /** The stair's generic facing at a cell (its block meta); null when it has none (unturned). */
    public static com.openmason.engine.model.Facing facingAt(com.stonebreak.world.World world, long x, long y, long z) {
        return com.stonebreak.blocks.BlockMeta.facing(world.getRawBlockStateAt(x, y, z));
    }

    /**
     * Maps a point of the placed cell ({@code [0,1]} from its min corner) back into the authored model's cell
     * space - the inverse of the JOML {@code rotateY} by {@code quarterTurns} the renderer bakes into the stamp -
     * so shape lookups only ever need the one un-rotated profile.
     */
    static float[] toModelCell(int quarterTurns, float cellX, float cellZ) {
        float u = cellX - 0.5f;
        float v = cellZ - 0.5f;
        float[] r = switch (Math.floorMod(quarterTurns, 4)) {
            case 0 -> new float[]{u, v};
            case 1 -> new float[]{-v, u};
            case 2 -> new float[]{-u, -v};
            default -> new float[]{v, -u};
        };
        return new float[]{r[0] + 0.5f, r[1] + 0.5f};
    }

    /** Inverse of {@link #toModelCell}: the model point turned forward by {@code quarterTurns}. */
    static float[] fromModelCell(int quarterTurns, float modelX, float modelZ) {
        float u = modelX - 0.5f;
        float v = modelZ - 0.5f;
        float[] r = switch (Math.floorMod(quarterTurns, 4)) {
            case 0 -> new float[]{u, v};
            case 1 -> new float[]{v, -u};
            case 2 -> new float[]{-u, -v};
            default -> new float[]{-v, u};
        };
        return new float[]{r[0] + 0.5f, r[1] + 0.5f};
    }

    private static float clampToCell(float v) {
        return Math.clamp(v, 0f, 1f);
    }

    // ------------------------------------------------------------------
    // Model extraction
    // ------------------------------------------------------------------

    private static StairShape build(BlockType type) {
        try {
            BlockRegistry.BlockEntry entry = BlockRegistry.getInstance().getById(type.getId()).orElse(null);
            SBOParseResult sbo = entry != null ? entry.sboData() : null;
            ParsedMeshData mesh = sbo != null ? sbo.meshData() : null;
            if (mesh == null || !mesh.hasGeometry() || mesh.indices() == null) {
                logger.warn("No SBO geometry for {} — it collides as a full cube", type.name());
                return FULL_CUBE;
            }

            // Same classification the chunk mesher uses, so the collidable
            // steps are exactly the surfaces drawn facing up.
            StampNormalComputer.ProcessedMesh processed = StampNormalComputer.compute(
                    mesh.vertices(), mesh.texCoords(), mesh.indices());
            float[] verts = processed.vertices();
            int[] faces = processed.triangleFaces();

            List<Plate> plates = new ArrayList<>();
            for (int tri = 0; tri < faces.length; tri++) {
                if (faces[tri] != StampFaceConventions.MMS_TOP) {
                    continue;
                }
                int base = tri * 9;
                float top = verts[base + 1] + 0.5f;
                if (top <= 0f) {
                    continue; // a surface at or below the cell floor holds nothing up
                }
                float minX = Math.min(verts[base], Math.min(verts[base + 3], verts[base + 6])) + 0.5f;
                float maxX = Math.max(verts[base], Math.max(verts[base + 3], verts[base + 6])) + 0.5f;
                float minZ = Math.min(verts[base + 2], Math.min(verts[base + 5], verts[base + 8])) + 0.5f;
                float maxZ = Math.max(verts[base + 2], Math.max(verts[base + 5], verts[base + 8])) + 0.5f;
                plates.add(new Plate(minX, minZ, maxX, maxZ, Math.min(top, 1f)));
            }

            if (plates.isEmpty()) {
                logger.warn("{} has no upward-facing geometry — it collides as a full cube", type.name());
                return FULL_CUBE;
            }
            logger.info("Step profile for {}: {} step surface(s)", type.name(), plates.size());
            return new StairShape(List.copyOf(plates));
        } catch (Exception e) {
            logger.error("Failed to derive the step profile for {} — falling back to a full cube",
                    type.name(), e);
            return FULL_CUBE;
        }
    }
}
