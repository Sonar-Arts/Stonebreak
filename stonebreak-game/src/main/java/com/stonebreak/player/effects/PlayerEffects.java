package com.stonebreak.player.effects;

import com.stonebreak.abi.CharacterAbi;
import com.stonebreak.abi.CharacterAbi.sbg_buffs;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * The timed effects on the player (a buff such as {@link PlayerEffectType#SPEED}, or a mark): libstonebreak's {@code sbg_buffs}. Applying an
 * effect that is already on refreshes it: the time left becomes the longer of the two, and the
 * stronger magnitude wins. Not saved: effects end with a world change or a respawn.
 */
public final class PlayerEffects {

    private final MemorySegment buffs = sbg_buffs.allocate(Arena.ofAuto());

    /** Puts {@code type} on for {@code seconds} at {@code magnitude}, or refreshes it. */
    public void apply(PlayerEffectType type, float seconds, float magnitude) {
        if (type != null) CharacterAbi.sbg_buffs_put(buffs, type.ordinal(), seconds, magnitude);
    }

    /** Runs every effect's clock down; an effect whose time is up comes off. */
    public void tick(float deltaTime) {
        CharacterAbi.sbg_buffs_tick(buffs, deltaTime);
    }

    public boolean isActive(PlayerEffectType type) {
        return remaining(type) > 0f;
    }

    /** Seconds left on {@code type}, 0 when it is off. */
    public float remaining(PlayerEffectType type) {
        return type == null ? 0f : sbg_buffs.get_seconds(buffs, type.ordinal());
    }

    /** {@code type}'s magnitude, 0 when it is off. */
    public float magnitude(PlayerEffectType type) {
        return type == null ? 0f : sbg_buffs.get_strength(buffs, type.ordinal());
    }

    /** What the effects do to movement speed: 1 with none on, 1.3 under a 30% {@link PlayerEffectType#SPEED}. */
    public float movementMultiplier() {
        return CharacterAbi.sbg_buffs_pace(buffs);
    }

    /** Takes every effect off (world change, respawn). */
    public void clear() {
        CharacterAbi.sbg_buffs_clear(buffs);
    }
}
