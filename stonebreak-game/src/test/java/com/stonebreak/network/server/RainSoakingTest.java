package com.stonebreak.network.server;

import static com.stonebreak.player.PlayerConstants.RAIN_SOAK_DURATION;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.weather.WeatherMode;
import com.stonebreak.world.weather.WeatherState;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/** Rain soaks what stands under the open sky in it, and nothing else. */
class RainSoakingTest {

    private static final long SEED = 3L;
    private static final int GROUND = 60;

    private final World world = World.createDetached(new WorldConfiguration(), SEED);
    private final EntityManager entities = mock(EntityManager.class);
    private final WeatherState weather = new WeatherState(0.0, WeatherMode.STORM);
    private final RainSoaking rain = new RainSoaking(world, entities, weather, SEED);

    @AfterEach
    void close() {
        rain.close();
        world.cleanup();
    }

    /** Standing on stone somewhere the storm rains. */
    private Vector3d rainyPlace() {
        for (int x = 0; x < 6000; x += 50) {
            Vector3d feet = new Vector3d(x + 0.5, GROUND + 1, 0.5);
            if (!rain.rainsOn(feet)) continue;
            world.setBlockAt(x, GROUND, 0, BlockType.STONE);
            assertTrue(rain.rainsOn(feet), "on open ground");
            return feet;
        }
        throw new AssertionError("a storm rains nowhere");
    }

    @Test
    void aRoofKeepsACreatureDry() {
        Vector3d feet = rainyPlace();
        world.setBlockAt((long) Math.floor(feet.x), GROUND + 4, 0, BlockType.STONE);
        assertFalse(rain.rainsOn(feet));
    }

    @Test
    void snowDoesNotSoak() {
        Vector3d feet = rainyPlace();
        world.setBlockAt((long) Math.floor(feet.x), GROUND, 0, BlockType.SNOWY_DIRT);
        assertFalse(rain.rainsOn(feet));
    }

    @Test
    void noRainAboveTheCloudsOrUnderAClearSky() {
        Vector3d feet = rainyPlace();
        assertFalse(rain.rainsOn(new Vector3d(feet.x, 2000, feet.z)));
        weather.setMode(WeatherMode.CLEAR);
        assertFalse(rain.rainsOn(feet));
    }

    @Test
    void onlyTheCreatureInTheRainIsSoaked() {
        Vector3d feet = rainyPlace();
        LivingEntity wet = creatureAt(feet);
        LivingEntity dry = creatureAt(new Vector3d(feet.x, GROUND - 10, feet.z));
        when(entities.getLivingEntities()).thenReturn(List.of(wet, dry));
        rain.tick(RainSoaking.CHECK_SECONDS);
        verify(wet).applyStatusEffect(StatusEffectType.SOAKED, RAIN_SOAK_DURATION, 0f);
        verify(dry, never()).applyStatusEffect(StatusEffectType.SOAKED, RAIN_SOAK_DURATION, 0f);
    }

    private static LivingEntity creatureAt(Vector3d feet) {
        LivingEntity creature = mock(LivingEntity.class);
        when(creature.getPosition()).thenReturn(feet);
        return creature;
    }
}
