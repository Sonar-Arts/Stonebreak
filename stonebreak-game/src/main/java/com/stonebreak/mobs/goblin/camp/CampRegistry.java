package com.stonebreak.mobs.goblin.camp;

import com.stonebreak.util.BlockPos;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.campfire.CampAnchor;
import com.stonebreak.blocks.campfire.CampfireRegistry;
import com.stonebreak.items.ItemStack;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.pack.GoblinPack;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.SimBlockEdits;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3i;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The goblin camps of one authoritative world — those whose fires are loaded. A camp lives with its
 * fire ({@link CampAnchor}): it thaws when the fire's cube loads, its goblins brought back where
 * they stood (round the fire, for those with no spot); it freezes into that cube when it unloads;
 * it disbands when the fire goes out.
 *
 * <p><b>Saving.</b> A camp is a {@link CampRecord} in its fire's cube blob
 * ({@link CampSectionCodec#SECTION}), one section for every camp whose fire is in that cube. It is
 * written at save points and when the cube unloads — never on a timer, never into the fire's state
 * string (which is echoed to every client) — and an unchanged section leaves the cube clean. A
 * camp that ends (dies out, moves on, loses its fire) rewrites its cube's section at once.
 *
 * <p>A camp's data carries the world tick it stands at. A thawed camp lives through its time away
 * once ({@link GoblinCamp#catchUpTo}) — on its first tick with its stash in reach, its chest bound
 * — and until then it is held: its goblins come back, but it neither eats, grows nor builds, so no
 * stretch of time is lived twice.
 */
public final class CampRegistry implements CampAnchor {

    private static final Logger LOGGER = LoggerFactory.getLogger(CampRegistry.class);

    /** No night band spawns this close to a camp: its land is the camp's own. */
    public static final float TERRITORY = 48.0f;
    /** Seconds between writes of each camp's chest and rack (only when changed), so clients see them fill. */
    static final float SAVE_INTERVAL = 1.0f;
    /** Goblins brought back per camp per tick, so a big camp thaws over a few ticks. */
    static final int THAW_PER_TICK = 4;
    /** Seconds between pieces of building — a camp goes up a little at a time. */
    static final float BUILD_INTERVAL = 5.0f;
    /** An enemy — a player, or a goblin not of the camp — this near the fire stops all building. */
    static final float ENEMY_RADIUS = 16.0f;
    /** How far round the fire a camp's goblins amble at rest, in columns. */
    static final int HOME_GROUND_RADIUS = 6;
    /** ...and how far above or below the fire: never down a drop they could not climb back up. */
    static final int HOME_GROUND_RISE = 1;
    /** Most cells of home ground kept per camp. */
    static final int HOME_GROUND_CELLS = 400;
    /** Seconds between each camp's look round for a rival to raid. */
    static final float RAID_PLAN_INTERVAL = 30.0f;
    /**
     * Seconds a thawed camp waits for its chest's chunk before catching up without it, from what
     * it holds outside the chest.
     */
    static final float CATCH_UP_WAIT_SECONDS = 10.0f;
    /**
     * Seconds a thawing camp waits for the cubes its goblins stood in before it brings the rest out
     * at the fire.
     */
    static final float SPOT_WAIT_SECONDS = 10.0f;
    /** Seconds a camp's walk out to the sky is trusted before it is worked out again. */
    static final float WALKWAY_REFRESH_SECONDS = 60.0f;
    /** Seconds between surveys of a camp's home ground (sooner when something round it broke). */
    static final float HOME_GROUND_REFRESH_SECONDS = 30.0f;
    /** How far a migrating camp treks before it looks for a new site. */
    static final float MIGRATE_DISTANCE = 56.0f;

    private final World world;
    private final Map<BlockPos, GoblinCamp> camps = new LinkedHashMap<>();
    /** The camps by the cube their fire stands in: what each cube's section holds. */
    private final Map<CubePos, List<GoblinCamp>> byCube = new HashMap<>();
    /** Seconds each thawed camp has waited for its chest to catch up. */
    private final Map<BlockPos, Float> heldFor = new HashMap<>();
    /** Seconds each thawing camp has waited for the cubes its goblins stood in. */
    private final Map<BlockPos, Float> spotWait = new HashMap<>();
    private final java.util.Random random;
    private float saveTimer;
    private float buildTimer = BUILD_INTERVAL;
    private float raidTimer = RAID_PLAN_INTERVAL;

    public CampRegistry(World world) {
        this.world = world;
        this.random = com.stonebreak.world.WorldRandom.of(world).stream("camps");
        CampfireRegistry fires = world.getCampfireRegistry();
        if (fires != null) {
            fires.setAnchor(this);
        }
    }

    public Collection<GoblinCamp> camps() {
        return Collections.unmodifiableCollection(camps.values());
    }

    /** Whether any camp's fire is within {@code radius} of {@code pos}. */
    public boolean campWithin(Vector3dc pos, float radius) {
        float r2 = radius * radius;
        for (BlockPos f : camps.keySet()) {
            float dx = (float) (f.x() + 0.5 - pos.x());
            float dy = (float) (f.y() - pos.y());
            float dz = (float) (f.z() + 0.5 - pos.z());
            if (dx * dx + dy * dy + dz * dz <= r2) {
                return true;
            }
        }
        return false;
    }

    /**
     * {@code founder}'s band makes camp: lights a fire at {@code site} and settles round it.
     *
     * @return the new camp, or {@code null} when the fire could not be lit there
     */
    public GoblinCamp found(Goblin founder, Vector3i site) {
        if (!SimBlockEdits.set(world, site.x, site.y, site.z, BlockType.CAMPFIRE)) {
            return null;
        }
        BlockPos fire = new BlockPos(site.x, site.y, site.z);
        world.getCampfireRegistry().onBlockPlaced(world, site.x, site.y, site.z);
        GoblinCamp camp = new GoblinCamp(fire);
        camp.adopt(founder.pack());
        track(camp);
        return camp;
    }

    /** Runs every camp for a tick: brings goblins back, eats, shows clients its stores, buries the dead ones. */
    public void tick(float dt) {
        saveTimer -= dt;
        boolean saveNow = saveTimer <= 0.0f;
        if (saveNow) {
            saveTimer = SAVE_INTERVAL;
        }
        buildTimer -= dt;
        boolean buildNow = buildTimer <= 0.0f;
        if (buildNow) {
            buildTimer = BUILD_INTERVAL;
        }
        raidTimer -= dt;
        boolean planRaids = raidTimer <= 0.0f;
        if (planRaids) {
            raidTimer = RAID_PLAN_INTERVAL;
        }
        List<BlockPos> dead = null;
        List<GoblinCamp> leaving = null;
        for (GoblinCamp camp : camps.values()) {
            if (camp.readyToRaid(dt) && planRaids) {
                planRaid(camp);
            }
            if (buildNow) {
                if (camp.offlineSince() < 0) { // held: its repair wait is counted in the catch-up
                    build(camp);
                }
                if (camp.homeGroundAge() >= HOME_GROUND_REFRESH_SECONDS) {
                    surveyHomeGround(camp);
                }
            }
            thaw(camp, dt);
            keepChest(camp, dt);
            keepRack(camp, buildNow);
            if (caughtUp(camp, dt)) {
                var fireState = world.getCampfireRegistry().get(camp.fire());
                camp.setOnFire(fireState != null ? fireState.contents() : List.of());
                camp.tick(dt, random);
            }
            if (camp.population() == 0) {
                if (dead == null) {
                    dead = new ArrayList<>();
                }
                dead.add(camp.fire());
            } else if (camp.offlineSince() < 0 && loaded(camp.fire()) && camp.shouldMigrate()) {
                if (leaving == null) {
                    leaving = new ArrayList<>();
                }
                leaving.add(camp);
            } else if (saveNow) {
                persistStores(camp);
            }
        }
        if (leaving != null) {
            for (GoblinCamp camp : leaving) {
                migrate(camp);
            }
        }
        if (dead != null) {
            for (BlockPos fire : dead) {
                // Every goblin is dead: the fire stays, a camp no more.
                forget(fire);
            }
        }
    }

    /**
     * A camp goblin stranded away from home (WayHome) leaves the world and goes back on its camp's
     * roster, carrying its meat into the stash; the camp brings it back out at the fire.
     *
     * @return whether it was brought home (false: it has no camp)
     */
    public boolean bringHome(Goblin goblin) {
        GoblinCamp camp = goblin.pack().camp();
        if (camp == null || !camps.containsValue(camp)) {
            return false;
        }
        goblin.pack().leave(goblin); // first, so its removal is not taken for a second recall
        camp.recallHome(goblin);
        EntityManager entities = world.getEntityManager();
        if (entities != null) {
            entities.removeEntity(goblin);
        }
        return true;
    }

    /* ── CampAnchor: the fire's lifecycle ─────────────────────── */

    @Override
    public void cubeInstalled(Cube cube) {
        byte[] section = cube.blobSection(CampSectionCodec.SECTION);
        if (section == null) {
            return;
        }
        List<CampRecord> records;
        try {
            records = CampSectionCodec.decode(cube.pos(), section);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Dropping the unreadable goblin camps of cube {}: {}", cube.pos(), e.getMessage());
            cube.putBlobSection(CampSectionCodec.SECTION, null);
            return;
        }
        CampfireRegistry fires = world.getCampfireRegistry();
        boolean dropped = false;
        for (CampRecord record : records) {
            if (camps.containsKey(record.fire())) {
                continue; // already awake
            }
            if (fires != null && fires.get(record.fire()) == null) {
                LOGGER.warn("Goblin camp at {} has no fire any more; its {} goblins are lost",
                        record.fire(), record.goblins().size());
                dropped = true;
                continue;
            }
            // The clock may not be running yet (a world still pre-generating): the stamp is read on its first tick.
            track(record.toCamp());
        }
        if (dropped) {
            writeSection(cube);
        }
    }

    @Override
    public void legacyCamp(BlockPos fire, String campData) {
        if (!camps.containsKey(fire)) {
            track(LegacyCampCodec.decode(fire, campData)); // saved as a record at the next save point
        }
    }

    @Override
    public void cubeUnloading(Cube cube) {
        List<GoblinCamp> here = byCube.get(cube.pos());
        if (here == null) {
            return;
        }
        long now = world.worldTicks();
        EntityManager entities = world.getEntityManager();
        List<CampRecord> frozen = new ArrayList<>(here.size());
        for (GoblinCamp camp : new ArrayList<>(here)) {
            untrack(camp.fire());
            for (Goblin g : camp.members()) {
                g.pack().leave(g); // first, so its removal is not taken for a recall
                camp.recall(g);    // where it stands, as hurt as it is
                if (entities != null) {
                    entities.removeEntity(g);
                }
            }
            // The pockets just emptied into the chest; this runs before the cube is saved, so write it now.
            persistStores(camp);
            if (camp.population() > 0) {
                // Stamped now — or, never having caught up, still with the stamp it thawed with.
                frozen.add(CampRecord.of(camp, now));
            }
        }
        cube.putBlobSection(CampSectionCodec.SECTION, CampSectionCodec.encode(cube.pos(), frozen));
    }

    @Override
    public void cubeSaving(Cube cube) {
        if (byCube.containsKey(cube.pos())) {
            writeSection(cube);
        }
    }

    @Override
    public void extinguished(BlockPos fire) {
        GoblinCamp camp = forget(fire);
        if (camp == null) {
            return;
        }
        // The band breaks up: every survivor goes its own way, to join whatever pack it finds.
        for (GoblinPack pack : new ArrayList<>(camp.packs())) {
            for (Goblin g : new ArrayList<>(pack.members())) {
                new GoblinPack(g).recruit(g);
            }
            pack.setCamp(null);
        }
        // Those not in the world when it went out (away, or not yet back) are survivors too: they
        // come out at the dead fire as loners, like the rest.
        EntityManager entities = world.getEntityManager();
        if (entities != null) {
            int i = 0;
            for (GoblinRecord g = camp.pollWaiting(); g != null; g = camp.pollWaiting()) {
                entities.addEntity(g.spawn(world, spotNear(fire, i++)));
            }
        }
        // What the camp had outside its chest is left lying round the dead fire; the chest stays.
        Vector3d at = new Vector3d(fire.x() + 0.5, fire.y() + 0.5, fire.z() + 0.5);
        for (ItemStack s : camp.pouch().takeAll()) {
            DropUtil.createItemDrop(world, at, s);
        }
    }

    /**
     * The camp has gone hungry too long ({@link GoblinCamp#shouldMigrate}): its goblins pack up and
     * leave as one band. Those away come back first; every pack goes into the biggest; the band
     * carries off what meat it can (cooked first), the rest of the pouch is left lying, the chest
     * and the camp's pieces stay. The fire is put out, and the band treks
     * {@link #MIGRATE_DISTANCE} toward the last animal a hunt saw (any way, if none) before it
     * looks for a new site — never near the old one.
     *
     * @return the band, or {@code null} when nobody was in the world to go
     */
    GoblinPack migrate(GoblinCamp camp) {
        BlockPos fire = camp.fire();
        List<Goblin> members = camp.members();
        if (members.isEmpty()) {
            return null;
        }
        GoblinPack band = null;
        for (GoblinPack p : camp.packs()) {
            if (p.size() > 0 && (band == null || p.size() > band.size())) {
                band = p;
            }
        }
        EntityManager entities = world.getEntityManager();
        int i = 0;
        for (GoblinRecord record = camp.pollWaiting(); record != null; record = camp.pollWaiting()) {
            if (entities == null || band.size() >= GoblinPack.MAX_SIZE) {
                break; // no room: they are left behind with the cold fire
            }
            Goblin g = record.spawn(world, spotNear(fire, i++));
            entities.addEntity(g);
            band.recruit(g);
        }
        for (GoblinPack p : new ArrayList<>(camp.packs())) {
            if (p != band) {
                for (Goblin g : new ArrayList<>(p.members())) {
                    band.recruit(g);
                }
            }
        }
        // What it can carry goes with it; the chest is left as it is.
        takeAlong(camp.stash(), band);
        if (camp.rackStash() != null) {
            takeAlong(camp.rackStash(), band);
            world.getMeatRackRegistry().persist(world, camp.rack());
        }
        if (camp.chestBound()) {
            world.getChestRegistry().persist(world, camp.chest());
        }
        Vector3d at = new Vector3d(fire.x() + 0.5, fire.y() + 0.5, fire.z() + 0.5);
        for (ItemStack s : camp.pouch().takeAll()) {
            DropUtil.createItemDrop(world, at, s);
        }
        // Gone from the registry before the fire goes out, so the fire's going out breaks up nobody.
        forget(fire);
        for (GoblinPack p : new ArrayList<>(camp.packs())) {
            p.setCamp(null);
        }
        band.ledger().absorb(camp.ledger());
        if (world.getBlockAt(fire.x(), fire.y(), fire.z()) == BlockType.CAMPFIRE) {
            SimBlockEdits.set(world, fire.x(), fire.y(), fire.z(), BlockType.AIR);
        }
        band.migrate(fire, migrationGoal(camp));
        LOGGER.info("Goblin camp at {} moved on after {} empty hunts: {} goblins heading to {}",
                fire, camp.failedHunts(), band.size(), band.trek());
        return band;
    }

    /** {@link #MIGRATE_DISTANCE} from the fire toward the last animal seen, or a random way. */
    private Vector3d migrationGoal(GoblinCamp camp) {
        BlockPos fire = camp.fire();
        Vector3d seen = camp.lastPreySeen();
        double dx;
        double dz;
        if (seen != null && (Math.abs(seen.x - fire.x()) + Math.abs(seen.z - fire.z())) > 1.0) {
            dx = seen.x - fire.x();
            dz = seen.z - fire.z();
        } else {
            double angle = random.nextDouble() * Math.PI * 2.0;
            dx = Math.cos(angle);
            dz = Math.sin(angle);
        }
        double len = Math.sqrt(dx * dx + dz * dz);
        return new Vector3d(fire.x() + 0.5 + dx / len * MIGRATE_DISTANCE, fire.y(),
                fire.z() + 0.5 + dz / len * MIGRATE_DISTANCE);
    }

    /** Moves meat from {@code store} into the band's pockets, cooked first, as far as they have room. */
    private static void takeAlong(com.stonebreak.mobs.goblin.food.StackFoodStore store, GoblinPack band) {
        ItemStack[] slots = store.slots();
        for (boolean cookedPass : new boolean[] {true, false}) {
            for (ItemStack s : slots) {
                if (s == null || s.isEmpty() || !com.stonebreak.items.FoodRules.isMeat(s.getItem())
                        || com.stonebreak.items.FoodRules.goblinEdible(s.getItem()) != cookedPass) {
                    continue;
                }
                for (Goblin g : band.members()) {
                    if (s.isEmpty()) {
                        break;
                    }
                    ItemStack left = g.inventory().add(s.copy());
                    s.setCount(left == null ? 0 : left.getCount());
                }
            }
        }
    }

    /* ── Helpers ─────────────────────────────────────────────── */

    private void track(GoblinCamp camp) {
        camps.put(camp.fire(), camp);
        byCube.computeIfAbsent(cubeOf(camp.fire()), c -> new ArrayList<>(1)).add(camp);
    }

    private GoblinCamp untrack(BlockPos fire) {
        GoblinCamp camp = camps.remove(fire);
        heldFor.remove(fire);
        spotWait.remove(fire);
        if (camp != null) {
            CubePos cube = cubeOf(fire);
            List<GoblinCamp> here = byCube.get(cube);
            if (here != null && here.remove(camp) && here.isEmpty()) {
                byCube.remove(cube);
            }
        }
        return camp;
    }

    /** The camp at {@code fire} is no more: it leaves the registry, and its cube's section with it. */
    private GoblinCamp forget(BlockPos fire) {
        GoblinCamp camp = untrack(fire);
        if (camp != null) {
            Cube cube = world.getCubeAt(fire.x(), fire.y(), fire.z());
            if (cube != null) {
                writeSection(cube);
            }
        }
        return camp;
    }

    /** Writes the camps whose fires stand in {@code cube} into its section, as they stand now. */
    private void writeSection(Cube cube) {
        List<GoblinCamp> here = byCube.get(cube.pos());
        List<CampRecord> records = new ArrayList<>(here != null ? here.size() : 0);
        if (here != null) {
            long now = world.worldTicks();
            for (GoblinCamp camp : here) {
                if (camp.population() > 0) {
                    records.add(CampRecord.of(camp, now));
                }
            }
        }
        cube.putBlobSection(CampSectionCodec.SECTION, CampSectionCodec.encode(cube.pos(), records));
    }

    private static CubePos cubeOf(BlockPos p) {
        return CubePos.ofBlock(p.x(), p.y(), p.z());
    }

    /**
     * Whether {@code camp} owes no time from a thaw — lives through it now if its stash is in reach
     * (its chest bound, or it has none) or it has waited {@link #CATCH_UP_WAIT_SECONDS} for it — and
     * may run. Until the next save point writes the camp, its section still holds the stamp it thawed
     * with — and the stash it had then — so a crash in between lives the same stretch again from the
     * same start, never twice over.
     */
    private boolean caughtUp(GoblinCamp camp, float dt) {
        if (camp.offlineSince() < 0) {
            return true;
        }
        BlockPos fire = camp.fire();
        boolean stashInReach = camp.chest() == null || camp.chestBound();
        if (!stashInReach && heldFor.merge(fire, dt, Float::sum) < CATCH_UP_WAIT_SECONDS) {
            return false;
        }
        heldFor.remove(fire);
        long since = camp.offlineSince();
        int before = camp.population();
        float seconds = camp.catchUpTo(world.worldTicks(), random); // no clock: owes nothing
        LOGGER.debug("Goblin camp at {} caught up {}s away (frozen at tick {}): population {} -> {}, stash {}{}",
                fire, seconds, since, before, camp.population(), camp.stash().food(),
                stashInReach ? "" : " (chest not loaded)");
        persistStores(camp); // the stash it ate from; the camp itself is written at the next save point
        return true;
    }

    /**
     * Brings up to {@link #THAW_PER_TICK} goblins back: each where it stood when its spot is loaded
     * and clear, at the fire when it has no spot — or once the camp has waited
     * {@link #SPOT_WAIT_SECONDS} for the spots still missing.
     */
    private void thaw(GoblinCamp camp, float dt) {
        EntityManager entities = world.getEntityManager();
        BlockPos fire = camp.fire();
        if (entities == null || camp.waiting().isEmpty() || !loaded(fire)) {
            spotWait.remove(fire);
            return;
        }
        boolean waitedOut = spotWait.merge(fire, dt, Float::sum) >= SPOT_WAIT_SECONDS;
        for (int i = 0; i < THAW_PER_TICK; i++) {
            GoblinRecord record = camp.pollWaiting(r -> waitedOut || !r.hasSpot() || spotClear(r));
            if (record == null) {
                break;
            }
            Vector3d at = record.hasSpot() && spotClear(record) ? record.spot() : spotNear(fire, i);
            Goblin g = record.spawn(world, at);
            entities.addEntity(g);
            camp.join(g);
        }
        if (camp.waiting().isEmpty()) {
            spotWait.remove(fire);
        }
    }

    /** Whether the spot {@code record} left from is loaded, with room for a goblin's body. */
    private boolean spotClear(GoblinRecord record) {
        long x = (long) Math.floor(record.x());
        long z = (long) Math.floor(record.z());
        long feet = (long) Math.floor(record.y() + 0.5); // above a slab or path it stood on
        long head = (long) Math.floor(record.y() + com.stonebreak.mobs.entities.EntityType.GOBLIN.getHeight() - 0.1);
        for (long y = feet; y <= head; y++) {
            if (!world.isLoaded(x, y, z)) {
                return false;
            }
            BlockType block = world.getBlockAt(x, y, z);
            if (block != null && block.isSolid()) {
                return false;
            }
        }
        return true;
    }

    /** A free cell beside the fire to bring a goblin back into; the fire's own cell failing that. */
    private Vector3d spotNear(BlockPos fire, int salt) {
        int[][] ring = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {-1, -1}, {1, -1}, {-1, 1}};
        CampTerrain terrain = CampTerrain.of(world);
        for (int k = 0; k < ring.length; k++) {
            int[] d = ring[(k + salt) % ring.length];
            int x = fire.x() + d[0];
            int z = fire.z() + d[1];
            for (int dy = 0; dy >= -1; dy--) {
                if (terrain.standable(x, fire.y() + dy, z)) {
                    return new Vector3d(x + 0.5, fire.y() + dy, z + 0.5);
                }
            }
        }
        return new Vector3d(fire.x() + 0.5, fire.y(), fire.z() + 0.5);
    }

    /**
     * The camp keeps its stash in a chest beside the fire: binds to it while it stands, builds one
     * when it has none, and notices when a player has broken it.
     */
    private void keepChest(GoblinCamp camp, float dt) {
        com.stonebreak.blocks.container.ChestRegistry chests = world.getChestRegistry();
        if (chests == null) {
            return;
        }
        BlockPos chest = camp.chest();
        if (chest != null) {
            if (!loaded(chest)) {
                camp.unbindChest();
            } else if (world.getBlockAt(chest.x(), chest.y(), chest.z()) != BlockType.CHEST) {
                camp.loseChest(); // broken: its loot dropped with it
            } else if (!camp.chestBound() || camp.stash().slots() != chests.getOrCreate(chest).getSlots()) {
                // Unbound, or bound to a grid that left the world (chest broken and replaced in one drain).
                camp.bindChest(chests.getOrCreate(chest).getSlots());
                chests.persist(world, chest);
            }
            return;
        }
        if (camp.readyForChest(dt) && camp.population() > 0) {
            Vector3d spot = chestSpot(camp.fire());
            if (spot != null) {
                int x = (int) Math.floor(spot.x);
                int y = (int) Math.floor(spot.y);
                int z = (int) Math.floor(spot.z);
                if (SimBlockEdits.set(world, x, y, z, BlockType.CHEST)) {
                    chests.onBlockPlaced(world, x, y, z);
                    // Its front (the lock) toward the fire, the way a goblin would set it down.
                    if (com.stonebreak.blocks.SboFacing.enabled(BlockType.CHEST)) {
                        world.setBlockFacing(x, y, z, com.stonebreak.blocks.SboFacing.frontToward(
                                (float) (camp.fire().x() + 0.5 - (x + 0.5)), (float) (camp.fire().z() + 0.5 - (z + 0.5))));
                    }
                    camp.setChest(new BlockPos(x, y, z));
                }
            }
        }
    }

    /** How far from the fire a camp looks for its meat rack: wherever CampBuilder would count one. */
    static final int RACK_SEARCH = CampBuilder.RADIUS + 1;

    /**
     * The camp hangs its cooked meat on a meat rack by the fire — one it built, or a player's. Keeps
     * it bound to the rack's live hooks while it stands; {@code look} lets an unbound camp search.
     */
    private void keepRack(GoblinCamp camp, boolean look) {
        com.stonebreak.blocks.meatrack.MeatRackRegistry racks = world.getMeatRackRegistry();
        BlockPos rack = camp.rack();
        if (rack != null) {
            com.stonebreak.blocks.meatrack.MeatRackState hooks = racks.get(rack);
            boolean standing = loaded(rack)
                    && world.getBlockAt(rack.x(), rack.y(), rack.z()) == BlockType.MEAT_RACK;
            // A reloaded chunk brings a fresh grid: the old hooks array no longer reaches the rack.
            if (standing && hooks != null && hooks.getSlots() == camp.rackStash().slots()) {
                return;
            }
            camp.unbindRack();
            if (!standing) {
                return;
            }
        } else if (!look) {
            return;
        }
        BlockPos fire = camp.fire();
        for (int dx = -RACK_SEARCH; dx <= RACK_SEARCH; dx++) {
            for (int dz = -RACK_SEARCH; dz <= RACK_SEARCH; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    int x = fire.x() + dx;
                    int y = fire.y() + dy;
                    int z = fire.z() + dz;
                    if (world.getBlockAt(x, y, z) == BlockType.MEAT_RACK) {
                        BlockPos found = new BlockPos(x, y, z);
                        camp.bindRack(found, racks.getOrCreate(found).getSlots());
                        return;
                    }
                }
            }
        }
    }

    /** Raids the nearest rival camp in range, when the camp is hungry or clearly the stronger (RaidPlanner). */
    private void planRaid(GoblinCamp camp) {
        GoblinCamp rival = null;
        float best = RaidPlanner.RANGE * RaidPlanner.RANGE;
        for (GoblinCamp other : camps.values()) {
            if (other == camp) {
                continue;
            }
            float dx = other.fire().x() - camp.fire().x();
            float dz = other.fire().z() - camp.fire().z();
            float d = dx * dx + dz * dz;
            if (d < best) {
                best = d;
                rival = other;
            }
        }
        if (rival != null && RaidPlanner.shouldRaid(camp.population(),
                camp.stocked(), rival.population())) {
            camp.sendRaid(rival.fire());
        }
    }

    /**
     * Puts up the next piece the camp is big enough for (CampBuilder), if any — unless one of its
     * pieces was broken lately (GoblinCamp#REPAIR_SECONDS) or an enemy is about.
     */
    private void build(GoblinCamp camp) {
        BlockPos fire = camp.fire();
        if (!loaded(fire)) {
            return;
        }
        BlockPos chest = camp.chest();
        java.util.List<com.stonebreak.mobs.goblin.Goblin> members = camp.members();
        if (members.isEmpty()) {
            return; // nobody to build it (and nobody whose walk out must stay clear)
        }
        CampTerrain terrain = CampTerrain.of(world);
        if (camp.checkPieces(at -> terrain.block(at.x(), at.y(), at.z()))) {
            camp.invalidateSurveys(); // the ground round the camp changed
        }
        CampWalker walker = CampWalker.of(world,
                com.stonebreak.mobs.entities.ai.nav.NavProfiles.forEntity(members.get(0)));
        java.util.function.Supplier<List<Vector3i>> walkway = () -> walkwayOf(camp, terrain, walker);
        CampBuilder.Survey survey = CampBuilder.survey(terrain, walkway, fire, camp.population(),
                c -> (c.x == fire.x() && c.y == fire.y() && c.z == fire.z())
                        || (chest != null && c.x == chest.x() && c.y == chest.y() && c.z == chest.z()));
        for (Vector3i c : survey.standing()) {
            camp.pieceStanding(new BlockPos(c.x, c.y, c.z), terrain.block(c.x, c.y, c.z));
        }
        if (!camp.readyToBuild(BUILD_INTERVAL, enemyNear(camp))) {
            return;
        }
        CampBuilder.Placement next = survey.next();
        if (next != null && SimBlockEdits.set(world, next.cell().x, next.cell().y, next.cell().z, next.block(), next.state())) {
            camp.pieceStanding(new BlockPos(next.cell().x, next.cell().y, next.cell().z), next.block());
        }
    }

    /**
     * The camp's walk out to the sky: the cached one while it is fresh and every cell of it is still
     * floor, otherwise worked out again (a flood of up to {@link CampSiteFinder#REACH_BUDGET} cells —
     * too dear to repeat for every survey).
     */
    private static List<Vector3i> walkwayOf(GoblinCamp camp, CampTerrain terrain, CampWalker walker) {
        List<Vector3i> cached = camp.cachedWalkway();
        if (cached != null && camp.walkwayAge() < WALKWAY_REFRESH_SECONDS && !cached.isEmpty()) {
            boolean intact = true;
            for (Vector3i c : cached) {
                if (!terrain.standable(c.x, c.y, c.z)) {
                    intact = false;
                    break;
                }
            }
            if (intact) {
                return cached;
            }
        } else if (cached != null && cached.isEmpty() && camp.walkwayAge() < WALKWAY_REFRESH_SECONDS) {
            return null; // none found lately: do not search again until the refresh
        }
        BlockPos fire = camp.fire();
        List<Vector3i> found = CampSiteFinder.pathToSky(walker, terrain,
                CampBuilder.standingBeside(terrain, new Vector3i(fire.x(), fire.y(), fire.z())));
        camp.cacheWalkway(found);
        return found;
    }

    /**
     * Where the camp's goblins amble at rest: floor their own routes reach from the fire, within
     * {@link #HOME_GROUND_RADIUS} of it and level with it. A goblin wandering anywhere it liked
     * would drop down ledge after ledge into the caves below and never find its way back up.
     */
    private void surveyHomeGround(GoblinCamp camp) {
        BlockPos fire = camp.fire();
        java.util.List<Goblin> members = camp.members();
        if (members.isEmpty() || !loaded(fire)) {
            return;
        }
        CampTerrain terrain = CampTerrain.of(world);
        CampWalker walker = CampWalker.of(world,
                com.stonebreak.mobs.entities.ai.nav.NavProfiles.forEntity(members.get(0)));
        Vector3i start = CampBuilder.standingBeside(terrain, new Vector3i(fire.x(), fire.y(), fire.z()));
        com.openmason.engine.nav.NavWorld.Reach reach = walker.reach(start, HOME_GROUND_RADIUS, HOME_GROUND_CELLS);
        java.util.List<Vector3i> cells = new ArrayList<>();
        for (int i = 0; i < reach.count(); i++) {
            if (Math.abs(reach.y(i) - fire.y()) <= HOME_GROUND_RISE
                    && !(reach.x(i) == fire.x() && reach.z(i) == fire.z())) {
                cells.add(new Vector3i(Math.toIntExact(reach.x(i)), Math.toIntExact(reach.y(i)),
                        Math.toIntExact(reach.z(i))));
            }
        }
        camp.setHomeGround(cells);
    }

    /** Whether a player, or a goblin from outside the camp, is within {@link #ENEMY_RADIUS} of its fire. */
    private boolean enemyNear(GoblinCamp camp) {
        Vector3d at = camp.fireCenter(new Vector3d());
        Vector3d player = world.getPlayerLocator().nearestPlayer(at, new Vector3d());
        if (player != null && player.distance(at) <= ENEMY_RADIUS) {
            return true;
        }
        for (com.stonebreak.mobs.entities.Entity e
                : com.stonebreak.mobs.goblin.pack.NearbyEntities.of(world).within(at, ENEMY_RADIUS)) {
            if (e instanceof Goblin g && g.isAlive() && g.pack().camp() != camp) {
                return true;
            }
        }
        return false;
    }

    private boolean loaded(BlockPos at) {
        return world.isLoaded(at.x(), at.y(), at.z());
    }

    /** An open, floored cell beside the fire for the chest — not where the goblins come back in. */
    private Vector3d chestSpot(BlockPos fire) {
        CampTerrain terrain = CampTerrain.of(world);
        for (int r = 1; r <= 2; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;
                    }
                    int x = fire.x() + dx;
                    int z = fire.z() + dz;
                    if (terrain.standable(x, fire.y(), z) && terrain.covered(x, fire.y(), z)) {
                        return new Vector3d(x, fire.y(), z);
                    }
                }
            }
        }
        return null;
    }

    /** Writes the camp's chest and rack into the world when they changed — so clients see them fill. */
    private void persistStores(GoblinCamp camp) {
        if (camp.chestBound()) {
            world.getChestRegistry().persist(world, camp.chest()); // writes (and echoes) only on change
        }
        if (camp.rack() != null) {
            world.getMeatRackRegistry().persist(world, camp.rack());
        }
    }
}
