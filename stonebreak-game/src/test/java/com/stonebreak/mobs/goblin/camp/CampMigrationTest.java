package com.stonebreak.mobs.goblin.camp;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.campfire.CampfireRegistry;
import com.stonebreak.items.FoodRules;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.combat.MobWeapon;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.GoblinLoadout;
import com.stonebreak.mobs.goblin.GoblinLoadout.Headwear;
import com.stonebreak.mobs.goblin.pack.GoblinPack;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A camp that keeps coming home empty-handed packs up and leaves as one band, with what meat it can carry. */
class CampMigrationTest {

    private static final BlockPos FIRE = new BlockPos(4, 64, 4);

    private static Goblin goblin() {
        return new Goblin(null, new Vector3d(FIRE.x(), FIRE.y(), FIRE.z()),
                new GoblinLoadout(MobWeapon.DAGGER, Headwear.NONE, null, false));
    }

    @Test
    void theWholeCampLeavesAsOneBandHeadingTowardTheLastAnimalSeen() {
        World world = mock(World.class);
        EntityManager entities = mock(EntityManager.class);
        CampfireRegistry fires = mock(CampfireRegistry.class);
        when(world.getEntityManager()).thenReturn(entities);
        when(world.getCampfireRegistry()).thenReturn(fires);
        CampRegistry camps = new CampRegistry(world);

        GoblinCamp camp = new GoblinCamp(FIRE);
        camp.adopt(goblin().pack());
        for (int i = 1; i < 6; i++) {
            camp.join(goblin()); // two packs: four and two
        }
        camp.addWaiting(new GoblinLoadout(MobWeapon.DAGGER, Headwear.NONE, null, false)); // one away
        camp.stash().add(new ItemStack(ItemType.COOKED_BEEF, 2));
        camp.stash().add(new ItemStack(ItemType.RAW_MUTTON, 1));
        camp.preySeen(new Vector3d(FIRE.x() + 100, FIRE.y(), FIRE.z()));
        assertEquals(2, camp.packs().size());

        GoblinPack band = camps.migrate(camp);

        assertNotNull(band);
        assertEquals(7, band.size(), "every goblin, the one away included, in one band");
        verify(entities, times(1)).addEntity(any());
        for (Goblin g : band.members()) {
            assertNull(g.pack().camp(), "no camp: it is moving on");
        }
        assertNotNull(band.leader());
        assertNotNull(band.cook());
        assertEquals(6, band.carried().food(), "the cooked beef went with it");
        assertEquals(2, band.carried().raw(), "and the raw mutton");
        assertEquals(0, camp.stash().food());
        Vector3d trek = new Vector3d(band.trek());
        assertTrue(trek.x - FIRE.x() > CampRegistry.MIGRATE_DISTANCE * 0.9, "toward the animal it last saw: " + trek);
        verify(fires).setCampData(world, FIRE, null);
        assertTrue(FoodRules.goblinEdible(ItemType.COOKED_BEEF));
    }
}
