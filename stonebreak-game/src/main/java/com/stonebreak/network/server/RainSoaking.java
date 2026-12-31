package com.stonebreak.network.server;

import static com.stonebreak.player.PlayerConstants.RAIN_SOAK_DURATION;
import static com.stonebreak.player.PlayerConstants.RAIN_SOAK_MIN_RATE;

import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.world.World;
import com.stonebreak.world.weather.CloudColumn;
import com.stonebreak.world.weather.NativeWeather;
import com.stonebreak.world.weather.WeatherLand;
import com.stonebreak.world.weather.WeatherState;
import com.stonebreak.world.weather.WeatherSurface;
import org.joml.Vector3dc;

import java.util.List;

/**
 * Rain soaks the creatures it falls on ({@link StatusEffectType#SOAKED}), so Electricity jumps between them as it does
 * after a Water rune. Rain falls where the clients draw it: the server resolves the same clouds
 * ({@link NativeWeather}) from its own weather clock. Anything over a creature keeps it dry (a roof, a canopy, a cave), and so does snow.
 */
final class RainSoaking implements AutoCloseable {

    /** Seconds between checks; well under {@code RAIN_SOAK_DURATION}, so a creature in steady rain never dries. */
    static final float CHECK_SECONDS = 1f;
    /** Blocks of cover that are only what the creature stands in (a slab, grass), not something over it. */
    private static final double OPEN_COVER = 1.0;

    private final World world;
    private final EntityManager entities;
    private final WeatherState weather;
    private final NativeWeather clouds;
    /** The land under those clouds, as the clients read it; null until there is terrain. */
    private WeatherLand land;
    private float sinceCheck;

    RainSoaking(World world, EntityManager entities, WeatherState weather, long seed) {
        this.world = world;
        this.entities = entities;
        this.weather = weather;
        this.clouds = new NativeWeather(seed);
    }

    void tick(float deltaTime) {
        sinceCheck += deltaTime;
        if (sinceCheck < CHECK_SECONDS) return;
        sinceCheck = 0f;
        List<LivingEntity> creatures = entities.getLivingEntities();
        for (LivingEntity creature : creatures) {
            Vector3dc at = creature.getPosition();
            if (rainsOn(at)) creature.applyStatusEffect(StatusEffectType.SOAKED, RAIN_SOAK_DURATION, 0f);
        }
    }

    /** Whether rain falls on a creature standing at {@code feet}: open sky, rain not snow, and not above the cloud. */
    boolean rainsOn(Vector3dc feet) {
        long x = (long) Math.floor(feet.x()), z = (long) Math.floor(feet.z());
        if (WeatherSurface.coverAbove(world, x, z, feet.y()) > OPEN_COVER) return false;
        if (land == null && world.terrainIfStarted() != null) land = new WeatherLand(world.terrainIfStarted());
        if (land != null) land.update(clouds, feet.x(), feet.z(), 1);
        CloudColumn cloud = clouds.column(weather, feet.x(), feet.z());
        return cloud.precipitation() >= RAIN_SOAK_MIN_RATE && feet.y() < cloud.topY()
                && !WeatherSurface.isSnow(world, x, z);
    }

    @Override
    public void close() {
        if (land != null) land.close();
        clouds.close();
    }
}
