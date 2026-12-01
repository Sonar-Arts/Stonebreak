package com.stonebreak.player.animation;

import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.animgraph.AnimGraphInstance;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.player.PlayerCharacter;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The first-person view of the shipped player character (#458 plumbing, #462 clips): the camera on its eyes, the
 * first-person palette showing only the arm branches, and the {@code fp_*} clips framing the hands in the 70 degree
 * first-person lens. The clips key the torso at rest, so the view is fixed to the eyes (the renderer anchors it to
 * the camera and turns it with the look pitch).
 */
class FirstPersonViewTest {

    private static final float DT = 1f / 60f;

    @BeforeAll
    static void needsCenda() {
        assumeTrue(CendaKernels.isAvailable(), "Cenda native kernels unavailable");
    }

    @Test
    void theGraphHasTheViewLayerAndTheCharacterEveryFirstPersonClip() {
        PlayerAnimationSet set = PlayerAnimationSet.player();
        assertEquals(1, set.graph().firstPersonLayerCount(), "the player graph's root carries the first-person layer");
        for (String slot : List.of("fp_idle", "fp_swing", "fp_use", "fp_place", "fp_eat", "fp_bow_draw")) {
            assertTrue(set.graph().slots().contains(slot), slot);
            assertNotNull(set.asset().clipBytesFor(slot), "SB_Player carries " + slot);
        }
        assertTrue(FirstPersonView.ready(set), "first person can be drawn from the body (#462)");
        assertTrue(set.asset().clipFor("fp_idle").loop());
        assertTrue(set.asset().clipFor("fp_swing").loop(), "alternating right / left jabs, looped");
        assertFalse(set.asset().clipFor("fp_use").loop());
        assertEquals(com.stonebreak.player.combat.BowController.DRAW_DURATION,
                set.asset().clipFor("fp_bow_draw").duration(), 1e-4f, "the draw clip lasts the bow's draw");
    }

    /**
     * A single click plays a held swing to the end of its cycle, timed by the THIRD-person clip
     * ({@link PlayerAnimationSet#heldSwingSeconds}); a first-person swing of another length restarts (or is cut) before
     * the loop lets go - a 0.5 s first-person slash under the 0.6 s third-person one shook at the end of every click.
     */
    @Test
    void firstPersonHeldSwingsLastTheirThirdPersonCycle() {
        PlayerAnimationSet set = PlayerAnimationSet.player();
        for (String[] pair : List.of(new String[]{"fp_tool_swing", "attacking_tool"},
                new String[]{"fp_tool2_swing", "attacking_tool2"},
                new String[]{"fp_block_swing", "attacking_block"})) {
            assertEquals(set.asset().clipFor(pair[1]).duration(), set.asset().clipFor(pair[0]).duration(), 1e-4f,
                    pair[0] + " lasts the cycle of " + pair[1]);
        }
    }

    /**
     * A single click with a held tool or block (user 2026-11-30: "a little shake at the end which is a little
     * offputting"): once the swing is back on its hold, the first-person hand settles there - it never runs away from
     * the hold again and comes back. The loop lets go at the end of its cycle; a CROSSFADE back to the hold kept the
     * looping swing playing under the fade - its next wind-up showed for 0.12 s - so the release transitions
     * inertialize (the old source stops at once).
     */
    @Test
    void aSingleHeldClickSettlesOnTheHoldWithoutAShake() {
        for (var kind : List.of(com.stonebreak.items.held.HeldKind.TOOL, com.stonebreak.items.held.HeldKind.TWO_HANDED,
                com.stonebreak.items.held.HeldKind.BLOCK)) {
            settlesAfterOneClick(kind);
        }
    }

    private static void settlesAfterOneClick(com.stonebreak.items.held.HeldKind kind) {
        PlayerAnimationSet set = PlayerAnimationSet.player();
        var rig = set.rig();
        int handR = rig.find("hand_r");
        JointPalette fp = new JointPalette();
        Vector3f eye = new Vector3f(), hand = new Vector3f();
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            PlayerPoseInputs in = new PlayerPoseInputs().standing().held(kind.graphValue(), 0f);
            in.firstPerson = 1f;
            for (int i = 0; i < 90; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            body.instance().composeView(AnimGraphInstance.VIEW_FIRST_PERSON, new Matrix4f(), fp);
            set.character().eyesPoint(rig, fp, eye);
            Vector3f hold = fp.worldMatrix(handR, new Matrix4f()).getTranslation(new Vector3f()).sub(eye);
            in.action = PlayerStateFlags.ACTION_SWING;
            float[] off = new float[180];
            StringBuilder trace = new StringBuilder();
            for (int i = 0; i < off.length; i++) {
                in.attacking = i < 3;
                body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                body.instance().composeView(AnimGraphInstance.VIEW_FIRST_PERSON, new Matrix4f(), fp);
                set.character().eyesPoint(rig, fp, eye);
                fp.worldMatrix(handR, new Matrix4f()).getTranslation(hand).sub(eye);
                off[i] = hand.distance(hold);
                trace.append(i).append(':').append(Math.round(off[i] * 1000)).append(' ');
            }
            int far = 0;
            for (int i = 0; i < off.length; i++) if (off[i] > off[far]) far = i;
            assertTrue(off[far] > 0.05f, kind + ": the click swings the hand: " + trace);
            float best = off[far];
            for (int i = far; i < off.length; i++) {
                // 7 mm: above the hold's breathing (heldgen breathe: 5 mm on the wrist); the shake ran 29 mm out
                assertTrue(off[i] <= best + 0.007f, kind + " frame " + i + ": the hand runs back out "
                        + Math.round((off[i] - best) * 1000) + " mm after reaching the hold - mm from the hold: " + trace);
                best = Math.min(best, off[i]);
            }
        }
    }

    /** One action's first-person pose: {@code frames} after it starts, composed in the first-person view. */
    private static JointPalette firstPersonPose(int action, boolean attacking, float bowDraw, int frames,
                                                JointPalette dest) {
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            PlayerPoseInputs in = new PlayerPoseInputs().standing();
            in.firstPerson = 1f;
            for (int i = 0; i < 30; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            in.attacking = attacking;
            in.action = action;
            in.held(0, bowDraw);
            for (int i = 0; i < frames; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            return body.instance().composeView(AnimGraphInstance.VIEW_FIRST_PERSON, new Matrix4f(), dest);
        }
    }

    @Test
    void everyFirstPersonClipFramesItsHandInTheFirstPersonLens() {
        PlayerAnimationSet set = PlayerAnimationSet.player();
        var rig = set.rig();
        int handR = rig.find("hand_r"), handL = rig.find("hand_l");
        double tanY = Math.tan(Math.toRadians(FirstPersonView.FOV_DEGREES / 2.0)), tanX = tanY * 16.0 / 9.0;
        record Case(String name, int action, boolean attacking, float bow, int frames, boolean leftToo) {}
        List<Case> cases = List.of(new Case("idle", 0, false, 0f, 10, false),
                new Case("swing", PlayerStateFlags.ACTION_SWING, true, 0f, 7, false),
                new Case("use", PlayerStateFlags.ACTION_USE, true, 0f, 6, false),
                new Case("place", PlayerStateFlags.ACTION_PLACE, true, 0f, 6, false),
                new Case("eat", PlayerStateFlags.ACTION_EAT, true, 0f, 7, false),
                new Case("bow", 0, false, 1f, 60, true));
        JointPalette fp = new JointPalette();
        Vector3f eye = new Vector3f(), hand = new Vector3f();
        for (Case c : cases) {
            firstPersonPose(c.action(), c.attacking(), c.bow(), c.frames(), fp);
            set.character().eyesPoint(rig, fp, eye);
            assertEquals(PlayerCharacter.get().eyeHeight(), eye.y, 1e-3f, c.name() + ": the torso is at rest");
            for (int h : c.leftToo() ? new int[]{handR, handL} : new int[]{handR}) {
                fp.worldMatrix(h, new Matrix4f()).getTranslation(hand).sub(eye);
                if (c.bow() > 0f && h == handR) {
                    // fully drawn, the string hand has left the view to the RIGHT (the bow is right of the crosshair;
                    // the string never comes back across the camera)
                    assertTrue(hand.x > 0f && (hand.z > -0.02f || hand.x / -hand.z > tanX),
                            "the drawing hand leaves the view to the right: " + hand);
                    continue;
                }
                double depth = -hand.z;
                assertTrue(depth > 0.1, c.name() + " " + rig.joints().get(h).name() + " in front of the eyes: " + hand);
                assertTrue(Math.abs(hand.y) / depth < tanY && Math.abs(hand.x) / depth < tanX,
                        c.name() + " " + rig.joints().get(h).name() + " inside the 70 deg lens: " + hand);
            }
        }
        // The body view keeps the body's own arms: the first-person layer never reaches the world pose.
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            PlayerPoseInputs in = new PlayerPoseInputs().standing();
            in.firstPerson = 1f;
            for (int i = 0; i < 10; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            float bodyHand = body.palette().worldMatrix(handR, new Matrix4f()).getTranslation(new Vector3f()).y;
            assertTrue(bodyHand < 1.1f, "the body's hand hangs at its side: " + bodyHand);
        }
    }

    /**
     * A held punch alternates fists (user 2026-11-28): repeated 0.25 s swings, each ended and restarted by the attack
     * timer, keep one loop running (the animator's actionHold), so the second swing is the LEFT jab - with empty hands and with an item
     * held alike (user: "the 2nd punch does not play when holding other items"); letting go returns to the ready fist.
     */
    /**
     * Tools and blocks (2026-11-29) have their own first-person clips: a tool stands upright in a gripping fist
     * (fp_tool_idle) and is swung with one arm (fp_tool_swing, a loop while the attack is held); a block is held palm
     * down (fp_block_idle), placed (fp_block_place) and swung (fp_block_swing). The right hand stays in view, the left
     * fist never shows, and the hold is not the empty-hand ready fist.
     */
    @Test
    void toolsAndBlocksHaveTheirOwnHoldAndSwing() {
        PlayerAnimationSet set = PlayerAnimationSet.player();
        var rig = set.rig();
        int handL = rig.find("hand_l"), handR = rig.find("hand_r");
        double tanY = Math.tan(Math.toRadians(FirstPersonView.FOV_DEGREES / 2.0)), tanX = tanY * 16.0 / 9.0;
        JointPalette ready = firstPersonPose(0, false, 0f, 40, new JointPalette());
        Vector3f readyHand = ready.worldMatrix(handR, new Matrix4f()).getTranslation(new Vector3f());
        record Case(com.stonebreak.items.held.HeldKind kind, int action) {}
        for (Case c : List.of(new Case(com.stonebreak.items.held.HeldKind.TOOL, PlayerStateFlags.ACTION_SWING),
                new Case(com.stonebreak.items.held.HeldKind.TWO_HANDED, PlayerStateFlags.ACTION_SWING),
                new Case(com.stonebreak.items.held.HeldKind.ITEM, PlayerStateFlags.ACTION_SWING),
                new Case(com.stonebreak.items.held.HeldKind.BLOCK, PlayerStateFlags.ACTION_SWING),
                new Case(com.stonebreak.items.held.HeldKind.BLOCK, PlayerStateFlags.ACTION_PLACE))) {
            JointPalette fp = new JointPalette();
            Vector3f eye = new Vector3f(), hand = new Vector3f();
            try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
                PlayerPoseInputs in = new PlayerPoseInputs().standing().held(c.kind().graphValue(), 0f);
                in.firstPerson = 1f;
                for (int i = 0; i < 40; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                body.instance().composeView(AnimGraphInstance.VIEW_FIRST_PERSON, new Matrix4f(), fp);
                Vector3f held = fp.worldMatrix(handR, new Matrix4f()).getTranslation(new Vector3f());
                assertTrue(held.distance(readyHand) > 0.03f,
                        c.kind() + ": held in its own pose, not the empty-hand ready fist: " + held + " vs " + readyHand);
                in.action = c.action();
                for (int i = 0; i < 72; i++) {
                    in.attacking = i % 16 != 15;
                    body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                    body.instance().composeView(AnimGraphInstance.VIEW_FIRST_PERSON, new Matrix4f(), fp);
                    set.character().eyesPoint(rig, fp, eye);
                    fp.worldMatrix(handR, new Matrix4f()).getTranslation(hand).sub(eye);
                    double depth = -hand.z;
                    // (the tool hold keeps the fist at the bottom edge with the tool rising into view, as the old
                    // first-person arm did: the wrist may sit a little below the frame)
                    double below = c.kind() == com.stonebreak.items.held.HeldKind.TWO_HANDED ? 1.5 : 1.3;   // a chop ends low
                    assertTrue(depth > 0.2 && Math.abs(hand.y) / depth < tanY * below && Math.abs(hand.x) / depth < tanX,
                            c + " frame " + i + ": the right hand stays at (or just below) the view: " + hand);
                    Vector3f right = new Vector3f(hand).add(eye);
                    fp.worldMatrix(handL, new Matrix4f()).getTranslation(hand).sub(eye);
                    depth = -hand.z;
                    if (c.kind() == com.stonebreak.items.held.HeldKind.TWO_HANDED) {
                        // both hands on the handle: the left hand stays close below the right one
                        assertTrue(new Vector3f(hand).add(eye).distance(right) < 0.3f,
                                c + " frame " + i + ": the left hand holds the handle too: " + hand);
                        continue;
                    }
                    assertFalse(depth > 0.3 && Math.abs(hand.y) / depth < tanY && Math.abs(hand.x) / depth < tanX,
                            c + " frame " + i + ": the left fist never shows with a one-handed tool or block: " + hand);
                }
            }
        }
    }

    @Test
    void repeatedSwingsAlternateFistsWithOrWithoutAnItem() {
        PlayerAnimationSet set = PlayerAnimationSet.player();
        var rig = set.rig();
        int handL = rig.find("hand_l");
        double tanY = Math.tan(Math.toRadians(FirstPersonView.FOV_DEGREES / 2.0)), tanX = tanY * 16.0 / 9.0;
        // The empty hand; tools, items (held like the sword) and blocks have their own hold + swing (see below).
        for (int heldKind : new int[]{0}) {
            boolean leftSeen = false;
            JointPalette fp = new JointPalette();
            Vector3f eye = new Vector3f(), hand = new Vector3f();
            try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
                PlayerPoseInputs in = new PlayerPoseInputs().standing().held(heldKind, 0f);
                in.firstPerson = 1f;
                for (int i = 0; i < 30; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                in.action = PlayerStateFlags.ACTION_SWING;
                // A held attack: 15-frame swings with a one-frame gap between them, as the attack timer runs them, for
                // one loop (0.96 s: right jab out by 0.16 s, left punch by 0.66 s).
                for (int i = 0; i < 72; i++) {
                    in.attacking = i % 16 != 15;
                    body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                    body.instance().composeView(AnimGraphInstance.VIEW_FIRST_PERSON, new Matrix4f(), fp);
                    set.character().eyesPoint(rig, fp, eye);
                    fp.worldMatrix(handL, new Matrix4f()).getTranslation(hand).sub(eye);
                    double depth = -hand.z;
                    if (i >= 30 && depth > 0.3 && Math.abs(hand.y) / depth < tanY && Math.abs(hand.x) / depth < tanX) {
                        leftSeen = true;
                    }
                }
                assertTrue(leftSeen, "heldKind " + heldKind + ": the second swing of a held attack is the left jab, in view");
                // Let go: the hold runs out and the loop gives way to the ready pose.
                in.attacking = false;
                for (int i = 0; i < 40; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                body.instance().composeView(AnimGraphInstance.VIEW_FIRST_PERSON, new Matrix4f(), fp);
                JointPalette idle = firstPersonPose(0, false, 0f, 40, new JointPalette());
                int handR = rig.find("hand_r");
                Vector3f a = fp.worldMatrix(handR, new Matrix4f()).getTranslation(new Vector3f());
                Vector3f b = idle.worldMatrix(handR, new Matrix4f()).getTranslation(new Vector3f());
                assertTrue(a.distance(b) < 0.01f, "back at the ready fist after letting go: " + a + " vs " + b);
            }
        }
    }

    /**
     * One press and release (user: "pressing and letting go of the punch shouldnt slightly trigger the 2nd punch
     * animation"): a single 0.25 s swing, then the animator's actionHold, then nothing - the right jab plays,
     * and the left fist never comes into view while the loop blends back to the ready fist.
     */
    @Test
    void aSinglePressNeverShowsTheSecondPunch() {
        PlayerAnimationSet set = PlayerAnimationSet.player();
        var rig = set.rig();
        int handL = rig.find("hand_l");
        double tanY = Math.tan(Math.toRadians(FirstPersonView.FOV_DEGREES / 2.0)), tanX = tanY * 16.0 / 9.0;
        JointPalette fp = new JointPalette();
        Vector3f eye = new Vector3f(), hand = new Vector3f();
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            PlayerPoseInputs in = new PlayerPoseInputs().standing();
            in.firstPerson = 1f;
            for (int i = 0; i < 30; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            in.action = PlayerStateFlags.ACTION_SWING;
            for (int i = 0; i < 90; i++) {
                in.attacking = i < 15;
                body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                body.instance().composeView(AnimGraphInstance.VIEW_FIRST_PERSON, new Matrix4f(), fp);
                set.character().eyesPoint(rig, fp, eye);
                fp.worldMatrix(handL, new Matrix4f()).getTranslation(hand).sub(eye);
                double depth = -hand.z;
                boolean inView = depth > 0.1 && Math.abs(hand.y) / depth < tanY && Math.abs(hand.x) / depth < tanX;
                assertFalse(inView, "frame " + i + ": the left fist stays out of view after one press: " + hand);
            }
        }
    }

    /**
     * The second arm stays out of the first-person view while jumping, falling or swimming (user 2026-11-28): every
     * first-person clip but the punch and the bow holds the left arm on its guard below the frame, so the body's own
     * jump / swim arms never rise into the lens; the right fist stays in view.
     */
    @Test
    void theLeftArmStaysOutOfViewWhileJumpingFallingAndSwimming() {
        PlayerAnimationSet set = PlayerAnimationSet.player();
        var rig = set.rig();
        int handL = rig.find("hand_l"), handR = rig.find("hand_r");
        double tanY = Math.tan(Math.toRadians(FirstPersonView.FOV_DEGREES / 2.0)), tanX = tanY * 16.0 / 9.0;
        record Case(String name, boolean grounded, boolean inWater, float seconds) {}
        for (Case c : List.of(new Case("jump", false, false, 0.15f), new Case("fall", false, false, 1.2f),
                new Case("swim", false, true, 1.0f))) {
            try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
                PlayerPoseInputs in = new PlayerPoseInputs().standing();
                in.firstPerson = 1f;
                for (int i = 0; i < 30; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                in.grounded = c.grounded;
                in.inWater = c.inWater;
                JointPalette fp = new JointPalette();
                Vector3f eye = new Vector3f(), hand = new Vector3f();
                for (int i = 0; i < Math.round(c.seconds / DT); i++) {
                    body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                    body.instance().composeView(AnimGraphInstance.VIEW_FIRST_PERSON, new Matrix4f(), fp);
                    set.character().eyesPoint(rig, fp, eye);
                    fp.worldMatrix(handL, new Matrix4f()).getTranslation(hand).sub(eye);
                    double depth = -hand.z;
                    boolean inView = depth > 0.05 && Math.abs(hand.y) / depth < tanY && Math.abs(hand.x) / depth < tanX;
                    assertFalse(inView, c.name() + " frame " + i + ": the left hand is in view at " + hand);
                }
                fp.worldMatrix(handR, new Matrix4f()).getTranslation(hand).sub(eye);
                assertTrue(-hand.z > 0.1 && Math.abs(hand.y) / -hand.z < tanY, c.name() + ": the right fist stays in view");
            }
        }
    }

    /** The left fist (hand + fingertips) is inside a 16:9 first-person frame this frame (camera space, eye at 0). */
    private static boolean leftFistInView(FirstPersonPose pose, int[] joints) {
        double tanY = Math.tan(Math.toRadians(FirstPersonView.FOV_DEGREES / 2.0)), tanX = tanY * 16.0 / 9.0;
        Vector3f p = new Vector3f();
        for (int j : joints) {
            pose.truePalette().worldMatrix(j, new Matrix4f()).getTranslation(p);
            double depth = -p.z;
            if (depth > 0.05 && Math.abs(p.y) / depth < tanY && Math.abs(p.x) / depth < tanX) return true;
        }
        return false;
    }

    /**
     * One punch per swing in first person, sprinting or not (user 2026-11-28: one punch while sprinting brought the left
     * arm up): a single slow swing (0.40 s, untrained unarmed) never shows the left fist; the next swing, chained on
     * (the SWING flag flips), is the left punch.
     */
    @Test
    void aSingleSlowSwingNeverShowsTheLeftFistButTheNextSwingDoes() {
        PlayerAnimationSet set = PlayerAnimationSet.player();
        var rig = set.rig();
        int[] left = {rig.find("hand_l"), rig.find("lower_arm_l"), rig.find("index_distal_l"), rig.find("middle_distal_l"),
                rig.find("thumb_distal_l"), rig.find("little_distal_l")};
        Matrix4f view = new Matrix4f();
        Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(70), 16f / 9f, 0.05f, 1000f);
        int slow = Math.round(0.40f / DT);
        for (boolean sprinting : new boolean[] {false, true}) {
            short ground = (short) (PlayerStateFlags.ON_GROUND | (sprinting ? PlayerStateFlags.SPRINTING : 0));
            float speed = sprinting ? 5.6f : 0f;
            try (PlayerBodyAnimator body = PlayerBodyAnimator.player(); FirstPersonPose pose = new FirstPersonPose(set)) {
                PlayerPoseInputs in = new PlayerPoseInputs().set(ground, speed, false, 0f, 0f);
                in.firstPerson = 1f;
                for (int i = 0; i < 30; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                in.set((short) (ground | PlayerStateFlags.ATTACKING), speed, false, 0f, 0f);
                for (int i = 0; i < 90; i++) {
                    if (i == slow) in.set(ground, speed, false, 0f, 0f);
                    body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                    pose.update(body, view, projection);
                    assertFalse(leftFistInView(pose, left), "sprinting " + sprinting + ", one swing, frame " + i
                            + ": the left fist is in view");
                }

                // Two chained slow swings: the second one is the left punch.
                in.set((short) (ground | PlayerStateFlags.ATTACKING), speed, false, 0f, 0f);
                int shown = 0;
                for (int i = 0; i < 2 * slow; i++) {
                    if (i == slow) in.set((short) (ground | PlayerStateFlags.ATTACKING | PlayerStateFlags.SWING), speed,
                            false, 0f, 0f);
                    body.update(DT, in, PlayerBodyAnimator.Events.NONE);
                    pose.update(body, view, projection);
                    boolean inView = leftFistInView(pose, left);
                    if (i < slow) assertFalse(inView, "sprinting " + sprinting + ", first swing frame " + i);
                    else if (inView) shown++;
                }
                assertTrue(shown > 0, "sprinting " + sprinting + ": the second swing punches with the left");
            }
        }
    }

    @Test
    void theFirstPersonPaletteShowsOnlyTheArms() {
        PlayerAnimationSet set = PlayerAnimationSet.player();
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player(); FirstPersonView view = new FirstPersonView(set)) {
            PlayerPoseInputs in = new PlayerPoseInputs().standing();
            for (int i = 0; i < 30; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            Matrix4f base = new Matrix4f().translation(5f, 64f, -3f);
            Vector3f camera = new Vector3f();
            for (int i = 0; i < 10; i++) camera.set(view.camera(body, base, DT));
            float eyes = PlayerCharacter.get().eyeHeight();
            assertEquals(64f + eyes, camera.y, 0.05f, "the camera sits at the character's eyes");

            Matrix4f viewMatrix = new Matrix4f().translation(-camera.x, -camera.y, -camera.z);
            Matrix4f worldProjection = new Matrix4f().perspective((float) Math.toRadians(70), 16f / 9f, 0.1f, 1000f);
            view.compose(body, base, viewMatrix, worldProjection);

            float[] shown = view.firstPersonMask().weights();
            JointPalette fp = view.palette();
            Matrix4f m = new Matrix4f();
            int visible = 0, hidden = 0;
            for (int j = 0; j < fp.count(); j++) {
                float det = Math.abs(fp.skinMatrix(j, m).determinant3x3());
                if (shown[j] > 0.999f) {
                    visible++;
                    assertTrue(det > 1e-6f, "arm joint " + set.rig().joints().get(j).name() + " is drawn");
                } else if (shown[j] < 0.001f) {
                    hidden++;
                    assertTrue(det < 1e-9f, "joint " + set.rig().joints().get(j).name() + " collapses in first person");
                }
            }
            assertTrue(visible >= 6, "both arms (upper, lower, hand + fingers): " + visible);
            assertTrue(hidden > visible, "the rest of the body is hidden: " + hidden);
            assertTrue(shown[set.headJoint] < 0.001f, "the head never draws in first person");
        }
    }

    @Test
    void theFirstPersonPoseFollowsTheCameraAndDrawsTheSameImagePulledTowardTheEye() {
        PlayerAnimationSet set = PlayerAnimationSet.player();
        int handR = set.rig().find("hand_r");
        Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(70), 16f / 9f, 0.1f, 1000f);
        Vector3f reference = null;
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player(); FirstPersonPose pose = new FirstPersonPose(set)) {
            PlayerPoseInputs in = new PlayerPoseInputs().standing();
            in.firstPerson = 1f;
            for (int i = 0; i < 10; i++) body.update(DT, in, PlayerBodyAnimator.Events.NONE);
            assertEquals(PlayerCharacter.get().eyeHeight(), pose.eyeRest().y(), 1e-3f, "authored around the eyes");
            for (float[] look : new float[][]{{0f, 0f}, {30f, -60f}, {-75f, 45f}, {160f, 10f}}) {
                // A camera somewhere in render space, turned (yaw) and pitched (+ = up) like the game's.
                Matrix4f view = new Matrix4f().rotateX((float) Math.toRadians(-look[1]))
                        .rotateY((float) Math.toRadians(look[0])).translate(-3f, -65.6f, 7f);
                pose.update(body, view, projection);
                assertTrue(pose.valid());
                Vector3f hand = pose.truePalette().worldMatrix(handR, new Matrix4f()).getTranslation(new Vector3f());
                Vector3f inCamera = view.transformPosition(new Vector3f(hand));
                if (reference == null) reference = new Vector3f(inCamera);
                assertTrue(inCamera.distance(reference) < 1e-3f, "the hand rides the camera at look "
                        + look[0] + "/" + look[1] + ": " + inCamera + " vs " + reference);
                // The drawn image: the same point pulled toward the eye (screen position unchanged).
                Vector3f drawn = view.transformPosition(
                        pose.drawPalette().worldMatrix(handR, new Matrix4f()).getTranslation(new Vector3f()));
                assertEquals(inCamera.x / inCamera.z, drawn.x / drawn.z, 1e-3f, "same screen x");
                assertEquals(inCamera.y / inCamera.z, drawn.y / drawn.z, 1e-3f, "same screen y");
                assertTrue(drawn.length() < inCamera.length(), "pulled toward the eye");
            }
            assertTrue(-reference.z > 0.1f, "in front of the camera: " + reference);
        }
    }
}
