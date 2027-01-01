package com.stonebreak.mobs.entities;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.ThingsAbi;
import com.stonebreak.abi.ThingsAbi.sbg_flight_state;
import com.stonebreak.gameplay.DamageDice;
import com.stonebreak.world.World;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.lang.foreign.MemorySegment;

/**
 * An arrow, of a player who let go of the bow or of a creature that shoots. The world moves it, in a shallow arc; what it strikes on its way, and how
 * hard for how far the bow was drawn, is libstonebreak's ({@code things/shots.cpp}).
 */
public class Arrow extends Entity {

    private final MemorySegment flight;
    /** Who shot it, or null for a player. */
    private LivingEntity shooter;

    public Arrow(World world, Vector3dc position, Vector3f velocity) {
        super(world, position, desc -> {
            try (Scratch s = Scratch.open()) {
                return ThingsAbi.sbg_arrow_create(desc, ThingHost.FUNCTIONS, s.floats(velocity.x, velocity.y, velocity.z));
            }
        });
        flight = ThingHost.values(this, ThingsAbi.sbg_flight_values(handle()), sbg_flight_state.BYTES);
    }

    /** A creature's: it flies through that one and its allies, and rolls {@code dice} for whomever it strikes. */
    public Arrow firedBy(LivingEntity shooter, DamageDice dice) {
        this.shooter = shooter;
        try (Scratch s = Scratch.open()) {
            EntityHost.check(ThingsAbi.sbg_arrow_fired_by(handle(), shooter == null ? MemorySegment.NULL : shooter.handle(), dice.in(s)));
        }
        return this;
    }

    boolean spares(LivingEntity other) {
        return shooter.isAllyOf(other);
    }

    @Override
    public void update(float deltaTime) {
        ThingHost.tick(this, deltaTime);
    }

    /**
     * The way it flies, to draw it nose first: how it moved since this was last asked, once for each picture, because a client's copy has no speed.
     * Before it has moved it is the way it is turned.
     */
    public Vector3f heading() {
        ThingsAbi.sbg_flight_seen(handle());
        return new Vector3f(sbg_flight_state.get_head_x(flight), sbg_flight_state.get_head_y(flight), sbg_flight_state.get_head_z(flight));
    }

    @Override
    public boolean isPersistent() {
        return false;
    }

    @Override
    public EntityType getType() {
        return EntityType.ARROW;
    }
}
