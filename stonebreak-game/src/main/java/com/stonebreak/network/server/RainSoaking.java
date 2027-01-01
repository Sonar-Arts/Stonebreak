package com.stonebreak.network.server;

import static com.stonebreak.player.PlayerConstants.RAIN_SOAK_DURATION;
import static com.stonebreak.player.PlayerConstants.RAIN_SOAK_MIN_RATE;

import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.world.World;
import com.stonebreak.world.weather.CloudField;
import com.stonebreak.world.weather.TerrainRelief;
import com.stonebreak.world.weather.WeatherState;
import com.stonebreak.world.weather.WeatherSurface;
import org.joml.Vector3dc;

import java.util.List;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;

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
        List<Vector3dc> feet = creatures.stream().<Vector3dc>map(LivingEntity::getPosition).toList();
        boolean[] soaked = rainOn(feet);
        for (int i = 0; i < soaked.length; i++) {
            if (soaked[i]) creatures.get(i).applyStatusEffect(StatusEffectType.SOAKED, RAIN_SOAK_DURATION, 0f);
        }
        relief.focus(places(feet));
    }

    /** Whether rain falls on a creature standing at {@code feet}: open sky, rain not snow, and not above the cloud. */
    boolean rainsOn(Vector3dc feet) {
        return rainOn(List.of(feet))[0];
    }

    private boolean[] rainOn(List<Vector3dc> feet) {
        // The cloud is asked only over those in the open, and all at once.
        int[] open = IntStream.range(0, feet.size()).filter(i -> !(WeatherSurface.coverAbove(world, blockX(feet.get(i)), blockZ(feet.get(i)),
                feet.get(i).y()) > OPEN_COVER)).toArray();
        float[] rain = new float[open.length];
        int[] cloudTop = new int[open.length];
        field.rain(weather, relief, places(IntStream.of(open).mapToObj(feet::get).toList()), rain, cloudTop);
        boolean[] out = new boolean[feet.size()];
        for (int k = 0; k < open.length; k++) {
            Vector3dc at = feet.get(open[k]);
            out[open[k]] = rain[k] >= RAIN_SOAK_MIN_RATE && at.y() < cloudTop[k] && !WeatherSurface.isSnow(world, blockX(at), blockZ(at));
        }
        return out;
    }

    private static double[] places(List<Vector3dc> feet) {
        return feet.stream().flatMapToDouble(at -> DoubleStream.of(at.x(), at.z())).toArray();
    }

    private static long blockX(Vector3dc at) {
        return (long) Math.floor(at.x());
    }

    private static long blockZ(Vector3dc at) {
        return (long) Math.floor(at.z());
    }

    @Override
    public void close() {
        relief.close();
    }
}
