package com.stonebreak.mobs.entities;

import com.stonebreak.abi.ContentAbi.sbg_dice;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.ThingsAbi;
import com.stonebreak.abi.ThingsAbi.sbg_bolt_desc;
import com.stonebreak.abi.ThingsAbi.sbg_flight_state;
import com.stonebreak.assets.GameContent;
import com.stonebreak.fx.Fx;
import com.stonebreak.fx.TrailFx;
import com.stonebreak.gameplay.DamageDice;
import com.stonebreak.world.World;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.lang.foreign.MemorySegment;

/**
 * A ball of fire. It flies straight, burns the first creature in its way and bursts there, at a block, on water, or when its time is up. All of that is
 * libstonebreak's ({@code things/shots.cpp}); its flames are here.
 */
public class FireBolt extends Entity {

    /** What a kind of bolt is like. */
    protected record Nature(float speed, float seconds, DamageDice dice, boolean throughLeaves, Homing homing) {
        public Nature {
        }
    }

    /** One that is after a player ({@code victim}, or the nearest) and hurts nobody else: how long and how fast it bends, and what it does to him. */
    protected record Homing(int victim, float seconds, float degreesPerSecond, float reach, float burnSeconds, float burnPerSecond) {
        public Homing {
        }
    }

    private static final Nature STAFF = new Nature(25.0f, 5.0f, DamageDice.parse("2d6+1"), false, null);

    /** Flames streaming back from a flying bolt (Stonebreak#441; follows the bolt, launched along its back). */
    public static final String TRAIL_FX = "stonebreak:fire_trail";
    /** The burst of flame where the bolt strikes. */
    public static final String IMPACT_FX = "stonebreak:fire_burst";
    /** Replicated visual state when the bolt hits, so a client shadow bursts and hides its core. */
    static final String IMPACT_STATE = "Impact";

    private final MemorySegment flight;
    private final TrailFx trail = new TrailFx(TRAIL_FX);

    public FireBolt(World world, Vector3dc position, Vector3f direction) {
        this(world, position, direction, STAFF);
    }

    protected FireBolt(World world, Vector3dc position, Vector3f direction, Nature nature) {
        super(world, position, desc -> {
            try (Scratch s = Scratch.open()) {
                return ThingsAbi.sbg_bolt_create(desc, ThingHost.FUNCTIONS, GameContent.handle(), describe(s, direction, nature));
            }
        });
        flight = ThingHost.values(this, ThingsAbi.sbg_flight_values(handle()), sbg_flight_state.BYTES);
    }

    private static MemorySegment describe(Scratch s, Vector3f direction, Nature nature) {
        MemorySegment bolt = s.bytes(sbg_bolt_desc.BYTES).fill((byte) 0);
        sbg_bolt_desc.set_direction(bolt, 0, direction.x);
        sbg_bolt_desc.set_direction(bolt, 1, direction.y);
        sbg_bolt_desc.set_direction(bolt, 2, direction.z);
        sbg_bolt_desc.set_speed(bolt, nature.speed());
        sbg_bolt_desc.set_seconds(bolt, nature.seconds());
        sbg_bolt_desc.slice_dice(bolt, 0).copyFrom(nature.dice().in(s).asSlice(0, sbg_dice.BYTES));
        sbg_bolt_desc.set_through_leaves(bolt, nature.throughLeaves() ? 1 : 0);
        Homing homing = nature.homing();
        if (homing != null) {
            sbg_bolt_desc.set_at_players(bolt, 1);
            sbg_bolt_desc.set_victim(bolt, homing.victim());
            sbg_bolt_desc.set_bends_seconds(bolt, homing.seconds());
            sbg_bolt_desc.set_bends_degrees(bolt, homing.degreesPerSecond());
            sbg_bolt_desc.set_reach(bolt, homing.reach());
            sbg_bolt_desc.set_burn_seconds(bolt, homing.burnSeconds());
            sbg_bolt_desc.set_burn_per_second(bolt, homing.burnPerSecond());
        }
        return bolt;
    }

    @Override
    public void update(float deltaTime) {
        ThingHost.tick(this, deltaTime);
    }

    /** What colour the ball and its trail burn. */
    public Palette palette() {
        return Palette.FIRE;
    }

    /**
     * A fireball's colours, hottest last: {@code rim} at the flickering edge through {@code body}
     * and {@code mid} to the {@code core}; {@code halo} is the glow around it and {@code trail} its
     * particles (RGB).
     */
    public record Palette(Vector3f rim, Vector3f body, Vector3f mid, Vector3f core, Vector3f halo,
                          Vector3f trail) {
        public static final Palette FIRE = new Palette(
                new Vector3f(0.55f, 0.04f, 0.0f), new Vector3f(1.0f, 0.36f, 0.02f),
                new Vector3f(1.0f, 0.78f, 0.22f), new Vector3f(1.0f, 0.97f, 0.86f),
                new Vector3f(1.0f, 0.42f, 0.08f), new Vector3f(1.0f, 0.35f, 0.0f));
        /** Will-o'-wisp fire: cold blue, white at the heart. */
        public static final Palette VESTIGE = new Palette(
                new Vector3f(0.02f, 0.10f, 0.45f), new Vector3f(0.10f, 0.42f, 1.0f),
                new Vector3f(0.45f, 0.78f, 1.0f), new Vector3f(0.88f, 0.96f, 1.0f),
                new Vector3f(0.20f, 0.50f, 1.0f), new Vector3f(0.25f, 0.55f, 1.0f));
    }

    /** It flew on, where it is drawn by itself: its fire trails behind. */
    void showFlight() {
        trail.follow(getX(), getY(), getZ(), -sbg_flight_state.get_dir_x(flight), -sbg_flight_state.get_dir_y(flight), -sbg_flight_state.get_dir_z(flight));
    }

    void showBurst() {
        trail.end();
        Fx.fire(IMPACT_FX, getX(), getY(), getZ());
    }

    /** A shadow: the server's bolt makes no particles here, so its fire trails behind the way it is seen to go. */
    @Override
    public void updateClientVisuals(float deltaTime) {
        if (isImpacted() || ThingsAbi.sbg_flight_seen(handle()) == 0) return;
        trail.follow(getX(), getY(), getZ(), -sbg_flight_state.get_head_x(flight), -sbg_flight_state.get_head_y(flight), -sbg_flight_state.get_head_z(flight));
    }

    @Override
    public void applyNetworkState(String state) {
        if (IMPACT_STATE.equals(state)) EntityHost.check(ThingsAbi.sbg_bolt_burst(handle()));
    }

    @Override
    public String networkVisualState() {
        return isImpacted() ? IMPACT_STATE : null;
    }

    @Override
    public void onRemovedFromWorld() {
        trail.end();
    }

    /** Whether it has been seen to fly: a shadow does not know its way before that. */
    public boolean hasHeading() {
        return sbg_flight_state.get_has_heading(flight) != 0;
    }

    /** The way it is seen to fly, of length 1. */
    public Vector3f getHeading(Vector3f dest) {
        return dest.set(sbg_flight_state.get_head_x(flight), sbg_flight_state.get_head_y(flight), sbg_flight_state.get_head_z(flight));
    }

    /** It struck something, and only its last flames are still there. */
    public boolean isImpacted() {
        return sbg_flight_state.get_spent(flight) != 0;
    }

    @Override
    public boolean isSelfPropelled() {
        return true;
    }

    @Override
    public boolean isPersistent() {
        return false;
    }

    @Override
    public EntityType getType() {
        return EntityType.FIRE_BOLT;
    }
}
