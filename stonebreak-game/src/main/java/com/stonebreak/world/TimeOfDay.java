package com.stonebreak.world;

import com.openmason.engine.atmosphere.CelestialModel;
import com.openmason.engine.atmosphere.CelestialSettings;
import com.openmason.engine.atmosphere.CelestialState;
import com.openmason.engine.atmosphere.SkyTrack;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.abi.WeatherAbi.sbg_sky_key;
import org.joml.Vector3f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * The day and the time of a world, in ticks: 0 is dawn (6:00), 6000 noon, 12000 dusk, 18000 midnight, 24000 the next dawn. The clock and every value
 * of the sky (length of the day, latitude, twilight, the month, the ambient curve) are libstonebreak's ({@code stonebreak/weather.h}, #480), the
 * paths of sun and moon the engine's ({@link CelestialModel}).
 *
 * <p>Threading: one thread writes a given clock (the server tick thread for the server's, the game thread for a client's). The time may be read from
 * any thread: day and tick are one number, so they are always of the same moment.
 */
public class TimeOfDay {

    public static final int TICKS_PER_DAY = WeatherAbi.SBG_TICKS_PER_DAY;
    /** Real seconds a day takes at timeSpeed 1. */
    public static final float DAY_LENGTH_SECONDS = WeatherAbi.SBG_DAY_SECONDS;
    /** Last valid day (about 2.7 million in-game years). */
    public static final long MAX_DAY = WeatherAbi.SBG_MAX_DAY;
    /** Last valid absolute time: the final tick of {@link #MAX_DAY}. */
    public static final long MAX_TOTAL_TICKS = WeatherAbi.SBG_MAX_TICKS;
    public static final float MAX_TIME_SPEED = WeatherAbi.SBG_MAX_TIME_SPEED;

    /** The latitude the sky is seen from, degrees north. */
    public static final float LATITUDE_DEG = WeatherAbi.SBG_LATITUDE;
    /** How much the sky slows around sunrise and sunset, and speeds up at noon and midnight to make up for it. */
    public static final float TWILIGHT_DILATION = WeatherAbi.SBG_TWILIGHT_DILATION;
    /** Ambient light with the sun on the horizon, and at its lowest, at midnight. */
    public static final float HORIZON_AMBIENT = WeatherAbi.SBG_HORIZON_AMBIENT, MIDNIGHT_AMBIENT = WeatherAbi.SBG_MIDNIGHT_AMBIENT;
    /** The ambient light level by the sun's elevation (degrees), as data for the engine's sky model. */
    public static final SkyTrack AMBIENT_CURVE = ambientCurve();

    public static final int DAWN = WeatherAbi.SBG_DAWN;         // 6:00 AM
    public static final int SUNRISE = WeatherAbi.SBG_SUNRISE;   // ~7:00 AM
    public static final int NOON = WeatherAbi.SBG_NOON;         // 12:00 PM
    public static final int SUNSET = WeatherAbi.SBG_SUNSET;     // ~5:00 PM
    public static final int DUSK = WeatherAbi.SBG_DUSK;         // 6:00 PM
    public static final int MIDNIGHT = WeatherAbi.SBG_MIDNIGHT; // 12:00 AM

    /** The engine's celestial model with Stonebreak's values: built on first use. */
    private static final class Sky {
        static final CelestialModel MODEL = new CelestialModel(settings());

        private static CelestialSettings settings() {
            try (Scratch s = Scratch.open()) {
                MemorySegment all = s.bytes(CelestialSettings.BYTES);
                WeatherAbi.sbg_celestial_get(all);
                return CelestialSettings.readFrom(all);
            }
        }
    }

    private static SkyTrack ambientCurve() {
        try (Scratch s = Scratch.open()) {
            MemorySegment pointer = s.bytes(ValueLayout.ADDRESS.byteSize());
            SkyTrack.Key[] keys = new SkyTrack.Key[WeatherAbi.sbg_ambient_curve(pointer)];
            MemorySegment all = pointer.get(ValueLayout.ADDRESS, 0).reinterpret(sbg_sky_key.BYTES * keys.length);
            for (int i = 0; i < keys.length; i++) {
                long at = sbg_sky_key.BYTES * i;
                keys[i] = new SkyTrack.Key(sbg_sky_key.get_x(all, at), sbg_sky_key.get_value(all, at, 0), sbg_sky_key.get_value(all, at, 1),
                        sbg_sky_key.get_value(all, at, 2), SkyTrack.Ease.values()[sbg_sky_key.get_ease(all, at)]);
            }
            return SkyTrack.of(keys);
        }
    }

    /** Stonebreak's sky: the engine's celestial model built from libstonebreak's values. */
    public static CelestialModel celestial() {
        return Sky.MODEL;
    }

    /** The sky at one clock value, kept because every pass and many mobs ask within a tick. */
    private record Moment(long total, CelestialState sky, float ambient) {
    }

    /** {@code sbg_clock*}; it goes with this object. */
    private final MemorySegment clock;
    private volatile Moment moment;

    /** Creates a new TimeOfDay system starting at dawn. */
    public TimeOfDay() {
        this(DAWN);
    }

    /**
     * Creates a new TimeOfDay system starting at the specified absolute time
     * (day × {@link #TICKS_PER_DAY} + tick; anything under a day is day 0).
     */
    public TimeOfDay(long startTicks) {
        MemorySegment made = WeatherAbi.sbg_clock_create(startTicks);
        if (made.equals(MemorySegment.NULL)) throw new IllegalArgumentException(GameLibrary.error());
        clock = made.reinterpret(Arena.ofAuto(), WeatherAbi::sbg_clock_destroy);
    }

    /** What the clock refuses is a wrong argument. */
    private static void check(int result) {
        if (result < 0) throw new IllegalArgumentException(GameLibrary.error());
    }

    /** Whether {@code ticks} is a valid absolute time: 0 to {@link #MAX_TOTAL_TICKS}. */
    public static boolean isValidTotalTicks(long ticks) {
        return WeatherAbi.sbg_ticks_valid(ticks) != 0;
    }

    /** The tick (0-23999) at clock time {@code hour}:{@code minute}, 24-hour; {@link #getTimeString} then shows the same minute back. */
    public static long ticksAtClock(int hour, int minute) {
        long tick = WeatherAbi.sbg_ticks_at(hour, minute);
        if (tick < 0) throw new IllegalArgumentException("clock time must be 0:00-23:59, got " + hour + ":" + minute);
        return tick;
    }

    /** Whether {@code speed} is a valid timeSpeed: finite, 0 to {@link #MAX_TIME_SPEED}. */
    public static boolean isValidTimeSpeed(float speed) {
        return WeatherAbi.sbg_time_speed_valid(speed) != 0;
    }

    /**
     * Updates the time of day by {@code deltaTime} real seconds. The fraction of a tick is carried to the next update.
     *
     * @throws IllegalArgumentException for a negative or endless step, or one past the last tick
     */
    public void update(float deltaTime) {
        check(WeatherAbi.sbg_clock_advance(clock, deltaTime));
    }

    /**
     * Corrects this (client) clock toward an authoritative server sample (absolute ticks): a large error at once, a small one by a tenth a call, so
     * the sky never visibly jumps. The day follows the server's.
     */
    public void nudgeTo(long serverTicks) {
        check(WeatherAbi.sbg_clock_follow(clock, serverTicks));
    }

    /** Gets the current time in ticks (0-23999). */
    public long getTicks() {
        return getTotalTicks() % TICKS_PER_DAY;
    }

    /**
     * Sets the current absolute time: day × {@link #TICKS_PER_DAY} + tick. A value under
     * one day keeps the world on day 0, which is what saves from before the day count hold.
     *
     * @throws IllegalArgumentException if {@code ticks} is outside 0 to {@link #MAX_TOTAL_TICKS}
     */
    public void setTicks(long ticks) {
        check(WeatherAbi.sbg_clock_set(clock, ticks));
    }

    /** Sets the time of day (wrapped into 0-23999), staying on the current day. */
    public void setTimeOfDayTicks(long ticks) {
        check(WeatherAbi.sbg_clock_set_time_of_day(clock, ticks));
    }

    /** Whole days elapsed since the world began. */
    public long getDay() {
        return getTotalTicks() / TICKS_PER_DAY;
    }

    /** Absolute time: day × {@link #TICKS_PER_DAY} + tick. What saves and the network carry. */
    public long getTotalTicks() {
        return WeatherAbi.sbg_clock_ticks(clock);
    }

    /** The sky now, resolved once per clock value. */
    private Moment moment() {
        long total = getTotalTicks();
        Moment m = moment;
        if (m == null || m.total() != total) {
            CelestialState sky = celestial().at(total);
            m = new Moment(total, sky, WeatherAbi.sbg_ambient(sky.sunElevationDeg()));
            moment = m;
        }
        return m;
    }

    /** The engine's view of the sky now: sun, moon, pole, the moon's phase. */
    public CelestialState sky() {
        return moment().sky();
    }

    /** Progress through the day, 0 to 1. */
    public float getNormalizedTime() {
        return (float) getTicks() / TICKS_PER_DAY;
    }

    public float getTimeSpeed() {
        return WeatherAbi.sbg_clock_speed(clock);
    }

    /**
     * Sets the time speed multiplier: 1 = normal, 2 = double.
     *
     * @throws IllegalArgumentException unless {@link #isValidTimeSpeed}
     */
    public void setTimeSpeed(float speed) {
        check(WeatherAbi.sbg_clock_set_speed(clock, speed));
    }

    /** Freezes or unfreezes time progression. */
    public void setFrozen(boolean frozen) {
        check(WeatherAbi.sbg_clock_freeze(clock, frozen ? 1 : 0));
    }

    public boolean isFrozen() {
        return WeatherAbi.sbg_clock_frozen(clock) != 0;
    }

    /**
     * Direction to the sun now. It rises due east (−X) at dawn (tick 0), stands
     * {@code 90° − LATITUDE_DEG} up toward +Z at noon, sets due west (+X) at dusk
     * and is lowest, below the north horizon, at midnight.
     */
    public Vector3f getSunDirection() {
        CelestialState sky = sky();
        return new Vector3f(sky.sunX(), sky.sunY(), sky.sunZ());
    }

    /**
     * Direction to a body on the sun's path at {@code dayProgress} through its own
     * day (0 = rising in the east, 0.25 = highest, 0.5 = setting in the west,
     * 0.75 = lowest). The moon travels the same path, lagging the sun.
     */
    public static Vector3f directionAt(float dayProgress) {
        float[] d = celestial().direction(dayProgress);
        return new Vector3f(d[0], d[1], d[2]);
    }

    /**
     * The hour angle of the sky at {@code dayProgress}, radians: 0 with the sun on the
     * meridian at noon, −π/2 at sunrise, π/2 at sunset. The whole sky (sun, moon and
     * stars) turns by it about {@link #celestialPole}.
     */
    public static float skyAngle(float dayProgress) {
        return celestial().skyAngle(dayProgress);
    }

    /**
     * The point the sky turns about, φ up in the north: (0, sin φ, −cos φ). A positive
     * (right-handed) turn about it carries the sun forward along its path.
     */
    public static Vector3f celestialPole() {
        float[] p = celestial().pole();
        return new Vector3f(p[0], p[1], p[2]);
    }

    /** The ambient light level by the sun's elevation, from 0 (darkest night) to 1 (full day). */
    public float getAmbientLightLevel() {
        return moment().ambient();
    }

    public boolean isDay() {
        return WeatherAbi.sbg_ticks_day(getTotalTicks()) != 0;
    }

    public boolean isNight() {
        return !isDay();
    }

    /** The time as people read it ("12:30 PM"). */
    public String getTimeString() {
        long ticks = getTotalTicks();
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> WeatherAbi.sbg_ticks_text(ticks, out, cap));
        }
    }
}
