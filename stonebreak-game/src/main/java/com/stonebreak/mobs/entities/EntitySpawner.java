package com.stonebreak.mobs.entities;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.World;
import com.stonebreak.world.lighting.BlockOpacity;
import com.stonebreak.world.operations.WorldConfiguration;
import com.openmason.engine.voxel.world.CubePos;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Server-side passive mob spawner. Authoritative under the two-world model — only the headless
 * server's spawner is ticked (see {@code ServerLevel.tick}); the client render world never owns
 * a live spawner.
 *
 * <p><b>Single source of truth.</b> Passive mobs (cow/chicken/sheep) are populated entirely by a
 * continuous, visibility-capped cycle — there is no per-chunk one-shot spawn. The population target
 * is a dynamic cap sized to the <i>visible</i> world: the number of loaded, feature-populated chunks
 * within each connected player's view distance. Depopulated areas refill toward the cap over
 * successive cycles and stop once it's reached, so the world self-balances instead of accumulating
 * mobs without bound.
 *
 * <p><b>Cap.</b> {@code cap = round(DENSITY_PER_CHUNK × eligibleChunks)} where {@code eligibleChunks}
 * is the de-duplicated union, over every player anchor, of the {@code (2r+1)²} chunk square around
 * the player ({@code r} = that player's view distance) that is currently resident and feature-
 * populated. The density is tuned so the default view distance (~289 chunks) targets ~35 passives.
 *
 * <p><b>Counting.</b> All population counts read {@link EntityManager#getAllEntitiesIncludingPending()}
 * so mobs queued earlier in the same tick (not yet promoted into the live list) are counted — this
 * is what stops a single cycle from overspawning past the cap.
 *
 * <p><b>Despawning.</b> A passive despawns when farther than its view radius (+margin) from
 * <i>every</i> anchor. The sweep also enforces the cap, thinning the in-range population from the
 * outside in (gradually, never within {@link #CAP_PROTECTION_RADIUS}).
 *
 * <p>Public API: {@link #update}, {@link #setSpawnAnchorSource}, {@link #isValidSpawnLocation},
 * {@link #forceSpawnEntity}, {@link #spawnCowHerd}, {@link #getSpawnStats}.
 */
public class EntitySpawner {

    // ─── Tuning ───────────────────────────────────────────────────────────────
    /** Seconds of sim time between continuous spawn cycles. Short so freshly-loaded areas fill quickly. */
    private static final float PASSIVE_SPAWN_INTERVAL_SECONDS = 10.0f;
    /** Seconds between despawn sweeps; no need to scan every update. */
    private static final float DESPAWN_CHECK_INTERVAL_SECONDS = 1.0f;

    /**
     * Target passive density: ~35 mobs per the ~289-chunk default view area (vanilla-like spawn
     * area = a 17×17 chunk square). The cap scales linearly with the visible chunk count, so larger
     * render distances yield proportionally more animals.
     */
    private static final float DENSITY_PER_CHUNK = 35.0f / 289.0f;

    /** Continuous spawns must land at least this far from the target player. */
    private static final int MIN_SPAWN_DISTANCE = 24;
    /** A pack is this many mobs of one type, clustered around a found spot. */
    private static final int MIN_PACK = 2;
    private static final int MAX_PACK = 4;
    /** Horizontal spread (blocks) of pack members around the pack's anchor spot. */
    private static final int PACK_SPREAD = 5;
    /** Hard bound on spawns attempted per cycle, so one cycle can't stall the tick. */
    private static final int MAX_SPAWN_PER_CYCLE = 16;
    /**
     * The Shade holds this share of the animals anywhere else: its chunks count this much toward the
     * cap, and a pack whose spot falls in it goes ahead only this often. The woods belong to the Vestiges.
     */
    static final float SHADE_PASSIVE_SHARE = 0.1f;
    /** Chunks {@link #chunkWeights} remembers before it is cleared and starts over. */
    private static final int CHUNK_WEIGHT_CAPACITY = 16384;

    /** Mobs nearer than this to any player are never cap-culled (so animals don't vanish in your face). */
    private static final int CAP_PROTECTION_RADIUS = 16;
    /** Cap-driven despawns per sweep — drains a flooded world smoothly instead of popping a herd at once. */
    private static final int MAX_CAP_DESPAWNS_PER_SWEEP = 8;
    /** Slack (blocks) beyond a player's view radius before a mob is distance-despawned. */
    private static final int DESPAWN_MARGIN_BLOCKS = 16;

    /** The passive types this spawner manages. */
    private static final EntityType[] PASSIVE_SPAWN_TYPES =
            {EntityType.COW, EntityType.CHICKEN, EntityType.SHEEP, EntityType.GOOSE};

    /** Cow texture variants — delegates to EntityType to kill duplication. */
    private static final String[] COW_TEXTURE_VARIANTS = EntityType.COW.getTextureVariants();

    // ─── Collaborators ────────────────────────────────────────────────────────
    private final World world;
    private final EntityManager entityManager;
    private final Random random = new Random();
    /**
     * Each chunk's weight toward the cap ({@link #packChance} at its centre), remembered: a biome
     * lookup runs the noise and the height map, the despawn sweep asks about every chunk in view
     * each second, and a chunk's biome never changes.
     */
    private final Map<CubePos, Float> chunkWeights = new HashMap<>();

    /**
     * Supplier of spawn anchors (player position + that player's view distance) used to size the
     * cap and to place/despawn mobs. Injected by the world owner so this class doesn't reach into
     * the network layer. Defaults to no anchors (nothing spawns or despawns) until an owner says
     * where its players are — never the client's {@code Game.getPlayer()}, which is another
     * thread's state on the server tick (#340).
     */
    private volatile Supplier<List<SpawnAnchor>> anchorSource = EntitySpawner::noAnchors;

    private float spawnTimer = 0f;
    private float despawnTimer = 0f;

    /** Night-time goblin bands; shares this spawner's anchors and site finders. */
    private final HostileSpawner hostileSpawner;

    /**
     * A point of interest for spawning: a player's position and the view distance (in chunks) they
     * have loaded around it. The view distance defines both the eligible-chunk square and the
     * spawn/despawn radius for this anchor. {@code spawnsMobs} is false for a dead player: its area
     * still bounds despawning, but no new mobs are placed around the corpse. {@code playerId} tells
     * one player's anchor from the next across snapshots ({@link #NO_PLAYER} when nobody owns it).
     */
    public record SpawnAnchor(Vector3dc position, int viewDistanceChunks, boolean spawnsMobs, int playerId) {
        public static final int NO_PLAYER = -1;

        public SpawnAnchor(Vector3dc position, int viewDistanceChunks, boolean spawnsMobs) {
            this(position, viewDistanceChunks, spawnsMobs, NO_PLAYER);
        }

        public SpawnAnchor(Vector3dc position, int viewDistanceChunks) {
            this(position, viewDistanceChunks, true);
        }
    }

    public EntitySpawner(World world, EntityManager entityManager) {
        this.world = world;
        this.entityManager = entityManager;
        this.hostileSpawner = new HostileSpawner(this, entityManager, random);
    }

    /** The world spawns are placed in. */
    World world() {
        return world;
    }

    /**
     * Replaces the "is it night?" source the hostile spawner checks. The server wires its own
     * clock; the default reads the client's.
     */
    public void setNightSource(java.util.function.BooleanSupplier isNight) {
        hostileSpawner.setNightSource(isNight);
    }

    /**
     * Replaces the spawn-anchor source. Server-side wiring (the integrated server) supplies one
     * that enumerates every connected player with its reported view distance.
     */
    public void setSpawnAnchorSource(Supplier<List<SpawnAnchor>> source) {
        this.anchorSource = (source != null) ? source : EntitySpawner::noAnchors;
    }

    private static List<SpawnAnchor> noAnchors() {
        return Collections.emptyList();
    }

    // ─── Tick loop ────────────────────────────────────────────────────────────

    /**
     * Per-tick update. Only the authoritative server world ever calls this (the client render
     * world's spawner is never ticked), so no host/client guard is needed here.
     */
    public void update(float deltaTime) {
        spawnTimer += deltaTime;
        if (spawnTimer >= PASSIVE_SPAWN_INTERVAL_SECONDS) {
            spawnTimer = 0f;
            performContinuousSpawning();
        }
        despawnTimer += deltaTime;
        if (despawnTimer >= DESPAWN_CHECK_INTERVAL_SECONDS) {
            despawnTimer = 0f;
            checkDespawning();
        }
        hostileSpawner.update(deltaTime);
    }

    // ─── Cap math ─────────────────────────────────────────────────────────────

    /**
     * The passive-mob cap for a given eligible AREA, counted in 16x16-block chunk units (one READY
     * 32x32 cube column = {@link #CHUNKS_PER_COLUMN} units), so the density keeps its meaning.
     */
    static int computeCap(int eligibleChunks) {
        return Math.round(DENSITY_PER_CHUNK * eligibleChunks);
    }

    /** 16x16 chunk units of area in one 32x32 cube column. */
    static final int CHUNKS_PER_COLUMN = (WorldConfiguration.CUBE_EDGE / 16) * (WorldConfiguration.CUBE_EDGE / 16);

    /**
     * The eligible area within view distance of any anchor, in 16x16 chunk units: the de-duplicated
     * cube columns ({@code 32x32}) overlapping each anchor's view square that are READY
     * ({@link World#isColumnReady}: band cubes installed, populated and meshed) — never generates, so it
     * measures the currently visible area, not the server's growing residency set. A Shade column counts
     * only {@link #SHADE_PASSIVE_SHARE} of its area.
     */
    private int countEligibleChunks(List<SpawnAnchor> anchors) {
        Set<CubePos> eligible = new HashSet<>();
        float weight = 0f;
        for (SpawnAnchor anchor : anchors) {
            long radius = (long) anchor.viewDistanceChunks() * 16L;
            long px = (long) Math.floor(anchor.position().x());
            long pz = (long) Math.floor(anchor.position().z());
            long minCx = Math.floorDiv(px - radius, WorldConfiguration.CUBE_EDGE);
            long maxCx = Math.floorDiv(px + radius, WorldConfiguration.CUBE_EDGE);
            long minCz = Math.floorDiv(pz - radius, WorldConfiguration.CUBE_EDGE);
            long maxCz = Math.floorDiv(pz + radius, WorldConfiguration.CUBE_EDGE);
            for (long cx = minCx; cx <= maxCx; cx++) {
                for (long cz = minCz; cz <= maxCz; cz++) {
                    // A column key: y is irrelevant (cube columns are 2D), the triple is still a full key.
                    CubePos key = new CubePos(cx, 0, cz);
                    if (!eligible.contains(key) && world.isColumnReady(cx, cz)) {
                        eligible.add(key);
                        weight += chunkWeight(cx, cz, key);
                    }
                }
            }
        }
        return Math.round(weight * CHUNKS_PER_COLUMN);
    }

    private float chunkWeight(long cx, long cz, CubePos key) {
        Float known = chunkWeights.get(key);
        if (known != null) {
            return known;
        }
        long half = WorldConfiguration.CUBE_EDGE / 2;
        float weight = packChance(world, new Vector3d(cx * WorldConfiguration.CUBE_EDGE + half, 0,
                cz * WorldConfiguration.CUBE_EDGE + half));
        // No terrain yet answers "not Shade" for now, not for good.
        if (world.terrain() != null) {
            if (chunkWeights.size() >= CHUNK_WEIGHT_CAPACITY) {
                chunkWeights.clear();
            }
            chunkWeights.put(key, weight);
        }
        return weight;
    }


    // ─── Continuous spawning (the only spawn path) ────────────────────────────

    private void performContinuousSpawning() {
        List<SpawnAnchor> anchors = spawningAnchors(collectAnchors());
        if (anchors.isEmpty()) {
            return;
        }
        int cap = computeCap(countEligibleChunks(anchors));
        if (cap <= 0) {
            return;
        }
        int active = passivesWithinView(anchors).size();
        int deficit = Math.min(cap - active, MAX_SPAWN_PER_CYCLE);
        if (deficit <= 0) {
            return;
        }

        // Local running tally: mobs spawned this cycle won't appear in the live list until the next
        // update() promotes them, so we count them here to avoid overshooting the cap.
        int spawned = 0;
        int maxAttempts = deficit * 4 + 8;
        for (int attempt = 0; attempt < maxAttempts && spawned < deficit; attempt++) {
            SpawnAnchor anchor = anchors.get(random.nextInt(anchors.size()));
            Vector3d spot = findSpawnNear(anchor.position(), anchor.viewDistanceChunks() * 16);
            if (spot == null || random.nextFloat() >= packChance(world, spot)) {
                continue;
            }
            spawned += spawnPack(spot, deficit - spawned);
        }
    }

    /** Odds a passive pack spawns at {@code spot}: always, but seldom in the Shade. */
    static float packChance(World world, Vector3dc spot) {
        return HostileSpawnRule.isShade(world, spot) ? SHADE_PASSIVE_SHARE : 1f;
    }

    /** Spawns a small clustered pack of one random passive type around {@code spot}; returns the count placed. */
    private int spawnPack(Vector3dc spot, int remaining) {
        EntityType type = PASSIVE_SPAWN_TYPES[random.nextInt(PASSIVE_SPAWN_TYPES.length)];
        int packSize = Math.min(remaining, MIN_PACK + random.nextInt(MAX_PACK - MIN_PACK + 1));
        int placed = 0;
        for (int i = 0; i < packSize; i++) {
            Vector3dc pos = (i == 0) ? spot : jitterStandable(spot);
            if (pos != null && isValidSpawnLocation(pos, type) && spawnPassiveMob(type, pos) != null) {
                placed++;
            }
        }
        return placed;
    }

    /** A standable spot within {@link #PACK_SPREAD} blocks of {@code center}, or null. */
    Vector3d jitterStandable(Vector3dc center) {
        long x = (long) Math.floor(center.x()) + random.nextInt(PACK_SPREAD * 2 + 1) - PACK_SPREAD;
        long z = (long) Math.floor(center.z()) + random.nextInt(PACK_SPREAD * 2 + 1) - PACK_SPREAD;
        return findStandableColumn(x, z);
    }

    // ─── Despawning ───────────────────────────────────────────────────────────

    private void checkDespawning() {
        List<SpawnAnchor> anchors = collectAnchors();
        if (anchors.isEmpty()) {
            return;
        }

        // Distance despawn: cull anything beyond view radius (+margin) of EVERY anchor. These are
        // off-screen, so removing them causes no visible pop.
        List<Entity> survivors = new ArrayList<>();
        for (Entity mob : allPassives()) {
            if (!withinAnyViewRadius(mob.getPosition(), anchors, DESPAWN_MARGIN_BLOCKS)) {
                entityManager.removeEntity(mob);
            } else {
                survivors.add(mob);
            }
        }

        // Cap cull: if the in-range population still exceeds the dynamic cap, thin it from the
        // outside in — farthest from any anchor first, never within CAP_PROTECTION_RADIUS, and only
        // a few per sweep so a flooded world drains smoothly rather than a whole herd vanishing.
        int cap = computeCap(countEligibleChunks(anchors));
        int excess = survivors.size() - cap;
        if (excess <= 0) {
            return;
        }
        survivors.sort((a, b) -> Double.compare(
                nearestAnchorDistance(b.getPosition(), anchors),
                nearestAnchorDistance(a.getPosition(), anchors)));
        int culled = 0;
        for (Entity mob : survivors) {
            if (excess <= 0 || culled >= MAX_CAP_DESPAWNS_PER_SWEEP) {
                break;
            }
            if (mob.isCommandSpawned()) {
                continue;
            }
            if (nearestAnchorDistance(mob.getPosition(), anchors) <= CAP_PROTECTION_RADIUS) {
                continue;
            }
            entityManager.removeEntity(mob);
            excess--;
            culled++;
        }
    }

    // ─── Population queries (count queued spawns too) ─────────────────────────

    /** All live + just-queued passive mobs. */
    private List<Entity> allPassives() {
        List<Entity> out = new ArrayList<>();
        for (Entity e : entityManager.getAllEntitiesIncludingPending()) {
            if (e.isAlive() && isPassive(e.getType())) {
                out.add(e);
            }
        }
        return out;
    }

    /** Passive mobs within view radius of any anchor (the "visible" population the cap targets). */
    private List<Entity> passivesWithinView(List<SpawnAnchor> anchors) {
        List<Entity> out = new ArrayList<>();
        for (Entity mob : allPassives()) {
            if (withinAnyViewRadius(mob.getPosition(), anchors, 0)) {
                out.add(mob);
            }
        }
        return out;
    }

    private static boolean isPassive(EntityType type) {
        return type == EntityType.COW || type == EntityType.CHICKEN
                || type == EntityType.SHEEP || type == EntityType.GOOSE;
    }

    private static boolean withinAnyViewRadius(Vector3dc point, List<SpawnAnchor> anchors, int extraBlocks) {
        for (SpawnAnchor anchor : anchors) {
            double radius = anchor.viewDistanceChunks() * 16.0 + extraBlocks;
            if (point.distance(anchor.position()) <= radius) {
                return true;
            }
        }
        return false;
    }

    private static double nearestAnchorDistance(Vector3dc point, List<SpawnAnchor> anchors) {
        double best = Double.POSITIVE_INFINITY;
        for (SpawnAnchor anchor : anchors) {
            double d = point.distance(anchor.position());
            if (d < best) {
                best = d;
            }
        }
        return best;
    }

    List<SpawnAnchor> collectAnchors() {
        List<SpawnAnchor> result = anchorSource.get();
        return result != null ? result : Collections.emptyList();
    }

    /** The anchors new mobs may be placed around (live players only). */
    static List<SpawnAnchor> spawningAnchors(List<SpawnAnchor> anchors) {
        List<SpawnAnchor> out = new ArrayList<>(anchors.size());
        for (SpawnAnchor anchor : anchors) {
            if (anchor.spawnsMobs()) {
                out.add(anchor);
            }
        }
        return out;
    }

    // ─── Spawn-location finders ───────────────────────────────────────────────

    /**
     * Picks a random point on a ring around {@code center} (between {@link #MIN_SPAWN_DISTANCE} and
     * {@code maxRadiusBlocks}) and finds a valid standable column there. Returns null if the target
     * chunk isn't resident + feature-populated, or no standable column exists.
     */
    Vector3d findSpawnNear(Vector3dc center, int maxRadiusBlocks) {
        int outer = Math.max(maxRadiusBlocks, MIN_SPAWN_DISTANCE + 1);
        double angle = random.nextFloat() * (Math.PI * 2);
        double distance = MIN_SPAWN_DISTANCE + random.nextFloat() * (outer - MIN_SPAWN_DISTANCE);
        long x = (long) Math.floor(center.x() + Math.cos(angle) * distance);
        long z = (long) Math.floor(center.z() + Math.sin(angle) * distance);
        return findStandableColumn(x, z);
    }

    /**
     * The sky-exposed standable position in the column at {@code (x,z)}, or null.
     *
     * <p>The stand height comes from surface tracker (cv_surface_y), which stores
     * {@code topOpaqueY + 1} per column — exactly a mob's feet position on the surface. Reusing it
     * beats re-deriving the height from the terrain generator: it costs no I/O on the server tick
     * (a {@code terrain().getFinalTerrainHeightAt} call can block on a diffusion tile fetch), and it
     * describes the world as it actually is — post-carve, with features placed and player edits
     * applied — rather than the generator's pre-carve column height. Deliberately height-agnostic:
     * the surface Y is a property of the terrain, never a constant in this class.
     *
     * <p>Gated on the chunk being resident + feature-populated so mobs never land on
     * unloaded/half-baked terrain where they'd fall through the world.
     */
    private Vector3d findStandableColumn(long x, long z) {
        if (!world.isColumnReadyAt(x, z)) {
            return null;
        }
        // The native surface tracker: first free y above the topmost sky-opaque block. Water is not
        // sky-opaque, so over a lake this is the bed — isStandable then rejects it (water is not
        // body space), which is what keeps land mobs off the water.
        long surface = world.surfaceY(x, z);
        if (surface <= WorldConfiguration.MIN_Y || surface >= WorldConfiguration.MAX_Y) {
            return null;
        }
        if (!isStandable(surface, y -> world.getBlockAt(x, y, z))) {
            return null;
        }
        return new Vector3d(x + 0.5, surface, z + 0.5);
    }

    /** Column block lookup, injected so the standability rule is testable without a live World. */
    @FunctionalInterface
    interface ColumnBlocks {
        BlockType at(long y);
    }

    /**
     * True if a passive mob can stand with its feet at {@code standY} — solid footing below, two
     * cells of body space at and above it. The single gate shared by the spawn finder and
     * {@link #isValidSpawnLocation}, so a spot can't be found and then rejected.
     */
    static boolean isStandable(long standY, ColumnBlocks column) {
        if (standY <= WorldConfiguration.MIN_Y || standY + 1 >= WorldConfiguration.MAX_Y) return false;
        return isGround(column.at(standY - 1))
            && isPassable(column.at(standY))
            && isPassable(column.at(standY + 1));
    }

    /**
     * Standable footing: occludes sky, and is not a tree trunk. {@link BlockOpacity#isOpaque}
     * already excludes air, water, ice, snow, flowers and leaves, so the only way to land on a tree
     * is its trunk top — {@code isLog} closes that.
     */
    private static boolean isGround(BlockType b) {
        return b != null && BlockOpacity.isOpaque(b) && !b.isLog();
    }

    /** Body space: air, or the non-colliding cover a mob stands in (flowers, snow layers). */
    private static boolean isPassable(BlockType b) {
        return b == null || b == BlockType.AIR || b.isFlower() || b == BlockType.SNOW;
    }

    // ─── Validation ───────────────────────────────────────────────────────────

    /**
     * Validates a candidate spawn position for the given type. Public so tools and commands can
     * reuse the same gate.
     */
    public boolean isValidSpawnLocation(Vector3dc position, EntityType type) {
        long x = (long) Math.floor(position.x());
        long y = (long) Math.floor(position.y());
        long z = (long) Math.floor(position.z());
        return switch (type) {
            case COW, CHICKEN, SHEEP, GOOSE, GOBLIN, VESTIGE,
                 DIRE_VULTURE, DIRE_VULTURE_CHICK -> isValidGroundSpawn(x, y, z, position);
            default -> false;
        };
    }

    private boolean isValidGroundSpawn(long x, long y, long z, Vector3dc position) {
        return isStandable(y, yy -> world.getBlockAt(x, yy, z)) && !isOvercrowded(position);
    }

    private boolean isOvercrowded(Vector3dc position) {
        return entityManager.getEntitiesInRange(position, 5.0f).size() >= 3;
    }

    // ─── Spawning primitives ──────────────────────────────────────────────────

    private Entity spawnPassiveMob(EntityType type, Vector3dc position) {
        if (type == EntityType.COW) {
            String variant = COW_TEXTURE_VARIANTS[random.nextInt(COW_TEXTURE_VARIANTS.length)];
            return entityManager.spawnCowWithVariant(position, variant);
        }
        return entityManager.spawnEntity(type, position);
    }

    // ─── Backwards-compatible public helpers ──────────────────────────────────

    /** Spawns a herd near {@code center} for commands/testing — bypasses the spawn cycle. */
    public void spawnCowHerd(Vector3dc center, int count) {
        int spawned = 0;
        for (int attempt = 0; attempt < count * 5 && spawned < count; attempt++) {
            float ox = (random.nextFloat() - 0.5f) * 16.0f;
            float oz = (random.nextFloat() - 0.5f) * 16.0f;
            long x = (long) Math.floor(center.x() + ox);
            long z = (long) Math.floor(center.z() + oz);

            Vector3d pos = findStandableColumn(x, z);
            if (pos == null || !isValidSpawnLocation(pos, EntityType.COW)) continue;

            String variant = COW_TEXTURE_VARIANTS[random.nextInt(COW_TEXTURE_VARIANTS.length)];
            Entity cow = entityManager.spawnCowWithVariant(pos, variant);
            if (cow != null) {
                cow.setCommandSpawned(true);
                spawned++;
            }
        }
    }

    /** Test/command hook — unconditional spawn, no validation. */
    public Entity forceSpawnEntity(EntityType type, Vector3dc position) {
        Entity entity = entityManager.spawnEntity(type, position);
        if (entity != null) {
            entity.setCommandSpawned(true);
        }
        return entity;
    }

    public String getSpawnStats() {
        int cows = entityManager.getEntitiesByType(EntityType.COW).size();
        int chickens = entityManager.getEntitiesByType(EntityType.CHICKEN).size();
        int sheep = entityManager.getEntitiesByType(EntityType.SHEEP).size();
        int geese = entityManager.getEntitiesByType(EntityType.GOOSE).size();
        int cap = computeCap(countEligibleChunks(collectAnchors()));
        return String.format("Cows: %d | Chickens: %d | Sheep: %d | Geese: %d | Cap: %d | Next cycle: %.1fs",
                cows, chickens, sheep, geese, cap, PASSIVE_SPAWN_INTERVAL_SECONDS - spawnTimer);
    }
}
