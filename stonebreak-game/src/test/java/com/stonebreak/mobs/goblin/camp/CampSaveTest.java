package com.stonebreak.mobs.goblin.camp;

import com.stonebreak.util.BlockPos;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.blocks.campfire.CampfireRegistry;
import com.stonebreak.blocks.campfire.CampfireState;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.combat.MobWeapon;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.GoblinLoadout;
import com.stonebreak.mobs.goblin.GoblinLoadout.Headwear;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A camp is saved in its fire's cube, one record per goblin: frozen with the cube, it comes back
 * with every goblin where it stood and as hurt as it was.
 */
class CampSaveTest {

    private static final BlockPos FIRE = new BlockPos(4, 64, 4);
    private static final CubePos CUBE = CubePos.ofBlock(FIRE.x(), FIRE.y(), FIRE.z());
    private static final GoblinLoadout DAGGER = new GoblinLoadout(MobWeapon.DAGGER, Headwear.NONE, null, false);
    private static final GoblinLoadout ARCHER = new GoblinLoadout(MobWeapon.BOW, Headwear.BANDANA, "Red", true);
    private static final float TICK = 0.05f;

    private World world;
    private EntityManager entities;
    private Cube cube;
    private CampRegistry camps;

    @BeforeEach
    void setUp() {
        world = mock(World.class);
        entities = mock(EntityManager.class);
        CampfireRegistry fires = mock(CampfireRegistry.class);
        when(world.getEntityManager()).thenReturn(entities);
        when(world.getCampfireRegistry()).thenReturn(fires);
        when(fires.get(FIRE)).thenReturn(new CampfireState(FIRE));
        when(world.isLoaded(anyLong(), anyLong(), anyLong())).thenReturn(true);
        when(world.worldTicks()).thenReturn(1000L);
        cube = new Cube(world, CUBE);
        when(world.getCubeAt(FIRE.x(), FIRE.y(), FIRE.z())).thenReturn(cube);
        camps = new CampRegistry(world);
    }

    private void install(GoblinRecord... goblins) {
        CampRecord record = new CampRecord(FIRE, null, 0.0f, -1L, List.of(goblins), List.of());
        cube.putBlobSection(CampSectionCodec.SECTION, CampSectionCodec.encode(CUBE, List.of(record)));
        camps.cubeInstalled(cube);
    }

    private List<Goblin> spawned(int count) {
        ArgumentCaptor<Goblin> captor = ArgumentCaptor.forClass(Goblin.class);
        verify(entities, times(count)).addEntity(captor.capture());
        return captor.getAllValues();
    }

    private List<CampRecord> section() throws IOException {
        byte[] bytes = cube.blobSection(CampSectionCodec.SECTION);
        return bytes == null ? List.of() : CampSectionCodec.decode(CUBE, bytes);
    }

    @Test
    void goblinsComeBackWhereTheyStoodAsHurtAsTheyWere() {
        install(new GoblinRecord(ARCHER, FIRE.x() + 6.5, FIRE.y(), FIRE.z() - 3.25, 90.0f, 3.0f),
                GoblinRecord.atFire(DAGGER));

        camps.tick(TICK);

        List<Goblin> back = spawned(2);
        Goblin archer = back.get(0).getLoadout().equals(ARCHER) ? back.get(0) : back.get(1);
        Goblin dagger = archer == back.get(0) ? back.get(1) : back.get(0);
        assertEquals(new Vector3d(FIRE.x() + 6.5, FIRE.y(), FIRE.z() - 3.25), archer.getPosition());
        assertEquals(90.0f, archer.getYaw());
        assertEquals(3.0f, archer.getHealth());
        assertTrue(dagger.getPosition().distance(FIRE.x() + 0.5, FIRE.y(), FIRE.z() + 0.5) < 2.0, "no spot: at the fire");
        assertEquals(dagger.getMaxHealth(), dagger.getHealth());
        assertEquals(2, camps.camps().iterator().next().members().size(), "both back in the camp's packs");
    }

    @Test
    void aGoblinWhoseSpotIsNotLoadedWaitsForItThenComesOutAtTheFire() {
        double spotX = FIRE.x() + 40.5;
        when(world.isLoaded(anyLong(), anyLong(), anyLong())).thenAnswer(inv -> (long) inv.getArgument(0) < 30);
        install(new GoblinRecord(ARCHER, spotX, FIRE.y(), FIRE.z(), 0.0f, Float.NaN));

        camps.tick(TICK);
        verify(entities, times(0)).addEntity(any());
        assertEquals(1, camps.camps().iterator().next().waiting().size(), "held for its cube");

        camps.tick(CampRegistry.SPOT_WAIT_SECONDS);

        Goblin g = spawned(1).getFirst();
        assertTrue(g.getPosition().distance(FIRE.x() + 0.5, FIRE.y(), FIRE.z() + 0.5) < 2.0, "waited long enough: at the fire");
    }

    @Test
    void freezingWritesEveryGoblinIntoTheCubeAndTakesThemOutOfTheWorld() throws IOException {
        install(GoblinRecord.atFire(ARCHER), GoblinRecord.atFire(DAGGER));
        camps.tick(TICK);
        List<Goblin> live = spawned(2);
        Goblin wounded = live.getFirst();
        wounded.setPosition(new Vector3d(FIRE.x() + 9.25, FIRE.y() + 1, FIRE.z() + 2.5));
        wounded.setYaw(180.0f);
        wounded.setHealth(2.5f);

        camps.cubeUnloading(cube);

        assertTrue(camps.camps().isEmpty(), "frozen: no longer a live camp");
        for (Goblin g : live) {
            verify(entities).removeEntity(g);
        }
        List<CampRecord> saved = section();
        assertEquals(1, saved.size());
        CampRecord camp = saved.getFirst();
        assertEquals(1000L, camp.stamp(), "stamped with the time it froze");
        assertEquals(2, camp.goblins().size());
        GoblinRecord record = camp.goblins().stream()
                .filter(r -> r.loadout().equals(wounded.getLoadout()) && r.wounded()).findFirst().orElseThrow();
        assertEquals(new Vector3d(FIRE.x() + 9.25, FIRE.y() + 1, FIRE.z() + 2.5), record.spot());
        assertEquals(180.0f, record.yaw());
        assertEquals(2.5f, record.health());
    }

    @Test
    void aSavePointWritesTheLiveCampAndTheCampStaysLive() throws IOException {
        install(GoblinRecord.atFire(ARCHER));
        camps.tick(TICK);
        Goblin g = spawned(1).getFirst();
        g.setPosition(new Vector3d(FIRE.x() + 2, FIRE.y(), FIRE.z() + 2));

        camps.cubeSaving(cube);

        assertEquals(1, camps.camps().size());
        GoblinRecord record = section().getFirst().goblins().getFirst();
        assertEquals(new Vector3d(FIRE.x() + 2, FIRE.y(), FIRE.z() + 2), record.spot());
        verify(entities, times(0)).removeEntity(any());
    }

    @Test
    void aSavePointLeavesACubeWithoutLiveCampsAlone() {
        byte[] frozenElsewhere = {1, 2, 3};
        Cube other = new Cube(world, new CubePos(CUBE.x() + 1, CUBE.y(), CUBE.z()));
        other.putBlobSection(CampSectionCodec.SECTION, frozenElsewhere);

        camps.cubeSaving(other);

        assertArrayEquals(frozenElsewhere, other.blobSection(CampSectionCodec.SECTION),
                "a camp frozen at close is not wiped by the closing save");
    }

    @Test
    void aPutOutFireTakesItsCampOutOfTheCube() throws IOException {
        install(GoblinRecord.atFire(ARCHER), new GoblinRecord(DAGGER, FIRE.x() + 30, FIRE.y(), FIRE.z(), 0, 1.0f));

        camps.extinguished(FIRE);

        assertNull(cube.blobSection(CampSectionCodec.SECTION));
        assertTrue(section().isEmpty());
        for (Goblin g : spawned(2)) {
            assertNull(g.pack().camp(), "loners now");
        }
    }

    @Test
    void aCampWhoseFireIsGoneIsDroppedFromTheCube() {
        when(world.getCampfireRegistry().get(FIRE)).thenReturn(null);
        install(GoblinRecord.atFire(ARCHER));

        assertTrue(camps.camps().isEmpty());
        assertNull(cube.blobSection(CampSectionCodec.SECTION));
    }

    @Test
    void anUnreadableSectionIsDroppedNotACrash() {
        cube.putBlobSection(CampSectionCodec.SECTION, new byte[] {99, 1});
        camps.cubeInstalled(cube);
        assertTrue(camps.camps().isEmpty());
        assertNull(cube.blobSection(CampSectionCodec.SECTION));
    }

    @Test
    void anOldSavesCampIsTakenOverAndSavedAsRecords() throws IOException {
        camps.legacyCamp(FIRE, LegacyCampCodec.wrap("2\nm " + DAGGER.encode() + "\nm " + ARCHER.encode() + "\nt 500\n"));

        GoblinCamp camp = camps.camps().iterator().next();
        assertEquals(2, camp.waiting().size());
        assertEquals(500L, camp.offlineSince());

        camps.cubeSaving(cube);
        CampRecord saved = section().getFirst();
        assertEquals(500L, saved.stamp(), "still owes from when the old save froze it");
        assertEquals(List.of(GoblinRecord.atFire(DAGGER), GoblinRecord.atFire(ARCHER)), saved.goblins());
        assertFalse(saved.goblins().getFirst().hasSpot());
    }
}
