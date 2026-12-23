package com.stonebreak.mobs.vulture;

import com.stonebreak.gameplay.DamageDice;
import com.stonebreak.mobs.entities.EntityAttributes;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ai.nav.AirSteering;
import com.stonebreak.world.TimeOfDay;

/** Every number of the Dire Vulture and its chicks. */
public final class VultureTuning {

    /** Added to the grab's save on top of 8 and the STR modifier, as a tabletop proficiency bonus. */
    static final int PROFICIENCY = 2;
    /** What the prey's 1d20 + DEX modifier must reach to slip out of the talons: 13 at STR 16. */
    public static final int GRAB_SAVE_DC =
            8 + EntityAttributes.getModifier(EntityType.DIRE_VULTURE.getAttributes().str()) + PROFICIENCY;

    /** The hours it hunts, in {@link TimeOfDay} ticks: from noon until sunset. */
    public static final int HUNT_FROM = TimeOfDay.NOON;
    public static final int HUNT_UNTIL = TimeOfDay.SUNSET;

    /** How far from the nest it looks for prey, in blocks. */
    public static final float HUNT_RADIUS = 160f;
    /** Out of sight or under a roof this long and the prey has got away. */
    public static final float LOSE_SECONDS = 10f;
    /** Prey that got away is left alone this long. */
    public static final float IGNORE_SECONDS = 60f;
    /** How far above the nest prey is let go. */
    public static final float DROP_HEIGHT = 6f;

    /** How far below or above the nest prey may be: its peak stands well over the ground it hunts. */
    static final float HUNT_DEPTH = 96f;
    /** Seconds between looks around for prey. */
    static final float SCAN_INTERVAL = 1f;
    /** Prey of the kind it went for last counts as this many times farther off, so its diet varies. */
    static final float SAME_KIND_PENALTY = 2.5f;

    // ─── Flight ──────────────────────────────────────────────────────────────
    static final float SCOUT_SPEED = 7f;
    static final float STALK_SPEED = 9f;
    static final float DIVE_SPEED = 16f;
    static final float CARRY_SPEED = 8f;
    /** It climbs as fast with its hands full, or a carry up a mountain would take for ever. */
    static final AirSteering.Tuning WINGS = new AirSteering.Tuning(6f, 6f, 90f, 28f, 8f, 2f, true);
    /** How sharply it turns into a dive, in degrees per second. */
    static final float DIVE_TURN_SPEED = 180f;

    /** How high above its nest it circles on the lookout, how wide, and how long over one spot. */
    static final float SCOUT_HEIGHT = 22f;
    static final float SCOUT_CIRCLE = 14f;
    static final float SCOUT_SPOT_SECONDS = 26f;
    /** How far from the nest the spots it circles over lie: from there it sees to the edge of its ground. */
    static final float SCOUT_SPOT_RADIUS = HUNT_RADIUS * 0.6f;

    /** How high above its prey it hangs while lining up, and how wide it circles there. */
    static final float STALK_HEIGHT = 18f;
    static final float STALK_CIRCLE = 9f;
    /** Blocks it may still be higher than that for each block it has yet to go over the ground. */
    static final float STALK_SLANT = 0.4f;
    /** It follows prey at least this long before it dives, and gives up after this long without a chance to. */
    static final float STALK_MIN_SECONDS = 2.5f;
    static final float STALK_MAX_SECONDS = 60f;
    /** It dives from this close, measured over the ground, and at least this far above. */
    static final float DIVE_RANGE = 26f;
    static final float DIVE_MIN_HEIGHT = 6f;
    /** Closer than this it can no longer turn after prey that jumps aside. */
    static final float DIVE_COMMIT = 4f;
    static final float DIVE_MAX_SECONDS = 4f;
    /** The farthest ahead it reckons where running prey will be. */
    static final float LEAD_MAX_SECONDS = 1f;
    /** How near the talons must come to the top of the prey, over the ground and in height. */
    static final float GRAB_REACH = 1.3f;

    /** How long it climbs and circles after a dive or a hit, and after it brought prey home. */
    static final float RECOVER_SECONDS = 12f;
    static final float FED_SECONDS = 40f;
    static final float RECOVER_HEIGHT = 18f;

    /** Without getting nearer the nest for this long it sets its prey down where it is. */
    static final float CARRY_STALLED_SECONDS = 12f;
    static final float SET_DOWN_MAX_SECONDS = 30f;
    /** Prey is set down once its feet are this close to the ground. */
    static final float SET_DOWN_HEIGHT = 2.5f;

    /** Its nest gone, it leaves the world this far from every player, or after this long. */
    static final float LEAVE_DISTANCE = 64f;
    static final float LEAVE_MAX_SECONDS = 40f;

    // ─── Guarding the nest ───────────────────────────────────────────────────
    /** Home and not hunting, it warns off a player this near its nest. */
    public static final float WARN_RADIUS = 12f;
    /** Still near after this long, or ever this close, and it attacks. */
    public static final float WARN_SECONDS = 5f;
    public static final float ATTACK_RADIUS = 5f;
    /** Seconds between its warning shrieks. */
    static final float WARN_SHRIEK_SECONDS = 2.5f;
    /** Past this far from the nest an intruder it went for has gone, and it calms down. */
    static final float CALM_RADIUS = 18f;
    /** How high over an intruder it circles before it dives: over {@link #DIVE_MIN_HEIGHT}, with room. */
    static final float DEFEND_HEIGHT = 10f;
    /** How long it circles after a dodged dive before it comes again. */
    static final float DEFEND_RECOVER_SECONDS = 5f;
    /** How far from the nest it carries an intruder: at least, and at most. */
    static final float EVICT_MIN_RANGE = 8f;
    static final float EVICT_RANGE = 28f;
    /** How far from the nest it carries whoever hurt a chick, and how much farther at least if it caught
     * them far out. */
    static final float AVENGE_RANGE = 64f;
    static final float AVENGE_MIN_HAUL = 24f;
    /** How far over the nest it climbs to carry them out. */
    static final float EVICT_CLIMB = 4f;
    /** A fall this long kills from full health: half a heart a block past the first four (FallDamageHandler). */
    static final float KILLING_FALL = 44f;
    /** Its walk round the nest: blocks a second, how far out from the middle, and the pauses between. */
    static final float PATROL_SPEED = 1f;
    static final float PATROL_REACH = 0.7f;
    static final float PATROL_PAUSE_MIN = 2f;
    static final float PATROL_PAUSE_MAX = 5f;

    // ─── Chicks ──────────────────────────────────────────────────────────────
    /** Seconds between a chick's pecks. */
    public static final float PECK_INTERVAL = 1.5f;
    /** How long a peck takes, and when in it the beak lands. */
    static final float PECK_SECONDS = 0.5f;
    static final float PECK_LANDS_AT = 0.25f;
    /** From the middle of the chick to the middle of what it pecks: across a nest, but not out of it. */
    static final float PECK_REACH = 2.6f;
    /** Something was in the nest: a chick stays awake this long after it has gone. */
    static final float WAKE_SECONDS = 8f;
    /** How far from where it sits a bird without a nest counts as its nest, over the ground. */
    static final float MAKESHIFT_NEST_RADIUS = 1.6f;

    /** The point midway between its closed talons, in blocks from its feet (forward is -Z),
     * measured in its Carry clip. */
    public static final float GRIP_X = 0f;
    public static final float GRIP_Y = -0.04f;
    public static final float GRIP_Z = 0.04f;

    /** The talons' glancing blow on prey that saves, and their grip on prey that does not. */
    public static final DamageDice GRAZE = new DamageDice(1, 4, 0);
    public static final DamageDice GRIP = new DamageDice(1, 6, 0);
    public static final DamageDice PECK = new DamageDice(1, 4, 0);

    private VultureTuning() {
    }

    /** Whether a vulture hunts at {@code ticks} of the day. */
    public static boolean isHuntingHour(int ticks) {
        return ticks >= HUNT_FROM && ticks < HUNT_UNTIL;
    }
}
