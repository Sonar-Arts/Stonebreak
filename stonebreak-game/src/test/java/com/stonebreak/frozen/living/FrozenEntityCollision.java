package com.stonebreak.frozen.living;

import com.openmason.engine.physics.FluidSample;
import com.openmason.engine.physics.PhysicsBody;
import com.openmason.engine.physics.PhysicsIntegrator;
import com.stonebreak.world.World;
import com.stonebreak.world.physics.WorldPhysics;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

/** {@code EntityCollision} as it was in Java (#481). Never edit. */
public class FrozenEntityCollision {

    /**
     * Mobs climb anything up to half a block (cows step lower than players), partial shapes (snow,
     * slabs) no higher: they have no mantle either. A mob may step higher
     * ({@link FrozenLivingEntity#getMaxStepUp()}). Route planning reads the same number
     * ({@code NavProfiles}), so a route never plans a step the body will not take.
     */
    public static final float MOB_STEP = 0.5f;
    private static final float GROUND_FRICTION = 5.0f;

    /** Gravity, ground friction and water for every simulated entity. */
    public static final PhysicsIntegrator INTEGRATOR = new PhysicsIntegrator(FrozenEntity.GRAVITY, GROUND_FRICTION,
            FrozenEntityWaterPhysics.FLOAT_SUBMERSION, FrozenEntityWaterPhysics.BUOYANCY_DRIFT_SPEED,
            FrozenEntityWaterPhysics.VERTICAL_DRAG, WorldPhysics.WATER);

    private final World world;
    private final PhysicsBody body = new PhysicsBody();
    /** Frame origin of the physics world the scratch body was last loaded for. */
    private long ox, oy, oz;
    private final FluidSample sample = new FluidSample();

    /**
     * Creates a new collision handler for the specified world.
     */
    public FrozenEntityCollision(World world) {
        this.world = world;
    }

    private static float legHeight(FrozenEntity entity) {
        return entity instanceof FrozenLivingEntity living ? living.getLegHeight() : 0.0f;
    }

    /** The step a body climbs without a jump: its own for a mob, half a block for anything else. */
    private static float stepOf(FrozenEntity entity) {
        return entity instanceof FrozenLivingEntity living ? living.getMaxStepUp() : MOB_STEP;
    }

    /** Loads the entity into the scratch body. */
    private PhysicsBody bodyOf(FrozenEntity entity, WorldPhysics physics) {
        float step = stepOf(entity);
        Vector3d position = entity.position;
        ox = com.stonebreak.mobs.entities.FrozenLivingAccess.originX(physics.engine());
        oy = com.stonebreak.mobs.entities.FrozenLivingAccess.originY(physics.engine());
        oz = com.stonebreak.mobs.entities.FrozenLivingAccess.originZ(physics.engine());
        body.box(entity.getWidth() / 2.0f, entity.getLength() / 2.0f, legHeight(entity), entity.getHeight())
            .steps(step, step)
            .position(position.x - ox, position.y - oy, position.z - oz);
        Vector3f v = entity.velocity;
        body.velocity(v.x, v.y, v.z);
        body.mask = WorldPhysics.MOB_MASK;
        body.flags = PhysicsBody.KEEP_VELOCITY | (entity.isOnGround() ? PhysicsBody.ON_GROUND : 0);
        return body;
    }

    private void storeBody(FrozenEntity entity) {
        entity.setPosition(body.x + ox, body.y + oy, body.z + oz);
        entity.velocity.set(body.vx, body.vy, body.vz);
        entity.setOnGround(body.onGround());
    }

    /**
     * Checks if an entity would overlap anything it collides with at a new position.
     */
    public boolean checkWorldCollision(FrozenEntity entity, Vector3dc newPosition) {
        if (entity == null || newPosition == null || world == null) {
            return false;
        }
        float halfW = entity.getWidth() / 2.0f;
        float halfL = entity.getLength() / 2.0f;
        return WorldPhysics.of(world).overlaps(newPosition.x() - halfW, newPosition.y() - legHeight(entity),
                newPosition.z() - halfL, newPosition.x() + halfW, newPosition.y() + entity.getHeight(),
                newPosition.z() + halfL,
                WorldPhysics.MOB_MASK);
    }

    /**
     * Checks if two entities are colliding.
     */
    public boolean checkEntityCollision(FrozenEntity entity1, FrozenEntity entity2) {
        if (entity1 == entity2 || !entity1.isAlive() || !entity2.isAlive()) {
            return false;
        }
        return entity1.getBoundingBox().intersects(entity2.getBoundingBox());
    }

    /**
     * Resolves collision between two entities by pushing them apart.
     */
    public void resolveEntityCollision(FrozenEntity entity1, FrozenEntity entity2) {
        Vector3d pos1 = entity1.getPosition();
        Vector3d pos2 = entity2.getPosition();

        // Calculate separation vector (horizontal only), as a small float offset
        Vector3f separation = new Vector3f((float) (pos1.x - pos2.x), 0.0f, (float) (pos1.z - pos2.z));

        float distance = separation.length();
        if (distance < 0.1f) {
            // Entities are too close, create arbitrary separation
            separation.set((float) (entity1.random().nextDouble() - 0.5), 0, (float) (entity1.random().nextDouble() - 0.5));
            distance = separation.length();
        }

        // Normalize and scale separation
        separation.normalize();
        float minSeparation = (entity1.getWidth() + entity2.getWidth()) / 2.0f + 0.1f;
        separation.mul(minSeparation - distance);

        // Apply separation (each entity moves half the distance)
        Vector3d pos1New = new Vector3d(pos1).add(new Vector3f(separation).mul(0.5f));
        Vector3d pos2New = new Vector3d(pos2).sub(new Vector3f(separation).mul(0.5f));

        // Only update positions if the new positions are valid
        if (!checkWorldCollision(entity1, pos1New)) {
            entity1.setPosition(pos1New);
        }
        if (!checkWorldCollision(entity2, pos2New)) {
            entity2.setPosition(pos2New);
        }
    }

    /**
     * One physics tick for an entity: water (buoyancy and the current) or gravity, the swept move,
     * ground friction. Records the entity's submersion (measured before the move).
     */
    public void applyEntityPhysics(FrozenEntity entity, float deltaTime) {
        if (world == null) {
            return;
        }
        WorldPhysics physics = WorldPhysics.of(world);
        PhysicsBody b = bodyOf(entity, physics);
        // A glider floats down instead of dropping: airborne and dry, it never falls faster than its
        // sink speed. The step adds gravity itself, so cap the speed it starts from such that, once
        // gravity is added, the fall is at most the sink speed — gravity first, then the cap.
        float sink = entity instanceof FrozenLivingEntity living ? living.getGlideSinkSpeed() : 0f;
        boolean gliding = sink > 0f && !entity.isOnGround() && entity.getSubmersion() <= 0f;
        if (gliding) {
            b.vy = Math.max(b.vy, -sink - FrozenEntity.GRAVITY * deltaTime);
        }
        physics.step(b, deltaTime, INTEGRATOR, sample);
        if (gliding && sample.submersion <= 0f) {
            b.vy = Math.max(b.vy, -sink);
        }
        entity.setSubmersion(sample.submersion);
        storeBody(entity);
    }

    /**
     * Specialized physics application for living entities.
     */
    public void applyLivingEntityPhysics(FrozenLivingEntity entity, float deltaTime) {
        applyEntityPhysics(entity, deltaTime);
    }

    /**
     * Moves an airborne, self-propelled entity (e.g. a flying goose) for one tick with the same
     * collision as {@link #applyEntityPhysics}, but with NO gravity, friction or water — the caller's
     * AI owns all velocity. Walls slide (horizontal velocity is preserved); a vertical hit zeroes the
     * vertical velocity and a landing sets onGround.
     *
     * @return {@code {blockedHorizontal, blockedVertical}} so the AI can react to a wall/ceiling.
     */
    public boolean[] moveAirborneWithCollision(FrozenLivingEntity entity, float deltaTime) {
        if (world == null) {
            return new boolean[] {false, false};
        }
        WorldPhysics physics = WorldPhysics.of(world);
        PhysicsBody b = bodyOf(entity, physics);
        physics.move(b, deltaTime);
        storeBody(entity);
        boolean blockedH = b.hasContact(PhysicsBody.CONTACT_HORIZONTAL);
        boolean blockedV = b.hasContact(PhysicsBody.CONTACT_GROUND | PhysicsBody.CONTACT_CEILING);
        return new boolean[] {blockedH, blockedV};
    }
}
