package com.stonebreak.mobs.sbe;

import com.openmason.engine.entity.model.EntityAsset;
import com.stonebreak.assets.GameAssets;
import com.stonebreak.frozen.FrozenClipBodyAnimator;
import com.stonebreak.frozen.FrozenMobAnimationSet;
import com.stonebreak.frozen.FrozenMobBodyAnimator;
import com.stonebreak.frozen.FrozenMobStateMapping;
import com.stonebreak.frozen.FrozenModelBounds;
import com.stonebreak.frozen.FrozenPlayerBodyOrientation;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ModelBounds;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.player.PlayerBodyOrientation;
import com.stonebreak.player.PlayerCharacter;
import org.joml.Vector3f;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Creatures' bodies in libstonebreak against the Java they replaced: poses to the last bit, and which clip shows what. */
class MobBodyParityTest {

    private static final String GOBLIN = "/sbe/Mobs/SB_Goblin.sbe", VULTURE = "/sbe/Mobs/SB_Dire_Vulture.sbe";

    private static FrozenMobAnimationSet was() {
        return new FrozenMobAnimationSet(EntityType.GOBLIN, FigureParity.byJava(GOBLIN));
    }

    private static MobAnimationSet is() {
        return new MobAnimationSet(EntityType.GOBLIN, GameSbeAssets.load(GOBLIN));
    }

    @Test
    void aGoblinMovesAsItDid() {
        FrozenMobAnimationSet was = was();
        MobAnimationSet is = is();
        for (float[] pair : new float[][]{{was.walkPoint(), is.walkPoint()}, {was.runPoint(), is.runPoint()}, {was.walkNatural(), is.walkNatural()},
            {was.runNatural(), is.runNatural()}}) {
            FigureParity.same(pair[0], pair[1], "its gaits");
        }
        assertTrue(is.walkNatural() > 0 && is.runNatural() > is.walkNatural());
        assertEquals(was.montageStates(), is.montageStates());
        assertTrue(goblin(was, is, 1, 2500) > 20, "attacks");
    }

    @Test
    @Tag("data")
    void hoursOfAGoblinToo() {
        FrozenMobAnimationSet was = was();
        MobAnimationSet is = is();
        int attacks = 0;
        for (int seed = 10; seed < 90; seed++) attacks += goblin(was, is, seed, 4000);
        System.out.println("[MobBodyParityTest] 320000 goblin poses, " + attacks + " attacks");
    }

    private static int goblin(FrozenMobAnimationSet wasSet, MobAnimationSet isSet, long seed, int frames) {
        Random r = new Random(seed);
        int attacks = 0;
        try (FrozenMobBodyAnimator was = new FrozenMobBodyAnimator(wasSet); MobBodyAnimator is = new MobBodyAnimator(isSet)) {
            float speed = 0, move = 1.4f, scale = 0.75f;
            MobBehaviorState state = MobBehaviorState.IDLE;
            boolean wet = false;
            for (int frame = 0; frame < frames; frame++) {
                if (r.nextInt(40) == 0) speed = r.nextInt(5) == 0 ? 0 : r.nextInt(50) == 0 ? Float.NaN : r.nextFloat() * 8f;
                if (r.nextInt(200) == 0) move = r.nextInt(5) == 0 ? 0 : r.nextFloat() * 3f;
                if (r.nextInt(400) == 0) scale = r.nextInt(8) == 0 ? 0 : 0.4f + r.nextFloat();
                if (r.nextInt(25) == 0) {
                    MobBehaviorState[] all = r.nextInt(3) == 0 ? isSet.montageStates().toArray(new MobBehaviorState[0]) : MobBehaviorState.values();
                    state = r.nextInt(10) == 0 ? null : all[r.nextInt(all.length)];
                    attacks += isSet.montageStates().contains(state) ? 1 : 0;
                }
                if (r.nextInt(100) == 0) wet = !wet;
                float dt = r.nextInt(100) == 0 ? r.nextFloat() - 0.5f : r.nextInt(300) == 0 ? Float.NaN : 1f / 60f;
                was.update(dt, speed, move, scale, state, wet);
                is.update(dt, speed, move, scale, state, wet);
                FigureParity.samePose(was.palette(), is.palette(), "seed " + seed + ", frame " + frame + ", " + state);
                FigureParity.same(was.lastSpeedParam(), is.lastSpeedParam(), "speed");
                FigureParity.same(was.lastGaitRate(), is.lastGaitRate(), "gait rate");
            }
        }
        return attacks;
    }

    @Test
    void aVulturesClipsRunIntoEachOtherAsTheyDid() {
        assertTrue(clips(VULTURE, EntityAsset.DEFAULT_VARIANT, 1, 1200) > 30);
    }

    @Test
    @Tag("data")
    void soDoTheClipsOfEveryCreature() throws IOException {
        int files = 0, changes = 0;
        for (String folder : new String[]{"/sbe/Mobs", "/sbe/Vehicles"}) {
            for (String path : GameAssets.list(folder, ".sbe")) {
                files++;
                for (String look : FigureParity.byJava(path).variants().keySet()) changes += clips(path, look, files, 900);
            }
        }
        System.out.println("[MobBodyParityTest] " + files + " files, " + changes + " changes of clip");
        assertTrue(files >= 13);
    }

    /** Returns how often the clip changed. */
    private static int clips(String path, String look, long seed, int frames) {
        EntityAsset javas = FigureParity.byJava(path);
        List<String> states = new ArrayList<>(new java.util.TreeSet<>(javas.clips().keySet()));
        states.add("no such clip");
        states.add(null);
        Random r = new Random(seed);
        int changes = 0;
        float time = 0;
        String state = states.getFirst();
        try (FrozenClipBodyAnimator was = new FrozenClipBodyAnimator(javas, look, 0.35f); ClipBodyAnimator is = new ClipBodyAnimator(GameSbeAssets.load(path), look, 0.35f)) {
            for (int frame = 0; frame < frames; frame++) {
                if (r.nextInt(20) == 0) {
                    state = states.get(r.nextInt(states.size()));
                    time = 0;
                    changes++;
                }
                float dt = r.nextInt(50) == 0 ? -0.1f : r.nextFloat() * 0.05f;
                time += dt;
                was.update(dt, state, time);
                is.update(dt, state, time);
                FigureParity.samePose(was.palette(), is.palette(), path + " " + look + ", frame " + frame + ", " + state);
            }
        }
        return changes;
    }

    @Test
    void whatTheyDoIsShownByTheSameClip() {
        List<String> names = new ArrayList<>(List.of("nothing", "", "IDLE", "walking"));
        for (EntityType type : EntityType.values()) {
            for (MobBehaviorState state : MobBehaviorState.values()) {
                String clip = FrozenMobStateMapping.sbeState(type, state);
                assertEquals(clip, MobStateMapping.sbeState(type, state), type + " " + state);
                names.add(clip);
            }
        }
        for (EntityType type : EntityType.values()) {
            for (String clip : names) assertEquals(FrozenMobStateMapping.behaviorState(type, clip), MobStateMapping.behaviorState(type, clip), type + " " + clip);
            assertEquals(FrozenMobStateMapping.behaviorState(type, null), MobStateMapping.behaviorState(type, null));
        }
    }

    @Test
    void bodiesTurnAsTheyDid() {
        Random r = new Random(7);
        FrozenPlayerBodyOrientation was = new FrozenPlayerBodyOrientation();
        PlayerBodyOrientation is = new PlayerBodyOrientation();
        int walking = 0;
        for (int i = 0; i < 200_000; i++) {
            Vector3f v = switch (r.nextInt(6)) {
                case 0 -> new Vector3f();
                case 1 -> new Vector3f(r.nextInt(3) - 1, 0, r.nextInt(3) - 1).mul(4);
                case 2 -> new Vector3f(r.nextFloat() * 1e-3f, 3, -0f);
                default -> new Vector3f(r.nextFloat() * 12 - 6, r.nextFloat(), r.nextFloat() * 12 - 6);
            };
            walking += v.x * v.x + v.z * v.z > 0.25f ? 1 : 0;
            float look = r.nextFloat() * 1500 - 750, dt = r.nextFloat() * 0.3f;
            if (r.nextInt(500) == 0) {
                was.seat(look);
                is.seat(look);
            }
            was.update(dt, v, look);
            is.update(dt, v, look);
            FigureParity.same(was.getBodyYaw(), is.getBodyYaw(), "yaw " + i);
            FigureParity.same(was.getHeadYaw(look), is.getHeadYaw(look), "head " + i);
        }
        assertTrue(walking > 50_000);
    }

    /** What a hit box is made of, and what the eyes, reach and name tags go by; over every look of every creature and vehicle. */
    @Test
    void theyAreAsBigAsTheyWere() {
        SbeEntityRegistry.scanAndLoad();
        int looks = 0;
        for (EntityAsset asset : GameAssets.entities().values()) {
            for (String look : asset.variants().keySet()) {
                looks++;
                assertEquals(FrozenModelBounds.of(asset.geometryFor(look)).toString(), "Frozen" + ModelBounds.of(asset.objectId(), look), asset.objectId());
                assertEquals(FrozenModelBounds.of(asset.objectId(), look.toUpperCase()).toString(), "Frozen" + ModelBounds.of(asset.objectId(), look.toUpperCase()));
            }
            assertEquals(ModelBounds.of(asset.objectId(), "Default"), ModelBounds.of(asset.objectId(), "no such look"));
        }
        assertTrue(looks > 15, looks + " looks");
        assertEquals(null, ModelBounds.of("stonebreak:nobody", "Default"));
        assertEquals(null, ModelBounds.of((String) null, "Default"));

        var was = com.stonebreak.frozen.FrozenPlayerCharacter.get();
        PlayerCharacter is = PlayerCharacter.get();
        FigureParity.same(was.eyeHeight(), is.eyeHeight(), "eyes");
        FigureParity.same(was.height(), is.height(), "height");
        FigureParity.same(was.hipHeight(), is.hipHeight(), "hips");
        FigureParity.same(was.width(), is.width(), "width");
    }
}
