package com.stonebreak.frozen;

import com.stonebreak.player.effects.PlayerEffectType;

import java.util.EnumMap;
import java.util.Map;

/**
 * The timed effects on the player (a buff such as {@link PlayerEffectType#SPEED}, or a mark). Applying an
 * effect that is already on refreshes it: the time left becomes the longer of the two, and the
 * stronger magnitude wins. Not saved: effects end with a world change or a respawn.
 */
public final class FrozenPlayerEffects {

    private static final class Timed {
        float remaining;
        float magnitude;
    }

    private final Map<PlayerEffectType, Timed> active = new EnumMap<>(PlayerEffectType.class);

    /** Puts {@code type} on for {@code seconds} at {@code magnitude}, or refreshes it. */
    public void apply(PlayerEffectType type, float seconds, float magnitude) {
        if (type == null || !(seconds > 0f) || !Float.isFinite(seconds)) return;
        Timed t = active.computeIfAbsent(type, k -> new Timed());
        t.remaining = Math.max(t.remaining, seconds);
        t.magnitude = Math.max(t.magnitude, magnitude);
    }

    /** Runs every effect's clock down; an effect whose time is up comes off. */
    public void tick(float deltaTime) {
        if (!(deltaTime > 0f) || !Float.isFinite(deltaTime)) return;
        active.values().removeIf(t -> (t.remaining -= deltaTime) <= 0f);
    }

    public boolean isActive(PlayerEffectType type) {
        return active.containsKey(type);
    }

    /** Seconds left on {@code type}, 0 when it is off. */
    public float remaining(PlayerEffectType type) {
        Timed t = active.get(type);
        return t == null ? 0f : t.remaining;
    }

    /** {@code type}'s magnitude, 0 when it is off. */
    public float magnitude(PlayerEffectType type) {
        Timed t = active.get(type);
        return t == null ? 0f : t.magnitude;
    }

    /** What the effects do to movement speed: 1 with none on, 1.3 under a 30% {@link PlayerEffectType#SPEED}. */
    public float movementMultiplier() {
        return 1f + magnitude(PlayerEffectType.SPEED);
    }

    /** Takes every effect off (world change, respawn). */
    public void clear() {
        active.clear();
    }
}
