package com.stonebreak.mobs.bass;

import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.network.EntityReplicationRegistry;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static com.stonebreak.player.PlayerConstants.RANGER_PREY_SPEED_BONUS;
import static com.stonebreak.player.PlayerConstants.RUNE_KINETIC_SPEED_BONUS;
import static com.stonebreak.player.PlayerConstants.SPRINT_MULTIPLIER;
import static com.stonebreak.player.PlayerConstants.SWIM_SPEED;
import static com.stonebreak.player.PlayerConstants.WATER_HORIZONTAL_DRAG;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** Every bass has a size of its own, and its stats follow from it. */
class BassSizeTest {

    @Test
    void sizesCoverTheWholeRange() {
        Random random = new Random(1);
        float smallest = BassSize.MAX;
        float largest = BassSize.MIN;
        for (int i = 0; i < 1000; i++) {
            float length = BassSize.random(random).length();
            smallest = Math.min(smallest, length);
            largest = Math.max(largest, length);
        }
        assertEquals(BassSize.MIN, smallest, 0.02f);
        assertEquals(BassSize.MAX, largest, 0.02f);
        assertEquals(BassSize.MIN, new BassSize(Float.NaN).length());
    }

    @Test
    void theTypeIsAMiddlingFish() {
        BassSize middling = new BassSize((BassSize.MIN + BassSize.MAX) / 2f);
        assertEquals(EntityType.BASS.getMaxHealth(), middling.maxHealth(), 1e-4f);
        assertTrue(new BassSize(BassSize.MIN).maxHealth() < middling.maxHealth());
        assertTrue(new BassSize(BassSize.MAX).maxHealth() > middling.maxHealth());
    }

    @Test
    void evenTheSmallestOutswimsThePlayerWithEverySpeedBonus() {
        float swimmer = SWIM_SPEED / WATER_HORIZONTAL_DRAG * SPRINT_MULTIPLIER
                * (1f + RANGER_PREY_SPEED_BONUS) * (1f + RUNE_KINETIC_SPEED_BONUS);
        assertTrue(new BassSize(BassSize.MIN).boltSpeed() > swimmer, "a player can make " + swimmer);
    }

    @Test
    void clientsSeeTheFishAtItsOwnSize() {
        World world = mock(World.class);
        Bass fish = new Bass(world, new Vector3d(), new BassSize(0.62f));
        Bass shadow = (Bass) EntityReplicationRegistry.createShadow(EntityType.BASS, world, new Vector3d(),
                EntityReplicationRegistry.metadataFor(fish));
        assertEquals(fish.size(), shadow.size());
        assertEquals(fish.getMaxHealth(), shadow.getMaxHealth());
        assertEquals(0.62f, shadow.getScale().x, 1e-6f);
    }
}
