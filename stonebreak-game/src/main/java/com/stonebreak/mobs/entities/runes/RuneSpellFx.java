package com.stonebreak.mobs.entities.runes;

import static com.stonebreak.player.PlayerConstants.RUNE_BASE_DAMAGE;

import com.openmason.engine.rendering.particles.FxInstance;
import com.openmason.engine.rendering.particles.FxSystem;
import com.stonebreak.fx.Fx;
import com.stonebreak.fx.FxParams;
import com.stonebreak.fx.FxRuntime;
import com.stonebreak.player.combat.magic.runes.RuneType;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * How a runic spell looks and sounds: the shipped {@code sbfx/SB_Rune_<Element>_<Kind>.sbfx} systems (particles
 * plus the Dynamics-made samples they embed), picked by element and played where the spell is. The spelling's
 * modifiers reach the FX as parameters:
 * <ul>
 *   <li>Radius: {@value #PARAM_RADIUS} sizes the rune circle and shock ring and throws the debris wider, and the
 *       area is filled with {@link Kind#MOTE} puffs, more for a bigger area;</li>
 *   <li>Power (and Overload, cantrips): {@link FxRuntime#PARAM_INTENSITY}, the hit against a base spell's,
 *       scales particle size and loudness;</li>
 *   <li>Duration: a {@link Kind#ZONE} that pulses (circle, ring and sound) with the zone's damage, its area
 *       refilled with motes each pulse;</li>
 *   <li>Projectile: a {@link Kind#TRAIL} behind the bolt, the {@link Kind#BURST} where it lands.</li>
 * </ul>
 * Electricity's jump between soaked creatures is a line of its motes ({@link #arc}).
 * Client-side only (FX are cosmetic): called from network shadows and the arc packet on the main thread; a no-op
 * elsewhere or while FX are off.
 */
public final class RuneSpellFx {

    /** Float parameter: the spell's area radius in blocks. */
    public static final String PARAM_RADIUS = "radius";
    /** Ring size of a single-target hit (a bolt without Radius). */
    static final float SINGLE_TARGET_RADIUS = 0.75f;
    /** Motes per square block when a burst lands / a zone pulses, and their caps. */
    static final float BURST_MOTES_PER_AREA = 0.5f;
    static final float PULSE_MOTES_PER_AREA = 0.3f;
    static final int MAX_BURST_MOTES = 18;
    static final int MAX_PULSE_MOTES = 12;
    /** Motes keep this share of the radius so their puffs stay inside the circle. */
    private static final float MOTE_SPREAD = 0.85f;
    static final float MIN_INTENSITY = 0.3f;
    static final float MAX_INTENSITY = 2.5f;

    /** The FX each element ships, one system per kind. */
    public enum Kind {
        /** Flash and spinning sigil where the spell leaves the caster, with the cast sound. */
        CAST,
        /** Element particles streaming behind a flying bolt (follows it, launched along its back). */
        TRAIL,
        /** Where the spell strikes: flash, rune circle and shock ring sized to the area, debris, impact sound. */
        BURST,
        /** A lingering zone: the rune circle pulsing once per damage pulse, with the pulse sound. */
        ZONE,
        /** One silent puff of the element, scattered over an area to fill it. */
        MOTE;

        final String suffix = name().toLowerCase(Locale.ROOT);
    }

    private RuneSpellFx() {
    }

    /** The shipped FX id of {@code element}'s {@code kind}, e.g. {@code stonebreak:rune_fire_burst}. */
    public static String id(RuneType element, Kind kind) {
        return "stonebreak:rune_" + element.name().toLowerCase(Locale.ROOT) + "_" + kind.suffix;
    }

    /** A hit's strength for its visuals: its damage against a base rune spell's, clamped to a sane range. */
    public static float intensity(float damage) {
        return Math.clamp(damage / RUNE_BASE_DAMAGE, MIN_INTENSITY, MAX_INTENSITY);
    }

    /** The cast flash and sound of {@code element} at {@code (x, y, z)}. */
    public static void cast(RuneType element, double x, double y, double z, float intensity) {
        oneShot(id(element, Kind.CAST), x, y, z, Float.NaN, intensity);
    }

    /**
     * The spell strikes at {@code (x, y, z)}: the burst there, and for an area spell ({@code radius > 0}) motes
     * scattered over the area.
     */
    public static void burst(RuneType element, double x, double y, double z, float radius, float intensity) {
        boolean area = radius > 0f;
        oneShot(id(element, Kind.BURST), x, y, z, area ? radius : SINGLE_TARGET_RADIUS, intensity);
        if (area) {
            motes(element, x, y, z, radius, intensity, moteCount(radius, BURST_MOTES_PER_AREA, MAX_BURST_MOTES),
                    false);
        }
    }

    /**
     * One puff of rot rising off a creature a Blight spell is eating at ({@code (x, y, z)} on its body), puffed
     * over and over while the rot lasts, so it shows until it is cleansed.
     */
    public static void rot(double x, double y, double z) {
        oneShot(id(RuneType.BLIGHT, Kind.MOTE), x, y, z, Float.NaN, ROT_INTENSITY);
    }

    /** How strong a {@link #rot} puff looks: a small one, the rot ticks are small. */
    static final float ROT_INTENSITY = 0.5f;

    /**
     * A zone's damage pulse: motes scattered over its area (the circle and sound pulse in the zone FX itself), or
     * through the {@code dome} over it.
     */
    public static void pulse(RuneType element, double x, double y, double z, float radius, float intensity,
                             boolean dome) {
        motes(element, x, y, z, radius, intensity, moteCount(radius, PULSE_MOTES_PER_AREA, MAX_PULSE_MOTES), dome);
    }

    /** Blocks between the sparks of an {@link #arc} (a mote's sparks spread about this wide), and their cap. */
    static final double ARC_SPACING = 0.5;
    static final int MAX_ARC_MOTES = 24;
    /** How far the sparks of an arc stray from the straight line, blocks: it reads as lightning, not a beam. */
    private static final double ARC_JITTER = 0.15;

    /** Electricity jumping from {@code from} to {@code to}: its sparks in a crackling line between them. */
    public static void arc(Vector3dc from, Vector3dc to) {
        if (Fx.runtime() == null) {
            return;
        }
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        Vector3d at = new Vector3d();
        int count = arcMotes(from.distance(to));
        for (int i = 0; i < count; i++) {
            from.lerp(to, (i + 0.5) / count, at).add(rng.nextDouble(-ARC_JITTER, ARC_JITTER),
                    rng.nextDouble(-ARC_JITTER, ARC_JITTER), rng.nextDouble(-ARC_JITTER, ARC_JITTER));
            oneShot(id(RuneType.ELECTRICITY, Kind.MOTE), at.x, at.y, at.z, Float.NaN, 1f);
        }
    }

    /** How many motes draw an arc of {@code length} blocks, at least 2. */
    static int arcMotes(double length) {
        return (int) Math.clamp((long) Math.ceil(length / ARC_SPACING), 2L, (long) MAX_ARC_MOTES);
    }

    /** Sets a zone FX's parameters once it plays (the handle is the caller's {@link com.stonebreak.fx.HeldFx}'s). */
    public static void configureZone(FxInstance zone, float radius, float intensity) {
        if (zone == null) {
            return;
        }
        FxSystem system = zone.system();
        FxParams.setFloat(zone, system, PARAM_RADIUS, radius);
        FxParams.setFloat(zone, system, FxRuntime.PARAM_INTENSITY, intensity);
    }

    /** How many motes fill an area of {@code radius}: {@code perArea} per square block, at least 2, at most {@code max}. */
    static int moteCount(float radius, float perArea, int max) {
        double area = Math.PI * radius * radius;
        return (int) Math.clamp(Math.round(area * perArea), 2L, (long) max);
    }

    private static void motes(RuneType element, double x, double y, double z, float radius, float intensity,
                              int count, boolean dome) {
        if (Fx.runtime() == null) {
            return;
        }
        String id = id(element, Kind.MOTE);
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double reach = radius * MOTE_SPREAD;
        for (int i = 0; i < count; i++) {
            // Uniform over the disc: radius from the square root of a uniform draw.
            double r = reach * Math.sqrt(rng.nextDouble());
            double a = rng.nextDouble() * Math.PI * 2.0;
            double up = dome ? rng.nextDouble() * Math.sqrt(reach * reach - r * r) : 0.0;
            oneShot(id, x + Math.cos(a) * r, y + up, z + Math.sin(a) * r, Float.NaN, intensity);
        }
    }

    /** Plays {@code id} once with its parameters set ({@code radius} NaN = leave it); main thread only. */
    private static void oneShot(String id, double x, double y, double z, float radius, float intensity) {
        FxRuntime runtime = Fx.runtime();
        if (runtime == null || !Fx.onMainThread()) {
            return;
        }
        FxInstance inst = runtime.play(id, x, y, z);
        if (inst == null) {
            return;
        }
        FxSystem system = inst.system();
        if (!Float.isNaN(radius)) {
            FxParams.setFloat(inst, system, PARAM_RADIUS, radius);
        }
        FxParams.setFloat(inst, system, FxRuntime.PARAM_INTENSITY, intensity);
        inst.release();
    }
}
