package com.stonebreak.network.server;

import static com.stonebreak.player.PlayerConstants.RAIN_SOAK_DURATION;
import static com.stonebreak.player.PlayerConstants.RAIN_SOAK_MIN_RATE;

import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.world.World;
import com.stonebreak.world.weather.CloudColumn;
import com.stonebreak.world.weather.CloudField;
import com.stonebreak.world.weather.TerrainFlow;
import com.stonebreak.world.weather.TerrainRelief;
import com.stonebreak.world.weather.WeatherState;
import com.stonebreak.world.weather.WeatherSurface;
import org.joml.Vector3dc;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Rain soaks the creatures it falls on ({@link StatusEffectType#SOAKED}), so Electricity jumps between them as it does
 * after a Water rune. Rain falls where the clients draw it: the server resolves the same {@link CloudField} from its
 * own weather clock and terrain. Anything over a creature keeps it dry (a roof, a canopy, a cave), and so does snow.
 */
final class RainSoaking implements AutoCloseable {

    /** Seconds between checks; well under {@code RAIN_SOAK_DURATION}, so a creature in steady rain never dries. */
    static final float CHECK_SECONDS = 1f;
    /** Blocks of cover that are only what the creature stands in (a slab, grass), not something over it. */
    private static final double OPEN_COVER = 1.0;

    private final World world;
    private final EntityManager entities;
    private final WeatherState weather;
    private final CloudField field;
    /** The ground the clouds meet, one tile around each creature. */
    private final TerrainRelief relief;
    private float sinceCheck;

    RainSoaking(World world, EntityManager entities, WeatherState weather, long seed) {
        this.world = world;
        this.entities = entities;
        this.weather = weather;
        this.field = new CloudField(seed);
        this.relief = new TerrainRelief((x, z, count, stride, out) ->
                world.terrain().sampleReliefHeights(x, z, count, stride, out), 0);
    }

    void tick(float deltaTime) {
        sinceCheck += deltaTime;
        if (sinceCheck < CHECK_SECONDS) return;
        sinceCheck = 0f;
        List<LivingEntity> creatures = entities.getLivingEntities();
        Set<Long> tiles = new HashSet<>();
        for (LivingEntity creature : creatures) {
            Vector3dc at = creature.getPosition();
            tiles.add(TerrainRelief.tileAt(at.x(), at.z()));
            if (rainsOn(at)) creature.applyStatusEffect(StatusEffectType.SOAKED, RAIN_SOAK_DURATION, 0f);
        }
        relief.focusTiles(tiles);
    }

    /** Whether rain falls on a creature standing at {@code feet}: open sky, rain not snow, and not above the cloud. */
    boolean rainsOn(Vector3dc feet) {
        long x = (long) Math.floor(feet.x()), z = (long) Math.floor(feet.z());
        if (WeatherSurface.coverAbove(world, x, z, feet.y()) > OPEN_COVER) return false;
        double seconds = weather.seconds();
        CloudColumn cloud = TerrainFlow.columnAt(field,
                field.bias(weather.mode(), weather.zones(), feet.x(), feet.z(), seconds),
                relief.sample(feet.x(), feet.z()), feet.x(), feet.z(), seconds);
        return cloud.precipitation() >= RAIN_SOAK_MIN_RATE && feet.y() < cloud.topY()
                && !WeatherSurface.isSnow(world, x, z);
    }

    @Override
    public void close() {
        relief.close();
    }
}
