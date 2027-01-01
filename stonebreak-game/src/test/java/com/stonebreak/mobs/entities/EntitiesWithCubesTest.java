package com.stonebreak.mobs.entities;

import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.save.model.EntityData;
import com.stonebreak.world.save.serialization.EntitySectionCodec;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Entities kept with their cubes (3B-E): the save hook writes a cube's persistent entities into its
 * {@code "entities"} blob section, unload takes them out of the world, install brings them back, and
 * an entity in known air above a column belongs to the highest loaded cube below it.
 */
class EntitiesWithCubesTest {

    private World world;
    private EntityManager em;
    private EntityManager.CubeWatch store;

    @BeforeEach
    void setUp() {
        world = World.createDetached(new WorldConfiguration(), 11L);
        em = new EntityManager(world);
        world.setEntityManager(em);
        store = em.cubeWatch();
    }

    @AfterEach
    void tearDown() {
        em.cleanup();
        world.cleanup();
    }

    private Cube groundCube(long x, long y, long z) {
        assertTrue(world.setBlockAt(x, y - 1, z, BlockType.STONE));
        return world.getCubeAt(x, y - 1, z);
    }

    private Entity cow(double x, double y, double z) {
        Entity cow = new com.stonebreak.mobs.cow.Cow(world, new Vector3d(x, y, z), "Default");
        em.addEntity(cow);
        return cow;
    }

    @Test
    void ownerIsTheEntitysCubeOrTheHighestLoadedCubeBelowIt() {
        Cube ground = groundCube(5, 70, 5); // cube (0, 2, 0)
        assertEquals(new CubePos(0, 2, 0), ground.pos());
        Entity inIt = cow(5.5, 70, 5.5);
        // Known air far above the column's only loaded cube: still that cube's.
        Entity over = cow(5.5, 300, 5.5);
        // Below every loaded cube of the column, and in another column entirely: nobody's.
        cow(5.5, -100, 5.5);
        cow(100.5, 70, 5.5);
        assertEquals(List.of(inIt, over), em.ofCube(0, 2, 0));
        for (long cy = -12; cy < 20; cy++) {
            if (cy != 2) assertTrue(em.ofCube(0, cy, 0).isEmpty());
            assertTrue(em.ofCube(3, cy, 0).isEmpty());
        }
    }

    @Test
    void saveWritesTheSectionAndAnEmptiedCubeDropsIt() throws Exception {
        Cube cube = groundCube(5, 70, 5);
        Entity cow = cow(5.5, 70, 5.5);
        cow(6.5, 250, 6.5); // a second one in the known air above
        store.onCubeSave(world, cube);

        byte[] section = cube.blobSection(EntitySectionCodec.SECTION);
        assertNotNull(section);
        List<EntityData> saved = EntitySectionCodec.decode(section);
        assertEquals(2, saved.size());
        assertEquals(EntityType.COW, saved.get(0).getEntityType());
        assertEquals(70.0, saved.get(0).getPosition().y, 1e-9, "positions are saved as doubles");
        assertTrue(cube.isPayloadDirty());

        em.removeEntity(cow);
        em.getAllEntitiesIncludingPending().forEach(em::removeEntity);
        em.update(0.05f);
        store.onCubeSave(world, cube);
        assertNull(cube.blobSection(EntitySectionCodec.SECTION), "no entities left: the section goes");
    }

    @Test
    void unloadTakesTheEntitiesOutAndInstallBringsThemBack() {
        Cube cube = groundCube(5, 70, 5);
        cow(5.5, 70, 5.5);
        em.update(0.05f);
        assertEquals(1, em.getEntityCount());

        store.onCubeSave(world, cube);
        store.onCubeUnloadPending(world, cube);
        em.update(0.05f);
        assertEquals(0, em.getEntityCount(), "unloaded with its cube");

        // The cube comes back with the blob it was saved with.
        byte[] blob = cube.encodeBlob();
        Cube reloaded = new Cube(world, cube.pos());
        reloaded.decodeBlob(blob);
        store.onCubeInstalled(world, reloaded);
        // Queued (joins at the next update); read before any AI moves it.
        assertEquals(1, em.getAllEntitiesIncludingPending().size());
        Entity back = em.getAllEntitiesIncludingPending().get(0);
        assertEquals(EntityType.COW, back.getType());
        assertEquals(5.5, back.getX(), 1e-9);
        assertEquals(5.5, back.getZ(), 1e-9);
    }

    /** It goes with its cube before it ever joined, and nobody holds on to it. */
    @Test
    void whoHadNotJoinedYetGoesWithItsCubeToo() {
        Cube cube = groundCube(5, 70, 5);
        Entity cow = cow(5.5, 70, 5.5);
        assertTrue(em.holds(cow));
        store.onCubeUnloadPending(world, cube);
        assertTrue(em.getAllEntitiesIncludingPending().isEmpty());
        assertFalse(em.holds(cow));
    }

    @Test
    void aBoatLiesStillWhenItComesBack() {
        Cube cube = groundCube(5, 70, 5);
        com.stonebreak.vehicles.Dinghy boat = new com.stonebreak.vehicles.Dinghy(world, new Vector3d(5, 70, 5), 75f);
        boat.setVelocity(3, 0, -2);
        boat.setHits(1);
        boat.setAge(12);
        em.addEntity(boat);
        store.onCubeSave(world, cube);
        store.onCubeUnloadPending(world, cube);
        store.onCubeInstalled(world, cube);
        com.stonebreak.vehicles.Dinghy back = (com.stonebreak.vehicles.Dinghy) em.getAllEntitiesIncludingPending().getFirst();
        assertEquals(new org.joml.Vector3f(), back.getVelocity());
        assertEquals(List.of(75f, 12f, boat.getHealth()), List.of(back.getYaw(), back.getAge(), back.getHealth()));
    }

    @Test
    void entitiesFarFromTheOriginKeepFullPrecision() {
        long far = 1L << 34; // beyond float precision for whole blocks (2^24)
        Cube cube = groundCube(far + 3, 70, -far + 3);
        Entity cow = cow(far + 3.25, 70, -far + 3.75);
        store.onCubeSave(world, cube);
        store.onCubeUnloadPending(world, cube);
        em.update(0.05f);
        assertFalse(em.getAllEntities().contains(cow));

        Cube reloaded = new Cube(world, cube.pos());
        reloaded.decodeBlob(cube.encodeBlob());
        store.onCubeInstalled(world, reloaded);
        Entity back = em.getAllEntitiesIncludingPending().get(0);
        assertEquals(far + 3.25, back.getX(), 1e-9);
        assertEquals(-far + 3.75, back.getZ(), 1e-9);
    }

    @Test
    void theGeneratedMarkSurvivesTheBlob() {
        Cube cube = groundCube(16, 70, 16);
        assertNull(cube.blobSection("entities.gen"));
        store.onColumnReady(world, 0, 0);
        assertArrayEquals(new byte[] {1}, cube.blobSection("entities.gen"));
        int first = em.getAllEntitiesIncludingPending().size();
        Cube reloaded = new Cube(world, cube.pos());
        reloaded.decodeBlob(cube.encodeBlob());
        assertArrayEquals(new byte[] {1}, reloaded.blobSection("entities.gen"));
        store.onColumnReady(world, 0, 0);
        assertEquals(first, em.getAllEntitiesIncludingPending().size(), "no second herd");
    }

    /** One of each kind that is saved, with nothing about it as it begins. */
    private List<Entity> oneOfEach() {
        java.util.Random r = new java.util.Random(481);
        List<Entity> all = new java.util.ArrayList<>();
        for (int i = 0; i < 3; i++) {
            BlockDrop block = new BlockDrop(world, at(r), BlockType.STONE);
            block.setStackCount(1 + r.nextInt(60));
            block.setDespawnTimer(r.nextFloat() * 300);
            ItemDrop item = new ItemDrop(world, at(r), new ItemStack(ItemType.RAW_BEEF, 1 + r.nextInt(5)));
            item.setStackCount(1 + r.nextInt(60));
            item.setDespawnTimer(r.nextFloat() * 300);
            ItemDrop bucket = new ItemDrop(world, at(r), new ItemStack(ItemType.WOODEN_BUCKET, 1, "water"));
            ItemDrop blocks = new ItemDrop(world, at(r), new ItemStack(BlockType.DIRT, 7));
            com.stonebreak.mobs.cow.Cow cow = new com.stonebreak.mobs.cow.Cow(world, at(r), "Angus");
            cow.setCanBeMilked(i == 1);
            cow.setMilkRegenTimer(r.nextFloat() * 300);
            cow.getAI().setState(com.stonebreak.mobs.entities.ai.MobBehaviorState.GRAZING);
            Entity sheep = new com.stonebreak.mobs.sheep.Sheep(world, at(r), i == 0 ? "Sheared" : "default");
            Entity chicken = new com.stonebreak.mobs.chicken.Chicken(world, at(r)), goose = new com.stonebreak.mobs.goose.Goose(world, at(r));
            Entity goblin = new com.stonebreak.mobs.goblin.Goblin(world, at(r));
            com.stonebreak.vehicles.Dinghy dinghy = new com.stonebreak.vehicles.Dinghy(world, at(r), r.nextFloat() * 360);
            dinghy.setHits(i);
            for (Entity e : List.of(block, item, bucket, blocks, cow, sheep, chicken, goose, goblin, dinghy)) {
                if (e instanceof LivingEntity) {
                    e.setRotation(new org.joml.Vector3f(0, r.nextFloat() * 360, 0));
                    e.setHealth(0.5f + r.nextFloat());
                }
                e.setVelocity(r.nextFloat(), -r.nextFloat(), r.nextFloat());
                e.setAge(r.nextFloat() * 1000);
                if (i == 2) e.setScriptData("quest=aGVsbG8=");
                all.add(e);
            }
        }
        return all;
    }

    private static Vector3d at(java.util.Random r) {
        return new Vector3d(1 + r.nextDouble() * 30, 65 + r.nextDouble() * 30, 1 + r.nextDouble() * 30);
    }

    @Test
    void everyKindIsSavedAsEverAndComesBackAsItWas() throws Exception {
        Cube cube = groundCube(5, 70, 5);
        List<Entity> all = oneOfEach();
        Entity arrow = new Arrow(world, new Vector3d(4, 75, 4), new org.joml.Vector3f(1, 0, 0)); // not part of a save
        all.forEach(em::addEntity);
        em.addEntity(arrow);
        store.onCubeSave(world, cube);
        byte[] section = cube.blobSection(EntitySectionCodec.SECTION);
        byte[] before = com.stonebreak.frozen.FrozenEntitySectionCodec.encode(all.stream().map(com.stonebreak.frozen.FrozenEntitySerializer::serialize).toList());
        List<EntityData> saved = EntitySectionCodec.decode(section), expected = EntitySectionCodec.decode(before);
        assertEquals(all.size(), saved.size());
        assertEquals(all.size() * 2 / 3, saved.stream().filter(d -> d.getScriptData() == null).count());
        for (int i = 0; i < all.size(); i++) {
            byte[] one = EntitySectionCodec.encode(List.of(saved.get(i))), other = com.stonebreak.frozen.FrozenEntitySectionCodec.encode(List.of(expected.get(i)));
            if (saved.get(i).getScriptData() == null) assertArrayEquals(other, one, saved.get(i).getEntityType() + "\n" + new String(one, java.nio.charset.StandardCharsets.UTF_8));
        }

        store.onCubeUnloadPending(world, cube);
        em.cleanup();
        assertTrue(em.getAllEntitiesIncludingPending().isEmpty());
        Cube back = new Cube(world, cube.pos());
        back.decodeBlob(cube.encodeBlob());
        store.onCubeInstalled(world, back);
        List<Entity> again = em.getAllEntitiesIncludingPending();
        for (int i = 0; i < all.size(); i++) { // a boat lies still when its land comes back
            if (!(again.get(i) instanceof com.stonebreak.vehicles.Dinghy boat)) continue;
            EntityData old = com.stonebreak.frozen.FrozenEntitySerializer.serialize(com.stonebreak.frozen.FrozenEntitySerializer.deserialize(expected.get(i), world));
            assertEquals(new org.joml.Vector3f(), old.getVelocity());
            assertEquals(old.getVelocity(), boat.getVelocity());
            assertEquals(all.get(i).getHealth(), boat.getHealth());
            boat.setVelocity(all.get(i).getVelocity());
        }
        store.onCubeSave(world, back);
        assertEquals(new String(section, java.nio.charset.StandardCharsets.UTF_8), new String(back.blobSection(EntitySectionCodec.SECTION), java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void anUnreadableSectionIsDroppedAndTheCubeStays() {
        Cube cube = groundCube(5, 70, 5);
        cube.putBlobSection(EntitySectionCodec.SECTION, new byte[] {0, 0, 0, 9, 1});
        store.onCubeInstalled(world, cube);
        assertNull(cube.blobSection(EntitySectionCodec.SECTION));
        assertTrue(em.getAllEntitiesIncludingPending().isEmpty());
    }
}
