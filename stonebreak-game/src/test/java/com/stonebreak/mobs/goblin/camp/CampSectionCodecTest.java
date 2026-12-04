package com.stonebreak.mobs.goblin.camp;

import com.openmason.engine.util.BlockPos;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.combat.MobWeapon;
import com.stonebreak.mobs.goblin.GoblinLoadout;
import com.stonebreak.mobs.goblin.GoblinLoadout.Headwear;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The camps of a cube, as bytes in its blob: every camp and every goblin comes back as it was saved. */
class CampSectionCodecTest {

    private static final BlockPos FIRE = new BlockPos(10, 50, -4);
    private static final CubePos CUBE = CubePos.ofBlock(FIRE.x(), FIRE.y(), FIRE.z());
    private static final GoblinLoadout ARCHER = new GoblinLoadout(MobWeapon.BOW, Headwear.PIRATE_HAT, null, true);
    private static final GoblinLoadout DAGGER = new GoblinLoadout(MobWeapon.DAGGER, Headwear.BANDANA, "Red", false);

    /** A goblin that stood at a spot on the sixteenth-block grid, facing a whole number of 1/256 turns. */
    private static GoblinRecord standing(double dx, double dy, double dz, float yaw, float health) {
        return new GoblinRecord(ARCHER, FIRE.x() + dx, FIRE.y() + dy, FIRE.z() + dz, yaw, health);
    }

    private static CampRecord fullCamp() {
        return new CampRecord(FIRE, new BlockPos(FIRE.x() + 2, FIRE.y(), FIRE.z() - 1), 40.0f, 123_456L,
                List.of(standing(3.5, 0.0, -1.25, 90.0f, 4.5f),
                        standing(-40.0625, 2.0, 17.0, 0.0f, Float.NaN),
                        GoblinRecord.atFire(DAGGER)),
                List.of(new CampRecord.Stack(ItemType.COOKED_BEEF.getId(), 3),
                        new CampRecord.Stack(ItemType.RAW_MUTTON.getId(), 1)));
    }

    @Test
    void everyCampInTheCubeRoundTrips() throws IOException {
        CampRecord camp = fullCamp();
        BlockPos otherFire = new BlockPos(FIRE.x() + 5, FIRE.y() + 3, FIRE.z() - 6); // same cube
        CampRecord bare = new CampRecord(otherFire, null, 0.0f, -1L, List.of(GoblinRecord.atFire(DAGGER)), List.of());

        List<CampRecord> back = CampSectionCodec.decode(CUBE, CampSectionCodec.encode(CUBE, List.of(camp, bare)));

        assertEquals(List.of(camp, bare), back);
    }

    @Test
    void aGoblinComesBackWhereItStoodFacingTheSameWayAsHurtAsItWas() throws IOException {
        CampRecord back = CampSectionCodec.decode(CUBE, CampSectionCodec.encode(CUBE, List.of(fullCamp()))).get(0);
        GoblinRecord hurt = back.goblins().get(0);
        assertTrue(hurt.hasSpot());
        assertEquals(FIRE.x() + 3.5, hurt.x());
        assertEquals(FIRE.z() - 1.25, hurt.z());
        assertEquals(90.0f, hurt.yaw());
        assertEquals(4.5f, hurt.health());
        assertFalse(back.goblins().get(1).wounded(), "unhurt is not written as a number");
        assertFalse(back.goblins().get(2).hasSpot(), "a goblin with no spot still comes out at the fire");
    }

    @Test
    void spotsAreKeptToASixteenthOfABlock() throws IOException {
        GoblinRecord off = new GoblinRecord(ARCHER, FIRE.x() + 0.53, FIRE.y() + 0.01, FIRE.z() - 7.71, 37.0f, Float.NaN);
        CampRecord camp = new CampRecord(FIRE, null, 0.0f, -1L, List.of(off), List.of());

        GoblinRecord back = CampSectionCodec.decode(CUBE, CampSectionCodec.encode(CUBE, List.of(camp))).get(0).goblins().get(0);

        assertEquals(off.x(), back.x(), 1.0 / 32);
        assertEquals(off.y(), back.y(), 1.0 / 32);
        assertEquals(off.z(), back.z(), 1.0 / 32);
        assertEquals(off.yaw(), back.yaw(), 360.0f / 512);
    }

    @Test
    void aGoblinShufflingInPlaceWritesTheSameBytes() {
        CampRecord here = new CampRecord(FIRE, null, 0.0f, 5L,
                List.of(new GoblinRecord(ARCHER, FIRE.x() + 1.500, FIRE.y(), FIRE.z(), 0.0f, Float.NaN)), List.of());
        CampRecord jittered = new CampRecord(FIRE, null, 0.0f, 5L,
                List.of(new GoblinRecord(ARCHER, FIRE.x() + 1.502, FIRE.y(), FIRE.z(), 0.0f, Float.NaN)), List.of());
        assertTrue(Arrays.equals(CampSectionCodec.encode(CUBE, List.of(here)), CampSectionCodec.encode(CUBE, List.of(jittered))),
                "so a cube is not dirtied by physics noise");
    }

    @Test
    void aFullCampIsSmall() {
        List<GoblinRecord> goblins = new ArrayList<>();
        for (int i = 0; i < CampGrowth.MAX_POPULATION; i++) {
            goblins.add(new GoblinRecord(DAGGER, FIRE.x() + i * 3.3, FIRE.y() + 1, FIRE.z() - i * 2.1, i * 30.0f, 3.0f));
        }
        CampRecord camp = new CampRecord(FIRE, new BlockPos(FIRE.x() + 1, FIRE.y(), FIRE.z()), 12.0f, 9_000_000L,
                goblins, List.of(new CampRecord.Stack(ItemType.COOKED_BEEF.getId(), 64)));
        int bytes = CampSectionCodec.encode(CUBE, List.of(camp)).length;
        assertTrue(bytes < 400, "a dozen goblins in " + bytes + " bytes");
    }

    @Test
    void noCampsIsNoSection() {
        assertNull(CampSectionCodec.encode(CUBE, List.of()));
    }

    @Test
    void negativeCoordinatesRoundTrip() throws IOException {
        BlockPos fire = new BlockPos(-33, -200, -1);
        CubePos cube = CubePos.ofBlock(fire.x(), fire.y(), fire.z());
        CampRecord camp = new CampRecord(fire, new BlockPos(-35, -200, 1), 0.0f, 0L,
                List.of(new GoblinRecord(DAGGER, -60.5, -199.0, 4.25, 180.0f, 1.0f)), List.of());
        assertEquals(List.of(camp), CampSectionCodec.decode(cube, CampSectionCodec.encode(cube, List.of(camp))));
    }

    @Test
    void aCampWhoseFireIsInAnotherCubeIsRefused() {
        CampRecord elsewhere = new CampRecord(new BlockPos(FIRE.x() + 32, FIRE.y(), FIRE.z()), null, 0.0f, -1L,
                List.of(), List.of());
        assertThrows(IllegalArgumentException.class, () -> CampSectionCodec.encode(CUBE, List.of(elsewhere)));
    }

    @Test
    void damagedBytesAreAnErrorNotAWrongCamp() {
        byte[] good = CampSectionCodec.encode(CUBE, List.of(fullCamp()));
        assertThrows(IOException.class, () -> CampSectionCodec.decode(CUBE, Arrays.copyOf(good, good.length - 3)), "cut short");
        byte[] longer = Arrays.copyOf(good, good.length + 2);
        assertThrows(IOException.class, () -> CampSectionCodec.decode(CUBE, longer), "stray bytes");
        byte[] future = good.clone();
        future[0] = (byte) (CampSectionCodec.VERSION + 1);
        assertThrows(IOException.class, () -> CampSectionCodec.decode(CUBE, future), "a version this build cannot read");
        assertThrows(IOException.class, () -> CampSectionCodec.decode(CUBE, new byte[] {1, (byte) 0xFF, (byte) 0xFF, 0x7F}),
                "a count no camp section could hold");
    }
}
