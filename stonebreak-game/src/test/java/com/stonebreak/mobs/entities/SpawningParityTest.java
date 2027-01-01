package com.stonebreak.mobs.entities;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenAnimalGenerator;
import com.stonebreak.frozen.FrozenEntitySpawner;
import com.stonebreak.frozen.FrozenSpawnLocator;
import com.stonebreak.world.World;
import com.stonebreak.world.WorldRandom;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.generation.NativeTerrain;
import com.stonebreak.world.generation.biomes.BiomeType;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.spawn.SpawnLocator;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * Who comes to a world by itself, when and where, and who goes: libstonebreak and the Java before it (#480) over the same made-up land, each with
 * creatures of its own, told apart by what they do, one thing after the other.
 */
class SpawningParityTest {

    private static long mix(long x, long z, long salt) {
        long h = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL ^ salt * 0xD6E8FEB86659FD93L;
        h = (h ^ h >>> 30) * 0xBF58476D1CE4E5B9L;
        return h ^ h >>> 31;
    }

    /** Hills of grass with trees, flowers, snow, pits and ponds; the Shade and the sea in broad stripes. */
    private static final class Side {
        final World world = mock(World.class, withSettings().stubOnly());
        /** The Java before it asks a stub of a manager; libstonebreak reads the real list. */
        final EntityManager manager;
        final boolean real;
        final List<Entity> living = new ArrayList<>();
        final Map<Entity, Integer> names = new HashMap<>();
        final Map<Entity, Float> turned = new HashMap<>();
        final List<String> log = new ArrayList<>();
        final long seed;
        int made, kinds;
        boolean refuses;

        static Side before(long seed) {
            return new Side(seed, false);
        }

        static Side now(long seed) {
            return new Side(seed, true);
        }

        private Side(long seed, boolean real) {
            this.seed = seed;
            this.real = real;
            manager = real ? new EntityManager(world) {
                @Override
                public Entity spawnEntity(EntityType type, Vector3dc position) {
                    return make(type, "", position);
                }

                @Override
                public Entity spawnCowWithVariant(Vector3dc position, String textureVariant) {
                    return make(EntityType.COW, textureVariant, position);
                }
            } : mock(EntityManager.class, withSettings().stubOnly());
            NativeTerrain terrain = mock(NativeTerrain.class, withSettings().stubOnly());
            when(world.getSeed()).thenReturn(seed);
            when(world.random()).thenReturn(new WorldRandom(seed));
            when(world.terrain()).thenReturn(terrain);
            when(world.getEntityManager()).thenReturn(manager);
            when(world.isColumnReady(anyLong(), anyLong())).thenAnswer(c -> ready(c.getArgument(0), c.getArgument(1)));
            when(world.isColumnReadyAt(anyLong(), anyLong())).thenAnswer(c -> ready((long) c.getArgument(0) >> 5, (long) c.getArgument(1) >> 5));
            when(world.getBlockAt(anyLong(), anyLong(), anyLong())).thenAnswer(c -> block(c.getArgument(0), c.getArgument(1), c.getArgument(2)));
            when(world.isWaterSourceAt(anyLong(), anyLong(), anyLong())).thenAnswer(c -> block(c.getArgument(0), c.getArgument(1), c.getArgument(2)) == BlockType.WATER);
            when(world.surfaceY(anyLong(), anyLong())).thenAnswer(c -> ground(c.getArgument(0), c.getArgument(1)) + tree(c.getArgument(0), c.getArgument(1)));
            when(world.topY(anyLong(), anyLong())).thenAnswer(c -> top(c.getArgument(0), c.getArgument(1)));
            when(world.getGeneratedWaterLevelAt(anyLong(), anyLong())).thenAnswer(c -> madeWater(c.getArgument(0), c.getArgument(1)));
            when(terrain.getBiomeAt(anyInt(), anyInt())).thenAnswer(c -> biome((int) c.getArgument(0)));
            when(terrain.getFinalTerrainHeightAt(anyInt(), anyInt())).thenAnswer(c -> (int) rim((int) c.getArgument(0), (int) c.getArgument(1)) - 1);
            if (real) return;
            when(manager.getAllEntitiesIncludingPending()).thenAnswer(c -> new ArrayList<>(living));
            when(manager.getEntitiesInRange(any(), anyDouble())).thenAnswer(c -> {
                Vector3dc at = c.getArgument(0);
                double far = c.getArgument(1);
                return living.stream().filter(e -> e.getPosition().distance(at) <= far).toList();
            });
            when(manager.spawnEntity(any(), any())).thenAnswer(c -> make(c.getArgument(0), "", c.getArgument(1)));
            when(manager.spawnCowWithVariant(any(), anyString())).thenAnswer(c -> make(EntityType.COW, c.getArgument(1), c.getArgument(0)));
            doAnswer(c -> {
                Entity e = c.getArgument(0);
                log.add("gone " + names.get(e));
                living.remove(e);
                return null;
            }).when(manager).removeEntity(any());
        }

        boolean ready(long cx, long cz) {
            return Math.floorMod(mix(cx, cz, 1), 12) != 0;
        }

        long rim(long x, long z) {
            return 70 + Math.floorMod(x >> 3, 5L) + Math.floorMod(z >> 4, 4L);
        }

        long ground(long x, long z) {
            if (Math.floorMod(mix(x >> 2, z >> 2, 2), 40) == 0) return rim(x, z) - 20;   // a pit
            return pond(x, z) ? 64 : rim(x, z);
        }

        boolean pond(long x, long z) {
            return Math.floorMod(x, 64L) < 14 && Math.floorMod(z, 48L) < 12;
        }

        int tree(long x, long z) {
            return !pond(x, z) && Math.floorMod(mix(x, z, 3), 23) == 0 ? 5 : 0;
        }

        long top(long x, long z) {
            long g = ground(x, z) + tree(x, z);
            return pond(x, z) && g == 64 ? 67 : block(x, g, z) != BlockType.AIR ? g + 1 : g;
        }

        int madeWater(long x, long z) {
            return biome((int) x) == BiomeType.OCEAN ? 90 : pond(x, z) ? 67 : WorldConfiguration.NO_WATER;
        }

        BiomeType biome(int x) {
            int stripe = Math.floorMod(x >> 6, 12);
            return stripe < 4 ? BiomeType.SHADE : stripe == 11 ? BiomeType.OCEAN : stripe == 10 ? BiomeType.ICE_FIELDS : BiomeType.PLAINS;
        }

        BlockType block(long x, long y, long z) {
            long g = ground(x, z);
            if (y < WorldConfiguration.MIN_Y || y >= WorldConfiguration.MAX_Y) return BlockType.AIR;
            if (y < g - 1) return BlockType.DIRT;
            if (y == g - 1) return Math.floorMod(mix(x, z, 4), 9) == 0 ? BlockType.STONE : pond(x, z) ? BlockType.SAND : BlockType.GRASS;
            if (pond(x, z) && g == 64 && y < 67) return BlockType.WATER;
            if (y < g + tree(x, z)) return BlockType.WOOD;
            if (y == g && tree(x, z) == 0 && !pond(x, z)) {
                int cover = (int) Math.floorMod(mix(x, z, 5), 12);
                if (cover == 0) return BlockType.ROSE;
                if (cover == 1) return BlockType.SNOW;
                if (cover == 2) return BlockType.CAMPFIRE;
            }
            return BlockType.AIR;
        }

        Entity make(EntityType type, String look, Vector3dc at) {
            log.add(type + look + " " + at.x() + " " + at.y() + " " + at.z());
            if (refuses && ++made % 5 == 0) return null;
            kinds |= 1 << type.ordinal();
            return enter(type, at, false, true);
        }

        /** What happened since the last time: who came and in which groups, in their order, then who went. */
        List<String> take() {
            if (real) {
                manager.update(0f);
                List<Entity> there = manager.getAllEntities();
                for (Entity e : List.copyOf(living)) {
                    if (there.contains(e)) continue;
                    log.add("gone " + names.get(e));
                    living.remove(e);
                }
            }
            List<String> all = new ArrayList<>(log.stream().filter(l -> !l.startsWith("gone")).toList());
            all.addAll(log.stream().filter(l -> l.startsWith("gone")).sorted().toList());
            log.clear();
            return all;
        }

        void clear() {
            for (Entity e : List.copyOf(living)) manager.removeEntity(e);
            living.clear();
            log.clear();
            if (real) manager.update(0f);
        }

        private String group(Entity first, List<Entity> all, java.util.function.ToDoubleFunction<Entity> yaw) {
            return "group of " + names.get(first) + ": " + all.stream().map(e -> names.get(e) + " turned " + yaw.applyAsDouble(e)).toList();
        }

        /** One that is there and does nothing. */
        private final class Still extends StubMob {
            private final boolean leaves;

            Still(EntityType type, Vector3dc at, World in, boolean leaves) {
                super(type, at, in);
                this.leaves = leaves;
                setNetworkShadow(true);
            }

            @Override
            public boolean despawnsWhenFar() {
                return leaves;
            }

            @Override
            public void updateClientVisuals(float deltaTime) {
            }

            @Override
            public void onSpawnedWithGroup(List<Entity> group) {
                log.add(Side.this.group(this, group, Entity::getYaw));
            }
        }

        Entity enter(EntityType type, Vector3dc at, boolean called, boolean leaves) {
            if (real) {
                Still e = new Still(type, at, world, leaves);
                e.setCommandSpawned(called);
                names.put(e, names.size());
                living.add(e);
                manager.addEntity(e);
                manager.update(0f); // the stub beside it has everybody at once
                return e;
            }
            Entity e = mock(Entity.class, withSettings().stubOnly());
            Vector3d place = new Vector3d(at);
            when(e.getType()).thenReturn(type);
            when(e.isAlive()).thenReturn(true);
            when(e.getPosition()).thenAnswer(c -> new Vector3d(place));
            when(e.isCommandSpawned()).thenReturn(called);
            when(e.despawnsWhenFar()).thenReturn(leaves);
            names.put(e, names.size());
            doAnswer(c -> turned.put(e, ((Vector3f) c.getArgument(0)).y)).when(e).setRotation(any());
            doAnswer(c -> log.add(group(e, c.getArgument(0), m -> turned.getOrDefault(m, 0f)))).when(e).onSpawnedWithGroup(any());
            living.add(e);
            return e;
        }
    }

    private record Step(List<double[]> players, boolean night, float fog) {
    }

    private static void run(long seed, int seconds, boolean refuses) {
        Side was = Side.before(seed), is = Side.now(seed);
        was.refuses = is.refuses = refuses;
        FrozenEntitySpawner old = new FrozenEntitySpawner(was.world, was.manager);
        EntitySpawner now = new EntitySpawner(is.world, is.manager);
        Step[] step = new Step[1];
        old.setSpawnAnchorSource(() -> step[0].players.stream()
            .map(p -> new FrozenEntitySpawner.SpawnAnchor(new Vector3d(p[0], p[1], p[2]), (int) p[3], p[4] != 0, (int) p[5])).toList());
        now.setSpawnAnchorSource(() -> step[0].players.stream()
            .map(p -> new EntitySpawner.SpawnAnchor(new Vector3d(p[0], p[1], p[2]), (int) p[3], p[4] != 0, (int) p[5])).toList());
        old.setNightSource(() -> step[0].night);
        now.setNightSource(() -> step[0].night);
        for (Side side : List.of(was, is)) when(side.world.getNightFog()).thenAnswer(c -> step[0].fog);

        long gone = 0;
        Random r = new Random(seed);
        List<double[]> players = new ArrayList<>();
        for (int i = 0; i < 3; i++) players.add(new double[] {r.nextDouble(-400, 400), r.nextDouble(60, 90), r.nextDouble(-400, 400), r.nextInt(2, 6), 1, i});
        for (int tick = 0; tick < seconds * 4; tick++) {
            for (double[] p : players) {
                p[0] += r.nextDouble(-2, 2);
                p[2] += r.nextDouble(-2, 2);
                if (r.nextInt(200) == 0) p[0] += r.nextInt(-300, 300);
                p[4] = r.nextInt(60) == 0 ? 0 : 1;
            }
            int there = tick / 300 % 4;
            step[0] = new Step(List.copyOf(players.subList(0, there)), tick / 400 % 2 == 1, tick / 400 % 2 == 1 ? 1f : 0.3f);
            if (r.nextInt(150) == 0) {
                EntityType type = new EntityType[] {EntityType.COW, EntityType.GOBLIN, EntityType.BASS, EntityType.VESTIGE, EntityType.ARROW}[r.nextInt(5)];
                Vector3d at = new Vector3d(r.nextDouble(-500, 500), 70, r.nextDouble(-500, 500));
                boolean called = r.nextBoolean(), leaves = r.nextInt(3) != 0;
                for (Side side : List.of(was, is)) side.enter(type, at, called, leaves);
            }
            old.update(0.25f);
            now.update(0.25f);
            List<String> expected = was.take();
            assertEquals(expected, is.take(), "seed " + seed + " tick " + tick);
            events += expected.size();
            gone += expected.stream().filter(l -> l.startsWith("gone")).count();
        }
        assertEquals(was.world.random().stream("spawner").nextLong(), is.world.random().stream("spawner").nextLong(), "as many rolls");
        seen |= is.kinds;
        removed += gone;
    }

    private static int seen;
    private static long events, removed;

    @Test
    void theSameCreaturesComeAndGo() {
        run(2, 240, true);
        assertTrue(Integer.bitCount(seen) >= 5 && events > 60 && removed > 5, Integer.bitCount(seen) + " kinds, " + events + " events, " + removed + " gone");
    }

    @Test
    @Tag("data")
    void theSameCreaturesComeAndGoForALongTime() {
        for (long seed = 1; seed <= 4; seed++) run(seed, 700, seed % 2 == 0);
        for (EntityType t : new EntityType[] {EntityType.COW, EntityType.CHICKEN, EntityType.SHEEP, EntityType.GOOSE, EntityType.GOBLIN, EntityType.BASS}) {
            assertTrue((seen & 1 << t.ordinal()) != 0, t + " came");
        }
        assertTrue(events > 500 && removed > 100, events + " events, " + removed + " gone");
    }

    /** Nobody stays in the Shade for a minute and a half above: here one does, one stands at its edge, and one walks in and out. */
    @Test
    void theSameVestigesComeToWhoLingersInTheShade() {
        int vestiges = 0;
        for (long seed = 1; seed <= 2; seed++) {
            Side was = Side.before(seed), is = Side.now(seed);
            FrozenEntitySpawner old = new FrozenEntitySpawner(was.world, was.manager);
            EntitySpawner now = new EntitySpawner(is.world, is.manager);
            double[] x = {100, 250, 100};
            int[] alive = {1, 1, 1};
            float[] fog = {1f};
            old.setSpawnAnchorSource(() -> List.of(0, 1, 2).stream().map(i -> new FrozenEntitySpawner.SpawnAnchor(new Vector3d(x[i], 75, 400 * i), 1, alive[i] != 0, i)).toList());
            now.setSpawnAnchorSource(() -> List.of(0, 1, 2).stream().map(i -> new EntitySpawner.SpawnAnchor(new Vector3d(x[i], 75, 400 * i), 1, alive[i] != 0, i)).toList());
            old.setNightSource(() -> true);
            now.setNightSource(() -> true);
            for (Side side : List.of(was, is)) when(side.world.getNightFog()).thenAnswer(c -> fog[0]);
            for (int second = 0; second < 240; second++) {
                x[2] = second / 50 % 2 == 0 ? 100 : 300; // never long enough
                alive[0] = second == 130 ? 0 : 1; // begins again
                fog[0] = second > 160 && second < 200 ? 0.59f : 0.6f; // just too thin for the second time round
                old.update(1f);
                now.update(1f);
                List<String> expected = was.take();
                assertEquals(expected, is.take(), "seed " + seed + " second " + second);
                vestiges += (int) expected.stream().filter(l -> l.startsWith("VESTIGE ")).count();
                if (second % 60 == 59) for (Side side : List.of(was, is)) side.clear(); // room for more
            }
            assertEquals(was.world.random().stream("spawner").nextLong(), is.world.random().stream("spawner").nextLong(), "as many rolls");
        }
        assertTrue(vestiges >= 4, vestiges + " Vestiges");
    }

    @Test
    void theSameHerdsAreThereFromTheBeginning() {
        int herds = 0;
        for (long seed = 1; seed <= 12; seed++) {
            Side was = Side.before(seed), is = Side.now(seed);
            boolean guarded = seed % 3 != 0;
            FrozenAnimalGenerator.spawner = guarded ? new FrozenEntitySpawner(was.world, was.manager) : null;
            EntitySpawner own = guarded ? new EntitySpawner(is.world, is.manager) : null;
            when(is.world.getEntitySpawner()).thenReturn(own);
            long cx = seed - 20, cz = seed * 7 % 31 - 15;
            Cube cube = mock(Cube.class, withSettings().stubOnly());
            when(cube.world()).thenReturn(was.world);
            when(cube.cx()).thenReturn(cx);
            when(cube.cz()).thenReturn(cz);
            when(cube.minX()).thenReturn(cx * 32);
            when(cube.minZ()).thenReturn(cz * 32);
            Random random = new Random(seed ^ 0x6A09E667F3BCC909L ^ (cx * 0x9E3779B97F4A7C15L) ^ (cz * 0xC2B2AE3D27D4EB4FL));
            FrozenAnimalGenerator.spawnAnimals(was.world, cube, random, random);
            EntitySpawner.spawnFirstAnimals(is.world, is.manager, cx, cz);
            assertEquals(was.log, is.log);
            herds += is.log.isEmpty() ? 0 : 1;
        }
        assertTrue(herds > 3, "columns with animals: " + herds);
    }

    /** The same over a real world, whose cells libstonebreak reads without asking here. */
    @Test
    void aRealWorldIsReadTheSame() {
        World world = World.createDetached(new WorldConfiguration(), 12L);
        try {
            Random r = new Random(9);
            for (int x = -32; x < 32; x++) {
                for (int z = -32; z < 32; z++) {
                    int top = world.terrain().getFinalTerrainHeightAt(x, z) - (r.nextInt(30) == 0 ? 12 : 0);
                    boolean pond = x > 5 && x < 16 && z > 5 && z < 16;
                    for (int y = top - 2; y <= top; y++) world.setBlockAt(x, y, z, r.nextInt(12) == 0 ? BlockType.STONE : BlockType.GRASS);
                    for (int y = top + 1; pond && y < top + 4; y++) world.setBlockAt(x, y, z, BlockType.WATER);
                    if (!pond && r.nextInt(10) == 0) world.setBlockAt(x, top + 1, z, r.nextBoolean() ? BlockType.ROSE : BlockType.WOOD);
                }
            }
            int stands = 0, herds = 0;
            for (int i = 0; i < 300; i++) {
                int x = r.nextInt(-34, 34), z = r.nextInt(-34, 34), from = r.nextInt(-400, 700);
                long y = FrozenSpawnLocator.resolveStandingY(world, x, z, from);
                assertEquals(y, SpawnLocator.resolveStandingY(world, x, z, from));
                if (y != SpawnLocator.NO_STAND) stands++;
                if (i < 20) assertEquals(FrozenSpawnLocator.nearestSafeSurface(world, x, z, 3), SpawnLocator.nearestSafeSurface(world, x, z, 3));
                Vector3d spot = com.stonebreak.frozen.FrozenFreshWater.spotIn(world, x, z);
                assertEquals(spot, SpawnLocator.spot(world, (land, out) -> com.stonebreak.abi.GenerationAbi.sbg_fresh_water_spot(land, x, z, out)));
            }
            assertTrue(stands > 50, "places to stand: " + stands);
            for (int c = 0; c < 4; c++) {
                List<List<String>> logs = new ArrayList<>();
                for (int side = 0; side < 2; side++) {
                    List<String> log = new ArrayList<>();
                    EntityManager manager = mock(EntityManager.class, withSettings().stubOnly());
                    when(manager.spawnEntity(any(), any())).thenAnswer(a -> {
                        log.add(a.getArgument(0) + " " + a.getArgument(1));
                        return null;
                    });
                    when(manager.spawnCowWithVariant(any(), anyString())).thenAnswer(a -> {
                        log.add(a.getArgument(0) + " " + a.getArgument(1));
                        return null;
                    });
                    world.setEntityManager(manager);
                    long cx = c % 2 - 1, cz = c / 2 - 1;
                    if (side == 0) {
                        FrozenAnimalGenerator.spawner = null;
                        Random random = new Random(12L ^ 0x6A09E667F3BCC909L ^ (cx * 0x9E3779B97F4A7C15L) ^ (cz * 0xC2B2AE3D27D4EB4FL));
                        FrozenAnimalGenerator.spawnAnimals(world, world.getCube(cx, world.topY(cx * 32, cz * 32) - 1 >> 5, cz), random, random);
                    } else {
                        EntitySpawner.spawnFirstAnimals(world, manager, cx, cz);
                    }
                    logs.add(log);
                }
                assertEquals(logs.get(0), logs.get(1));
                herds += logs.get(0).size();
            }
            assertTrue(herds > 0, "animals");
        } finally {
            world.setEntityManager(null);
            world.cleanup();
        }
    }

    @Test
    void playersBeginAtTheSamePlaces() {
        playersBegin(2, 6);
    }

    @Test
    @Tag("data")
    void playersBeginAtTheSamePlacesInManyWorlds() {
        int[] both = playersBegin(12, 12);
        assertTrue(both[0] > 20 && both[1] > 0, both[0] + " accepted, " + both[1] + " refused");
    }

    private static int[] playersBegin(int worlds, int times) {
        int accepted = 0, refused = 0;
        for (long seed = 1; seed <= worlds; seed++) {
            World world = Side.before(seed * 977).world;
            FrozenSpawnLocator old = new FrozenSpawnLocator(world);
            SpawnLocator now = new SpawnLocator(world);
            for (int i = 0; i < times; i++) {
                Vector3d at = old.findSafeSurfaceSpawn();
                assertEquals(at, now.findSafeSurfaceSpawn());
                Vector3d exact = FrozenSpawnLocator.acceptIfSafeSurface(world, at);
                assertEquals(exact, SpawnLocator.acceptIfSafeSurface(world, at));
                if (exact == null) refused++; else accepted++;
                Random r = new Random(seed * 100 + i);
                long x = r.nextInt(-300, 300), z = r.nextInt(-300, 300);
                assertEquals(FrozenSpawnLocator.nearestSafeSurface(world, x, z, i), SpawnLocator.nearestSafeSurface(world, x, z, i));
                for (long from : new long[] {-500, -384, 0, 60, 66, 75, 300, 638, 640, 5000}) {
                    assertEquals(FrozenSpawnLocator.resolveStandingY(world, x, z, from), SpawnLocator.resolveStandingY(world, x, z, from), x + " " + z + " " + from);
                }
            }
        }
        return new int[] {accepted, refused};
    }
}
