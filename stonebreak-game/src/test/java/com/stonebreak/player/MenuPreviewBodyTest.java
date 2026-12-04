package com.stonebreak.player;

import com.openmason.engine.cenda.CendaKernels;
import com.openmason.engine.rig.JointPalette;
import com.stonebreak.core.Game;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.player.animation.PlayerBodyAnimator;
import com.stonebreak.player.animation.PlayerPoseInputs;
import com.stonebreak.world.World;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * The main menu's preview of the last-played world draws the player's body while nothing simulates it (MAIN_MENU
 * never runs {@code Player.update}): {@link Player#animateStandingBody} poses the body graph instead, a standing
 * idle body facing and looking where the player looked, never where the orbiting shot looks.
 */
class MenuPreviewBodyTest {

    private static final float DT = 1f / 60f;
    private static final int FRAMES = 90;

    @BeforeAll
    static void needsCenda() {
        assumeTrue(CendaKernels.isAvailable(), "Cenda native kernels unavailable");
    }

    @Test
    void thePreviewBodyIsPosedStandingAndLooksWhereThePlayerLooked() {
        World world = mock(World.class);
        when(world.getSpawnPosition()).thenAnswer(i -> new Vector3f(0f, 80f, 0f));
        try (MockedStatic<Game> globals = mockStatic(Game.class)) {
            globals.when(Game::getInstance).thenReturn(mock(Game.class));
            globals.when(Game::getWorld).thenReturn(world);
            Player player = new Player(world);
            assertNull(player.getBodyAnimator(), "no body before anything poses it");

            Camera camera = player.getCamera();
            camera.setYaw(30f);
            camera.setPitch(-20f);
            // The preview's orbiting shot owns the view, looking at the player from far away.
            camera.setCinematicView(new Vector3d(40, 110, -25), new Vector3d(0, 81.1, 0), 0f);

            PlayerBodyAnimator expected = PlayerBodyAnimator.player();
            PlayerPoseInputs inputs = new PlayerPoseInputs();
            for (int i = 0; i < FRAMES; i++) {
                player.animateStandingBody(DT);
                inputs.set((short) PlayerStateFlags.ON_GROUND, 0f, false, 0f, -20f).held(0, 0f);
                inputs.firstPerson = 1f;
                expected.update(DT, inputs, PlayerBodyAnimator.Events.NONE);
            }

            PlayerBodyAnimator body = player.getBodyAnimator();
            assertNotNull(body);
            assertTrue(body.posed(), "the preview has a body to draw");
            Vector3f look = camera.getLookFront();
            assertEquals(com.openmason.engine.model.ModelFacing.yawToward(look.x, look.z), player.getBodyYaw(), 1e-4f,
                    "the body faces the player's own look, not the shot's");
            JointPalette got = body.palette();
            JointPalette want = expected.palette();
            assertEquals(want.count(), got.count());
            Matrix4f a = new Matrix4f();
            Matrix4f b = new Matrix4f();
            for (int j = 0; j < want.count(); j++) {
                assertEquals(want.skinMatrix(j, a), got.skinMatrix(j, b), "joint " + j);
            }
            expected.close();
        }
    }
}
