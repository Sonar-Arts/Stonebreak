package com.stonebreak.rendering.models.entities;

import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.torch.TorchBlock;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.player.Player;
import com.stonebreak.world.World;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * NEVER EDIT. Which casters the game drew into one face of a torch before the engine culled them (Stonebreak #474), as of
 * c6d90236e^: {@code EntityShadowCasterRenderer.render} and {@code AnimatedBlockRenderer.renderShadowCasters}, with the
 * draws replaced by a note of what was drawn. Blocks are named by their {@link BlockPos}.
 */
public final class FrozenTorchCasterCulling {
    private static final float MODEL_RADIUS = 2f;

    private FrozenTorchCasterCulling() {}

    /** @param withinReach false leaves out the distance tests, to tell what the frustum alone refused */
    public static Set<Object> face(Collection<Entity> entities, World world, Player player, Entity excluded,
                                   Map<BlockPos, BlockType> blocks, Matrix4f lightView, Matrix4f lightProj,
                                   Vector3dc light, float radius, boolean withinReach) {
        Set<Object> drawn = Collections.newSetFromMap(new IdentityHashMap<>());
        FrustumIntersection frustum = new FrustumIntersection();
        frustum.set(lightProj.mul(lightView, new Matrix4f()));
        entities(entities, world, player, excluded, frustum, light, radius, withinReach, drawn);
        blocks(blocks, frustum, light, radius, withinReach, drawn);
        return drawn;
    }

    private static void entities(Collection<Entity> entities, World world, Player player, Entity excluded,
                                 FrustumIntersection lightFrustum, Vector3dc cascadeCenterWorld, float cascadeRadius,
                                 boolean withinReach, Set<Object> drawn) {
        float cullRadius = cascadeRadius + 8.0f;
        float cullRadiusSq = cullRadius * cullRadius;
        Vector3f cascadeCenter = RenderOrigin.toRender(cascadeCenterWorld, new Vector3f());
        for (Entity entity : entities) {
            // prepare()
            if (!entity.isAlive() || !EntityRenderer.isInRenderableChunk(entity, world)) continue;
            if (!SbeMobRenderer.handles(entity) && entity.getType() != EntityType.REMOTE_PLAYER
                    && entity.getType() != EntityType.ILLUSION_DECOY
                    && entity.getType() != EntityType.DINGHY) continue;
            float height = entity.getHeight();
            float bound = Math.max(height, Math.max(entity.getWidth(), entity.getLength())) + 1f;
            Vector3f pos = RenderOrigin.toRender(entity.getPosition(), new Vector3f());
            // render()
            if (entity == excluded) continue;
            float dx = pos.x - cascadeCenter.x;
            float dz = pos.z - cascadeCenter.z;
            if (withinReach && dx * dx + dz * dz > cullRadiusSq) continue;
            if (!lightFrustum.testSphere(pos.x, pos.y + height * .5f, pos.z, bound)) continue;
            if (SbeMobRenderer.handles(entity) && SbeMobRenderer.castsNoShadow((LivingEntity) entity)) continue;
            drawn.add(entity);
        }
        Vector3f playerRender = player != null ? RenderOrigin.toRender(player.getPosition(), new Vector3f()) : null;
        if (player != null && lightFrustum.testSphere(playerRender.x,
                playerRender.y + 1f, playerRender.z, 2f)) {
            drawn.add(player);
        }
    }

    private static void blocks(Map<BlockPos, BlockType> placed, FrustumIntersection frustum, Vector3dc cameraPos,
                               float radius, boolean withinReach, Set<Object> drawn) {
        float reach = radius + MODEL_RADIUS;
        float distanceSquared = reach * reach;
        placed.forEach((pos, type) -> {
            float dx = pos.x() + 0.5f - (float) cameraPos.x();
            float dy = pos.y() + 0.5f - (float) cameraPos.y();
            float dz = pos.z() + 0.5f - (float) cameraPos.z();
            if (withinReach && dx * dx + dy * dy + dz * dz > distanceSquared) return;
            if (!frustum.testSphere(
                    RenderOrigin.relativeX((long) pos.x()) + .5f,
                    RenderOrigin.relativeY((long) pos.y()) + 1f,
                    RenderOrigin.relativeZ((long) pos.z()) + .5f, MODEL_RADIUS)) return;
            if (TorchBlock.isTorch(type)) return;
            if (type == BlockType.CAMPFIRE && holdsPoint(pos, cameraPos)) return;
            drawn.add(pos);
        });
    }

    private static boolean holdsPoint(BlockPos pos, Vector3dc point) {
        return (long) Math.floor(point.x()) == pos.x()
                && (long) Math.floor(point.y()) == pos.y()
                && (long) Math.floor(point.z()) == pos.z();
    }
}
