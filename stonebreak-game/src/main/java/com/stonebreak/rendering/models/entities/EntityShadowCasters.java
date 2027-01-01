package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.voxel.terrain.ShadowPass;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.gameWorld.shadow.ShadowCasters;
import com.stonebreak.world.World;
import org.joml.Vector3d;

/**
 * Which entities cast shadows and in what pose: SBE mobs, remote players, decoys, dinghies and the local player, each as
 * its own pass draws it. Drops, projectiles and effect volumes don't cast. The engine culls and draws them
 * ({@link ShadowCasters}).
 */
final class EntityShadowCasters {
    /** No limit: under a low sun a body's shadow falls far from it, and every cascade has to agree on it. */
    private static final float ANY_DISTANCE = -1f;
    /** How far past its box a hull reaches (bow, oars). */
    private static final float HULL_ROOM = 1f;
    /** The local player's sphere: around the middle of the body, with room for the arms. */
    private static final float PLAYER_MIDDLE = 1f, PLAYER_RADIUS = 2f;

    private final SbeEntityRenderer sbeEntityRenderer;
    private final SbeMobRenderer mobRenderer;
    /** The worn garments' shadows (the body's palette, as the figure draws them). */
    private final GarmentRenderer garmentRenderer;

    EntityShadowCasters(SbeEntityRenderer sbeEntityRenderer, SbeMobRenderer mobRenderer) {
        this.sbeEntityRenderer = sbeEntityRenderer;
        this.mobRenderer = mobRenderer;
        this.garmentRenderer = new GarmentRenderer(sbeEntityRenderer);
    }

    /** Forgets how garments map onto bodies (models were replaced). */
    void modelsReloaded() {
        garmentRenderer.modelsReloaded();
    }

    void addTo(ShadowCasters casters, World world, Player player) {
        var manager = com.stonebreak.core.Game.getEntityManager();
        if (manager != null) {
            for (Entity entity : manager.getAllEntities()) {
                if (!entity.isAlive() || !EntityRenderer.isInRenderableChunk(entity, world)) continue;
                ShadowCasters.Poser poser = poserOf(entity);
                if (poser == null) continue;
                Vector3d p = entity.getPosition();
                float height = entity.getHeight();
                float limbs = entity instanceof LivingEntity mob ? mob.limbReach() : HULL_ROOM;
                float radius = Math.max(height, Math.max(entity.getWidth(), entity.getLength())) + limbs;
                casters.add(entity, p.x, p.y + height * .5f, p.z, radius, ANY_DISTANCE, ShadowPass.SUN | ShadowPass.POINT, poser);
            }
        }
        // The local player always casts - including first person, where the body model isn't drawn to screen but
        // its shadow still should be. Its graph palette = the drawn pose (head look, attack layer included).
        if (player != null) {
            Vector3d p = player.getPosition();
            casters.add(player, p.x, p.y + PLAYER_MIDDLE, p.z, PLAYER_RADIUS, ANY_DISTANCE, ShadowPass.SUN | ShadowPass.POINT,
                    (pass, caster) -> cast(pass, caster, PosedPlayerBody.of(player)));
        }
    }

    /** How {@code entity} is posed for its shadow, or null when it casts none. */
    private ShadowCasters.Poser poserOf(Entity entity) {
        if (SbeMobRenderer.handles(entity)) {
            LivingEntity mob = (LivingEntity) entity;
            return SbeMobRenderer.castsNoShadow(mob) ? null : (pass, caster) -> mobRenderer.cast(pass, caster, mob);
        }
        EntityType type = entity.getType();
        if (type == EntityType.REMOTE_PLAYER || type == EntityType.ILLUSION_DECOY) {
            // The body's own graph palette: the shadow is the drawn pose (#457).
            return entity instanceof RemotePlayer rp ? (pass, caster) -> cast(pass, caster, PosedPlayerBody.of(rp)) : null;
        }
        if (type == EntityType.DINGHY) {
            return (pass, caster) -> {
                EntityAsset asset = SbeEntityRegistry.get(type.getSbeObjectId());
                sbeEntityRenderer.cast(pass, caster, asset, EntityAsset.DEFAULT_VARIANT,
                        com.stonebreak.mobs.sbe.AnimState.single(null, 0f),
                        SbePoseSolver.baseMatrix(entity.getPosition(), entity.getYaw(), entity.getScale()));
            };
        }
        return null;
    }

    /** A player-shaped body and what it wears: the palette and base its figure draws. */
    private void cast(ShadowPass pass, int caster, PosedPlayerBody body) {
        if (body == null) return;
        sbeEntityRenderer.castPosed(pass, caster, body.asset(), EntityAsset.DEFAULT_VARIANT, body.palette(), body.base(),
                body.appearance());
        garmentRenderer.cast(pass, caster, body);
    }
}
