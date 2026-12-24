package com.stonebreak.rendering.models.entities;

import com.openmason.engine.diagnostics.GpuMemoryTracker;
import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rendering.model.IndexedDrawBatch;
import com.stonebreak.mobs.sbe.AnimState;
import com.openmason.engine.entity.model.MaterialImage;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.entity.model.EntityPart;
import com.openmason.engine.rendering.model.draw.JointPaletteTexture;
import com.openmason.engine.rendering.model.draw.ModelAppearance;
import com.openmason.engine.rendering.model.draw.ModelGpuMesh;
import com.openmason.engine.rendering.model.draw.ModelMorphGlsl;
import com.openmason.engine.rendering.model.draw.ModelPoseSolver;
import com.openmason.engine.rendering.model.draw.ModelNormalGlsl;
import com.openmason.engine.rendering.model.draw.ModelSkinGlsl;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.rig.JointPalette;
import com.stonebreak.rendering.gameWorld.fog.GroundFog;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

import static org.lwjgl.system.MemoryUtil.memAlloc;
import static org.lwjgl.system.MemoryUtil.memFree;

/**
 * Entity-blind renderer for SBE-driven mobs.
 *
 * <p>Given a decoded {@link EntityAsset} plus a variant name, a state name,
 * an animation time and a world transform, it renders the model — selecting the
 * variant geometry, sampling the state's animation clip per part, and drawing
 * cached contiguous material batches for each part. It knows nothing about cows or any
 * specific entity type; callers supply the entity-specific bindings.
 *
 * <p>Posing is the engine's native rig ({@link SbePoseSolver#pose}): each draw poses the model once
 * into a {@link JointPalette}, uploads it as a buffer texture ({@link JointPaletteTexture}, unit
 * {@link JointPaletteTexture#DEFAULT_UNIT}) and the vertex shaders skin every vertex on the GPU
 * ({@link ModelSkinGlsl}, rig ABI 3: a per-vertex influence range on attribute 2 into the mesh's influence
 * buffer texture on {@link ModelSkinGlsl#INFLUENCES_UNIT}, any number of influences; a rigid part's vertices carry
 * its one joint at weight 1). The lit pass lights with the model's corner normals ({@link ModelNormalGlsl},
 * attribute 4: smooth where the OMO 1.9 shading says so, the drawn face's exact normal on flat corners - every
 * asset without a shading section keeps its flat look) and multiplies each material's OMO 1.9 base colour into its
 * texture. Parts still draw in their own batches (per-part {@link Look} uniforms, material textures) with an
 * identity {@code model} matrix. The per-variant GPU mesh is the engine's {@link ModelGpuMesh}.
 *
 * <p>Shape keys (OpenMason #171, {@link ModelMorphGlsl}): a model with morph targets uploads them once; every draw
 * uploads its weights (the posed body's {@link ModelAppearance#morphWeights()} from its animation graph, else the
 * named clips' morph tracks, else the defaults) and the vertex shaders morph the rest position and normal before
 * skinning - in the lit, flat (shadow caster) and wireframe passes alike. Vertex-group masks (#172): an appearance's
 * hidden / kept groups cut the batches down to the visible ranges ({@link SbeDrawPlan#forAppearance}), every pass.
 *
 * <p>GPU resources are uploaded lazily, per asset, on first render (on the GL
 * thread). Owned and driven by {@link EntityRenderer}.
 */
public final class SbeEntityRenderer {

    private ShaderProgram shader;
    private ShaderProgram wireShader;
    private boolean initialized;
    private long trackedTextureBytes;

    /** Sun-shadow state provider; null outside the world pipeline (UI previews). */
    private com.stonebreak.rendering.gameWorld.shadow.ShadowMapRenderer shadowMapRenderer;

    /** Wires the cascaded-shadow state used when rendering entities in the world. */
    public void setShadowMapRenderer(com.stonebreak.rendering.gameWorld.shadow.ShadowMapRenderer renderer) {
        this.shadowMapRenderer = renderer;
    }

    /** The Shade's ground fog; null outside the world pipeline (UI previews). */
    private GroundFog groundFog;

    /** Wires the ground fog, so creatures in it fade as the terrain behind them does. */
    public void setGroundFog(GroundFog fog) {
        this.groundFog = fog;
    }

    /** UI preview rig: full ambient, no sky-light probe, no torches, no shadows. */
    static final float UI_PREVIEW_AMBIENT = 1.0f;
    /**
     * UI preview key light, in <em>camera</em> space (toward the light): above, a
     * little to the left and in front of the viewer. Camera-relative so an orbiting
     * preview camera always sees the same lit side.
     */
    private static final Vector3f UI_PREVIEW_KEY_LIGHT_VIEW = new Vector3f(-0.35f, 0.6f, 0.7f).normalize();

    /** True while UI previews draw; see {@link #setUiPreviewLighting}. */
    private boolean uiPreviewLighting;
    private final Matrix4f scratchInverseView = new Matrix4f();
    private final Vector3f scratchKeyLight = new Vector3f();

    /**
     * Switches textured draws between the world's lighting (time of day, sky
     * light, torches, sun shadows) and the fixed UI preview rig. Previews
     * (character creation, character sheet, glossary) draw into their own
     * viewport over the UI, so the world's day/night must not reach them.
     *
     * @return the previous mode, for the caller to restore
     */
    public boolean setUiPreviewLighting(boolean enabled) {
        boolean previous = uiPreviewLighting;
        uiPreviewLighting = enabled;
        return previous;
    }

    /**
     * How see-through and how glowing the next {@link #render} is — a veiled Vestige is a faint
     * shimmer with its eyes still lit. {@link #NONE} (the default) draws as authored.
     *
     * @param bodyAlpha opacity of every part not in {@code glowParts}
     * @param shimmer   0..1 strength of the heat-haze flicker on those parts
     * @param glowParts names of the parts that glow by their own light
     * @param glowAlpha opacity of the glowing parts
     */
    public record Look(float bodyAlpha, float shimmer, java.util.Set<String> glowParts, float glowAlpha) {
        public static final Look NONE = new Look(1f, 0f, java.util.Set.of(), 1f);

        boolean isTranslucent() {
            return bodyAlpha < 1f || glowAlpha < 1f;
        }
    }

    private Look look = Look.NONE;

    /** Sets the {@link Look} of the next draws; callers reset it to {@link Look#NONE} after. */
    public void setLook(Look look) {
        this.look = look != null ? look : Look.NONE;
    }

    /** Posed joints of the draw in flight (GL thread only). */
    private final JointPalette palette = new JointPalette();
    /** GPU copy of {@link #palette}, re-filled per draw. */
    private final JointPaletteTexture paletteTexture = new JointPaletteTexture();
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final Vector4f WHITE = new Vector4f(1f);
    private final Vector4f materialColor = new Vector4f(1f);

    /** Buffer texture unit of an instanced draw's per-instance light. */
    private static final int INSTANCE_LIGHT_UNIT = 45;
    /** Instances per draw call: their joints must fit the smallest buffer texture GL guarantees (65536 texels). */
    private static final int MAX_INSTANCED_JOINTS = 65536 / 4;
    private final JointPaletteTexture instanceLight = new JointPaletteTexture();
    private java.nio.FloatBuffer instancePalettes = org.lwjgl.BufferUtils.createFloatBuffer(16 * 256);
    private java.nio.FloatBuffer instanceLights = org.lwjgl.BufferUtils.createFloatBuffer(4 * 256);

    /** GPU resources for one variant of one asset. */
    private static final class VariantGpu {
        /** Positions, UVs, indices, skin (ranges + influence buffer texture) and corner normals. */
        ModelGpuMesh mesh;
        SbeDrawPlan drawPlan;
        final Map<Integer, Integer> materialTextures = new HashMap<>();
        /** OMO 1.9 material base colours (multiply the texture); absent = white. */
        final Map<Integer, float[]> materialColors = new HashMap<>();
    }

    /** Per-asset GPU resources, keyed by asset identity (assets are cached singletons). */
    private final Map<EntityAsset, Map<String, VariantGpu>> assetGpu = new IdentityHashMap<>();

    /** Initialize the shared shaders. Must run on the GL thread. */
    public void initialize() {
        if (initialized) return;
        createShader();
        createWireShader();
        initialized = true;
    }

    private void createShader() {
        String vertexShader = """
            #version 330 core
            layout (location = 0) in vec3 aPos;
            layout (location = 1) in vec2 aTexCoord;
            """ + ModelSkinGlsl.VERTEX + ModelNormalGlsl.VERTEX + """

            uniform mat4 model;
            uniform mat4 view;
            uniform mat4 projection;

            uniform float u_entityLight;
            uniform float u_selfGlow;
            uniform samplerBuffer u_instanceLight; // instanced draws: (sky light, own glow) of each instance
            uniform bool u_instanced;

            out vec2 TexCoord;
            out vec3 FragWorldPos;
            out float ViewDepth;
            flat out vec2 vLight; // sky light, own glow

            void main() {
                vLight = u_instanced ? texelFetch(u_instanceLight, gl_InstanceID).xy : vec2(u_entityLight, u_selfGlow);
                mat4 skin = skinMatrix();
                vec4 worldPos = model * skinPosition(skin, morphPosition(aPos));
                FragWorldPos = worldPos.xyz;
                ViewDepth = -(view * worldPos).z;
                gl_Position = projection * view * worldPos;
                TexCoord = aTexCoord;
                vSmooth = modelNormalSmooth();
                vNormal = modelWorldNormal(model, skin);
            }
            """;

        String fragmentShader = """
            #version 330 core
            out vec4 FragColor;

            in vec2 TexCoord;
            in vec3 FragWorldPos;
            in float ViewDepth;
            flat in vec2 vLight;

            uniform sampler2D textureSampler;
            uniform vec3 cameraPos;
            uniform bool u_worldFog; // false for UI previews: no air between the eye and the figure
            uniform float u_ambientLight;
            uniform vec3 u_sunDirection;
            uniform float u_alpha;    // 1 opaque; less draws the part see-through
            uniform float u_emissive; // 0 lit as usual, 1 glowing by its own light
            uniform float u_shimmer;  // 0..1 heat-haze flicker on a veiled body seen up close
            uniform float u_time;
            uniform vec4 u_materialColor; // OMO 1.9 base colour: multiplies the texture (white = none)
            """
            + ModelNormalGlsl.FRAGMENT
            + com.openmason.engine.rendering.shadow.ShadowGlsl.UNIFORMS
            + com.openmason.engine.rendering.shadow.ShadowGlsl.FUNCTIONS
            // The engine's point lights (OpenMason #131): the frame's MasonLights block, shadows and bounce.
            + com.stonebreak.rendering.lighting.PointLightGlsl.SOURCE
            // The engine's fog model (its values come from the frame's fog block, not uniforms), with the
            // Shade's ground fog as its host layer.
            + "#define MASON_FOG_HOST_LAYER\n"
            + com.openmason.engine.rendering.shaders.ShaderResourceLoader.load("/shaders/atmosphere/fog.glsl")
            + GroundFog.glsl()
            + """
            void main() {
                vec4 texColor = texture(textureSampler, TexCoord) * u_materialColor;
                if (texColor.a < 0.01) discard;

                // Smooth corners: the interpolated corner normal; flat corners (every asset without an OMO 1.9
                // shading section): the drawn triangle's face normal from screen-space derivatives. Viewer-side.
                vec3 normal = modelShadingNormal(vNormal, vSmooth, FragWorldPos);
                vec3 sunDir = normalize(u_sunDirection);
                float diff = max(dot(normal, sunDir), 0.0);
                float shadowFactor = csmShadowFactor(FragWorldPos, normal, ViewDepth);

                // Ambient + sun diffuse (both day/night scaled), then the sampled
                // sky light at the entity's position so mobs darken in caves.
                float brightness = u_ambientLight * (0.5 + 0.55 * diff * shadowFactor);
                brightness *= mix(0.3, 1.0, vLight.x);
                vec3 lit = texColor.rgb * min(brightness, 1.0);
                // Dynamic point lights (torches) and the model's own glow (a
                // torch is lit by its flame) add on top of the sky/sun term.
                // Torchlight + the model's own glow, capped so overlapping
                // lights fill the texture up to full brightness, never past it.
                vec3 torch = pointLightContribution(FragWorldPos, normal,
                        pointLightWeight(u_ambientLight, vLight.x, shadowFactor)) + vec3(vLight.y);
                lit = applyPointLight(lit, texColor.rgb, torch);
                vec3 glow = texColor.rgb * 1.6;
                lit = mix(lit, glow, u_emissive);

                FragColor = vec4(lit, texColor.a);
                // Everything between the eye and the creature, as the terrain behind it gets it: the
                // height haze, rain and snow, the far dissolve, and the Shade's night fog on top.
                // (Underwater the water's volume is the underwater pass's, over the whole frame.)
                if (u_worldFog) {
                    FragColor.rgb = masonApplyFog(FragColor.rgb, FragWorldPos - cameraPos);
                }
                // Glowing parts cut through the fog — eyes in the dark.
                FragColor.rgb = mix(FragColor.rgb, glow, u_emissive * 0.5);

                float alpha = u_alpha;
                if (u_shimmer > 0.0) {
                    float wave = 0.5 + 0.5 * sin(FragWorldPos.y * 14.0 + FragWorldPos.x * 9.0 + u_time * 7.0);
                    alpha += u_shimmer * (0.05 + 0.10 * wave);
                    FragColor.rgb = mix(FragColor.rgb, vec3(0.75, 0.85, 1.0), u_shimmer * 0.3 * wave);
                }
                FragColor.a = texColor.a * clamp(alpha, 0.0, 1.0);
            }
            """;

        try {
            shader = new ShaderProgram();
            shader.createVertexShader(vertexShader);
            shader.createFragmentShader(fragmentShader);
            shader.link();
            shader.createUniform("model");
            shader.createUniform("view");
            shader.createUniform("projection");
            shader.createUniform("textureSampler");
            shader.createUniform("cameraPos");
            shader.createUniform("u_worldFog");
            shader.createUniform("u_jointPalette");
            shader.createUniform("u_skinned");
            shader.createUniform("u_skinInfluences");
            // Lighting defaults: fully lit until the first draw sets the real
            // environment (or the UI preview rig, see applyUiPreviewLighting).
            shader.bind();
            shader.setFloat("u_ambientLight", UI_PREVIEW_AMBIENT);
            shader.setVec3("u_sunDirection", new Vector3f(0.4f, 0.8f, 0.4f).normalize());
            shader.setFloat("u_entityLight", 1.0f);
            shader.setUniform("u_jointPalette", JointPaletteTexture.DEFAULT_UNIT);
            shader.setUniform("u_skinned", false);
            shader.setUniform("u_skinInfluences", ModelSkinGlsl.INFLUENCES_UNIT);
            shader.setInt("u_instanceLight", INSTANCE_LIGHT_UNIT);
            shader.setBool("u_instanced", false);
            ModelMorphGlsl.bindSamplerUnits(shader);
            ModelNormalGlsl.bindSamplerUnits(shader);
            shader.setBool("u_hasNormals", false);
            shader.setVec4("u_materialColor", WHITE);
            GroundFog.applyDisabled(shader);
            // The shadow sampler must live on its own unit even while disabled —
            // sharing unit 0 with the 2D textureSampler is a GL error on strict drivers.
            com.openmason.engine.rendering.shadow.ShadowUniforms.applyDisabled(shader,
                    com.stonebreak.rendering.gameWorld.shadow.ShadowMapRenderer.SHADOW_TEXTURE_UNIT);
            shader.unbind();
        } catch (Exception e) {
            System.err.println("Failed to create SBE entity shader: " + e.getMessage());
        }
    }

    /** Flat-colour shader used by the debug wireframe overlay. */
    private void createWireShader() {
        String vertexShader = """
            #version 330 core
            layout (location = 0) in vec3 aPos;
            """ + ModelSkinGlsl.VERTEX + """

            uniform mat4 model;
            uniform mat4 view;
            uniform mat4 projection;

            void main() {
                gl_Position = projection * view * model * skinPosition(morphPosition(aPos));
            }
            """;

        String fragmentShader = """
            #version 330 core
            out vec4 FragColor;

            uniform vec4 color;

            void main() {
                FragColor = color;
            }
            """;

        try {
            wireShader = new ShaderProgram();
            wireShader.createVertexShader(vertexShader);
            wireShader.createFragmentShader(fragmentShader);
            wireShader.link();
            wireShader.createUniform("model");
            wireShader.createUniform("view");
            wireShader.createUniform("projection");
            wireShader.createUniform("color");
            wireShader.createUniform("u_jointPalette");
            wireShader.createUniform("u_skinned");
            wireShader.createUniform("u_skinInfluences");
            wireShader.bind();
            wireShader.setUniform("u_jointPalette", JointPaletteTexture.DEFAULT_UNIT);
            wireShader.setUniform("u_skinned", false);
            wireShader.setUniform("u_skinInfluences", ModelSkinGlsl.INFLUENCES_UNIT);
            ModelMorphGlsl.bindSamplerUnits(wireShader);
            ModelNormalGlsl.bindSamplerUnits(wireShader);
            wireShader.unbind();
        } catch (Exception e) {
            System.err.println("Failed to create SBE wireframe shader: " + e.getMessage());
        }
    }

    /**
     * Render one SBE entity.
     *
     * @param asset         decoded SBE asset
     * @param variantName   appearance variant (case-insensitive; unknown → default)
     * @param stateName     SBE animation-state name (unknown/null → rest pose)
     * @param animationTime elapsed clip time in seconds
     * @param position      world position the model origin is placed at
     * @param yawDegrees    Y-axis rotation in degrees
     * @param scale         world scale
     * @param viewMatrix    camera view matrix
     * @param projectionMatrix camera projection matrix
     * @param world         world, for underwater fog detection (may be null)
     * @param cameraPos     camera position, for fog distance (may be null)
     */
    public void render(EntityAsset asset, String variantName, String stateName,
                       float animationTime, Vector3f position, float yawDegrees,
                       Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                       com.stonebreak.world.World world, org.joml.Vector3dc cameraPos) {
        render(asset, variantName, stateName, animationTime, position, yawDegrees, scale,
                viewMatrix, projectionMatrix, world, cameraPos, 0f, 0f);
    }

    /**
     * Renders an SBE entity with an optional independent head turn. {@code headYawDeg}
     * and {@code headPitchDeg} rotate the part named "head" about its neck pivot,
     * relative to the body yaw baked into {@code yawDegrees}; pass {@code 0,0} for
     * no head turn. Used by the third-person local player so the head tracks the
     * cursor while the body faces the movement direction.
     */
    public void render(EntityAsset asset, String variantName, String stateName,
                       float animationTime, Vector3f position, float yawDegrees,
                       Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                       com.stonebreak.world.World world, org.joml.Vector3dc cameraPos,
                       float headYawDeg, float headPitchDeg) {
        render(asset, variantName, AnimState.single(stateName, animationTime), position,
                yawDegrees, scale, viewMatrix, projectionMatrix, world, cameraPos,
                headYawDeg, headPitchDeg);
    }

    /**
     * Layered variant of {@link #render}: plays the {@link AnimState}'s base
     * clip plus any active overlays, resolving each overlay's part mask,
     * fades, and priority from its clip metadata.
     */
    public void render(EntityAsset asset, String variantName, AnimState anim,
                       Vector3f position, float yawDegrees,
                       Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                       com.stonebreak.world.World world, org.joml.Vector3dc cameraPos,
                       float headYawDeg, float headPitchDeg) {
        // Base transform: the OMO model is placed exactly as authored in the
        // SBE — its model-space origin sits at the entity position, with no
        // re-anchoring. Part transforms come straight from the OMO/animation.
        render(asset, variantName, anim, SbePoseSolver.baseMatrix(position, yawDegrees, scale),
                viewMatrix, projectionMatrix, world, cameraPos, headYawDeg, headPitchDeg);
    }

    /**
     * Matrix-based entry point: renders the model with an arbitrary base
     * transform instead of position/yaw/scale — used to draw attached models
     * at a socket's world frame (see {@link SbePoseSolver#socketWorldMatrix}).
     */
    public void render(EntityAsset asset, String variantName, AnimState anim,
                       Matrix4f baseMatrix, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                       com.stonebreak.world.World world, org.joml.Vector3dc cameraPos,
                       float headYawDeg, float headPitchDeg) {
        render(asset, variantName, anim, baseMatrix, viewMatrix, projectionMatrix, world, cameraPos,
                headYawDeg, headPitchDeg, null);
    }

    /**
     * Matrix-based entry point with code-driven part rotations layered over the clip
     * (see {@link SbePoseSolver.PartOverrides}); {@code overrides} may be null.
     */
    public void render(EntityAsset asset, String variantName, AnimState anim,
                       Matrix4f baseMatrix, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                       com.stonebreak.world.World world, org.joml.Vector3dc cameraPos,
                       float headYawDeg, float headPitchDeg,
                       SbePoseSolver.PartOverrides overrides) {
        drawTextured(asset, variantName, anim, null, baseMatrix, viewMatrix, projectionMatrix, world, cameraPos,
                headYawDeg, headPitchDeg, overrides, null);
    }

    /**
     * Draws a body already posed in MODEL space (an animation graph's palette, #457:
     * {@link com.stonebreak.player.animation.PlayerBodyAnimator}); {@code baseMatrix} = its render-space model
     * transform ({@link SbePoseSolver#baseMatrix}). Every pass of the body draws the same palette.
     */
    public void renderPosed(EntityAsset asset, String variantName, JointPalette posed,
                            Matrix4f baseMatrix, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                            com.stonebreak.world.World world, org.joml.Vector3dc cameraPos) {
        renderPosed(asset, variantName, posed, baseMatrix, viewMatrix, projectionMatrix, world, cameraPos, null);
    }

    /**
     * {@link #renderPosed} with the body's {@link ModelAppearance}: its morph weights (the graph's read-back; null =
     * defaults), hidden parts and hidden / kept vertex groups. Null = the plain draw.
     */
    public void renderPosed(EntityAsset asset, String variantName, JointPalette posed,
                            Matrix4f baseMatrix, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                            com.stonebreak.world.World world, org.joml.Vector3dc cameraPos,
                            ModelAppearance appearance) {
        if (posed == null) return;
        drawTextured(asset, variantName, null, posed, baseMatrix, viewMatrix, projectionMatrix, world, cameraPos,
                0f, 0f, null, appearance);
    }

    private void drawTextured(EntityAsset asset, String variantName, AnimState anim, JointPalette posed,
                              Matrix4f baseMatrix, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                              com.stonebreak.world.World world, org.joml.Vector3dc cameraPos,
                              float headYawDeg, float headPitchDeg,
                              SbePoseSolver.PartOverrides overrides, ModelAppearance appearance) {
        if (!initialized || asset == null) return;

        EntityGeometry geometry = asset.geometryFor(variantName);
        VariantGpu gpu = resolveVariantGpu(asset, variantName);
        if (geometry == null || gpu == null) return;

        GlState before = beginLit(gpu, viewMatrix, projectionMatrix, cameraPos);
        if (uiPreviewLighting) {
            applyUiPreviewLighting(viewMatrix);
        } else {
            // baseMatrix is render-space; the sky-light probe is a world block lookup.
            applyEnvironmentLighting(sampleEntityLight(world,
                    RenderOrigin.toWorld(baseMatrix.getTranslation(new Vector3f()), new org.joml.Vector3d())), selfGlow);
        }

        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        float[] currentColor = null;

        Look look = this.look;
        boolean translucent = look.isTranslucent();
        boolean wasBlendEnabled = GL11.glIsEnabled(GL11.GL_BLEND);
        if (translucent) {
            // See-through parts must not hide what is behind them from later draws.
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glDepthMask(false);
        }

        beginSkin(shader, gpu, geometry, asset, anim, posed, baseMatrix, headYawDeg, headPitchDeg, overrides);
        boolean morphed = beginMorphs(shader, gpu, geometry, asset, anim, appearance);
        SbeDrawPlan plan = gpu.drawPlan.forAppearance(appearance);
        java.util.List<EntityPart> parts = geometry.parts();
        for (int i = 0; i < parts.size(); i++) {
            EntityPart part = parts.get(i);
            if (appearance != null && !appearance.partVisible(i)) continue;
            if (look != Look.NONE) {
                boolean glows = look.glowParts().contains(part.name());
                shader.setFloat("u_alpha", glows ? look.glowAlpha() : look.bodyAlpha());
                shader.setFloat("u_emissive", glows ? 1f : 0f);
                shader.setFloat("u_shimmer", glows ? 0f : look.shimmer());
            }
            for (IndexedDrawBatch batch : plan.forPart(part).textured()) {
                float[] color = gpu.materialColors.get(batch.materialId());
                if (color != currentColor) {
                    currentColor = color;
                    shader.setVec4("u_materialColor", color == null ? WHITE
                            : materialColor.set(color[0], color[1], color[2], color[3]));
                }
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, gpu.materialTextures.get(batch.materialId()));
                GL11.glDrawElements(GL11.GL_TRIANGLES, batch.indexCount(),
                        GL11.GL_UNSIGNED_INT, batch.byteOffset());
            }
        }
        if (morphed) ModelGpuMesh.endMorphs(shader);
        endSkin(shader);

        if (translucent) {
            GL11.glDepthMask(true);
            if (!wasBlendEnabled) {
                GL11.glDisable(GL11.GL_BLEND);
            }
        }

        endLit(before);
    }

    /** What a lit draw changes and puts back. */
    private record GlState(int program, int activeTexture, int texture, int vertexArray, boolean cullFace) {
    }

    /** Binds the lit shader and {@code gpu}'s mesh with everything that is the same for a whole frame of draws. */
    private GlState beginLit(VariantGpu gpu, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                             org.joml.Vector3dc cameraPos) {
        int previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int previousActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GlState before = new GlState(previousProgram, previousActiveTexture,
                GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING),
                GL11.glIsEnabled(GL11.GL_CULL_FACE));

        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LESS);
        GL11.glDisable(GL11.GL_CULL_FACE);

        shader.bind();
        shader.setUniform("view", viewMatrix);
        shader.setUniform("projection", projectionMatrix);
        shader.setUniform("textureSampler", 0);

        // cameraPos arrives in world coordinates; the shader differences it against a
        // render-space fragment position, so it crosses over here.
        shader.setUniform("cameraPos", cameraPos != null
                ? RenderOrigin.toRender(cameraPos, new Vector3f())
                : new Vector3f());
        // The air between the eye and the entity is the frame's fog block's (AtmosphereFog); a UI
        // preview has none.
        shader.setUniform("u_worldFog", cameraPos != null && !uiPreviewLighting);
        if (groundFog != null && !uiPreviewLighting) {
            groundFog.applyTo(shader);
        } else {
            GroundFog.applyDisabled(shader);
        }
        GL30.glBindVertexArray(gpu.mesh.vao());
        shader.setBool("u_hasNormals", gpu.mesh.hasNormals());
        shader.setVec4("u_materialColor", WHITE);
        shader.setFloat("u_alpha", 1f);
        shader.setFloat("u_emissive", 0f);
        shader.setFloat("u_shimmer", 0f);
        shader.setFloat("u_time", com.stonebreak.core.Game.getInstance() != null
                ? com.stonebreak.core.Game.getInstance().getTotalTimeElapsed() : 0f);
        return before;
    }

    private void endLit(GlState before) {
        GL30.glBindVertexArray(0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        shader.unbind();

        if (before.cullFace()) {
            GL11.glEnable(GL11.GL_CULL_FACE);
        }
        GL20.glUseProgram(before.program());
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, before.texture());
        GL13.glActiveTexture(before.activeTexture());
        GL30.glBindVertexArray(before.vertexArray());
    }

    // ─── Many of one model: one draw call per material, however many stand in view ───────────────────

    /**
     * One of many equal models: its pose, its render-space base transform and how it is lit. A caller that keeps the
     * instance of a model at rest spares it being posed again every frame.
     */
    public static final class Instance {
        private final AnimState anim;
        private final Matrix4f base;
        private final float glow;
        private float light = 1f;
        /** The joint matrices of an instance at rest, once posed; null = pose it for every draw. */
        private float[] kept;
        private final boolean still;

        /**
         * @param glow  extra flat brightness (see {@link #setSelfGlow})
         * @param still the pose no longer changes with time
         */
        public Instance(AnimState anim, Matrix4f base, float glow, boolean still) {
            this.anim = anim;
            this.base = base;
            this.glow = glow;
            this.still = still;
        }

        /** Sky light at the model, 0..1 ({@link #sampleEntityLight}). */
        public Instance light(float skyLight) {
            light = skyLight;
            return this;
        }
    }

    /**
     * Draws every instance exactly as {@link #render} would draw it alone, in one instanced draw per material batch:
     * the cost of a model is its state changes and draw calls, not its triangles, so a room of chests costs little
     * more than one. For models without shape keys: they are drawn at rest (blocks have none).
     */
    public void renderInstances(EntityAsset asset, java.util.List<Instance> instances, Matrix4f viewMatrix,
                                Matrix4f projectionMatrix, org.joml.Vector3dc cameraPos) {
        VariantGpu gpu = instances.isEmpty() || !initialized ? null : resolveVariantGpu(asset, EntityAsset.DEFAULT_VARIANT);
        if (gpu == null) return;
        GlState before = beginLit(gpu, viewMatrix, projectionMatrix, cameraPos);
        applyEnvironmentLighting(1f, 0f);
        shader.setBool("u_instanced", true);
        forEachInstanceBatch(shader, gpu, asset, instances, count -> {
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            float[] currentColor = null;
            shader.setVec4("u_materialColor", WHITE);
            for (EntityPart part : asset.geometryFor(EntityAsset.DEFAULT_VARIANT).parts()) {
                for (IndexedDrawBatch batch : gpu.drawPlan.forPart(part).textured()) {
                    float[] color = gpu.materialColors.get(batch.materialId());
                    if (color != currentColor) {
                        currentColor = color;
                        shader.setVec4("u_materialColor", color == null ? WHITE
                                : materialColor.set(color[0], color[1], color[2], color[3]));
                    }
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, gpu.materialTextures.get(batch.materialId()));
                    GL31.glDrawElementsInstanced(GL11.GL_TRIANGLES, batch.indexCount(), GL11.GL_UNSIGNED_INT,
                            batch.byteOffset(), count);
                }
            }
        });
        JointPaletteTexture.unbind(INSTANCE_LIGHT_UNIT);
        shader.setBool("u_instanced", false);
        endLit(before);
    }

    /** {@link #renderInstances} for a depth-only pass: flat {@code color}, no textures ({@link #renderColored}). */
    public void renderInstancesColored(EntityAsset asset, java.util.List<Instance> instances, Matrix4f viewMatrix,
                                       Matrix4f projectionMatrix, Vector4f color) {
        VariantGpu gpu = instances.isEmpty() || !initialized || wireShader == null ? null
                : resolveVariantGpu(asset, EntityAsset.DEFAULT_VARIANT);
        if (gpu == null) return;
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GlState before = new GlState(GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM), GL13.GL_TEXTURE0, 0,
                GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING), GL11.glIsEnabled(GL11.GL_CULL_FACE));
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LESS);
        GL11.glDisable(GL11.GL_CULL_FACE);
        wireShader.bind();
        wireShader.setUniform("view", viewMatrix);
        wireShader.setUniform("projection", projectionMatrix);
        wireShader.setUniform("color", color);
        GL30.glBindVertexArray(gpu.mesh.vao());
        forEachInstanceBatch(wireShader, gpu, asset, instances, count -> {
            for (EntityPart part : asset.geometryFor(EntityAsset.DEFAULT_VARIANT).parts()) {
                for (IndexedDrawBatch batch : gpu.drawPlan.forPart(part).untextured()) {
                    GL31.glDrawElementsInstanced(GL11.GL_TRIANGLES, batch.indexCount(), GL11.GL_UNSIGNED_INT,
                            batch.byteOffset(), count);
                }
            }
        });
        GL30.glBindVertexArray(before.vertexArray());
        wireShader.unbind();
        if (before.cullFace()) GL11.glEnable(GL11.GL_CULL_FACE);
        GL20.glUseProgram(before.program());
    }

    /**
     * Poses the instances, uploads their palettes one after another (and their light beside them) and calls
     * {@code draw} with the number to draw, as often as the palettes need to be split to fit a buffer texture.
     */
    private void forEachInstanceBatch(ShaderProgram program, VariantGpu gpu, EntityAsset asset,
                                      java.util.List<Instance> instances, java.util.function.IntConsumer draw) {
        EntityGeometry geometry = asset.geometryFor(EntityAsset.DEFAULT_VARIANT);
        gpu.mesh.bindSkinInfluences(ModelSkinGlsl.INFLUENCES_UNIT);
        ModelNormalGlsl.beginRings(program, gpu.mesh);
        program.setUniform("u_skinned", true);
        program.setUniform("model", IDENTITY);
        int next = 0;
        while (next < instances.size()) {
            instancePalettes.clear();
            instanceLights.clear();
            int joints = 0, count = 0;
            for (; next < instances.size(); next++, count++) {
                Instance one = instances.get(next);
                if (one.kept == null) {
                    SbePoseSolver.pose(geometry, asset, one.anim, one.base, 0f, 0f, null, palette);
                    joints = palette.count();
                    if (one.still) palette.skinBuffer().get(one.kept = new float[16 * joints]);
                } else {
                    joints = one.kept.length / 16;
                }
                if (count > 0 && (count + 1) * joints > MAX_INSTANCED_JOINTS) break;
                instancePalettes = withRoom(instancePalettes, 16 * joints);
                if (one.kept != null) instancePalettes.put(one.kept);
                else instancePalettes.put(palette.skinBuffer());
                instanceLights = withRoom(instanceLights, 4).put(one.light).put(one.glow).put(0f).put(0f);
            }
            paletteTexture.upload(instancePalettes.flip());
            paletteTexture.bind(JointPaletteTexture.DEFAULT_UNIT);
            instanceLight.upload(instanceLights.flip());
            instanceLight.bind(INSTANCE_LIGHT_UNIT);
            program.setInt("u_jointStride", joints);
            draw.accept(count);
        }
        program.setInt("u_jointStride", 0);
        endSkin(program);
    }

    private static java.nio.FloatBuffer withRoom(java.nio.FloatBuffer buffer, int floats) {
        if (buffer.remaining() >= floats) return buffer;
        return org.lwjgl.BufferUtils.createFloatBuffer(Math.max(buffer.capacity() * 2, buffer.position() + floats))
                .put(buffer.flip());
    }

    // ─── World-entity overloads: double world positions, made camera-relative in double ──────────────

    /** {@link #render(EntityAsset, String, String, float, Vector3f, float, Vector3f, Matrix4f, Matrix4f,
     *  com.stonebreak.world.World, org.joml.Vector3dc)} at a double world position. */
    public void render(EntityAsset asset, String variantName, String stateName,
                       float animationTime, org.joml.Vector3dc position, float yawDegrees,
                       Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                       com.stonebreak.world.World world, org.joml.Vector3dc cameraPos) {
        render(asset, variantName, AnimState.single(stateName, animationTime),
                SbePoseSolver.baseMatrix(position, yawDegrees, scale),
                viewMatrix, projectionMatrix, world, cameraPos, 0f, 0f);
    }

    /** Layered variant at a double world position (head turn as the Vector3f form). */
    public void render(EntityAsset asset, String variantName, AnimState anim,
                       org.joml.Vector3dc position, float yawDegrees,
                       Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                       com.stonebreak.world.World world, org.joml.Vector3dc cameraPos,
                       float headYawDeg, float headPitchDeg) {
        render(asset, variantName, anim, SbePoseSolver.baseMatrix(position, yawDegrees, scale),
                viewMatrix, projectionMatrix, world, cameraPos, headYawDeg, headPitchDeg);
    }

    /** Flat-coloured draw at a double world position. */
    public void renderColored(EntityAsset asset, String variantName, String stateName,
                              float animationTime, org.joml.Vector3dc position, float yawDegrees,
                              Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                              Vector4f color) {
        renderColored(asset, variantName, AnimState.single(stateName, animationTime),
                SbePoseSolver.baseMatrix(position, yawDegrees, scale),
                viewMatrix, projectionMatrix, color, 0f, 0f);
    }

    /** Layered flat-coloured draw at a double world position. */
    public void renderColored(EntityAsset asset, String variantName, AnimState anim,
                              org.joml.Vector3dc position, float yawDegrees,
                              Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                              Vector4f color, float headYawDeg, float headPitchDeg) {
        renderColored(asset, variantName, anim, SbePoseSolver.baseMatrix(position, yawDegrees, scale),
                viewMatrix, projectionMatrix, color, headYawDeg, headPitchDeg);
    }

    /** Debug wireframe at a double world position. */
    public void renderWireframe(EntityAsset asset, String variantName, String stateName,
                                float animationTime, org.joml.Vector3dc position, float yawDegrees,
                                Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                                Vector4f color) {
        renderWireframe(asset, variantName, stateName, animationTime,
                SbePoseSolver.baseMatrix(position, yawDegrees, scale), viewMatrix, projectionMatrix, color);
    }

    /**
     * Draws an SBE entity as a flat-coloured, see-through wireframe overlay.
     *
     * <p>This is the debug visualisation: instead of approximating the entity
     * with a bounding box, it re-draws the model's own triangles in line mode,
     * reusing the exact per-part transform pipeline of {@link #render} — the
     * same {@code base}, animation sampling and {@code M_rest^-1} delta. The
     * overlay therefore tracks the animated model perfectly by construction.
     * Depth testing is disabled so the wireframe is visible through geometry,
     * which makes it usable as an entity locator.
     *
     * @param color RGBA line colour
     */
    public void renderWireframe(EntityAsset asset, String variantName, String stateName,
                                float animationTime, Vector3f position, float yawDegrees,
                                Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                                Vector4f color) {
        renderWireframe(asset, variantName, stateName, animationTime,
                SbePoseSolver.baseMatrix(position, yawDegrees, scale), viewMatrix, projectionMatrix, color);
    }

    private void renderWireframe(EntityAsset asset, String variantName, String stateName,
                                 float animationTime, Matrix4f base, Matrix4f viewMatrix,
                                 Matrix4f projectionMatrix, Vector4f color) {
        drawWireframe(asset, variantName, AnimState.single(stateName, animationTime), null, base, viewMatrix,
                projectionMatrix, color, null);
    }

    /** Debug wireframe of a body already posed in MODEL space (see {@link #renderPosed}). */
    public void renderWireframePosed(EntityAsset asset, String variantName, JointPalette posed, Matrix4f base,
                                     Matrix4f viewMatrix, Matrix4f projectionMatrix, Vector4f color) {
        renderWireframePosed(asset, variantName, posed, base, viewMatrix, projectionMatrix, color, null);
    }

    /** {@link #renderWireframePosed} with the body's appearance (morph weights, hidden parts / groups). */
    public void renderWireframePosed(EntityAsset asset, String variantName, JointPalette posed, Matrix4f base,
                                     Matrix4f viewMatrix, Matrix4f projectionMatrix, Vector4f color,
                                     ModelAppearance appearance) {
        if (posed == null) return;
        drawWireframe(asset, variantName, null, posed, base, viewMatrix, projectionMatrix, color, appearance);
    }

    private void drawWireframe(EntityAsset asset, String variantName, AnimState anim, JointPalette posed,
                               Matrix4f base, Matrix4f viewMatrix, Matrix4f projectionMatrix, Vector4f color,
                               ModelAppearance appearance) {
        if (!initialized || asset == null || wireShader == null) return;

        EntityGeometry geometry = asset.geometryFor(variantName);
        VariantGpu gpu = resolveVariantGpu(asset, variantName);
        if (geometry == null || gpu == null) return;

        // Save GL state.
        int previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int previousVertexArray = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        boolean wasCullFaceEnabled = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean wasDepthTestEnabled = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        int[] previousPolygonMode = new int[2];
        GL11.glGetIntegerv(GL11.GL_POLYGON_MODE, previousPolygonMode);
        float previousLineWidth = GL11.glGetFloat(GL11.GL_LINE_WIDTH);

        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_LINE);
        GL11.glLineWidth(1.5f);

        wireShader.bind();
        wireShader.setUniform("view", viewMatrix);
        wireShader.setUniform("projection", projectionMatrix);
        wireShader.setUniform("color", color);

        // Same base transform as render(): no re-anchoring of the model origin.

        GL30.glBindVertexArray(gpu.mesh.vao());

        int previousActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        beginSkin(wireShader, gpu, geometry, asset, anim, posed, base, 0f, 0f, null);
        boolean morphed = beginMorphs(wireShader, gpu, geometry, asset, anim, appearance);
        drawUntexturedParts(geometry, gpu.drawPlan.forAppearance(appearance), appearance);
        if (morphed) ModelGpuMesh.endMorphs(wireShader);
        endSkin(wireShader);
        GL13.glActiveTexture(previousActiveTexture);

        GL30.glBindVertexArray(0);
        wireShader.unbind();

        // Restore GL state.
        GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, previousPolygonMode[0]);
        GL11.glLineWidth(previousLineWidth);
        if (wasCullFaceEnabled) {
            GL11.glEnable(GL11.GL_CULL_FACE);
        }
        if (wasDepthTestEnabled) {
            GL11.glEnable(GL11.GL_DEPTH_TEST);
        }
        GL20.glUseProgram(previousProgram);
        GL30.glBindVertexArray(previousVertexArray);
    }

    /**
     * Render one SBE entity as a flat, solid-coloured (but fully shaded-by-depth)
     * model — used when the asset has no baked textures yet (e.g. an
     * authored-but-untextured player). Geometry, animation and transforms are
     * identical to {@link #render}; only the fragment colour differs: every face
     * is drawn in {@code color} with no texture binding. Once the asset gains
     * materials, callers should switch back to {@link #render}.
     *
     * @param color RGBA solid colour to fill the model with
     */
    public void renderColored(EntityAsset asset, String variantName, String stateName,
                              float animationTime, Vector3f position, float yawDegrees,
                              Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                              Vector4f color) {
        renderColored(asset, variantName, stateName, animationTime, position, yawDegrees, scale,
                viewMatrix, projectionMatrix, color, 0f, 0f);
    }

    /** Flat-coloured variant of {@link #render} with optional head turn (see that method). */
    public void renderColored(EntityAsset asset, String variantName, String stateName,
                              float animationTime, Vector3f position, float yawDegrees,
                              Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                              Vector4f color, float headYawDeg, float headPitchDeg) {
        renderColored(asset, variantName, AnimState.single(stateName, animationTime), position,
                yawDegrees, scale, viewMatrix, projectionMatrix, color, headYawDeg, headPitchDeg);
    }

    /** Layered flat-coloured variant — see {@link #render(EntityAsset, String, AnimState,
     * Vector3f, float, Vector3f, Matrix4f, Matrix4f, com.stonebreak.world.World, org.joml.Vector3dc,
     * float, float)}. */
    public void renderColored(EntityAsset asset, String variantName, AnimState anim,
                              Vector3f position, float yawDegrees,
                              Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                              Vector4f color, float headYawDeg, float headPitchDeg) {
        renderColored(asset, variantName, anim, SbePoseSolver.baseMatrix(position, yawDegrees, scale),
                viewMatrix, projectionMatrix, color, headYawDeg, headPitchDeg);
    }

    /**
     * Matrix-based flat-coloured entry point — see the matrix-based
     * {@link #render(EntityAsset, String, AnimState, Matrix4f, Matrix4f,
     * Matrix4f, com.stonebreak.world.World, org.joml.Vector3dc, float, float)}.
     */
    public void renderColored(EntityAsset asset, String variantName, AnimState anim,
                              Matrix4f baseMatrix, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                              Vector4f color, float headYawDeg, float headPitchDeg) {
        drawColored(asset, variantName, anim, null, baseMatrix, viewMatrix, projectionMatrix, color,
                headYawDeg, headPitchDeg, null);
    }

    /**
     * Flat-coloured draw of a body already posed in MODEL space (see {@link #renderPosed}): untextured figures and
     * the depth-only shadow-caster passes, which therefore show exactly the drawn pose.
     */
    public void renderColoredPosed(EntityAsset asset, String variantName, JointPalette posed,
                                   Matrix4f baseMatrix, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                                   Vector4f color) {
        renderColoredPosed(asset, variantName, posed, baseMatrix, viewMatrix, projectionMatrix, color, null);
    }

    /**
     * {@link #renderColoredPosed} with the body's appearance: the shadow casters draw the same morphed, masked
     * silhouette as the figure.
     */
    public void renderColoredPosed(EntityAsset asset, String variantName, JointPalette posed,
                                   Matrix4f baseMatrix, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                                   Vector4f color, ModelAppearance appearance) {
        if (posed == null) return;
        drawColored(asset, variantName, null, posed, baseMatrix, viewMatrix, projectionMatrix, color, 0f, 0f,
                appearance);
    }

    private void drawColored(EntityAsset asset, String variantName, AnimState anim, JointPalette posed,
                             Matrix4f baseMatrix, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                             Vector4f color, float headYawDeg, float headPitchDeg, ModelAppearance appearance) {
        if (!initialized || asset == null || wireShader == null) return;

        EntityGeometry geometry = asset.geometryFor(variantName);
        VariantGpu gpu = resolveVariantGpu(asset, variantName);
        if (geometry == null || gpu == null) return;

        // Save GL state.
        int previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int previousVertexArray = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        boolean wasCullFaceEnabled = GL11.glIsEnabled(GL11.GL_CULL_FACE);

        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LESS);
        GL11.glDisable(GL11.GL_CULL_FACE);

        wireShader.bind();
        wireShader.setUniform("view", viewMatrix);
        wireShader.setUniform("projection", projectionMatrix);
        wireShader.setUniform("color", color);

        GL30.glBindVertexArray(gpu.mesh.vao());

        int previousActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        beginSkin(wireShader, gpu, geometry, asset, anim, posed, baseMatrix, headYawDeg, headPitchDeg, null);
        boolean morphed = beginMorphs(wireShader, gpu, geometry, asset, anim, appearance);
        drawUntexturedParts(geometry, gpu.drawPlan.forAppearance(appearance), appearance);
        if (morphed) ModelGpuMesh.endMorphs(wireShader);
        endSkin(wireShader);
        GL13.glActiveTexture(previousActiveTexture);

        GL30.glBindVertexArray(0);
        wireShader.unbind();

        if (wasCullFaceEnabled) {
            GL11.glEnable(GL11.GL_CULL_FACE);
        }
        GL20.glUseProgram(previousProgram);
        GL30.glBindVertexArray(previousVertexArray);
    }

    /**
     * Poses the model once (native rig), uploads the palette to its buffer texture on
     * {@link JointPaletteTexture#DEFAULT_UNIT}, binds the mesh's influence buffer texture on
     * {@link ModelSkinGlsl#INFLUENCES_UNIT} and switches the bound {@code program} to GPU skinning
     * with an identity {@code model}: every part then draws straight from the shared VAO.
     */
    private void beginSkin(ShaderProgram program, VariantGpu gpu, EntityGeometry geometry, EntityAsset asset,
                           AnimState anim, JointPalette posed, Matrix4f baseMatrix, float headYawDeg,
                           float headPitchDeg, SbePoseSolver.PartOverrides overrides) {
        gpu.mesh.bindSkinInfluences(ModelSkinGlsl.INFLUENCES_UNIT);
        // Skinned normal rings (OpenMason #180): lit by the skinned surface where the weights change steeply.
        ModelNormalGlsl.beginRings(program, gpu.mesh);
        if (posed != null) {
            // Posed in model space by its animation graph: the base matrix is the draw's model transform.
            paletteTexture.upload(posed);
            paletteTexture.bind(JointPaletteTexture.DEFAULT_UNIT);
            program.setUniform("u_skinned", true);
            program.setUniform("model", baseMatrix);
            return;
        }
        SbePoseSolver.pose(geometry, asset, anim, baseMatrix, headYawDeg, headPitchDeg, overrides, palette);
        paletteTexture.upload(palette);
        paletteTexture.bind(JointPaletteTexture.DEFAULT_UNIT);
        program.setUniform("u_skinned", true);
        program.setUniform("model", IDENTITY);
    }

    /** Back to rigid (unskinned) draws; unbinds the palette and the influences (active unit 0 after). */
    private static void endSkin(ShaderProgram program) {
        program.setUniform("u_skinned", false);
        ModelNormalGlsl.endRings(program);
        JointPaletteTexture.unbind(JointPaletteTexture.DEFAULT_UNIT);
        JointPaletteTexture.unbind(ModelSkinGlsl.INFLUENCES_UNIT);
    }

    /** Morph weights of a clip-posed draw (one per target), reused (GL thread only). */
    private float[] clipMorphWeights;

    /**
     * Uploads this draw's shape-key weights and switches the bound {@code program}'s morphing on (OpenMason #171);
     * false (nothing done) for a model without morph targets. Weights: the appearance's (a graph body's read-back),
     * else - for a clip-posed draw - the named clips' morph tracks at the clip time ({@link ModelPoseSolver#morphWeights},
     * the same fold as the joints), else the targets' defaults.
     */
    private boolean beginMorphs(ShaderProgram program, VariantGpu gpu, EntityGeometry geometry, EntityAsset asset,
                                AnimState anim, ModelAppearance appearance) {
        if (!gpu.mesh.hasMorphs()) return false;
        float[] weights = appearance != null ? appearance.morphWeights() : null;
        if (weights == null && anim != null) {
            clipMorphWeights = ModelPoseSolver.morphWeights(geometry, SbePoseSolver.clipLayers(asset, anim),
                    clipMorphWeights);
            weights = clipMorphWeights;
        }
        return gpu.mesh.beginMorphs(program, weights);
    }

    /** Every part's untextured batches (flat / wireframe passes; skinning already bound). */
    private static void drawUntexturedParts(EntityGeometry geometry, SbeDrawPlan plan, ModelAppearance appearance) {
        java.util.List<EntityPart> parts = geometry.parts();
        for (int i = 0; i < parts.size(); i++) {
            if (appearance != null && !appearance.partVisible(i)) continue;
            for (IndexedDrawBatch batch : plan.forPart(parts.get(i)).untextured()) {
                GL11.glDrawElements(GL11.GL_TRIANGLES, batch.indexCount(),
                        GL11.GL_UNSIGNED_INT, batch.byteOffset());
            }
        }
    }

    /**
     * Pushes the per-frame lighting environment to the (bound) entity shader:
     * the sky's ambient + key light direction (sun, or moon at night), the sampled sky light at the entity's
     * position (so mobs darken in caves and at night), and this frame's shadow
     * cascade state. Falls back to fully lit outside the world pipeline.
     */
    private void applyEnvironmentLighting(float entityLight, float glow) {
        com.stonebreak.world.TimeOfDay timeOfDay = com.stonebreak.core.Game.getTimeOfDay();
        if (timeOfDay != null) {
            shader.setFloat("u_ambientLight", com.stonebreak.rendering.lighting.SceneLight.ambient());
            shader.setVec3("u_sunDirection", com.stonebreak.rendering.lighting.SceneLight.keyDirection());
        } else {
            shader.setFloat("u_ambientLight", 1.0f);
            shader.setVec3("u_sunDirection", new Vector3f(0.4f, 0.8f, 0.4f).normalize());
        }
        shader.setFloat("u_entityLight", entityLight);
        shader.setFloat("u_selfGlow", glow);
        com.stonebreak.rendering.lighting.DynamicLights.applyTo(shader);
        if (shadowMapRenderer != null) {
            shadowMapRenderer.applyToShader(shader);
        }
    }

    /**
     * Pushes the fixed UI preview rig to the (bound) entity shader: full ambient,
     * a camera-relative key light, and every world-driven term switched off —
     * no time of day, no sky-light probe, no torches, no sun or torch shadows.
     */
    private void applyUiPreviewLighting(Matrix4f viewMatrix) {
        shader.setFloat("u_ambientLight", UI_PREVIEW_AMBIENT);
        shader.setVec3("u_sunDirection", uiPreviewKeyLight(viewMatrix, scratchInverseView, scratchKeyLight));
        shader.setFloat("u_entityLight", 1.0f);
        shader.setFloat("u_selfGlow", selfGlow);
        com.stonebreak.rendering.lighting.DynamicLights.applyNoneTo(shader);
        com.openmason.engine.rendering.shadow.ShadowUniforms.applyDisabled(shader,
                com.stonebreak.rendering.gameWorld.shadow.ShadowMapRenderer.SHADOW_TEXTURE_UNIT);
    }

    /**
     * The UI key light in world space (toward the light, unit length): the
     * camera-space {@link #UI_PREVIEW_KEY_LIGHT_VIEW} rotated by the inverse view.
     */
    static Vector3f uiPreviewKeyLight(Matrix4f viewMatrix, Matrix4f scratch, Vector3f out) {
        out.set(UI_PREVIEW_KEY_LIGHT_VIEW);
        if (viewMatrix == null) return out;
        return scratch.set(viewMatrix).invert().transformDirection(out).normalize();
    }

    /** Extra flat brightness (0 = none) applied to subsequent draws; see {@code u_selfGlow}. */
    private float selfGlow = 0f;

    public void setSelfGlow(float glow) {
        this.selfGlow = Math.max(0f, glow);
    }

    /**
     * Sky-light probe at the entity's mid-body. Fully lit when the world (or the
     * entity's chunk) isn't available so entities are never mysteriously black.
     */
    public static float sampleEntityLight(com.stonebreak.world.World world, org.joml.Vector3dc position) {
        if (world == null || position == null) {
            return 1.0f;
        }
        try {
            com.stonebreak.world.lighting.WorldLightingContext ctx =
                    new com.stonebreak.world.lighting.WorldLightingContext(world);
            return com.openmason.engine.voxel.lighting.VertexLightSampler.samplePointSky(
                    ctx, (float) position.x(), (float) position.y() + 0.5f, (float) position.z());
        } catch (Exception ignored) {
            return 1.0f;
        }
    }

    /** Returns the variant's GPU resources, uploading the asset on first use. */
    private VariantGpu resolveVariantGpu(EntityAsset asset, String variantName) {
        Map<String, VariantGpu> variants = assetGpu.get(asset);
        if (variants == null) {
            variants = new HashMap<>();
            for (Map.Entry<String, EntityGeometry> e : asset.variants().entrySet()) {
                variants.put(e.getKey(), uploadVariant(e.getValue()));
            }
            assetGpu.put(asset, variants);
        }
        if (variantName != null) {
            for (Map.Entry<String, VariantGpu> e : variants.entrySet()) {
                if (e.getKey().equalsIgnoreCase(variantName)) {
                    return e.getValue();
                }
            }
        }
        return variants.get(EntityAsset.DEFAULT_VARIANT);
    }

    private VariantGpu uploadVariant(EntityGeometry geometry) {
        VariantGpu gpu = new VariantGpu();
        gpu.drawPlan = new SbeDrawPlan(geometry);

        // The engine mesh (tracked under ENTITY_MESH): positions on attribute 0, UVs on 1, the skin's per-vertex
        // influence ranges on 2 + its influence buffer texture (rig ABI 3, any number of influences; rigid parts:
        // their joint at weight 1), and the corner normals on 4 (none = every corner flat).
        gpu.mesh = new ModelGpuMesh(false, GpuMemoryTracker.Category.ENTITY_MESH);
        gpu.mesh.upload(geometry.vertices(), geometry.texCoords(), geometry.indices());
        gpu.mesh.updateSkin(geometry.rig().packed());
        gpu.mesh.updateNormals(geometry.normals());
        // Shape keys (#171): record ranges on attribute 3 + delta / normal / weight buffer textures (none = absent).
        gpu.mesh.updateMorphs(geometry.morphs());

        // OMO files can retain many unused editor materials. Only upload the
        // textures actually referenced by this geometry's textured batches.
        for (int materialId : gpu.drawPlan.materialIds()) {
            MaterialImage image = geometry.materials().get(materialId);
            gpu.materialTextures.put(materialId, uploadTexture(image));
            if (image.baseColor() != null) gpu.materialColors.put(materialId, image.baseColor());
        }
        return gpu;
    }

    private int uploadTexture(MaterialImage image) {
        int textureId = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, textureId);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);

        ByteBuffer pixels = memAlloc(image.rgba().length);
        pixels.put(image.rgba()).flip();
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8,
                image.width(), image.height(), 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        memFree(pixels);

        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);

        long bytes = (long) image.width() * image.height() * 4L;
        GpuMemoryTracker.getInstance().track(GpuMemoryTracker.Category.TEXTURE_ATLAS, bytes);
        trackedTextureBytes += bytes;
        return textureId;
    }

    /** Release all GPU resources. */
    public void cleanup() {
        if (!initialized) return;
        if (shader != null) {
            shader.cleanup();
        }
        if (wireShader != null) {
            wireShader.cleanup();
        }
        forgetModels();
        paletteTexture.close();
        instanceLight.close();
        initialized = false;
    }

    /** Frees every uploaded model; one that is drawn again uploads again. GL thread. */
    public void forgetModels() {
        for (Map<String, VariantGpu> variants : assetGpu.values()) {
            for (VariantGpu gpu : variants.values()) {
                gpu.mesh.close();
                for (int textureId : gpu.materialTextures.values()) {
                    GL11.glDeleteTextures(textureId);
                }
            }
        }
        assetGpu.clear();
        if (trackedTextureBytes > 0) {
            GpuMemoryTracker.getInstance()
                    .untrack(GpuMemoryTracker.Category.TEXTURE_ATLAS, trackedTextureBytes);
            trackedTextureBytes = 0;
        }
    }
}
