package com.stonebreak.rendering.gameWorld;

import com.openmason.engine.rendering.debug.DebugDraw;
import com.openmason.engine.rendering.debug.DebugStyle;
import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.models.entities.EntityRenderer;
import com.stonebreak.ui.DebugOverlay;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * What the game shows in its world with the engine's debug shapes ({@link DebugDraw}): the outlines of revealed enemies,
 * part of the scene, and over the finished picture what F3 shows of the mobs.
 */
final class WorldDebugDraw implements AutoCloseable {

    private static final DebugStyle REVEALED = DebugStyle.of(0.85f, 0.30f, 0.95f, 1f).seenThrough();

    private final EntityRenderer entityRenderer;
    private DebugDraw shapes;

    WorldDebugDraw(EntityRenderer entityRenderer) {
        this.entityRenderer = entityRenderer;
    }

    /** What F3 shows: onto the screen after the post stack, whose exposure and tone curve would change its colours. */
    void drawOverlay(Player player, Matrix4f projection) {
        DebugOverlay overlay = Game.getDebugOverlay();
        if (overlay == null || !overlay.isVisible() || entityRenderer == null) return;
        overlay.drawShapes(shapes(), entityRenderer);
        flush(player, projection);
    }

    /**
     * A box, seen through the terrain, around every living entity carrying the REVEALED status (an Illusionist's decoy
     * hit, a Luminosity rune).
     */
    void drawRevealed(Player player, Matrix4f projection) {
        EntityManager entities = Game.getEntityManager();
        if (entities == null || entityRenderer == null) return;
        for (LivingEntity entity : entities.getLivingEntities()) {
            if (!entity.isAlive() || !entity.hasStatusEffect(StatusEffectType.REVEALED)) continue;
            Vector3d at = entity.getPosition();
            EntityType type = entity.getType();
            double halfWidth = type.getWidth() * 0.5, halfLength = type.getLength() * 0.5;
            shapes().box(at.x - halfWidth, at.y - type.getLegHeight(), at.z - halfLength,
                    at.x + halfWidth, at.y + type.getHeight(), at.z + halfLength, REVEALED);
        }
        if (shapes != null) flush(player, projection);
    }

    private DebugDraw shapes() {
        if (shapes == null) shapes = new DebugDraw();
        return shapes;
    }

    private void flush(Player player, Matrix4f projection) {
        entityRenderer.drawDebug(shapes, player.getViewMatrix(), projection);
        shapes.advance(0f); // all of it is added anew each frame
    }

    @Override
    public void close() {
        if (shapes != null) shapes.close();
        shapes = null;
    }
}
