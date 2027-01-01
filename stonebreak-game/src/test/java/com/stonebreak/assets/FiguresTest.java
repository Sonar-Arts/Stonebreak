package com.stonebreak.assets;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.rig.JointPalette;
import com.stonebreak.mobs.sbe.ClipBodyAnimator;
import com.stonebreak.mobs.sbe.Clothing;
import com.stonebreak.mobs.sbe.FigureParity;
import com.stonebreak.mobs.sbe.GameSbeAssets;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A model of the game has one owner, libstonebreak, and one view for what draws it: the same as the engine's own loader makes of the file, and there as
 * long as anybody uses it.
 */
class FiguresTest {

    private static final String HAT = Clothing.PIRATE_HAT, COW = "/sbe/Mobs/SB_Cow.sbe", PICKAXE = "/sbo/items/SB_Wooden_Pickaxe.sbo";

    private static byte[] shipped(String path) throws IOException {
        try (InputStream in = FiguresTest.class.getResourceAsStream(path)) {
            return in.readAllBytes();
        }
    }

    private static String text(EntityAsset asset) {
        StringBuilder out = new StringBuilder();
        ModelText.describe(out, asset.objectId(), asset);
        return out.toString();
    }

    @Test
    void whatIsDrawnIsWhatTheEngineMakesOfTheFile() throws IOException {
        for (String path : new String[]{HAT, COW, PICKAXE}) {
            EntityAsset asset = GameSbeAssets.load(path);
            assertEquals(text(FigureParity.byJava(path)), text(asset), path);
            assertSame(asset, GameSbeAssets.load(path));
            assertTrue(Figures.of(asset).address() != 0);
        }
        EntityAsset cow = GameSbeAssets.load(COW), was = FigureParity.byJava(COW);
        assertEquals(was.sounds(), cow.sounds());
        assertEquals(was.fx(), cow.fx());
        assertEquals(was.clips().keySet(), cow.clips().keySet());
        assertTrue(cow.sounds() == null || cow.sounds().sounds().stream().filter(s -> s.isEmbedded()).allMatch(s -> cow.soundBytesFor(s.filename()) != null));
    }

    /** Waits until so many models are lent out and nobody has {@code asset}. */
    private static boolean gone(WeakReference<EntityAsset> asset, int lent) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (asset.refersTo(null) && Figures.lent() == lent) return true;
            System.gc();
            Thread.sleep(10);
        }
        return false;
    }

    @Test
    void aModelGoesWhenNobodyUsesIt() throws Exception {
        int before = Figures.lent();
        WeakReference<EntityAsset> cow = new WeakReference<>(Figures.read("cow.sbe", shipped(COW)));
        ClipBodyAnimator body = new ClipBodyAnimator(cow.get(), null, 0.1f);
        // Its body goes on without the asset: libstonebreak holds what it is posed by.
        assertTrue(gone(cow, before + 3), "the three looks stay for the body, and nothing else");
        for (int i = 0; i < 10; i++) body.update(0.05f, "Walking", i * 0.05f);
        JointPalette pose = body.palette();
        for (int j = 0; j < pose.count(); j++) assertTrue(Float.isFinite(pose.worldMatrix(j, new org.joml.Matrix4f()).m30()));
        body.close();
        assertTrue(gone(cow, before), "and go with it");
    }
}
