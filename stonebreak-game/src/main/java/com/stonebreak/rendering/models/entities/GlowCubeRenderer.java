package com.stonebreak.rendering.models.entities;

import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

/**
 * Emissive, additively blended cube visuals for effect entities: rune bolt cores, rune
 * zone slabs when particles are off (both tinted by their element; their FX are RuneSpellFx) and caltrop clusters (the fire bolt is a fireball, see
 * {@link FireBoltRenderer}). Each type has its own colour and outer-glow scale.
 */
final class GlowCubeRenderer {
    /** Opacity of a zone's slab (it matters under additive blending). */
    private static final float ZONE_ALPHA = 110 / 255f;
    /** The Rogue's caltrops: cool metallic steel, a little of it glowing so clusters read in low light. */
    private static final float[] CALTROP = {150 / 255f, 160 / 255f, 175 / 255f, 200 / 255f};

    private final SbeEntityRenderer sbeEntityRenderer;

    GlowCubeRenderer(SbeEntityRenderer sbeEntityRenderer) {
        this.sbeEntityRenderer = sbeEntityRenderer;
    }

    private static float[] colorOf(com.stonebreak.player.combat.magic.runes.RuneType element, float alpha) {
        int c = element.color();
        return new float[] {(c >> 16 & 0xFF) / 255f, (c >> 8 & 0xFF) / 255f, (c & 0xFF) / 255f, alpha};
    }

    /**
     * Elements whose rune bolt is drawn by its trail FX alone while particles are on: the gust is its trail's whirl,
     * rot is a knot of murk (a blight stains, it doesn't glow; the additive cube read as a yellow square flashing
     * over the caster's view as it left the hand), and a spark is a crackling ball of arcs (a cube in it read as an orb).
     */
    static boolean trailIsTheBolt(com.stonebreak.player.combat.magic.runes.RuneType element) {
        return element == com.stonebreak.player.combat.magic.runes.RuneType.WIND
                || element == com.stonebreak.player.combat.magic.runes.RuneType.BLIGHT
                || element == com.stonebreak.player.combat.magic.runes.RuneType.ELECTRICITY;
    }

    /** Whether this renderer draws the given entity type. */
    static boolean handles(EntityType type) {
        return type == EntityType.RUNE_BOLT
                || type == EntityType.RUNE_ZONE
                || type == EntityType.CALTROP_CLUSTER;
    }

    /** Dispatches an entity accepted by {@link #handles} to its glow-cube variant. */
    void render(Entity entity, Matrix4f viewMatrix, Matrix4f projectionMatrix, org.joml.Vector3dc cameraPos) {
        EntityType entityType = entity.getType();
        if (entity instanceof com.stonebreak.mobs.entities.RuneBolt bolt) {
            if (bolt.isImpacted()) {
                return; // landed: only its burst is left to see
            }
            if (trailIsTheBolt(bolt.getElement()) && com.stonebreak.fx.Fx.runtime() != null) {
                return; // its trail FX is the bolt: a glowing cube in it reads as a block (or a flash), not the spell
            }
            renderGlowCube(entity, colorOf(bolt.getElement(), 1f), 1.8f,
                    viewMatrix, projectionMatrix, cameraPos);
        } else if (entity instanceof com.stonebreak.mobs.entities.RuneZone zone) {
            if (com.stonebreak.fx.Fx.runtime() != null) {
                return; // the zone's rune circle FX shows its footprint; the slab is the particles-off fallback
            }
            renderGlowCube(entity, colorOf(zone.getElement(), ZONE_ALPHA), 1.0f,
                    viewMatrix, projectionMatrix, cameraPos);
        } else if (entityType == EntityType.CALTROP_CLUSTER) {
            renderGlowCube(entity, CALTROP, 1.4f, viewMatrix, projectionMatrix, cameraPos);
        }
    }

    /**
     * Draws an entity as an additively blended emissive cube (null spikes, leyline zone
     * slabs, caltrops), with an optional larger outer glow layer.
     *
     * @param glowScale scale multiplier for the outer glow pass; {@code <= 1} skips it
     */
    private void renderGlowCube(Entity entity, float[] color, float glowScale,
                                Matrix4f viewMatrix, Matrix4f projectionMatrix, org.joml.Vector3dc cameraPos) {
        // Additive blending gives a glow/emissive look
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
        GL11.glDepthMask(false);
        cube(entity, 1f, color, viewMatrix, projectionMatrix, cameraPos);
        if (glowScale > 1f) cube(entity, glowScale, color, viewMatrix, projectionMatrix, cameraPos);
        GL11.glDepthMask(true);
        GL11.glDisable(GL11.GL_BLEND);
    }

    private void cube(Entity entity, float grown, float[] color, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                      org.joml.Vector3dc cameraPos) {
        Matrix4f base = SbePoseSolver.baseMatrix(entity.getPosition(), entity.getRotation().y,
                new Vector3f(entity.getScale()).mul(grown));
        sbeEntityRenderer.renderCube(base, color, true, viewMatrix, projectionMatrix, null, cameraPos);
    }
}
