package com.stonebreak.network.packet.player;

/**
 * Bit layout of the movement/action flags (16 bits since protocol 22) carried by {@link PlayerStateC2S} /
 * {@link PlayerStateS2C}. Lets remote players render real movement/action clips instead of
 * displacement-guessed walk/idle, and tells the server what mob hearing needs (#321). Bits without
 * an authored clip yet (stealth/swim —
 * {@code SB_Player.sbe} currently ships idle/walking/sprinting/jumping/attacking) still replicate so
 * the clips light up the moment they're authored.
 */
public final class PlayerStateFlags {

    public static final int SPRINTING = 1;
    /** Fully stealthed (#321): stealth is the sneak mechanic, so it took the reserved sneak bit. */
    public static final int STEALTHED = 1 << 1;
    public static final int SWIMMING = 1 << 2;
    public static final int AIRBORNE = 1 << 3;
    public static final int ON_GROUND = 1 << 4;
    public static final int ATTACKING = 1 << 5;
    /** Body touching water (not just eyes) — drives remote splash/ripple triggering. */
    public static final int PARTIALLY_IN_WATER = 1 << 6;
    /**
     * Holding the attack on a block that takes time to break (issue #344). The server plays the
     * mining "hit" sounds to nearby players while this is set for the block it was told about
     * ({@code BlockBreakStartC2S}); clearing it is how the server learns mining stopped.
     */
    public static final int MINING = 1 << 7;
    /** Flying (creative-style flight or spectator): no fall damage, no cactus contact (#343). */
    public static final int FLYING = 1 << 8;
    /**
     * Inside a dodge's invincibility window (#343). The server negates combat damage for the
     * dodge's i-frame time after this rises, at most once per dodge cooldown.
     */
    public static final int DODGING = 1 << 9;
    /** Rage at T3: melee hits heal by lifesteal; honoured for Berserkers only (#343). */
    public static final int LIFESTEAL = 1 << 10;
    /** Inside a dodge's noise window — the scuff mobs can hear (#321). */
    public static final int DODGE_NOISE = 1 << 11;
    /** Drawing a bow (#458): the player graph's {@code bowDraw} input; others time the draw from its rise. */
    public static final int DRAWING_BOW = 1 << 12;
    /**
     * The kind of the current {@link #ATTACKING} action (#458), two bits: {@link #ACTION_SWING} (left click),
     * {@link #ACTION_USE} (right-click use: staff, rod, bucket...), {@link #ACTION_PLACE}, {@link #ACTION_EAT}. The
     * player graph's {@code action} input.
     */
    public static final int ACTION_SHIFT = 13;
    public static final int ACTION_MASK = 0b11 << ACTION_SHIFT;
    public static final int ACTION_SWING = 0;
    public static final int ACTION_USE = 1;
    public static final int ACTION_PLACE = 2;
    public static final int ACTION_EAT = 3;
    /**
     * Flips at every new swing / action start (bit 15): an attack held across chained swings (mining, repeated
     * clicks) keeps {@link #ATTACKING} set between them, so this is how a body counts its swings - one punch each,
     * the second with the other fist (the player graph's {@code punchLeft}). Old clients ignore it.
     */
    public static final int SWING = 1 << 15;

    private PlayerStateFlags() {}

    /** The action kind carried by {@code flags}. */
    public static int action(short flags) {
        return (flags & ACTION_MASK) >>> ACTION_SHIFT;
    }

    /** {@code action} packed into the action bits. */
    public static int actionBits(int action) {
        return (action << ACTION_SHIFT) & ACTION_MASK;
    }

    public static boolean has(short flags, int bit) {
        return (flags & bit) != 0;
    }
}
