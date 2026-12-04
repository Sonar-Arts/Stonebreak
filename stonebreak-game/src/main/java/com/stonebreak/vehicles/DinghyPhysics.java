package com.stonebreak.vehicles;

import com.stonebreak.blocks.BlockShape;
import com.stonebreak.blocks.waterSystem.WaterFlowPhysics;
import com.stonebreak.blocks.waterSystem.WaterSubmersion;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * One tick of dinghy motion, shared by the server (an undriven or mob-crewed boat) and the
 * rowing client (its own boat, predicted). The oars are the only engine: thrust is their mean
 * pull, yaw their difference ({@link OarInput}), and the rower's strength sets how hard that
 * pull drives the hull ({@link #rowingPower}). Afloat, a spring holds the hull at
 * {@link #WATERLINE}; aground, gravity and heavy friction leave only a slow crawl.
 *
 * <p>Block collision uses a square footprint (the hull's beam) so it does not change with the
 * boat's heading — the bow may overhang a bank slightly, but the boat never wedges on turning.
 */
public final class DinghyPhysics {

    /** Model height (above the entity position) that sits at the water surface. Just under the floorboards' top. */
    static final float WATERLINE = 0.1f;
    /** Forward acceleration at full pull, blocks/s². With {@link #WATER_DRAG} it tops out near 5 b/s. */
    static final float ACCEL = 6.5f;
    static final float WATER_DRAG = 1.3f;
    static final float LAND_DRAG = 6.0f;
    /** Thrust and turn rate on land, as a share of afloat. */
    static final float LAND_FACTOR = 0.15f;
    /** Share of {@link #ACCEL} gained (or lost) per point of STR above (below) 10. */
    static final float POWER_PER_STR = 0.05f;
    /** Rowing power cap, so a mighty rower cannot plane the boat. (STR 1 still rows at 0.55.) */
    static final float MAX_POWER = 2.0f;
    /** Turn rate at full differential pull, degrees per second. */
    static final float TURN_RATE = 75f;
    static final float BUOY_SPRING = 35f;
    static final float BUOY_DAMPING = 7f;
    /** A boat out of the water falls slower than a body (35) — it is light and broad. */
    static final float GRAVITY = -20f;
    /** The square collision footprint and hull height: {@link EntityType#DINGHY}'s box. */
    static final float HALF_BEAM = EntityType.DINGHY.getWidth() / 2f;
    static final float HULL_HEIGHT = EntityType.DINGHY.getHeight();
    private static final float EPS = 1.0e-3f;

    private DinghyPhysics() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Thrust multiplier for a rower with this STR score: 1 at STR 10, {@link #POWER_PER_STR} per
     * point either side, capped at {@link #MAX_POWER}. Drag is linear, so
     * top speed scales the same way (STR 20 rows ~7.5 b/s against ~5 at STR 10).
     */
    public static float rowingPower(int strength) {
        float power = 1f + POWER_PER_STR * (strength - 10);
        return Math.min(MAX_POWER, power);
    }

    public static void step(World world, Dinghy boat, OarInput oars, float power, float dt) {
        if (world == null || dt <= 0f) {
            return;
        }
        Vector3d pos = boat.getPosition();
        Vector3f vel = boat.getVelocity();

        double surface = waterSurfaceY(world, pos.x, pos.y, pos.z);
        boolean afloat = !Double.isNaN(surface) && surface - WATERLINE > pos.y - 0.5;
        boat.setSubmersion(afloat ? 1f : 0f);
        float authority = afloat ? 1f : (boat.isOnGround() ? LAND_FACTOR : 0f);

        float yaw = boat.getYaw() - oars.turnRight() * TURN_RATE * authority * dt;
        boat.setYaw(yaw);
        Vector3f bow = com.openmason.engine.model.ModelFacing.forward(yaw, new Vector3f());
        float fx = bow.x;
        float fz = bow.z;
        float push = oars.thrust() * ACCEL * power * authority * dt;
        vel.x += fx * push;
        vel.z += fz * push;

        float drag = (float) Math.exp(-(afloat ? WATER_DRAG : LAND_DRAG) * dt);
        vel.x *= drag;
        vel.z *= drag;

        if (afloat) {
            double target = surface - WATERLINE;
            vel.y += (float) (((target - pos.y) * BUOY_SPRING - vel.y * BUOY_DAMPING) * dt);
            WaterFlowPhysics.applyWaterFlowForce(world, pos, vel, dt, HALF_BEAM * 2f, HULL_HEIGHT);
        } else {
            vel.y += GRAVITY * dt;
        }

        boat.setOnGround(false);
        moveX(world, pos, vel, dt);
        moveZ(world, pos, vel, dt);
        moveY(world, boat, pos, vel, dt);

        boat.setPosition(pos);
        boat.setVelocity(vel);
    }

    /**
     * Y of the water surface in the column at (x, z) near a hull at {@code y}, or NaN when there
     * is no water there. A hull dragged fully under rises toward a surface up to two blocks up.
     */
    static double waterSurfaceY(World world, double x, double y, double z) {
        double feet = y - 1.0;
        float span = 3f;
        float fraction = WaterSubmersion.fractionAt(world, x, feet, z, span);
        if (fraction <= 0f) {
            return Double.NaN;
        }
        return feet + fraction * span;
    }

    private static void moveX(World world, Vector3d pos, Vector3f vel, float dt) {
        double nx = pos.x + vel.x * dt;
        if (blocked(world, nx, pos.y, pos.z)) {
            vel.x = 0f;
        } else {
            pos.x = nx;
        }
    }

    private static void moveZ(World world, Vector3d pos, Vector3f vel, float dt) {
        double nz = pos.z + vel.z * dt;
        if (blocked(world, pos.x, pos.y, nz)) {
            vel.z = 0f;
        } else {
            pos.z = nz;
        }
    }

    private static void moveY(World world, Dinghy boat, Vector3d pos, Vector3f vel, float dt) {
        double ny = pos.y + vel.y * dt;
        if (vel.y < 0f) {
            double floor = floorTop(world, pos.x, ny, pos.y, pos.z);
            if (!Double.isNaN(floor)) {
                pos.y = floor + EPS;
                vel.y = 0f;
                boat.setOnGround(true);
                return;
            }
        } else if (vel.y > 0f && blocked(world, pos.x, ny, pos.z)) {
            vel.y = 0f;
            return;
        }
        pos.y = ny;
    }

    /** True when a hull footprint at (x, y, z) overlaps solid collision. */
    static boolean blocked(World world, double x, double y, double z) {
        double minX = x - HALF_BEAM, maxX = x + HALF_BEAM;
        double minZ = z - HALF_BEAM, maxZ = z + HALF_BEAM;
        double minY = y + EPS, maxY = y + HULL_HEIGHT;
        for (long bx = (long) Math.floor(minX); bx <= (long) Math.floor(maxX - EPS); bx++) {
            for (long bz = (long) Math.floor(minZ); bz <= (long) Math.floor(maxZ - EPS); bz++) {
                for (long by = (long) Math.floor(minY); by <= (long) Math.floor(maxY); by++) {
                    float h = BlockShape.collisionHeight(world, bx, by, bz, minX, minZ, maxX, maxZ);
                    if (h > 0f && minY < by + h && maxY > by) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Highest solid top in [newY, oldY] under the footprint, or NaN when the drop is clear. */
    private static double floorTop(World world, double x, double newY, double oldY, double z) {
        double minX = x - HALF_BEAM, maxX = x + HALF_BEAM;
        double minZ = z - HALF_BEAM, maxZ = z + HALF_BEAM;
        double best = Double.NaN;
        for (int bx = (int) Math.floor(minX); bx <= (int) Math.floor(maxX - EPS); bx++) {
            for (int bz = (int) Math.floor(minZ); bz <= (int) Math.floor(maxZ - EPS); bz++) {
                for (int by = (int) Math.floor(newY); by <= (int) Math.floor(oldY); by++) {
                    float h = BlockShape.collisionHeight(world, bx, by, bz,
                        (float) minX, (float) minZ, (float) maxX, (float) maxZ);
                    double top = by + h;
                    if (h > 0f && top >= newY && top <= oldY + EPS && (Double.isNaN(best) || top > best)) {
                        best = top;
                    }
                }
            }
        }
        return best;
    }
}
