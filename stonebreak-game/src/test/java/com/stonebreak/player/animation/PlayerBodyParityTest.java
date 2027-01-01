package com.stonebreak.player.animation;

import com.openmason.engine.entity.model.EntityAsset;
import com.stonebreak.frozen.FrozenFirstPersonPose;
import com.stonebreak.frozen.FrozenFirstPersonView;
import com.stonebreak.frozen.FrozenPlayerAnimationSet;
import com.stonebreak.frozen.FrozenPlayerBodyAnimator;
import com.stonebreak.frozen.FrozenPlayerGesture;
import com.stonebreak.frozen.FrozenPlayerPoseInputs;
import com.openmason.engine.character.CharacterDefinition;
import com.stonebreak.mobs.sbe.FigureParity;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.player.PlayerCharacter;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The player's body in libstonebreak against the Java it replaced, over the same play: every pose, event and first-person view to the last bit. */
class PlayerBodyParityTest {

    private static FrozenPlayerAnimationSet old;

    @BeforeAll
    static void load() throws Exception {
        EntityAsset asset = FigureParity.byJava(PlayerCharacter.ASSET_PATH);
        CharacterDefinition character = CharacterDefinition.read(asset.character());
        old = new FrozenPlayerAnimationSet(asset, character, character.animGraph());
    }

    /** Somebody at play: what he does lasts a while and then changes. */
    private static final class Play {
        final Random random;
        final FrozenPlayerPoseInputs was = new FrozenPlayerPoseInputs();
        final PlayerPoseInputs is = new PlayerPoseInputs();
        int flags, held, gesture;
        float speed, yaw, pitch, bow, attackFor;
        boolean seated, sleeping;

        Play(long seed) {
            random = new Random(seed);
        }

        private boolean now(double chance) {
            return random.nextDouble() < chance;
        }

        void frame(float dt) {
            if (now(0.02)) speed = now(0.3) ? 0f : random.nextFloat() * 7f;
            for (int bit : new int[]{PlayerStateFlags.AIRBORNE, PlayerStateFlags.PARTIALLY_IN_WATER, PlayerStateFlags.SWIMMING, PlayerStateFlags.FLYING,
                PlayerStateFlags.STEALTHED}) {
                if ((flags & bit) != 0 ? now(0.1) : now(0.005)) flags ^= bit;
            }
            if (attackFor > 0) attackFor -= dt;
            else flags &= ~PlayerStateFlags.ATTACKING;
            if (now(0.03) || attackFor > 0 && now(0.05)) {
                flags = (flags | PlayerStateFlags.ATTACKING) ^ PlayerStateFlags.SWING;
                flags = flags & ~PlayerStateFlags.ACTION_MASK | PlayerStateFlags.actionBits(now(0.7) ? 0 : random.nextInt(4));
                attackFor = random.nextFloat() * 0.6f;
            }
            if (now(0.01)) held = random.nextInt(7);
            bow = held == 6 && now(0.5) ? random.nextFloat() * 1.2f : now(0.01) ? Float.NaN : 0f;
            if (now(0.005)) seated = !seated;
            if (sleeping ? now(0.05) : now(0.002)) sleeping = !sleeping;
            if (gesture == 0 ? now(0.01) : now(0.03)) gesture = gesture == 0 ? 1 + random.nextInt(FrozenPlayerGesture.values().length - 1) : 0;
            yaw += (random.nextFloat() - 0.5f) * 40f;
            pitch = (random.nextFloat() - 0.5f) * 180f;
            was.set((short) flags, speed, seated, yaw, pitch).held(held, bow);
            is.set((short) flags, speed, seated, yaw, pitch).held(held, bow);
            was.sleeping = is.sleeping = sleeping;
            was.gesture = FrozenPlayerGesture.values()[gesture];
            is.gesture = PlayerGesture.values()[gesture];
            was.firstPerson = is.firstPerson = now(0.9) ? 1f : 0f;
            was.gaitRate = is.gaitRate = now(0.95) ? 1f : 0.5f + random.nextFloat();
        }

        float seconds() {
            return now(0.01) ? 0f : now(0.005) ? Float.NaN : now(0.005) ? -0.02f : now(0.02) ? 0.3f : 1f / 60f + random.nextFloat() * 0.01f;
        }
    }

    private record Heard(List<String> all) implements FrozenPlayerBodyAnimator.Events, PlayerBodyAnimator.Events {
        Heard() {
            this(new ArrayList<>());
        }

        @Override
        public void footstep() {
            all.add("(step)");
        }

        @Override
        public void event(String name) {
            all.add(name);
        }
    }

    private static final class Count {
        int poses, skipped, steps, events, punches, gestures, views;
    }

    private static void play(long seed, int frames, boolean clips, int interval, Count count) {
        Play play = new Play(seed);
        Random random = new Random(~seed);
        Heard before = new Heard(), after = new Heard();
        try (FrozenPlayerBodyAnimator was = new FrozenPlayerBodyAnimator(old, clips); PlayerBodyAnimator is = new PlayerBodyAnimator(PlayerAnimationSet.player(), clips);
             FrozenFirstPersonPose wasSeen = new FrozenFirstPersonPose(old); FirstPersonPose isSeen = new FirstPersonPose(PlayerAnimationSet.player());
             FrozenFirstPersonView wasView = new FrozenFirstPersonView(old); FirstPersonView isView = new FirstPersonView(PlayerAnimationSet.player())) {
            for (int frame = 0; frame < frames; frame++) {
                float dt = play.seconds();
                play.frame(dt);
                int every = interval > 0 ? interval : random.nextInt(5);
                String where = "seed " + seed + ", frame " + frame;
                boolean posed = was.update(dt, play.was, every, before);
                assertEquals(posed, is.update(dt, play.is, every, after), where);
                assertEquals(before.all, after.all, where);
                FigureParity.samePose(was.palette(), is.palette(), where);
                count.poses += posed ? 1 : 0;
                count.skipped += posed ? 0 : 1;
                count.punches += play.was.attacking ? 1 : 0;
                count.gestures += play.gesture != 0 ? 1 : 0;
                for (String e : before.all) {
                    if (e.equals("(step)")) count.steps++;
                    else count.events++;
                }
                before.all.clear();
                after.all.clear();
                if (random.nextInt(4) == 0) {
                    views(wasSeen, isSeen, wasView, isView, was, is, random, where);
                    count.views++;
                }
            }
        }
    }

    /** A camera's matrix as the game makes it, and others, of which less is known. */
    private static Matrix4f camera(Random r, int kind) {
        Vector3f eye = new Vector3f(r.nextFloat() * 60 - 30, r.nextFloat() * 60 - 30, r.nextFloat() * 60 - 30);
        Vector3f to = new Vector3f(r.nextFloat() - 0.5f, r.nextFloat() - 0.5f, r.nextFloat() - 0.5f).normalize().add(eye);
        Matrix4f m = new Matrix4f().lookAt(eye, to, new Vector3f(0, 1, 0));
        return switch (kind) {
            case 0 -> m;
            case 1 -> new Matrix4f().set(m.get(new float[16]));
            case 2 -> new Matrix4f().translation(eye);
            case 3 -> new Matrix4f();
            case 4 -> m.rotateZ(r.nextFloat()).scale(1.5f, 0.7f, 1.1f);
            default -> new Matrix4f(m).assume(0);
        };
    }

    private static void views(FrozenFirstPersonPose was, FirstPersonPose is, FrozenFirstPersonView wasView, FirstPersonView isView, FrozenPlayerBodyAnimator wasBody,
                              PlayerBodyAnimator isBody, Random r, String where) {
        Matrix4f view = camera(r, r.nextInt(6));
        Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(50 + r.nextInt(60)), 1f + r.nextFloat(), 0.1f, 500f + r.nextInt(1000));
        was.update(wasBody, view, projection);
        is.update(isBody, view, projection);
        assertTrue(was.valid() && is.valid(), where);
        FigureParity.samePose(was.truePalette(), is.truePalette(), where + ", true hands");
        FigureParity.samePose(was.drawPalette(), is.drawPalette(), where + ", drawn hands");
        same(was.projection(), is.projection(), where);
        same(was.trueToDrawn(view, new Matrix4f()), is.trueToDrawn(view, new Matrix4f()), where);
        assertEquals(was.eyeRest(), is.eyeRest());

        Matrix4f base = new Matrix4f().translation(r.nextFloat() * 9, 64f, r.nextFloat() * 9).rotateY(r.nextFloat() * 7).scale(1f);
        float dt = r.nextFloat() * 0.03f;
        assertEquals(new Vector3f(wasView.camera(wasBody, base, dt)), new Vector3f(isView.camera(isBody, base, dt)), where);
        wasView.compose(wasBody, base, view, projection);
        isView.compose(isBody, base, view, projection);
        FigureParity.samePose(wasView.palette(), isView.palette(), where + ", view");
        same(wasView.pull(), isView.pull(), where);
    }

    private static void same(Matrix4f expected, Matrix4f actual, String where) {
        float[] a = expected.get(new float[16]), b = actual.get(new float[16]);
        for (int i = 0; i < 16; i++) FigureParity.same(a[i], b[i], where + ", number " + i);
    }

    @Test
    void aMinuteOfPlayLooksAsItDid() {
        Count count = new Count();
        play(1, 1500, true, 1, count);
        play(2, 900, true, 0, count);
        play(3, 300, false, 1, count);
        assertTrue(count.skipped > 300 && count.steps > 10 && count.punches > 200 && count.gestures > 200 && count.views > 400,
            () -> count.poses + " poses, " + count.skipped + " skipped, " + count.steps + " steps, " + count.events + " events, " + count.punches + " punches, "
                + count.gestures + " gestures, " + count.views + " views");
    }

    @Test
    @Tag("data")
    void hoursOfPlayDoToo() {
        Count count = new Count();
        for (int seed = 10; seed < 210; seed++) play(seed, 2000, seed % 10 != 0, seed % 3 == 0 ? 0 : 1, count);
        System.out.println("[PlayerBodyParityTest] " + count.poses + " poses, " + count.skipped + " skipped, " + count.steps + " steps, " + count.events + " events, "
            + count.punches + " punches, " + count.gestures + " gestures, " + count.views + " views");
        assertTrue(count.events > 0 && count.steps > 1000);
    }

    @Test
    void theStateSentOfAPlayerMeansWhatItMeant() {
        Random r = new Random(4);
        FrozenPlayerPoseInputs was = new FrozenPlayerPoseInputs();
        PlayerPoseInputs is = new PlayerPoseInputs();
        float[] speeds = {0f, -0f, 1.5f, -2f, Float.NaN, Float.POSITIVE_INFINITY};
        for (int flags = 0; flags < 1 << 16; flags++) {
            float speed = speeds[r.nextInt(speeds.length)], yaw = r.nextFloat() * 400 - 200, pitch = r.nextFloat() * 180 - 90;
            boolean seated = r.nextBoolean();
            was.set((short) flags, speed, seated, yaw, pitch);
            is.set((short) flags, speed, seated, yaw, pitch);
            FigureParity.same(was.speed, is.speed, "speed");
            assertEquals(List.of(was.grounded, was.inWater, was.seated, was.flying, was.crouched, was.attacking, was.swingParity, was.action, was.headYaw, was.headPitch),
                List.of(is.grounded, is.inWater, is.seated, is.flying, is.crouched, is.attacking, is.swingParity, is.action, is.headYaw, is.headPitch), "flags " + flags);
        }
        for (double d : new double[]{0, 1023.9, 1024, 1024.1, 4096, 4097, 16384, 16385, 1e9, Double.NaN}) {
            assertEquals(FrozenPlayerBodyAnimator.intervalFor(d), PlayerBodyAnimator.intervalFor(d));
        }
    }

    @Test
    void theGesturesAreTheSame() {
        FrozenPlayerGesture[] were = FrozenPlayerGesture.values();
        PlayerGesture[] are = PlayerGesture.values();
        assertEquals(were.length, are.length);
        for (int i = 0; i < were.length; i++) {
            FrozenPlayerGesture a = were[i];
            PlayerGesture b = are[i];
            assertEquals(a.name(), b.name());
            assertEquals(java.util.Arrays.asList(a.bodyClip(), a.firstPersonClip(), a.releaseSeconds(), a.seconds(), a.hand().name(), a.gatherReach(), a.gatherFromSeconds(),
                a.loops(), a.cone(), a.landSeconds(), a.wire()), java.util.Arrays.asList(b.bodyClip(), b.firstPersonClip(), b.releaseSeconds(), b.seconds(), b.hand().name(),
                b.gatherReach(), b.gatherFromSeconds(), b.loops(), b.cone(), b.landSeconds(), b.wire()), a.name());
        }
        for (var cone : com.stonebreak.player.combat.magic.runes.RuneCone.values()) {
            assertEquals(FrozenPlayerGesture.holdOf(cone).name(), PlayerGesture.holdOf(cone).name());
        }
        assertEquals(FrozenPlayerGesture.holdOf(null).name(), PlayerGesture.holdOf(null).name());
        assertEquals(FrozenPlayerGesture.CLIMB_START_SECONDS, PlayerGesture.CLIMB_START_SECONDS);
        assertEquals(FrozenPlayerGesture.CLIMB_END_SECONDS, PlayerGesture.CLIMB_END_SECONDS);
    }
}
