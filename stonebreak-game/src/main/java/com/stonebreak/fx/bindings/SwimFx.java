package com.stonebreak.fx.bindings;

import com.stonebreak.blocks.waterSystem.WaterSubmersion;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * One swimmer's water FX (Stonebreak#441): a splash as it breaks the surface and ripples trailing it while it moves
 * along the surface. Both come from the swimmer's SBE ({@value EntityFx#EVENT_SPLASH} / {@value EntityFx#EVENT_RIPPLE}
 * bindings); this class only decides <em>when</em> and <em>where</em>. The local player and every remote player
 * own one, so a remote swimmer ripples the same way from its replicated water flags.
 *
 * <p>Not thread-safe; one owner thread (the game thread). The FX themselves are handed to the main thread.
 */
public final class SwimFx {

    private float rippleTimer;

    /**
     * The swimmer (SBE asset id, body height) broke the surface with its feet at {@code feet} (world position), falling
     * at {@code impactSpeed} blocks/s: a splash, and a first ripple ring where it went in.
     */
    public void enteredWater(String assetId, float bodyHeight, World world, Vector3dc feet, float impactSpeed) {
        EntityFx.splash(assetId, feet.x(), feet.y(), feet.z(), impactSpeed);
        ripple(assetId, bodyHeight, world, feet.x(), feet.y(), feet.z());
        rippleTimer = 0f;
    }

    /**
     * Advances the ripple cadence: while the body touches water with its eyes above it and moves faster than
     * {@link PlayerConstants#WATER_RIPPLE_SPEED_THRESHOLD}, a ring every
     * {@link PlayerConstants#WATER_RIPPLE_SPAWN_INTERVAL} seconds. Ripples are a surface effect: none while submerged.
     *
     * @param horizontalSpeed blocks/s across the surface
     */
    public void update(float dt, String assetId, float bodyHeight, World world, Vector3dc feet,
                       boolean touchingWater, boolean eyesSubmerged, float horizontalSpeed) {
        if (!touchingWater || eyesSubmerged) {
            rippleTimer = 0f;
            return;
        }
        rippleTimer += dt;
        if (horizontalSpeed > PlayerConstants.WATER_RIPPLE_SPEED_THRESHOLD
                && rippleTimer >= PlayerConstants.WATER_RIPPLE_SPAWN_INTERVAL) {
            ripple(assetId, bodyHeight, world, feet.x(), feet.y(), feet.z());
            rippleTimer = 0f;
        }
    }

    private static void ripple(String assetId, float bodyHeight, World world, double x, double feetY, double z) {
        EntityFx.ripple(assetId, x, surfaceY(world, bodyHeight, x, feetY, z), z);
    }

    static double surfaceY(World world, float height, double x, double feetY, double z) {
        float submerged = WaterSubmersion.fractionAt(world, x, feetY, z, height);
        return submerged > 0f && submerged < 1f ? feetY + submerged * height : feetY;
    }
}
