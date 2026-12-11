package com.stonebreak.mobs.entities;

import com.stonebreak.player.PlayerConstants;
import com.stonebreak.world.TestWorld;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The Glint orb's life on the server: it shines its time and goes, a recast refreshes it, its caster leaving puts it
 * out, and someone else's shot through it shatters it (never its caster's own). Its brightness rises after the cast and
 * dims over the last seconds.
 */
class LightOrbTest {

    private final TestWorld world = new TestWorld(new WorldConfiguration(8, 4), 1L, true);
    private boolean casterHere = true;

    private LightOrb orb() {
        return new LightOrb(world, new Vector3d(0, 80, 0), (eye, look) -> {
            if (!casterHere) return false;
            eye.set(0, 80, 0);
            look.set(0, 0, -1);
            return true;
        });
    }

    private static void run(LightOrb orb, float seconds) {
        for (int i = 0; i < Math.round(seconds * 20); i++) orb.update(0.05f);
    }

    @Test
    void itShinesItsTimeThenGoes() {
        LightOrb orb = orb();
        run(orb, PlayerConstants.RUNE_LIGHT_ORB_SECONDS - 0.5f);
        assertTrue(orb.isAlive());
        run(orb, 1f);
        assertFalse(orb.isAlive());
    }

    @Test
    void aRecastRefreshesItsTime() {
        LightOrb orb = orb();
        run(orb, 25f);
        assertTrue(orb.refresh());
        assertEquals(PlayerConstants.RUNE_LIGHT_ORB_SECONDS, orb.getSecondsLeft(), 1e-6);
        assertEquals("Lit:1", orb.networkVisualState());
        run(orb, 25f);
        assertTrue(orb.isAlive(), "refreshed, it outlives its first 30 s");
    }

    @Test
    void itGoesOutWithItsCaster() {
        LightOrb orb = orb();
        run(orb, 1f);
        casterHere = false;
        orb.update(0.05f);
        assertFalse(orb.isAlive());
    }

    @Test
    void aShotShattersItButNotItsCastersOwn() {
        LightOrb orb = orb();
        orb.setOwnerPlayerId(7);
        run(orb, 2f);
        EntityManager em = mock(EntityManager.class);
        when(em.getEntitiesInRange(any(), anyDouble())).thenReturn(List.of(orb));
        Vector3d at = new Vector3d(orb.getPosition());
        Vector3d from = new Vector3d(at).add(-3, 0, 0), to = new Vector3d(at).add(3, 0, 0);

        assertFalse(LightOrb.shatterAlong(em, from, to, 0.1f, 7), "the caster's own shot passes through");
        assertFalse(LightOrb.shatterAlong(em, new Vector3d(at).add(-3, 2, 0), new Vector3d(at).add(3, 2, 0),
                0.1f, 3), "a miss");
        assertTrue(LightOrb.shatterAlong(em, from, to, 0.1f, 3));
        assertTrue(orb.isShattered());
        assertEquals("Shatter", orb.networkVisualState());
        assertFalse(orb.refresh(), "a shattered orb is not relit");
        run(orb, 0.5f);
        assertFalse(orb.isAlive(), "gone once its shadows have seen it burst");
    }

    @Test
    void itBrightensAfterTheCastAndFadesAtTheEnd() {
        assertEquals(0f, LightOrb.brightness(0f, 30f), 1e-6);
        assertTrue(LightOrb.brightness(0.5f, 29.5f) < LightOrb.brightness(1f, 29f));
        assertEquals(1f, LightOrb.brightness(PlayerConstants.RUNE_LIGHT_ORB_BRIGHTEN_SECONDS, 20f), 1e-6);
        assertEquals(1f, LightOrb.brightness(25f, PlayerConstants.RUNE_LIGHT_ORB_FADE_SECONDS), 1e-6);
        assertEquals(0.5f, LightOrb.brightness(27.5f, PlayerConstants.RUNE_LIGHT_ORB_FADE_SECONDS / 2), 1e-6);
        assertEquals(0f, LightOrb.brightness(30f, 0f), 1e-6);
    }
}
