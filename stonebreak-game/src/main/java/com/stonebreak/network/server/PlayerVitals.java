package com.stonebreak.network.server;

import com.stonebreak.abi.CharacterAbi;
import com.stonebreak.abi.CharacterAbi.sbg_vitals;
import com.stonebreak.network.packet.player.PlayerHealthS2C;
import com.stonebreak.network.packet.player.PlayerStateFlags;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * A player's server-owned health and the rules that change it (issue #343): the server's twin
 * of the client's {@code HealthController}, {@code FallDamageHandler} and spawn protection, fed
 * by what the server knows — reported positions and state flags, its own world, and the hits it
 * resolves. The rules are libstonebreak's ({@code sbg_vitals}, {@code stonebreak/character.h}). Pure state: no packets, no world; {@code ServerHealthHandler} drives it.
 *
 * <p>Tick-thread only, like the rest of a {@link ServerPlayer}'s game state.
 */
public final class PlayerVitals {

    /** Falls up to this many blocks are free; each block past it costs a quarter heart. */
    static final float SAFE_FALL_BLOCKS = CharacterAbi.SBG_SAFE_FALL;
    static final float DAMAGE_PER_FALL_BLOCK = CharacterAbi.SBG_FALL_DAMAGE_PER_BLOCK;

    private final MemorySegment vitals = sbg_vitals.allocate(Arena.ofAuto());

    public PlayerVitals(float health, float maxHealth) {
        CharacterAbi.sbg_vitals_init(vitals, health, maxHealth);
    }

    // ─── Health ─────────────────────────────────────────────────────────────────

    public float health() { return sbg_vitals.get_health(vitals); }
    public float maxHealth() { return sbg_vitals.get_most(vitals); }
    public boolean isFullHealth() { return health() >= maxHealth(); }

    /** Sets the health outright (a loaded save, a seeded character), clamped to the maximum. */
    public void setHealth(float health) {
        CharacterAbi.sbg_vitals_set(vitals, health);
    }

    /**
     * A new maximum (the CON score changed). As on the client: a raised maximum adds the
     * difference, a lowered one only clamps.
     */
    public void applyMaxHealth(float newMax) {
        CharacterAbi.sbg_vitals_most(vitals, newMax);
    }

    /**
     * Takes {@code amount} of {@code cause} damage; returns what was taken (0 when nothing was).
     * The caller handles the death a drop to 0 means. Combat damage inside an honoured dodge
     * window is negated; fall and cactus damage are not (as on the client).
     */
    public float damage(float amount, byte cause, long nowNs) {
        return CharacterAbi.sbg_vitals_hurt(vitals, amount, cause, PlayerHealthS2C.isCombat(cause) ? 1 : 0, nowNs);
    }

    /** Heals by {@code amount} up to the maximum; returns what was restored. A dead body heals nothing. */
    public float heal(float amount) {
        return CharacterAbi.sbg_vitals_heal(vitals, amount);
    }

    /**
     * Back to full health (respawn). Spawn protection reopens now and again with the first
     * report from the new spot ({@link #onStateReport}).
     */
    public void restore(long nowNs) {
        CharacterAbi.sbg_vitals_respawn(vitals, nowNs);
    }

    /** Opens the spawn-protection window ({@code SPAWN_PROTECTION_DURATION}). */
    public void protect(long nowNs) {
        CharacterAbi.sbg_vitals_protect(vitals, nowNs);
    }

    public boolean isProtected(long nowNs) {
        return nowNs < sbg_vitals.get_protected_until(vitals);
    }

    /** Inside an honoured dodge's i-frames. */
    public boolean isDodging(long nowNs) {
        return nowNs < sbg_vitals.get_dodge_until(vitals);
    }

    /** Whether a broadcast is owed; clears the mark ({@link #takeCause} reads what caused it). */
    public boolean takeDirty() {
        boolean was = sbg_vitals.get_changed(vitals) != 0;
        sbg_vitals.set_changed(vitals, 0);
        return was;
    }

    /** The cause of the changes since the last broadcast, reset for the next one. */
    public byte takeCause() {
        byte cause = (byte) sbg_vitals.get_cause(vitals);
        sbg_vitals.set_cause(vitals, PlayerHealthS2C.CAUSE_NONE);
        return cause;
    }

    public void markDirty() { sbg_vitals.set_changed(vitals, 1); }

    // ─── State reports ─────────────────────────────────────────────────────────

    /**
     * Folds in one accepted state report and returns the fall damage it lands (0 for none).
     * Mirrors the client's {@code FallDamageHandler}: the fall is measured from the highest
     * point since leaving the ground, the first 4 blocks are free, and landing in water, flying
     * and spawn protection cost nothing. Water anywhere in the fall, a seat, or a teleport-sized
     * jump between reports starts the measurement over.
     *
     * @param seated riding a vehicle or held in talons (no fall while carried)
     */
    public float onStateReport(double x, double y, double z, short flags, boolean seated, long nowNs) {
        int report = said(flags, PlayerStateFlags.ON_GROUND, CharacterAbi.SBG_REPORT_GROUND)
                | said(flags, PlayerStateFlags.PARTIALLY_IN_WATER, CharacterAbi.SBG_REPORT_WATER)
                | said(flags, PlayerStateFlags.SWIMMING, CharacterAbi.SBG_REPORT_WATER)
                | said(flags, PlayerStateFlags.FLYING, CharacterAbi.SBG_REPORT_FLYING)
                | said(flags, PlayerStateFlags.DODGING, CharacterAbi.SBG_REPORT_DODGING)
                | (seated ? CharacterAbi.SBG_REPORT_CARRIED : 0);
        return CharacterAbi.sbg_vitals_report(vitals, x, y, z, report, nowNs);
    }

    private static int said(short flags, int flag, int report) {
        return PlayerStateFlags.has(flags, flag) ? report : 0;
    }

    /**
     * Advances cactus contact by {@code dt} seconds and returns the damage due (the client's
     * {@code CactusContactDamage}: one pulse per interval in contact).
     */
    public float onCactusContact(boolean touching, boolean flying, float dt, long nowNs,
                                 float pulseInterval, float damagePerPulse) {
        return CharacterAbi.sbg_vitals_contact(vitals, touching && !flying ? 1 : 0, dt, nowNs, pulseInterval, damagePerPulse);
    }

    /**
     * Advances spiked-wall contact by {@code dt} seconds: whether the player, {@code touching} a
     * wall's points, is pricked now — at most once per {@code cooldown}.
     */
    public boolean onSpikeContact(boolean touching, float dt, long nowNs, float cooldown) {
        return CharacterAbi.sbg_vitals_spikes(vitals, touching ? 1 : 0, dt, nowNs, cooldown) == 1;
    }

    /** Sets the player burning; refreshes the longer and hotter of the old and new fire. */
    public void ignite(float seconds, float damagePerSecond) {
        CharacterAbi.sbg_vitals_ignite(vitals, seconds, damagePerSecond);
    }

    /** Whether the player is on fire. */
    public boolean isBurning() {
        return sbg_vitals.get_burn_seconds(vitals) > 0f;
    }

    /** Advances any burn by {@code dt} seconds and returns the damage due this tick. */
    public float onBurnTick(float dt) {
        return CharacterAbi.sbg_vitals_burn(vitals, dt);
    }
}
