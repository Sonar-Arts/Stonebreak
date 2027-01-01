package com.stonebreak.frozen;

import com.stonebreak.mobs.entities.ai.perception.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.frozen.FrozenAwarenessController.AwarenessState;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.EnumMap;
import java.util.Map;

/**
 * How one kind of mob perceives the player (#321): what an
 * {@link FrozenAwarenessController} reads instead of global constants,
 * so a new enemy needs new numbers, not new AI code. The numbers live in {@link #RESOURCE}; look
 * one up with {@link #forType}.
 *
 * @param visionRange        blocks at which sight fades to nothing, in full light
 * @param fovDeg             full width of the forward cone seen at full strength
 * @param sideVisionFactor   sight strength outside the cone, out to ±{@link #SIDE_LIMIT_DEG}; none behind
 * @param darkVisionFloor    the least light the mob sees by: 1 ignores darkness, 0 is blind in it
 * @param darkRangeMult      vision range multiplier in full darkness (scaled in as light falls)
 * @param hearingRange       how far a sprint carries to these ears; scales every sound (see {@link FrozenLoudness})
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
public record FrozenPerceptionProfile(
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
    public static final float SIDE_LIMIT_DEG = 110f;

    /** Meter ceiling; thresholds sit within it. */
    public static final float METER_MAX = 100f;

    /** Detection multipliers by awareness state: an already-suspicious mob notices faster. */
    public record Alertness(float unaware, float suspicious, float searching, float alerted) {
        public static final Alertness FLAT = new Alertness(1f, 1f, 1f, 1f);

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
    public static final FrozenPerceptionProfile DEFAULT = new FrozenPerceptionProfile(
            16f, 90f, 0f, 1f, 1f,
            FrozenLoudness.REFERENCE_HEARING_RANGE,
            35f, 100f,
            60f, 18f, 18f, 12f,
            0f, 10f,
            Alertness.FLAT);

    /** Where the per-type profiles live: a JSON object keyed by {@link EntityType} name. */
    static final String RESOURCE = "mobs/perception-profiles.json";

    /** The profile for {@code type} from {@link #RESOURCE}; {@link #DEFAULT} for types not listed. */
    public static FrozenPerceptionProfile forType(EntityType type) {
        return Loaded.BY_TYPE.getOrDefault(type, DEFAULT);
    }

    /** Read once, on first use. */
    private static final class Loaded {
        static final Map<EntityType, FrozenPerceptionProfile> BY_TYPE = load(RESOURCE);
    }

    /**
     * Reads a profile file. Keys starting with {@code _} are comments; an unknown type name or a
     * malformed profile fails loudly — a typo must not quietly hand a mob the default senses.
     */
    static Map<EntityType, FrozenPerceptionProfile> load(String resource) {
        // Class, not ClassLoader, lookup: in the game module a resource folder counts as an
        // unopened package, which the class loader will not hand out.
        try (InputStream in = FrozenPerceptionProfile.class.getResourceAsStream("/" + resource)) {
            if (in == null) {
                return Map.of();
            }
            ObjectMapper mapper = new ObjectMapper();
            Map<EntityType, FrozenPerceptionProfile> byType = new EnumMap<>(EntityType.class);
            for (Map.Entry<String, JsonNode> entry : mapper.readTree(in).properties()) {
                if (!entry.getKey().startsWith("_")) {
                    byType.put(EntityType.valueOf(entry.getKey()),
                            read(entry.getValue()));
                }
            }
            return byType;
        } catch (IOException e) {
            throw new UncheckedIOException("Unreadable perception profiles: " + resource, e);
        }
    }

    /** What {@code ObjectMapper.treeToValue} did: Jackson may not look into the packages of tests, which are open to nobody. */
    private static FrozenPerceptionProfile read(JsonNode n) {
        JsonNode a = n.get("alertness");
        return new FrozenPerceptionProfile(f(n, "visionRange"), f(n, "fovDeg"), f(n, "sideVisionFactor"), f(n, "darkVisionFloor"), f(n, "darkRangeMult"),
            f(n, "hearingRange"), f(n, "suspicionThreshold"), f(n, "alarmThreshold"), f(n, "sightGain"), f(n, "hearGain"), f(n, "eventGain"),
            f(n, "decayPerSec"), f(n, "shoutRange"), f(n, "memorySeconds"),
            new Alertness(f(a, "unaware"), f(a, "suspicious"), f(a, "searching"), f(a, "alerted")));
    }

    private static float f(JsonNode of, String name) {
        return of.get(name).floatValue();
    }
}
