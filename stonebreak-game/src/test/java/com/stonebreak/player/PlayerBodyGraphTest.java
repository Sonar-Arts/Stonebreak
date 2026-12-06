package com.stonebreak.player;

import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.rig.JointPalette;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.player.animation.PlayerAnimationSet;
import com.stonebreak.player.animation.PlayerBodyAnimator;
import com.stonebreak.player.animation.PlayerPoseInputs;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * #457: the player body on the animation graph. The local player ({@link PlayerBodyAnimation}) and a remote copy
 * ({@link RemotePlayer}) given the same inputs pose the same, joint for joint; footsteps land where the old gait
 * clock put them; a short attack pulse plays the whole punch.
 */
class PlayerBodyGraphTest {

    private static final float DT = 1f / 60f;

    @BeforeAll
    static void needsCenda() {
        assumeTrue(CendaKernels.isAvailable(), "Cenda native kernels unavailable");
    }

    /** One scripted frame: replicated flags and horizontal velocity (blocks/second along +X). */
    private record Frame(short flags, float velocity) {}

    /** Idle, walk, sprint, a punch while walking, a jump and its landing, a swim, sneaking. */
    private static List<Frame> script() {
        List<Frame> frames = new ArrayList<>();
        short ground = PlayerStateFlags.ON_GROUND;
        add(frames, 30, ground, 0f);
        add(frames, 60, ground, 4f);
        add(frames, 60, (short) (ground | PlayerStateFlags.SPRINTING), 6f);
        add(frames, 2, (short) (ground | PlayerStateFlags.ATTACKING), 4f);
        add(frames, 50, ground, 4f);
        add(frames, 80, (short) PlayerStateFlags.AIRBORNE, 3f);
        add(frames, 30, ground, 0f);
        add(frames, 60, (short) (PlayerStateFlags.AIRBORNE | PlayerStateFlags.PARTIALLY_IN_WATER), 2f);
        add(frames, 40, (short) (ground | PlayerStateFlags.STEALTHED), 1.5f);
        return frames;
    }

    private static void add(List<Frame> frames, int count, short flags, float velocity) {
        for (int i = 0; i < count; i++) frames.add(new Frame(flags, velocity));
    }

    /** #458: the action kind and the bow draw ride free flag bits and reach the graph's inputs. */
    @Test
    void theActionAndBowBitsReachThePoseInputs() {
        int others = PlayerStateFlags.SPRINTING | PlayerStateFlags.STEALTHED | PlayerStateFlags.SWIMMING
                | PlayerStateFlags.AIRBORNE | PlayerStateFlags.ON_GROUND | PlayerStateFlags.ATTACKING
                | PlayerStateFlags.PARTIALLY_IN_WATER | PlayerStateFlags.MINING | PlayerStateFlags.FLYING
                | PlayerStateFlags.DODGING | PlayerStateFlags.LIFESTEAL | PlayerStateFlags.DODGE_NOISE;
        assertEquals(0, others & (PlayerStateFlags.ACTION_MASK | PlayerStateFlags.DRAWING_BOW), "free bits only");
        assertEquals(0, PlayerStateFlags.ACTION_MASK & PlayerStateFlags.DRAWING_BOW);
        assertTrue((PlayerStateFlags.ACTION_MASK | PlayerStateFlags.DRAWING_BOW) <= 0xFFFF, "16-bit flags");
        for (int action = 0; action < 4; action++) {
            short flags = (short) (PlayerStateFlags.ATTACKING | PlayerStateFlags.actionBits(action));
            assertEquals(action, PlayerStateFlags.action(flags));
            assertEquals(action, new PlayerPoseInputs().set(flags, 0f, false, 0f, 0f).action);
        }
        // A remote bow bends as its draw is timed from the replicated flag (base draw speed).
        RemotePlayer rp = new RemotePlayer(null, new Vector3d(0, 64, 0), 7, "archer");
        try {
            rp.applyNetworkState(0, 64, 0, 0f, 0f);
            rp.setHeldItem(com.stonebreak.items.ItemType.BOW);
            rp.setStateFlags((short) (PlayerStateFlags.ON_GROUND | PlayerStateFlags.DRAWING_BOW));
            for (int i = 0; i < 90; i++) rp.updateClientVisuals(DT);  // 1.5 s of a 3 s draw
            assertEquals(com.stonebreak.player.combat.BowController.sboStateFor(0.5f), rp.heldItemState());
            rp.setStateFlags((short) PlayerStateFlags.ON_GROUND);
            rp.updateClientVisuals(DT);
            assertEquals(null, rp.heldItemState(), "released: the bow is slack");
        } finally {
            rp.onRemovedFromWorld();
        }
    }

    @Test
    void localAndRemoteBodiesGivenTheSameInputsPoseTheSame() {
        RemotePlayer remote = new RemotePlayer(null, new Vector3d(), 7, "remote");
        PlayerBodyAnimation local = new PlayerBodyAnimation();
        double x = 0;
        int frame = 0;
        Matrix4f a = new Matrix4f();
        Matrix4f b = new Matrix4f();
        for (Frame f : script()) {
            x += f.velocity() * DT;
            remote.applyNetworkState(x, 64, 0, 90f, -15f);
            remote.setStateFlags(f.flags());
            remote.updateClientVisuals(DT);
            // The local player's own source: its replicated flags and speed, the head look of its orientation.
            local.animate(DT, f.flags(), remote.getHorizontalSpeed(), false, false, remote.getHeadYaw(), remote.getHeadPitch(), 0, 0f,
                    PlayerBodyAnimator.Events.NONE);
            JointPalette r = remote.bodyAnimator().palette();
            JointPalette l = local.animator().palette();
            assertEquals(r.count(), l.count());
            for (int j = 0; j < r.count(); j++) {
                assertEquals(r.skinMatrix(j, a), l.skinMatrix(j, b), "frame " + frame + " joint " + j);
            }
            frame++;
        }
        remote.onRemovedFromWorld();
    }

    @Test
    void footstepsComeFromTheClipsFootstepNotifies() {
        // The rebuilt player's walk / sprint clips carry a footstep notify per contact (#462): one step every half
        // cycle, the phase carried across the change of pace by the gait sync group, none while standing.
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            assertTrue(body.set().footstepNotifies(), "the gait clips carry footstep notifies");
            float walkHalf = body.set().asset().clipFor("walking").duration() / 2f;
            float sprintHalf = body.set().asset().clipFor("sprinting").duration() / 2f;
            PlayerPoseInputs in = new PlayerPoseInputs();
            List<Integer> steps = new ArrayList<>();
            int[] at = {0};
            PlayerBodyAnimator.Events events = () -> steps.add(at[0]);
            int frame = 0;
            // walk 3 s, sprint 3 s, stand 1 s
            float[][] legs = {{4f, 180}, {6f, 180}, {0f, 60}};
            int[] firstOf = new int[legs.length + 1];
            for (int l = 0; l < legs.length; l++) {
                firstOf[l] = steps.size();
                for (int i = 0; i < (int) legs[l][1]; i++, frame++) {
                    at[0] = frame;
                    body.update(DT, in.set((short) PlayerStateFlags.ON_GROUND, legs[l][0], false, 0f, 0f), events);
                }
            }
            firstOf[legs.length] = steps.size();
            assertSteady(steps.subList(firstOf[0] + 1, firstOf[1]), walkHalf, "walking");
            assertSteady(steps.subList(firstOf[1] + 1, firstOf[2]), sprintHalf, "sprinting");
            assertTrue(firstOf[3] - firstOf[2] <= 1, "no steps standing still (one may land as the gait fades)");
        }
    }

    /** Consecutive steps one half cycle apart (within a frame and a half) and enough of them. */
    private static void assertSteady(List<Integer> frames, float half, String what) {
        assertTrue(frames.size() >= 4, what + ": too few steps " + frames);
        for (int i = 1; i < frames.size(); i++) {
            float gap = (frames.get(i) - frames.get(i - 1)) * DT;
            assertEquals(half, gap, 1.5f * DT, what + " step gap, steps " + frames);
        }
    }

    @Test
    void noFootstepsInTheAirOrInWater() {
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            int[] steps = {0};
            PlayerPoseInputs in = new PlayerPoseInputs();
            for (int i = 0; i < 120; i++) {
                body.update(DT, in.set((short) PlayerStateFlags.AIRBORNE, 4f, false, 0f, 0f), () -> steps[0]++);
            }
            for (int i = 0; i < 120; i++) {
                body.update(DT, in.set((short) (PlayerStateFlags.ON_GROUND | PlayerStateFlags.PARTIALLY_IN_WATER),
                        4f, false, 0f, 0f), () -> steps[0]++);
            }
            assertEquals(0, steps[0]);
        }
    }

    @Test
    void aJumpRisesFallsLandsAndStandsAgain() {
        // The rebuilt jump (user 2026-11-28): jump (0.25 s, the rise to the apex) -> falling (loop) -> landing (0.30 s
        // absorb) -> ground; landing while moving hands straight back to the gait (no planted-foot slide).
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            PlayerAnimationSet set = body.set();
            int machine = set.graph().node("body");
            List<String> states = set.graph().states(machine);
            PlayerPoseInputs in = new PlayerPoseInputs().standing();
            for (int i = 0; i < 30; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            in.grounded = false;
            for (int i = 0; i < 6; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            assertEquals("jump", states.get(body.instance().state(machine)), "rising");
            for (int i = 0; i < 24; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            assertEquals("fall", states.get(body.instance().state(machine)), "past the apex: falling");
            in.grounded = true;
            for (int i = 0; i < 3; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            assertEquals("landing", states.get(body.instance().state(machine)), "touchdown: landing");
            for (int i = 0; i < 30; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            assertEquals("ground", states.get(body.instance().state(machine)), "stood up after the landing");

            in.grounded = false;
            for (int i = 0; i < 20; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            in.grounded = true;
            in.speed = 4f;
            for (int i = 0; i < 3; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            assertEquals("ground", states.get(body.instance().state(machine)), "landing on the run goes straight back to the gait");
        }
    }

    @Test
    void aPressPunchesUntilItsHoldEndsAndAHeldAttackKeepsTheLoop() {
        // The punch is the alternating loop (user 2026-11-28, = the first-person one): it plays while the attack - plus
        // the animator's ACTION_HOLD_SECONDS - lasts, so repeated swings keep one loop going and one press lets go.
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            PlayerAnimationSet set = body.set();
            int upper = set.graph().node("upper");
            int punch = set.graph().states(upper).indexOf("punch");
            PlayerPoseInputs in = new PlayerPoseInputs().standing();
            int hold = Math.round(PlayerBodyAnimator.ACTION_HOLD_SECONDS / DT);
            in.attacking = true;
            for (int i = 0; i < 15; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);   // one 0.25 s swing
            in.attacking = false;
            for (int i = 0; i < hold - 1; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            assertEquals(punch, body.instance().state(upper), "still punching inside the hold");
            for (int i = 0; i < 30; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            assertTrue(body.instance().state(upper) != punch, "back to ready once the hold ran out");

            // A held attack: 15-frame swings with the attack timer's one-frame gap between them. It follows the press
            // inside COMBO_SECONDS, so it is the combo's second swing and enters the loop at its left punch.
            int punchLeft = set.graph().states(upper).indexOf("punchLeft");
            for (int i = 0; i < 90; i++) {
                in.attacking = i % 16 != 15;
                body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                if (i >= 5) assertEquals(punchLeft, body.instance().state(upper), "frame " + i + ": the loop keeps going");
            }
        }
    }

    /**
     * One swing shows one punch, however long the weapon's swing lasts (user 2026-11-28: a single punch brought the
     * left arm up): a 0.40 s untrained unarmed swing lets go of the loop like a 0.25 s press; the next swing - chained
     * on with the attack still set, told apart by the SWING flag's flip - punches with the other fist even though the
     * loop went back to ready in between; a pause starts the next combo on the right again.
     */
    @Test
    void eachSwingIsOnePunchAndTheNextSwingUsesTheOtherFist() {
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            PlayerAnimationSet set = body.set();
            int upper = set.graph().node("upper");
            int ready = set.graph().states(upper).indexOf("ready");
            int punch = set.graph().states(upper).indexOf("punch");
            int punchLeft = set.graph().states(upper).indexOf("punchLeft");
            PlayerPoseInputs in = new PlayerPoseInputs().standing();
            short swinging = (short) (PlayerStateFlags.ON_GROUND | PlayerStateFlags.ATTACKING);
            java.util.function.IntConsumer swing = parity -> in.set(
                    (short) (swinging | (parity != 0 ? PlayerStateFlags.SWING : 0)), 0f, false, 0f, 0f);
            int slow = Math.round(0.40f / DT);
            for (int n = 0; n < 3; n++) {
                swing.accept(n & 1);
                java.util.List<Integer> seen = new java.util.ArrayList<>();
                for (int i = 0; i < slow; i++) {
                    body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                    seen.add(body.instance().state(upper));
                }
                int expected = n % 2 == 0 ? punch : punchLeft;
                assertEquals(expected, seen.get(2), "swing " + n + " punches with the " + (n % 2 == 0 ? "right" : "left"));
                assertEquals(ready, seen.get(slow - 1), "swing " + n + ": one punch, then the loop lets go");
            }
            in.set((short) PlayerStateFlags.ON_GROUND, 0f, false, 0f, 0f);
            for (int i = 0; i < Math.round((PlayerBodyAnimator.COMBO_SECONDS + 0.1f) / DT); i++) {
                body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            }
            swing.accept(1);
            for (int i = 0; i < 3; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            assertEquals(punch, body.instance().state(upper), "after a pause the combo starts on the right again");
        }
    }

    @Test
    void aSkippedFrameKeepsTheAttackPulse() {
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            int upper = body.set().graph().node("upper");
            int punch = body.set().graph().states(upper).indexOf("punch");
            PlayerPoseInputs in = new PlayerPoseInputs().standing();
            body.update(DT, in, 3, PlayerBodyAnimator.Events.NONE);  // first update always evaluates
            in.attacking = true;
            assertFalse(body.update(DT, in, 3, PlayerBodyAnimator.Events.NONE), "skipped (interval 3)");
            in.attacking = false;
            assertFalse(body.update(DT, in, 3, PlayerBodyAnimator.Events.NONE));
            assertTrue(body.update(DT, in, 3, PlayerBodyAnimator.Events.NONE));
            assertEquals(punch, body.instance().state(upper), "the pulse on a skipped frame still started the punch");
        }
    }

    @Test
    void updateIntervalGrowsWithDistance() {
        assertEquals(1, PlayerBodyAnimator.intervalFor(10 * 10));
        assertEquals(2, PlayerBodyAnimator.intervalFor(50 * 50));
        assertEquals(3, PlayerBodyAnimator.intervalFor(100 * 100));
        assertEquals(4, PlayerBodyAnimator.intervalFor(500 * 500));
    }

    @Test
    void bodyOrientationStillTurnsWithMovementAndSeats() {
        PlayerBodyAnimation body = new PlayerBodyAnimation();
        body.orient(0.5f, new Vector3f(3, 0, 0), new Vector3f(0, 0, -1), false, 0f);
        float moving = body.getBodyOrientation().getBodyYaw();
        body.orient(0.5f, new Vector3f(3, 0, 0), new Vector3f(0, 0, -1), true, 42f);
        assertEquals(42f, body.getBodyOrientation().getBodyYaw(), 1e-4f);
        assertTrue(moving != 42f);
    }
}
