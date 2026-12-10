package com.stonebreak.rendering.models.entities;

import com.openmason.engine.rendering.RenderOrigin;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

/**
 * Emissive, additively blended cube visuals for effect entities: rune bolt cores, rune
 * zone slabs when particles are off (both tinted by their element; their FX are RuneSpellFx) and caltrop clusters (the fire bolt is a fireball, see
 * {@link FireBoltRenderer}). Each type gets its
 * own flat-colour texture and outer-glow scale; the glow pass is drawn with the
 * cube VAO kept bound (issue #177).
 */
final class GlowCubeRenderer {
    private final SimpleCubePipeline pipeline;

    // 1x1 element-coloured textures, by RuneType ordinal: opaque bolt cores and translucent zone slabs.
    private final int[] runeBoltTextures = new int[com.stonebreak.player.combat.magic.runes.RuneType.values().length];
    private final int[] runeZoneTextures = new int[runeBoltTextures.length];

    // 1x1 metallic texture for the Rogue's caltrop clusters.
    private int caltropTexture;

    GlowCubeRenderer(SimpleCubePipeline pipeline) {
        this.pipeline = pipeline;
    }

    void initialize() {
        for (com.stonebreak.player.combat.magic.runes.RuneType t : com.stonebreak.player.combat.magic.runes.RuneType.values()) {
            int c = t.color();
            int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
            runeBoltTextures[t.ordinal()] = SolidColorTexture.create(r, g, b, 255);
            // Translucent slab (alpha matters under additive blend)
            runeZoneTextures[t.ordinal()] = SolidColorTexture.create(r, g, b, 110);
        }
        // Cool metallic steel with a faint emissive lift so clusters read in low light (additive blend).
        caltropTexture = SolidColorTexture.create(150, 160, 175, 200);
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
            renderGlowCube(entity, runeBoltTextures[bolt.getElement().ordinal()], 1.8f,
                    viewMatrix, projectionMatrix, cameraPos);
        } else if (entity instanceof com.stonebreak.mobs.entities.RuneZone zone) {
            if (com.stonebreak.fx.Fx.runtime() != null) {
                return; // the zone's rune circle FX shows its footprint; the slab is the particles-off fallback
            }
            renderGlowCube(entity, runeZoneTextures[zone.getElement().ordinal()], 1.0f,
                    viewMatrix, projectionMatrix, cameraPos);
        } else if (entityType == EntityType.CALTROP_CLUSTER) {
            renderGlowCube(entity, caltropTexture, 1.4f, viewMatrix, projectionMatrix, cameraPos);
        }
    }

    /**
     * Draws an entity as an additively blended emissive cube (null spikes, leyline zone
     * slabs, caltrops), with an optional larger outer glow layer.
     *
     * @param glowScale scale multiplier for the outer glow pass; {@code <= 1} skips it
     */
    private void renderGlowCube(Entity entity, int texture, float glowScale,
                                Matrix4f viewMatrix, Matrix4f projectionMatrix, org.joml.Vector3dc cameraPos) {
        pipeline.begin(texture, viewMatrix, projectionMatrix,
                cameraPos != null ? cameraPos : new org.joml.Vector3d(),
                0.0f, new Vector3f(0.1f, 0.3f, 0.5f),
                entity, false); // emissive — never world-lit

        Matrix4f modelMatrix = RenderOrigin
                .modelAt(entity.getPosition().x, entity.getPosition().y, entity.getPosition().z)
                .rotateY((float) Math.toRadians(entity.getRotation().y))
                .scale(entity.getScale());
        pipeline.setModel(modelMatrix);

        // Additive blending gives a glow/emissive look
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
        GL11.glDepthMask(false);

        pipeline.bindCube();
        pipeline.drawCube();

        if (glowScale > 1f) {
            // Render a larger, semi-transparent outer glow layer. Keep simpleCubeVAO
            // bound across both draws — unbinding between them (then calling
            // glDrawArrays with no VAO) is undefined and on some drivers picks up
            // whichever VAO another renderer last used. After the player switches
            // held items mid-flight, that "last VAO" becomes the new held item's
            // mesh, so the glow quads sample its vertex buffer and stretch the bolt
            // across the screen toward the hand position (issue #177).
            Matrix4f glowMatrix = RenderOrigin
                    .modelAt(entity.getPosition().x, entity.getPosition().y, entity.getPosition().z)
                    .rotateY((float) Math.toRadians(entity.getRotation().y))
                    .scale(new Vector3f(entity.getScale()).mul(glowScale));
            pipeline.setModel(glowMatrix);
            pipeline.drawCube();
        }
        pipeline.unbindCube();

        GL11.glDepthMask(true);
        GL11.glDisable(GL11.GL_BLEND);

        pipeline.end();
    }

    void cleanup() {
        for (int i = 0; i < runeBoltTextures.length; i++) {
            SolidColorTexture.delete(runeBoltTextures[i]);
            SolidColorTexture.delete(runeZoneTextures[i]);
        }
        SolidColorTexture.delete(caltropTexture);
    }
}
