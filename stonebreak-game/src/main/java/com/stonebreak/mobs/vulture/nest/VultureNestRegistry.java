package com.stonebreak.mobs.vulture.nest;

import com.openmason.engine.util.BlockPos;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.goblin.camp.CampRegistry;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.generation.TerrainGenerator;
import com.stonebreak.world.generation.biomes.BiomeType;
import com.stonebreak.world.generation.diffusion.DiffusionTileCache;
import com.stonebreak.world.generation.diffusion.tgmpipe.TGMPipe;
import com.stonebreak.world.voxel.CubeEvents;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * The Dire Vulture nests of one authoritative world: where they stand, and the birds of the loaded ones.
 *
 * <p><b>Where.</b> Not worldgen, so that peaks explored long ago get nests too: as a column cube
 * becomes ready, the survey looks for a spot in the blocks that stand there ({@link NestSite}). Only then
 * is the biome asked, off the tick thread, since a DaedalusTGM world may have to wait for its terrain
 * service to answer; the terrain asked about already stands, so nothing new is generated. The
 * {@link NestLedger} makes one site per region of the verdicts, and remembers it.
 *
 * <p><b>Saving.</b> A nest is a {@link NestRecord} in its middle block's cube blob, written at save points
 * and before the cube unloads; an unchanged section leaves the cube clean. Its birds are not saved: they
 * leave with the cube, and come out again, as many as lived, when it is back. A destroyed nest keeps its
 * record.
 *
 * <p>Nest blocks a player lays are just blocks: a nest is one only when it is in here.
 */
public final class VultureNestRegistry implements CubeEvents.InstallListener, CubeEvents.SaveHook,
        CubeEvents.UnloadPendingHook, CubeEvents.ColumnReadinessListener {

    /** File of the {@link NestLedger}, next to the cube store. */
    public static final String LEDGER_FILE = "vulture_nests.bin";

    private static final Logger LOGGER = LoggerFactory.getLogger(VultureNestRegistry.class);

    /** The biome of a column; may block, may fail. */
    @FunctionalInterface
    interface Biomes {
        BiomeType at(int x, int z);
    }

    /** A column with good spots, and the first of them in the stony peaks, once known (null: none). */
    private record Enquiry(CubePos column, CompletableFuture<BlockPos> spot) {
    }

    private final World world;
    private final NestSite sites;
    private final NestLedger ledger;
    /** Null for a world that is not saved. */
    private final Path ledgerFile;
    private final Biomes biomes;
    private final Executor background;

    private final Map<BlockPos, VultureNest> nests = new LinkedHashMap<>();
    /** Ready column cubes (y 0) the survey still has to turn over. */
    private final LinkedHashSet<CubePos> waiting = new LinkedHashSet<>();
    private Enquiry enquiry;
    private CompletableFuture<Void> ledgerWrite;
    private float rest;

    public VultureNestRegistry(World world) {
        this(world, world.cubeStoreDir() != null ? world.cubeStoreDir().resolve(LEDGER_FILE) : null,
                terrainOf(world),
                task -> Thread.ofPlatform().daemon().name("vulture-nests").start(task));
    }

    VultureNestRegistry(World world, Path ledgerFile, Biomes biomes, Executor background) {
        this.world = world;
        this.ledgerFile = ledgerFile;
        this.biomes = biomes;
        this.background = background;
        this.sites = new NestSite(world);
        this.ledger = new NestLedger(world::getSeed);
        if (!world.isAuthoritative()) {
            return;
        }
        if (ledgerFile != null) {
            try {
                ledger.load(ledgerFile);
            } catch (IOException e) {
                LOGGER.error("Vulture nest ledger {} unreadable; surveying afresh: {}", ledgerFile, e.getMessage());
            }
        }
        world.addInstallListener(this);
        world.addSaveHook(this);
        world.addUnloadPendingHook(this);
        world.addColumnReadinessListener(this);
    }

    /** Asks behind everything else the terrain service has to do. */
    private static Biomes terrainOf(World world) {
        return (x, z) -> {
            TerrainGenerator terrain = world.terrainIfStarted();
            if (terrain == null) {
                throw new IllegalStateException("no terrain");
            }
            return DiffusionTileCache.deferred(TGMPipe.PRIORITY_RELIEF, () -> terrain.getBiomeAt(x, z));
        };
    }

    /** The loaded nest nearest {@code from} that still stands, or null. */
    public VultureNest nearest(Vector3dc from) {
        VultureNest nearest = null;
        for (VultureNest nest : nests.values()) {
            if (nest.stands() && (nearest == null
                    || nest.perch().distanceSquared(from) < nearest.perch().distanceSquared(from))) {
                nearest = nest;
            }
        }
        return nearest;
    }

    /**
     * Lays a nest over column (x, z) in any biome, outlook or not, birds and all. It counts as its
     * region's nest when the region has none.
     *
     * @return the nest, or null when the ground does not take one
     */
    public VultureNest foundAt(int x, int z) {
        if (!isReadyAround(x >> 5, z >> 5)) {
            return null;
        }
        BlockPos centre = sites.at(x, z);
        if (centre == null) {
            return null;
        }
        VultureNest nest = build(centre);
        if (nest != null) {
            ledger.claim(centre);
        }
        return nest;
    }

    public void tick(float dt) {
        for (VultureNest nest : nests.values()) {
            keep(nest);
        }
        rest = Math.max(0.0f, rest - dt);
        if (rest == 0.0f) {
            survey();
        }
    }

    private void keep(VultureNest nest) {
        BlockPos c = nest.centre();
        if (!nest.stands() || !world.isLoaded(c.x(), c.y(), c.z())) {
            return;
        }
        if (!nest.centreStands()) {
            nest.destroy();
            ledger.spend(c);
            writeLedger();
            return;
        }
        EntityManager entities = world.getEntityManager();
        if (entities != null && isReadyAround(c.x() >> 5, c.z() >> 5)) {
            nest.keepBirds(entities);
        }
    }

    /* ── The survey ──────────────────────────────────────────── */

    @Override
    public void onColumnReady(World w, long cx, long cz) {
        if (ledger.wants(cx, cz) || ledger.siteIn(cx, cz) != null) {
            waiting.add(new CubePos(cx, 0, cz));
        }
    }

    @Override
    public void onColumnUnready(World w, long cx, long cz) {
        waiting.remove(new CubePos(cx, 0, cz));
    }

    /** Turns over a few ready columns, searching or building in one of them at most. */
    private void survey() {
        if (enquiry != null) {
            if (enquiry.spot().isDone()) {
                Enquiry answered = enquiry;
                enquiry = null;
                hear(answered);
            }
            return;
        }
        for (int i = 0; i < NestTuning.COLUMNS_PER_TICK && !waiting.isEmpty(); i++) {
            CubePos column = waiting.removeFirst();
            if (!isReadyAround(column.x(), column.z())) {
                waiting.add(column);
                continue;
            }
            BlockPos site = ledger.siteIn(column.x(), column.z());
            if (site != null) {
                if (!raise(site)) {
                    waiting.add(column);
                }
                return;
            }
            if (ledger.wants(column.x(), column.z())) {
                search(column);
                return;
            }
        }
    }

    private void search(CubePos column) {
        CampRegistry camps = world.goblinCamps();
        List<BlockPos> spots = sites.spots(column.x(), column.z()).stream()
                .filter(s -> camps == null
                        || !camps.campWithin(new Vector3d(s.x(), s.y(), s.z()), CampRegistry.TERRITORY))
                .toList();
        if (spots.isEmpty()) {
            judge(column, null);
            return;
        }
        enquiry = new Enquiry(column, CompletableFuture.supplyAsync(() -> spots.stream()
                .filter(s -> biomes.at(s.x(), s.z()) == BiomeType.STONY_PEAKS).findFirst().orElse(null), background));
    }

    private void hear(Enquiry answered) {
        if (answered.spot().isCompletedExceptionally()) {
            LOGGER.debug("Terrain did not say what biome column {} is: asked again later", answered.column());
            waiting.add(answered.column());
            rest = NestTuning.RETRY_SECONDS;
        } else {
            judge(answered.column(), answered.spot().join());
        }
    }

    private void judge(CubePos column, BlockPos spot) {
        BlockPos site = ledger.judge(column.x(), column.z(), spot);
        if (site != null && world.isColumnReadyAt(site.x(), site.z())) {
            waiting.add(new CubePos(site.x() >> 5, 0, site.z() >> 5)); // else built when somebody comes by
        }
    }

    /**
     * Builds the region's nest at its settled {@code site}, once that is on disk: were it only in memory,
     * a crash after the nest's cube was saved could settle the region a second time.
     *
     * @return false to be asked again
     */
    private boolean raise(BlockPos site) {
        if (nests.containsKey(site)) {
            return true;
        }
        if (ledgerFile != null && !ledger.claimsSaved()) {
            writeLedger();
            return false;
        }
        if (!world.isKnown(site.x(), site.y(), site.z())) {
            return false;
        }
        // Changed since it was judged: no nest for now, and none elsewhere.
        if (site.equals(sites.at(site.x(), site.z()))) {
            build(site);
        }
        return true;
    }

    private VultureNest build(BlockPos centre) {
        if (!sites.lay(centre)) {
            LOGGER.warn("Vulture nest at {} could not be laid", centre);
            return null;
        }
        long mix = world.getSeed() ^ centre.x() * 0x9E3779B97F4A7C15L ^ centre.z() * 0xC2B2AE3D27D4EB4FL;
        int brood = new Random(mix).nextInt(NestTuning.MIN_BROOD, NestTuning.MAX_BROOD + 1);
        VultureNest nest = new VultureNest(world, NestRecord.fresh(centre, brood));
        nests.put(centre, nest);
        LOGGER.info("Vulture nest at {} with {} chicks", centre, brood);
        return nest;
    }

    /** Whether column cube (cx, cz) and the eight round it are ready. */
    private boolean isReadyAround(long cx, long cz) {
        for (long x = cx - 1; x <= cx + 1; x++) {
            for (long z = cz - 1; z <= cz + 1; z++) {
                if (!world.isColumnReady(x, z)) {
                    return false;
                }
            }
        }
        return true;
    }

    /* ── The ledger's file ───────────────────────────────────── */

    /**
     * Any thread; blocks on the disk. Writes the ledger when it changed. The world calls it with every
     * commit, ahead of the cubes.
     */
    public void saveLedger() {
        if (ledgerFile == null) {
            return;
        }
        try {
            ledger.save(ledgerFile);
        } catch (IOException e) {
            LOGGER.error("Could not save the vulture nest ledger to {}", ledgerFile, e);
        }
    }

    /** Writes the ledger in the background; while a write runs, or right after one failed, does nothing. */
    private void writeLedger() {
        if (ledgerFile == null || (ledgerWrite != null && !ledgerWrite.isDone())) {
            return;
        }
        if (ledgerWrite != null && ledgerWrite.isCompletedExceptionally()) {
            LOGGER.warn("Vulture nest ledger not written: {}", ledgerWrite.exceptionNow().getMessage());
            ledgerWrite = null;
            rest = NestTuning.RETRY_SECONDS;
            return;
        }
        ledgerWrite = CompletableFuture.runAsync(() -> {
            try {
                ledger.save(ledgerFile);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, background);
    }

    /* ── The nests' cubes ────────────────────────────────────── */

    @Override
    public void onCubeInstalled(World w, Cube cube) {
        byte[] section = cube.blobSection(NestSectionCodec.SECTION);
        if (section == null) {
            return;
        }
        List<NestRecord> records;
        try {
            records = NestSectionCodec.decode(cube.pos(), section);
        } catch (IOException e) {
            LOGGER.warn("Dropping the unreadable vulture nests of cube {}: {}", cube.pos(), e.getMessage());
            cube.putBlobSection(NestSectionCodec.SECTION, null);
            ledger.spendIn(cube.pos());
            return;
        }
        for (NestRecord record : records) {
            if (!nests.containsKey(record.centre())) {
                nests.put(record.centre(), new VultureNest(world, record));
                // Known already, unless the ledger was lost or is older than the cube.
                ledger.claim(record.centre());
                if (record.destroyed()) {
                    ledger.spend(record.centre());
                }
            }
        }
    }

    @Override
    public void onCubeSave(World w, Cube cube) {
        List<NestRecord> here = new ArrayList<>();
        for (VultureNest nest : nestsIn(cube)) {
            here.add(nest.record());
        }
        // None: nothing to write, and nothing to erase. A nest that ends stays, as destroyed, and one that
        // left with its pending cube is in the section already.
        if (!here.isEmpty()) {
            cube.putBlobSection(NestSectionCodec.SECTION, NestSectionCodec.encode(cube.pos(), here));
        }
    }

    /** The world has already run {@link #onCubeSave} for this cube; the nests and their birds leave with it. */
    @Override
    public void onCubeUnloadPending(World w, Cube cube) {
        EntityManager entities = world.getEntityManager();
        for (VultureNest nest : nestsIn(cube)) {
            nests.remove(nest.centre());
            if (entities != null) {
                nest.takeBirdsAway(entities);
            }
        }
    }

    /** The cube stays after all: its nests come back from the section just written, as after a reload. */
    @Override
    public void onCubeUnloadCancelled(World w, Cube cube) {
        onCubeInstalled(w, cube);
    }

    private List<VultureNest> nestsIn(Cube cube) {
        List<VultureNest> in = new ArrayList<>();
        for (VultureNest nest : nests.values()) {
            BlockPos c = nest.centre();
            if (cube.contains(c.x(), c.y(), c.z())) {
                in.add(nest);
            }
        }
        return in;
    }
}
