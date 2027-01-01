package com.stonebreak.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.openmason.engine.physics.PhysicsBody;
import com.stonebreak.frozen.FrozenCactusContactDamage;
import com.stonebreak.frozen.FrozenCamera;
import com.stonebreak.frozen.FrozenCollisionHandler;
import com.stonebreak.frozen.FrozenFallDamageHandler;
import com.stonebreak.frozen.FrozenFlightController;
import com.stonebreak.frozen.FrozenJumpHandler;
import com.stonebreak.frozen.FrozenMovementController;
import com.stonebreak.frozen.FrozenNightRestWatcher;
import com.stonebreak.frozen.FrozenPhysicsState;
import com.stonebreak.frozen.FrozenRaycastEngine;
import com.stonebreak.frozen.FrozenSpectatorController;
import com.stonebreak.frozen.FrozenSwimmingController;
import com.stonebreak.player.combat.CactusContactDamage;
import com.stonebreak.player.combat.FallDamageHandler;
import com.stonebreak.player.combat.HealthController;
import com.stonebreak.player.interaction.RaycastEngine;
import com.stonebreak.player.locomotion.FlightController;
import com.stonebreak.player.locomotion.JumpHandler;
import com.stonebreak.player.locomotion.SpectatorController;
import com.stonebreak.player.locomotion.SwimmingController;
import com.stonebreak.player.physics.CollisionHandler;
import com.stonebreak.player.physics.MovementController;
import com.stonebreak.player.sleep.NightRestWatcher;
import com.stonebreak.player.state.PhysicsState;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/** The player's body in C++ against the Java it replaced: every number of every frame, to the last bit, over random courses and random keys. */
class PlayerMovementParityTest {

    private static final float[] FRAMES = {1f / 20, 1f / 30, 1f / 60, 1f / 75, 1f / 144, 1f / 240};

    private final Map<String, Integer> happened = new TreeMap<>();

    @AfterEach
    void resetClock() {
        PlayerCourse.clock(1f / 60, 0f);
    }

    /** The player before: {@code PlayerUpdatePipeline} with the frozen controllers. */
    private static final class Old {
        final FrozenPhysicsState state = new FrozenPhysicsState();
        final FrozenCamera camera = new FrozenCamera();
        final HealthController health = new HealthController();
        final FrozenFlightController flight = new FrozenFlightController(state);
        final FrozenJumpHandler jump = new FrozenJumpHandler(state);
        final FrozenSpectatorController spectator = new FrozenSpectatorController(state, flight, health);
        final FrozenCollisionHandler collision;
        final FrozenSwimmingController swimming;
        final FrozenMovementController movement;
        final FrozenRaycastEngine rays;
        final FrozenFallDamageHandler fall = new FrozenFallDamageHandler(state, health);
        final FrozenCactusContactDamage cactus;
        float travelled;

        Old(World world) {
            collision = new FrozenCollisionHandler(state, world);
            swimming = new FrozenSwimmingController(state, world);
            movement = new FrozenMovementController(state, camera, collision, flight, swimming, jump, spectator);
            rays = new FrozenRaycastEngine(state, camera, world);
            cactus = new FrozenCactusContactDamage(world, state, health);
        }

        void frame(float dt, boolean behind, float drop) {
            swimming.updateWaterState();
            swimming.applyAntiFloatingPreIntegration(flight.isFlying(), jump.getLastNormalJumpTime(), jump.getNormalJumpGracePeriod());
            swimming.applyWaterFlow(flight.isFlying());
            movement.applyGravity();
            double x = state.getPosition().x, z = state.getPosition().z;
            movement.integrateAndCollide();
            float dx = (float) (state.getPosition().x - x), dz = (float) (state.getPosition().z - z);
            travelled = (float) Math.sqrt(dx * dx + dz * dz);
            if (spectator.isActive()) state.setOnGround(false);
            movement.applyDamping();
            placeCamera(behind, drop);
            fall.update(flight.isFlying());
            cactus.update(dt, flight.isFlying());
        }

        private void placeCamera(boolean behind, float eyeDrop) {
            Vector3d feet = state.getPosition();
            Vector3d p = new Vector3d(feet.x, feet.y - eyeDrop, feet.z);
            if (behind) {
                Vector3d pivot = new Vector3d(p.x, p.y + PlayerCharacter.get().eyeHeight(), p.z);
                Vector3f offset = new Vector3f(camera.getFront()).mul(-4.0f).add(0f, 0.5f, 0f);
                float desired = offset.length();
                Vector3f dir = offset.normalize(new Vector3f());
                float hit = rays.distanceToFirstSolid(pivot, dir, desired);
                float dist = (hit == Float.MAX_VALUE) ? desired : Math.max(0.5f, hit - 0.3f);
                camera.setPosition(pivot.x + dir.x * dist, pivot.y + dir.y * dist, pivot.z + dir.z * dist);
            } else {
                camera.setPosition(p.x, p.y + PlayerCharacter.get().eyeHeight(), p.z);
            }
        }
    }

    private static final class New {
        final PhysicsState state = new PhysicsState();
        final Camera camera = new Camera();
        final HealthController health = new HealthController();
        final FlightController flight = new FlightController(state);
        final JumpHandler jump = new JumpHandler(state);
        final SpectatorController spectator = new SpectatorController(state, flight, health);
        final CollisionHandler collision;
        final SwimmingController swimming;
        final MovementController movement;
        final RaycastEngine rays;
        final FallDamageHandler fall = new FallDamageHandler(state, health);
        final CactusContactDamage cactus;

        New(World world) {
            collision = new CollisionHandler(state, world);
            swimming = new SwimmingController(state, world);
            movement = new MovementController(state, camera, collision, flight, swimming, jump, spectator);
            rays = new RaycastEngine(state, camera, world);
            cactus = new CactusContactDamage(world, state, health);
        }

        void frame(float dt, boolean behind, float drop) {
            swimming.updateWaterState();
            movement.moveBody();
            rays.placeCamera(drop, behind);
            fall.update(flight.isFlying());
            cactus.update(dt, flight.isFlying());
        }
    }

    private void count(String what, boolean did) {
        if (did) happened.merge(what, 1, Integer::sum);
    }

    private static String bits(Vector3f v) {
        return Integer.toHexString(Float.floatToRawIntBits(v.x)) + " " + Integer.toHexString(Float.floatToRawIntBits(v.y)) + " "
            + Integer.toHexString(Float.floatToRawIntBits(v.z));
    }

    private static String bits(Vector3d v) {
        return Long.toHexString(Double.doubleToRawLongBits(v.x)) + " " + Long.toHexString(Double.doubleToRawLongBits(v.y)) + " "
            + Long.toHexString(Double.doubleToRawLongBits(v.z));
    }

    private static void same(Old a, New b, String where) {
        assertEquals(bits(a.state.getPosition()), bits(b.state.getPosition()), where + " position " + a.state.getPosition() + " " + b.state.getPosition());
        assertEquals(bits(a.state.getVelocity()), bits(b.state.getVelocity()), where + " velocity " + a.state.getVelocity() + " " + b.state.getVelocity());
        assertEquals(Double.doubleToRawLongBits(a.state.getPreviousY()), Double.doubleToRawLongBits(b.state.getPreviousY()), where);
        String flags = a.state.isOnGround() + " " + a.state.wasFalling() + " " + a.state.isPhysicallyInWater() + " " + a.state.wasInWaterLastFrame() + " "
            + a.state.justEnteredWaterThisFrame() + " " + a.flight.isFlying() + " " + a.flight.isFlightEnabled() + " " + a.spectator.isActive() + " "
            + a.swimming.isInWater() + " " + a.collision.isPlayerInsideSolidBlock();
        assertEquals(flags, b.state.isOnGround() + " " + b.state.wasFalling() + " " + b.state.isPhysicallyInWater() + " " + b.state.wasInWaterLastFrame() + " "
            + b.state.justEnteredWaterThisFrame() + " " + b.flight.isFlying() + " " + b.flight.isFlightEnabled() + " " + b.spectator.isActive() + " "
            + b.swimming.isInWater() + " " + b.collision.isPlayerInsideSolidBlock(), where);
        assertEquals(Float.floatToRawIntBits(a.health.getHealth()), Float.floatToRawIntBits(b.health.getHealth()), where + " health");
        assertEquals(Float.floatToRawIntBits(a.travelled), Float.floatToRawIntBits(b.state.travelled()), where + " travelled");
        assertEquals(bits(a.camera.getPosition()), bits(b.camera.getPosition()), where + " camera");
        assertEquals(bits(a.camera.getFront()), bits(b.camera.getFront()), where + " look");
    }

    /** One of a few keys for a while, then others. */
    private static final class Keys {
        private final Random random;
        private final boolean[] down = new boolean[8];
        private int frames;

        Keys(Random random) {
            this.random = random;
        }

        void next() {
            if (frames-- > 0) return;
            frames = random.nextInt(4, 40);
            down[0] = random.nextInt(4) != 0;
            for (int i = 1; i < down.length; i++) down[i] = random.nextInt(4) == 0;
        }
    }

    private void walk(World world, long seed, int frames, float dt) {
        Random random = new Random(seed);
        Old a = new Old(world);
        New b = new New(world);
        a.health.updateSpawnProtection(3f, true);
        b.health.updateSpawnProtection(3f, true);
        double x = 1 + random.nextDouble(PlayerCourse.EDGE - 2), z = 1 + random.nextDouble(PlayerCourse.EDGE - 2), y = PlayerCourse.FLOOR + 2 + random.nextInt(12);
        a.state.getPosition().set(x, y, z);
        b.state.getPosition().set(x, y, z);
        a.state.setPreviousY(y);
        b.state.setPreviousY(y);
        boolean flies = random.nextInt(3) == 0;
        a.flight.setFlightEnabled(flies);
        b.flight.setFlightEnabled(flies);
        boolean doubles = random.nextBoolean();
        a.jump.setCanDoubleJump(doubles);
        b.jump.setCanDoubleJump(doubles);
        Keys keys = new Keys(random);
        float time = random.nextFloat() * 1000;
        boolean behind = random.nextBoolean();
        for (int f = 0; f < frames; f++) {
            String where = "seed " + seed + " frame " + f + " dt " + dt;
            time += dt;
            PlayerCourse.clock(dt, time);
            keys.next();
            boolean[] k = keys.down;
            float turn = (float) random.nextGaussian() * 8, tilt = (float) random.nextGaussian() * 6;
            a.camera.processMouseMovement(turn, tilt);
            b.camera.processMouseMovement(turn, tilt);
            boolean jumps = k[4] || (flies && random.nextInt(6) == 0);
            float factor = random.nextInt(5) == 0 ? 0.6f : 1f;
            boolean stood = a.state.isOnGround();
            a.movement.processMovement(k[0], k[1], k[2], k[3], jumps, k[5], k[6], k[7], factor);
            b.movement.processMovement(k[0], k[1], k[2], k[3], jumps, k[5], k[6], k[7], factor);
            count("jump", stood && !a.state.isOnGround() && !a.flight.isFlying());
            if (k[5] && a.flight.isFlying()) {
                if (k[6]) {
                    a.flight.processDescent(k[7]);
                    b.flight.processDescent(k[7]);
                } else {
                    a.flight.processAscent(k[7]);
                    b.flight.processAscent(k[7]);
                }
            }
            if (random.nextInt(200) == 0) { // somebody writes into the vectors: a push
                float px = (float) random.nextGaussian() * 6, py = random.nextFloat() * 9, pz = (float) random.nextGaussian() * 6;
                a.state.getVelocity().add(px, py, pz);
                b.state.getVelocity().add(px, py, pz);
            }
            if (random.nextInt(a.spectator.isActive() ? 40 : 250) == 0) {
                boolean on = !a.spectator.isActive();
                a.spectator.setActive(on);
                b.spectator.setActive(on);
            }
            float before = a.health.getHealth();
            a.frame(dt, behind, f % 3 * 0.25f);
            b.frame(dt, behind, f % 3 * 0.25f);
            same(a, b, where);

            int contacts = a.collision.lastContacts();
            if (!a.spectator.isActive()) assertEquals(contacts, b.collision.lastContacts(), where);
            count("step", (contacts & PhysicsBody.CONTACT_STEPPED) != 0 && !a.spectator.isActive());
            count("ceiling", (contacts & PhysicsBody.CONTACT_CEILING) != 0);
            count("edge", (contacts & PhysicsBody.CONTACT_LEFT_GROUND) != 0);
            count("wall", (contacts & (PhysicsBody.CONTACT_POS_X | PhysicsBody.CONTACT_NEG_X)) != 0);
            count("water", a.state.isPhysicallyInWater());
            count("splash", a.state.justEnteredWaterThisFrame());
            count("current", a.swimming.getCurrentFlowStrength() > 0);
            count("flying", a.flight.isFlying() && !a.spectator.isActive());
            count("spectating", a.spectator.isActive());
            count("harm", a.health.getHealth() < before - 0.6f);
            count("cactus", a.health.getHealth() == before - 0.5f);
            count("near camera", behind && a.camera.getPosition().distance(a.rays.eyeOrigin()) < 3);
            if (a.health.getHealth() < 10) {
                a.health.setHealth(20f);
                b.health.setHealth(20f);
            }
            if (Math.abs(a.state.getPosition().y - PlayerCourse.FLOOR) > 40 || a.state.getPosition().distance(12, 64, 12) > 60) {
                a.state.getPosition().set(x, y, z);
                b.state.getPosition().set(x, y, z);
            }
        }
    }

    private void walks(int courses, int walks, int frames) {
        for (int c = 0; c < courses; c++) {
            World world = PlayerCourse.build(c);
            for (int w = 0; w < walks; w++) walk(world, 1000L * c + w, frames, FRAMES[w % FRAMES.length]);
            world.cleanup();
        }
    }

    private void enough(int least) {
        for (String what : new String[] {"jump", "step", "ceiling", "edge", "wall", "water", "splash", "current", "flying", "spectating", "harm", "cactus", "near camera"}) {
            assertTrue(happened.getOrDefault(what, 0) >= least, what + " of " + happened);
        }
    }

    @Test
    void theBodyMovesTheSame() {
        walks(2, 24, 300);
        enough(3);
    }

    @Test
    @Tag("data")
    void theBodyMovesTheSameForALongTime() {
        walks(20, 60, 1500);
        System.out.println(happened);
        enough(300);
    }

    @Test
    void aNightIsSleptThroughTheSame() {
        Random random = new Random(3);
        int slept = 0;
        for (int round = 0; round < 200; round++) {
            FrozenNightRestWatcher a = new FrozenNightRestWatcher();
            NightRestWatcher b = new NightRestWatcher();
            long day = random.nextInt(3);
            boolean asleep = false;
            for (int i = 0; i < 60; i++) {
                if (random.nextInt(5) == 0) asleep = !asleep;
                if (random.nextInt(12) == 0) day++;
                boolean was = a.update(asleep, day, 0.4f);
                assertEquals(was, b.update(asleep, day, 0.4f));
                if (was) slept++;
            }
        }
        assertTrue(slept > 100, slept + " nights");
    }
}
