package com.stonebreak.mobs.entities.ai.perception;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.MindsAbi;
import com.stonebreak.abi.MindsAbi.sbg_sharpness;
import com.stonebreak.abi.Scratch;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ai.AwarenessController.AwarenessState;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.EnumMap;
import java.util.Map;

/**
 * How one kind of mob perceives the player (#321): what an
 * {@link com.stonebreak.mobs.entities.ai.AwarenessController} reads instead of global constants,
 * so a new enemy needs new numbers, not new AI code. The numbers live in {@link #RESOURCE}; look
 * one up with {@link #forType}.
 *
 * @param visionRange        blocks at which sight fades to nothing, in full light
 * @param fovDeg             full width of the forward cone seen at full strength
 * @param sideVisionFactor   sight strength outside the cone, out to ±{@link #SIDE_LIMIT_DEG}; none behind
 * @param darkVisionFloor    the least light the mob sees by: 1 ignores darkness, 0 is blind in it
 * @param darkRangeMult      vision range multiplier in full darkness (scaled in as light falls)
 * @param hearingRange       how far a sprint carries to these ears; scales every sound (see {@link Loudness})
 * @param suspicionThreshold meter level that makes the mob SUSPICIOUS
 * @param alarmThreshold     meter level that makes the mob ALERTED
 * @param sightGain          meter per second from a point-blank, fully lit, head-on view
 * @param hearGain           meter per second from a continuous sound heard at full strength
 * @param eventGain          meter per one-off sound heard at full strength
 * @param decayPerSec        meter drain while nothing is detected
 * @param shoutRange         blocks an alert carries to same-type mobs; 0 for loners
 * @param memorySeconds      how long a SEARCHING mob keeps looking before it gives up
 * @param alertness          detection multipliers by the mob's current state
 */
public record PerceptionProfile(
        float visionRange,
        float fovDeg,
        float sideVisionFactor,
        float darkVisionFloor,
        float darkRangeMult,
        float hearingRange,
        float suspicionThreshold,
        float alarmThreshold,
        float sightGain,
        float hearGain,
        float eventGain,
        float decayPerSec,
        float shoutRange,
        float memorySeconds,
        Alertness alertness) {

    /** Sight outside the forward cone reaches this far round to either side; nothing beyond. */
    public static final float SIDE_LIMIT_DEG = MindsAbi.SBG_SIDE_LIMIT;

    /** Meter ceiling; thresholds sit within it. */
    public static final float METER_MAX = MindsAbi.SBG_METER_MOST;

    /** Detection multipliers by awareness state: an already-suspicious mob notices faster. */
    public record Alertness(float unaware, float suspicious, float searching, float alerted) {
        public float of(AwarenessState state) {
            return switch (state) {
                case UNAWARE -> unaware;
                case SUSPICIOUS -> suspicious;
                case SEARCHING -> searching;
                case ALERTED -> alerted;
            };
        }
    }

    /** The pre-#321 prototype's numbers: a narrow 16-block cone, no light, reference ears, no pack. */
    public static final PerceptionProfile DEFAULT = plain();

    /** Where the per-type profiles live: a JSON object keyed by {@link EntityType} name. */
    static final String RESOURCE = "mobs/perception-profiles.json";

    /** The profile for {@code type} from {@link #RESOURCE}; {@link #DEFAULT} for types not listed. */
    public static PerceptionProfile forType(EntityType type) {
        return Loaded.BY_TYPE.getOrDefault(type, DEFAULT);
    }

    /** Read once, on first use. */
    private static final class Loaded {
        static final Map<EntityType, PerceptionProfile> BY_TYPE = load(RESOURCE);
    }

    /**
     * Reads a profile file ({@code sbg_sharpness_read}). Keys starting with {@code _} are comments; an unknown type name or a
     * malformed profile fails loudly — a typo must not quietly hand a mob the default senses.
     */
    static Map<EntityType, PerceptionProfile> load(String resource) {
        // Class, not ClassLoader, lookup: in the game module a resource folder counts as an
        // unopened package, which the class loader will not hand out.
        try (InputStream in = PerceptionProfile.class.getResourceAsStream("/" + resource); Scratch s = Scratch.open()) {
            if (in == null) {
                return Map.of();
            }
            byte[] json = in.readAllBytes();
            EntityType[] types = EntityType.values();
            MemorySegment all = s.bytes(sbg_sharpness.BYTES * types.length), named = s.bytes(4L * types.length), text = s.bytes(json.length);
            MemorySegment.copy(json, 0, text, ValueLayout.JAVA_BYTE, 0, json.length);
            GameLibrary.check(MindsAbi.sbg_sharpness_read(text, json.length, all, named));
            Map<EntityType, PerceptionProfile> byType = new EnumMap<>(EntityType.class);
            for (EntityType type : types) {
                if (named.getAtIndex(ValueLayout.JAVA_INT, type.ordinal()) != 0) {
                    byType.put(type, of(all.asSlice(sbg_sharpness.BYTES * type.ordinal(), sbg_sharpness.BYTES)));
                }
            }
            return byType;
        } catch (IOException e) {
            throw new UncheckedIOException("Unreadable perception profiles: " + resource, e);
        }
    }

    private static PerceptionProfile plain() {
        try (Scratch s = Scratch.open()) {
            MemorySegment p = s.bytes(sbg_sharpness.BYTES);
            MindsAbi.sbg_sharpness_plain(p);
            return of(p);
        }
    }

    private static PerceptionProfile of(MemorySegment p) {
        return new PerceptionProfile(sbg_sharpness.get_sight(p), sbg_sharpness.get_cone(p), sbg_sharpness.get_aside(p), sbg_sharpness.get_night(p),
            sbg_sharpness.get_night_sight(p), sbg_sharpness.get_ears(p), sbg_sharpness.get_suspicious_at(p), sbg_sharpness.get_alarmed_at(p),
            sbg_sharpness.get_sight_gain(p), sbg_sharpness.get_ear_gain(p), sbg_sharpness.get_noise_gain(p), sbg_sharpness.get_calm(p),
            sbg_sharpness.get_shout(p), sbg_sharpness.get_memory(p), new Alertness(sbg_sharpness.get_eager(p, MindsAbi.SBG_UNAWARE),
                sbg_sharpness.get_eager(p, MindsAbi.SBG_SUSPICIOUS), sbg_sharpness.get_eager(p, MindsAbi.SBG_SEARCHING),
                sbg_sharpness.get_eager(p, MindsAbi.SBG_ALERTED)));
    }

    /** As {@code sbg_sharpness}, to {@code p}. */
    public MemorySegment write(MemorySegment p) {
        sbg_sharpness.set_sight(p, visionRange);
        sbg_sharpness.set_cone(p, fovDeg);
        sbg_sharpness.set_aside(p, sideVisionFactor);
        sbg_sharpness.set_night(p, darkVisionFloor);
        sbg_sharpness.set_night_sight(p, darkRangeMult);
        sbg_sharpness.set_ears(p, hearingRange);
        sbg_sharpness.set_suspicious_at(p, suspicionThreshold);
        sbg_sharpness.set_alarmed_at(p, alarmThreshold);
        sbg_sharpness.set_sight_gain(p, sightGain);
        sbg_sharpness.set_ear_gain(p, hearGain);
        sbg_sharpness.set_noise_gain(p, eventGain);
        sbg_sharpness.set_calm(p, decayPerSec);
        sbg_sharpness.set_shout(p, shoutRange);
        sbg_sharpness.set_memory(p, memorySeconds);
        for (AwarenessState state : AwarenessState.values()) sbg_sharpness.set_eager(p, state.ordinal(), alertness.of(state));
        return p;
    }
}
