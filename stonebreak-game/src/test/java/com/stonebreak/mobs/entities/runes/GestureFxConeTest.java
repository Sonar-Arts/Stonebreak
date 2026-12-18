package com.stonebreak.mobs.entities.runes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stonebreak.player.animation.PlayerGesture;
import org.junit.jupiter.api.Test;

/** Which gestures throw which cone, and when: the flame and the spray start at their wind-up's release. */
class GestureFxConeTest {

    @Test
    void eachChannelledGestureDrawsItsOwnCone() {
        assertEquals(GestureFx.EMBER_JET, GestureFx.coneFx(PlayerGesture.CAST_EMBER));
        assertEquals(GestureFx.EMBER_JET, GestureFx.coneFx(PlayerGesture.CAST_EMBER_HOLD));
        assertEquals(GestureFx.SPLASH_SPRAY, GestureFx.coneFx(PlayerGesture.CAST_SPLASH));
        assertEquals(GestureFx.SPLASH_SPRAY, GestureFx.coneFx(PlayerGesture.CAST_SPLASH_HOLD));
        assertEquals("stonebreak:rune_wind_trail", GestureFx.coneFx(PlayerGesture.STREAM_WIND_HOLD));
        for (com.stonebreak.player.combat.magic.runes.RuneCone cone
                : com.stonebreak.player.combat.magic.runes.RuneCone.values()) {
            assertEquals(cone, PlayerGesture.holdOf(cone).cone(), "a stream of it has an arm to come from");
        }
        assertNull(GestureFx.coneFx(PlayerGesture.CAST_GUST));
        assertNull(GestureFx.coneFx(PlayerGesture.NONE));
    }

    @Test
    void theSprayStartsAtTheReleaseAndRunsThroughTheHold() {
        float release = PlayerGesture.CAST_SPLASH.releaseSeconds();
        assertFalse(GestureFx.coneRunning(PlayerGesture.CAST_SPLASH, release - 0.01f), "still the clench");
        assertTrue(GestureFx.coneRunning(PlayerGesture.CAST_SPLASH, release));
        assertTrue(GestureFx.coneRunning(PlayerGesture.CAST_SPLASH_HOLD, 0f));
        assertFalse(GestureFx.coneRunning(PlayerGesture.CAST_ROT, 5f));
    }

    @Test
    void theSplashRuneDropsFromAboveIntoThePalm() {
        PlayerGesture splash = PlayerGesture.CAST_SPLASH;
        assertEquals(GestureFx.SPLASH_GATHER, GestureFx.gatherFx(splash));
        assertNull(GestureFx.gatherFx(PlayerGesture.CAST_SPLASH_HOLD));
        assertEquals(GestureFx.DROP_HEIGHT, GestureFx.dropHeight(splash, splash.gatherFromSeconds()), 1e-9,
                "it appears high above the palm");
        double mid = GestureFx.dropHeight(splash, (splash.gatherFromSeconds() + splash.landSeconds()) / 2f);
        assertTrue(mid > 0 && mid < GestureFx.DROP_HEIGHT / 2, "falling, slowing as it nears the hand");
        assertEquals(0.0, GestureFx.dropHeight(splash, splash.landSeconds()), 1e-9, "landed in the palm");
        assertEquals(0.0, GestureFx.dropHeight(splash, splash.releaseSeconds()), 1e-9, "and stays in the fist");
        for (PlayerGesture g : PlayerGesture.values()) {
            if (g != splash) assertEquals(0.0, GestureFx.dropHeight(g, 0f), 1e-9, g.name() + " gathers in the hand");
        }
    }
}
