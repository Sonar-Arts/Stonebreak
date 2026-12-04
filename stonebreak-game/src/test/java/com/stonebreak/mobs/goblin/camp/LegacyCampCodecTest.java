package com.stonebreak.mobs.goblin.camp;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.combat.MobWeapon;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.GoblinLoadout;
import com.stonebreak.mobs.goblin.GoblinLoadout.Headwear;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Camps older saves kept in their fire's state string still load, goblins and stores alike. */
class LegacyCampCodecTest {

    private static final BlockPos FIRE = new BlockPos(10, 50, -4);
    private static final GoblinLoadout ARCHER = new GoblinLoadout(MobWeapon.BOW, Headwear.PIRATE_HAT, null, true);
    private static final GoblinLoadout DAGGER = new GoblinLoadout(MobWeapon.DAGGER, Headwear.BANDANA, "Red", false);

    @Test
    void aVersionTwoCampLoads() {
        String v2 = LegacyCampCodec.wrap("2\nm " + ARCHER.encode() + "\nm " + DAGGER.encode() + "\nc 12 50 -4\nr 40\nt 7000\n"
                + "s " + ItemType.COOKED_BEEF.getId() + " 3\ns " + ItemType.RAW_MUTTON.getId() + " 1\n");

        GoblinCamp back = LegacyCampCodec.decode(FIRE, v2);

        assertEquals(List.of(GoblinRecord.atFire(ARCHER), GoblinRecord.atFire(DAGGER)), back.waiting(),
                "old goblins had no spot: they come out at the fire, unhurt");
        assertEquals(new BlockPos(12, 50, -4), back.chest());
        assertEquals(40.0f, back.repairWait());
        assertEquals(7000L, back.offlineSince(), "frozen at 7000: owes from then");
        assertEquals(9, back.stash().food(), "the cooked beef is the food");
        assertEquals(2, back.stash().raw(), "the raw mutton is kept apart");
    }

    @Test
    void aVersionOneCampHasNoStampAndOwesNothing() {
        String v1 = LegacyCampCodec.wrap("1\nm " + DAGGER.encode() + "\nr 40\ns " + ItemType.COOKED_BEEF.getId() + " 2\n");

        GoblinCamp back = LegacyCampCodec.decode(FIRE, v1);

        assertEquals(List.of(GoblinRecord.atFire(DAGGER)), back.waiting());
        assertEquals(40.0f, back.repairWait());
        assertEquals(6, back.stash().food());
        assertEquals(-1L, back.offlineSince(), "no stamp: no catch-up");
    }

    @Test
    void unreadableDataIsAnEmptyCampNotACrash() {
        GoblinCamp back = LegacyCampCodec.decode(FIRE, "%%% not base64 %%%");
        assertEquals(0, back.population());
        assertTrue(back.stash().isEmpty());
    }

    @Test
    void aRecalledGoblinRejoinsTheRosterWhereItStoodAndItsMeatTheStash() {
        GoblinCamp camp = new GoblinCamp(FIRE);
        Goblin g = new Goblin(null, new Vector3d(14.5, 50, -2), DAGGER);
        camp.adopt(g.pack());
        g.setHealth(g.getMaxHealth() - 2);
        g.inventory().add(new ItemStack(ItemType.RAW_BEEF, 2));
        g.pack().memberRemoved(g); // it wandered off into a chunk that unloaded

        assertEquals(1, camp.waiting().size());
        GoblinRecord record = camp.waiting().get(0);
        assertTrue(record.hasSpot());
        assertEquals(new Vector3d(14.5, 50, -2), record.spot());
        assertEquals(g.getMaxHealth() - 2, record.health());
        assertEquals(0, camp.members().size());
        assertEquals(6, camp.stash().raw(), "its raw beef went into the stash, still raw");
        assertEquals(1, camp.population());
    }

    @Test
    void aGoblinBroughtHomeComesOutAtTheFireButStaysHurt() {
        GoblinCamp camp = new GoblinCamp(FIRE);
        Goblin g = new Goblin(null, new Vector3d(80, 50, 80), DAGGER);
        camp.adopt(g.pack());
        g.setHealth(1.0f);
        g.pack().leave(g);
        camp.recallHome(g);

        GoblinRecord record = camp.waiting().get(0);
        assertFalse(record.hasSpot());
        assertEquals(1.0f, record.health());
    }
}
