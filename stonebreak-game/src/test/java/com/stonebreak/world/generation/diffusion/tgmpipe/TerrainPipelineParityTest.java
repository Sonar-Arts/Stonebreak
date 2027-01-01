package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile;
import com.stonebreak.frozen.FrozenDaedalusPreset;
import com.stonebreak.frozen.FrozenTerrainPipe;
import com.stonebreak.frozen.FrozenTileCache;
import com.stonebreak.world.generation.ClimateLayout;
import com.stonebreak.world.generation.HeightCurveVersion;
import com.stonebreak.world.generation.TerrainModelRef;
import com.stonebreak.world.generation.diffusion.NativeTiles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pipeline while it runs, over made-up tiles: which tile is made when, what is shared, withdrawn and read from disk, how it starts, stops and
 * changes its model. libstonebreak against the Java before it, in the same folders one after the other.
 */
@Timeout(60)
class TerrainPipelineParityTest {

    private static final String[] PROPERTIES = {"stonebreak.terrain.nvrtc", "stonebreak.tgmpipe.device", "stonebreak.terrain.lanes", "stonebreak.tgmpipe.model",
        "stonebreak.modelSetup", "stonebreak.tgmpipe.diskCache", "stonebreak.daedalus.requirements"};
    private static final String USER_DIR = System.getProperty("user.dir");

    @TempDir
    Path root;

    @BeforeEach
    void setUp() throws IOException {
        System.setProperty("user.dir", root.toString());
        System.setProperty("stonebreak.terrain.nvrtc", "/lib/nvrtc.so");
        System.setProperty("stonebreak.tgmpipe.device", "cuda:0");
        System.setProperty("stonebreak.terrain.lanes", "1");
        for (String model : List.of("exp2-r3", "other")) {
            Path folder = Files.createDirectories(root.resolve("Models/DaedalusTGM-Exp/checkpoints/" + model + "/native"));
            Files.writeString(folder.resolve("manifest.json"), "{\"export_key\":\"" + model + "\"}");
        }
    }

    @AfterEach
    void clear() {
        for (String p : PROPERTIES) System.clearProperty(p);
        System.setProperty("user.dir", USER_DIR);
    }

    /** A cache over the pipeline. */
    private interface Tiles {
        CompletableFuture<String> ask(int x, int z, int priority);

        void close();
    }

    private interface Side {
        String start(List<Double> heard);

        void stop();

        Tiles tiles(long seed, int lod, int scale);

        String status();

        String use(String path, String id);

        void prestart(String path);

        void forget();

        String describe();

        void end();
    }

    private static String heights(short[] h) {
        return "tile " + Arrays.hashCode(h);
    }

    private static final class Old implements Side {
        final FrozenTerrainPipe pipe = new FrozenTerrainPipe();

        @Override
        public String start(List<Double> heard) {
            try {
                pipe.ensureRunning(heard::add);
                return null;
            } catch (RuntimeException e) {
                return e.getMessage();
            }
        }

        @Override public void stop() { pipe.shutdown(); }

        @Override
        public Tiles tiles(long seed, int lod, int scale) {
            FrozenTileCache cache = new FrozenTileCache((s, x, z, l, p) -> pipe.requestTile(s, x, z, l, p, FrozenDaedalusPreset.values()[scale], null, null), seed, lod, 0,
                256, 64);
            return new Tiles() {
                @Override
                public CompletableFuture<String> ask(int x, int z, int priority) {
                    return FrozenTileCache.deferred(priority, () -> cache.getTileAsync(x * 256, z * 256)).handle((t, e) -> e == null
                        ? heights(t.blockHeights()) + t.worldI1() + "," + t.worldJ1() + (t.carves() == null) + (t.riverFloors() == null) : e.getMessage());
                }

                @Override public void close() { cache.close(); }
            };
        }

        @Override
        public String status() {
            try {
                return pipe.status().join();
            } catch (RuntimeException e) {
                return e.getCause().getMessage();
            }
        }

        @Override
        public String use(String path, String id) {
            if (path == null) {
                pipe.useDefaultModel();
                return null;
            }
            return pipe.useWorldModel(new TerrainModelRef(path, id)).path();
        }

        @Override public void prestart(String path) { pipe.prestart(path == null ? null : new TerrainModelRef(path, "")); }
        @Override public void forget() { pipe.releasePrestart(); }

        @Override
        public String describe() {
            return pipe.isShutDown() + " " + FrozenTerrainPipe.generatorLabel() + " " + pipe.cacheNamespace(FrozenDaedalusPreset.ONE_TO_TWO, ClimateLayout.ZONES, HeightCurveVersion.V1);
        }

        @Override public void end() { pipe.shutdown(); }
    }

    private static final class Now implements Side {
        final NativeModel model;
        final Arena arena = Arena.ofShared();

        Now(FakeMachine machine) {
            model = new NativeModel(machine);
        }

        @Override
        public String start(List<Double> heard) {
            return model.start(f -> {
                if (f >= 0) heard.add(f);
                return true;
            });
        }

        @Override public void stop() { GameLibrary.check(TerrainModelAbi.sbg_model_stop(model.model)); }

        @Override
        public Tiles tiles(long seed, int lod, int scale) {
            MemorySegment tiles = TerrainModelAbi.sbg_tiles_create(model.model, seed, lod, 0, scale, -1, -1, 0).reinterpret(arena, TerrainModelAbi::sbg_tiles_destroy);
            return new Tiles() {
                @Override
                public CompletableFuture<String> ask(int x, int z, int priority) {
                    CompletableFuture<String> f = new CompletableFuture<>();
                    MemorySegment done = TerrainModelAbi.sbg_tile_done_fn.pointer((user, result, tile, why) -> {
                        if (result != 0) {
                            f.complete(com.openmason.engine.cenda.NativeApi.text(why));
                            return;
                        }
                        MemorySegment t = tile.reinterpret(sbg_tile.BYTES);
                        int cells = sbg_tile.get_rows(t) * sbg_tile.get_cols(t);
                        f.complete(heights(sbg_tile.get_height(t).reinterpret(2L * cells).toArray(ValueLayout.JAVA_SHORT)) + sbg_tile.get_x0(t) + "," + sbg_tile.get_z0(t)
                            + sbg_tile.get_carve(t).equals(MemorySegment.NULL) + sbg_tile.get_river_floor(t).equals(MemorySegment.NULL));
                        TerrainModelAbi.sbg_tile_release(tile);
                    }, arena);
                    TerrainModelAbi.sbg_tiles_defer(priority);
                    NativeTiles.check(TerrainModelAbi.sbg_tiles_ask(tiles, x * 256, z * 256, done, MemorySegment.NULL));
                    TerrainModelAbi.sbg_tiles_defer_end();
                    return f;
                }

                @Override public void close() { TerrainModelAbi.sbg_tiles_close(tiles); }
            };
        }

        @Override
        public String status() {
            try (Scratch s = Scratch.open()) {
                MemorySegment out = s.bytes(1 << 14);
                int n = TerrainModelAbi.sbg_model_status(model.model, out, 1 << 14);
                return n < 0 ? GameLibrary.error() : out.getString(0);
            }
        }

        @Override
        public String use(String path, String id) {
            if (path == null) {
                GameLibrary.check(TerrainModelAbi.sbg_model_use_default(model.model));
                return null;
            }
            return model.choose(path, id, true).split(" \\| ")[0];
        }

        @Override
        public void prestart(String path) {
            try (Scratch s = Scratch.open()) {
                GameLibrary.check(TerrainModelAbi.sbg_model_prestart(model.model, s.of(path), s.of(path == null ? null : "")));
            }
        }

        @Override public void forget() { GameLibrary.check(TerrainModelAbi.sbg_model_prestart_forget(model.model)); }

        @Override
        public String describe() {
            return (TerrainModelAbi.sbg_model_is_shut_down(model.model) != 0) + " " + model.place(TerrainModelAbi.SBG_MODEL_LABEL) + " "
                + NativeModel.text((out, cap) -> TerrainModelAbi.sbg_model_namespace(model.model, 1, 1, 1, out, cap));
        }

        @Override
        public void end() {
            arena.close();
            model.close();
        }
    }

    private interface Play {
        void on(Side side, FakeMachine machine, List<String> seen) throws Exception;
    }

    /** Plays it on both, in the same folder, and compares what was seen, what the terrain library was asked and what lies on disk. */
    private List<String> both(java.util.function.Supplier<FakeTerrain> terrain, Play play) throws Exception {
        List<List<String>> seen = new ArrayList<>();
        for (boolean now : new boolean[] {false, true}) {
            FakeMachine machine = new FakeMachine();
            machine.terrain = terrain.get();
            machine.install();
            Side side = now ? new Now(machine) : new Old();
            List<String> s = new ArrayList<>();
            play.on(side, machine, s);
            side.end();
            s.addAll(machine.terrain.calls);
            assertEquals(0, machine.terrain.open(), "tiles of the terrain library that were not given back");
            Path tiles = root.resolve("Models/tile_cache");
            if (Files.exists(tiles)) {
                try (Stream<Path> all = Files.walk(tiles)) {
                    for (Path p : all.sorted(java.util.Comparator.reverseOrder()).toList()) {
                        if (Files.isRegularFile(p)) s.add(tiles.relativize(p) + " " + Arrays.hashCode(Files.readAllBytes(p)));
                        Files.delete(p);
                    }
                }
            }
            seen.add(s);
        }
        FakeMachine.same(seen.get(0), seen.get(1), "the pipeline");
        return seen.get(0);
    }

    private static final long ON_DISK = 77;

    private static String counts(String status) {
        return status.replaceAll("\"gen_ms\":\\d+", "\"gen_ms\":N");
    }

    /** As a GPU does: nothing wakes it earlier. */
    private static void await(CountDownLatch latch) {
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    /** Makes one tile at a time, and the first only when it is told to. */
    private static final class Held extends FakeTerrain {
        final CountDownLatch begun = new CountDownLatch(1), go = new CountDownLatch(1);

        @Override
        public Made tile(int lane, int world, long seed, int x, int z, int lod) {
            if (seed == ON_DISK) return super.tile(lane, world, seed, x, z, lod);
            begun.countDown();
            await(go);
            if (x == 13) throw new IllegalStateException("out of memory");
            return super.tile(lane, world, seed, x, z, lod);
        }
    }

    /** One thread looks on disk for all, in the order they asked: when it has answered this one, which is there, the others are in the queue. */
    private static void settled(Side side) {
        side.tiles(ON_DISK, 1, 0).ask(0, 0, 0).join();
    }

    @Test
    void theQueue() throws Exception {
        int moved = 0, withdrawn = 0, failed = 0;
        for (int round = 0; round < 12; round++) {
            long script = round;
            List<String> seen = both(Held::new, (side, machine, out) -> {
                SplittableRandom r = new SplittableRandom(script);
                Held terrain = (Held) machine.terrain;
                List<Double> heard = new ArrayList<>();
                out.add("start " + side.start(heard) + " " + heard);
                side.tiles(ON_DISK, 1, 0).ask(0, 0, 0).join();
                until(() -> {
                    try (Stream<Path> all = Files.walk(root.resolve("Models/tile_cache"))) {
                        return all.anyMatch(p -> p.getFileName().toString().equals("s" + ON_DISK + "_x0_z0_l1.tile"));
                    } catch (IOException | java.io.UncheckedIOException e) {
                        return false;
                    }
                });
                // One tile that is being made, and everything else behind it.
                CompletableFuture<String> first = side.tiles(99, 1, 0).ask(0, 0, 0);
                terrain.begun.await();
                List<Tiles> caches = new ArrayList<>();
                for (int i = 0; i < 6; i++) caches.add(side.tiles(i % 3, 1 << i % 2, i % 2));
                List<CompletableFuture<String>> asked = new ArrayList<>();
                for (int i = 0; i < 60; i++) {
                    if (i > 30 && r.nextInt(20) == 0) {
                        settled(side);
                        caches.get(r.nextInt(6)).close();
                    }
                    asked.add(caches.get(r.nextInt(6)).ask(r.nextInt(5) == 0 ? 13 : r.nextInt(-3, 3), r.nextInt(2), new int[] {0, 1, 5, 199, 200, 255}[r.nextInt(6)]));
                }
                settled(side);
                out.add(counts(side.status()));
                terrain.go.countDown();
                out.add(first.join());
                for (CompletableFuture<String> a : asked) out.add(a.join());
                // And once more: from memory and from disk.
                Tiles again = side.tiles(0, 1, 0);
                for (int x = -3; x < 3; x++) out.add(again.ask(x, 0, 0).join());
                side.stop();
                out.add(side.describe() + " " + side.status());
                out.add(side.tiles(5, 1, 0).ask(0, 0, 0).join());
            });
            List<String> made = seen.stream().filter(l -> l.startsWith("tile ") && l.split(" ").length == 6).toList();
            assertTrue(made.size() > 10, "made " + made.size());
            List<String> sorted = new ArrayList<>(made);
            java.util.Collections.sort(sorted);
            if (!sorted.equals(made)) moved++;
            for (String l : seen) {
                if (l.equals("tile cache closed") || l.equals("tile cache is closed")) withdrawn++;
                if (l.equals("native terrain: sbtg_terrain_tile (-2): out of memory")) failed++;
            }
        }
        assertTrue(moved == 12 && withdrawn > 10 && failed > 10, withdrawn + " withdrawn, " + failed + " failed");
    }

    @Test
    void startingAndStopping() throws Exception {
        both(FakeTerrain::new, (side, machine, out) -> {
            List<Double> heard = new ArrayList<>();
            out.add(side.describe() + " " + side.status());
            out.add(side.tiles(1, 1, 0).ask(0, 0, 0).join());
            for (int i = 0; i < 2; i++) out.add("start " + side.start(heard) + " " + heard);
            out.add(side.describe() + counts(side.status()));
            out.add(side.use("checkpoints/other", ""));       // another model: the one that runs goes
            out.add(side.describe() + " " + side.status());
            out.add("start " + side.start(heard) + " " + heard);
            out.add(side.use("checkpoints/other", ""));       // the same again: nothing happens
            out.add(side.describe());
            out.add(side.use(null, null));
            out.add(side.describe());
            out.add("start " + side.start(heard) + " " + heard);
            side.stop();
            side.stop();
            System.setProperty("stonebreak.terrain.lanes", "3");
            out.add("start " + side.start(heard) + " " + heard);
            out.add(counts(side.status()));
            side.stop();
            System.setProperty("stonebreak.terrain.lanes", "1");
        });
    }

    @Test
    void whatIsSaidWhenItCannotStart() throws Exception {
        both(FakeTerrain::new, (side, machine, out) -> {
            List<Double> heard = new ArrayList<>();
            machine.terrain.failOpen = "no CUDA";
            out.add(side.start(heard) + " " + heard);
            machine.terrain.failOpen = null;
            machine.terrain.failWarmup = "it does not fit";
            out.add(side.start(heard) + " " + heard + side.describe() + side.tiles(1, 1, 0).ask(0, 0, 0).join());
            machine.terrain.failWarmup = null;
            System.setProperty("stonebreak.tgmpipe.device", "cpu");
            out.add(side.start(heard));
            System.setProperty("stonebreak.tgmpipe.device", "cuda:0");
            System.setProperty("stonebreak.tgmpipe.diskCache", "a lot");
            out.add(side.start(heard));
            System.clearProperty("stonebreak.tgmpipe.diskCache");
            System.setProperty("stonebreak.tgmpipe.model", "checkpoints/none");
            out.add(side.start(heard));
            System.clearProperty("stonebreak.tgmpipe.model");
            out.add(side.start(heard) + " " + heard);
        });
        both(FakeTerrain::new, (side, machine, out) -> {
            machine.program = c -> "Small, 2048\n";
            machine.install();
            out.add(side.start(new ArrayList<>()));
        });
    }

    /** Until it says so, or for ten seconds. */
    private static void until(java.util.function.BooleanSupplier what) throws InterruptedException {
        for (int i = 0; i < 2000 && !what.getAsBoolean(); i++) Thread.sleep(5);
        assertTrue(what.getAsBoolean());
    }

    @Test
    void aheadOfAWorld() throws Exception {
        both(FakeTerrain::new, (side, machine, out) -> {
            List<String> calls = machine.terrain.calls;
            side.forget();   // nothing to forget
            side.prestart(null);
            until(() -> !side.status().startsWith("the terrain"));
            side.forget();
            until(() -> calls.contains("close"));
            out.add(side.describe());
            side.prestart("checkpoints/exp2-r3");
            until(() -> calls.stream().filter("warmup"::equals).count() == 2 && !side.status().startsWith("the terrain"));
            side.prestart("checkpoints/other");   // the player looks at another world
            until(() -> calls.stream().filter("warmup"::equals).count() == 3 && !side.status().startsWith("the terrain"));
            out.add(side.describe());
            List<Double> heard = new ArrayList<>();
            out.add(side.start(heard) + " " + heard);   // the world is there: it is up already
            side.forget();
            side.prestart("checkpoints/exp2-r3");
            Thread.sleep(100);                          // and not touched any more
            out.add(side.describe() + counts(side.status()));
        });
    }

    @Test
    void aTileAWorldWaitsForDoesNotStandBehindTheFarTerrain() throws Exception {
        System.setProperty("stonebreak.terrain.lanes", "2");
        class Slow extends FakeTerrain {
            final CountDownLatch far = new CountDownLatch(1), go = new CountDownLatch(1);

            @Override
            public Made tile(int lane, int world, long seed, int x, int z, int lod) {
                if (seed == 1) {
                    far.countDown();
                    await(go);
                }
                calls.add("lane " + lane);
                return super.tile(lane, world, seed, x, z, lod);
            }
        }
        both(Slow::new, (side, machine, out) -> {
            Slow terrain = (Slow) machine.terrain;
            side.start(new ArrayList<>());
            Tiles far = side.tiles(1, 1, 0);
            CompletableFuture<String> first = far.ask(0, 0, 9), second = far.ask(1, 0, 9);
            terrain.far.await();
            out.add(side.tiles(2, 1, 0).ask(0, 0, 0).join());   // comes, though the other lane is held
            assertTrue(!first.isDone() && !second.isDone());
            terrain.go.countDown();
            out.add(first.join() + second.join());
        });
    }

    @Test
    void stoppingTellsThoseWhoWait() throws Exception {
        both(Held::new, (side, machine, out) -> {
            Held terrain = (Held) machine.terrain;
            side.start(new ArrayList<>());
            Tiles tiles = side.tiles(3, 1, 0);
            CompletableFuture<String> made = tiles.ask(0, 0, 0);
            terrain.begun.await();
            CompletableFuture<String> waits = tiles.ask(1, 0, 0);
            Thread stop = new Thread(side::stop);
            stop.start();
            until(() -> side.describe().startsWith("true"));
            terrain.go.countDown();   // the tile that was begun is still made
            stop.join();
            out.add(made.join() + " " + waits.join());
        });
    }
}
