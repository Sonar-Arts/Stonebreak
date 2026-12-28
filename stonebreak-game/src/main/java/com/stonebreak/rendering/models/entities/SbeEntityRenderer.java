package com.stonebreak.rendering.models.entities;

import com.openmason.engine.diagnostics.GpuMemoryTracker;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.entity.model.EntityPart;
import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rendering.debug.DebugDraw;
import com.openmason.engine.rendering.debug.DebugStyle;
import com.openmason.engine.rendering.model.draw.MaterialTextures;
import com.openmason.engine.rendering.model.draw.ModelAppearance;
import com.openmason.engine.rendering.model.draw.ModelDrawPlan;
import com.openmason.engine.rendering.model.draw.ModelGpuMesh;
import com.openmason.engine.rendering.model.draw.ModelLighting;
import com.openmason.engine.rendering.model.draw.ModelPoseSolver;
import com.openmason.engine.rendering.model.draw.ModelRenderer;
import com.openmason.engine.rendering.model.draw.ModelShaderExtension;
import com.openmason.engine.rendering.model.draw.UploadedModel;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.rendering.shaders.ShaderResourceLoader;
import com.openmason.engine.rendering.shadow.ShadowUniforms;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.voxel.terrain.ShadowPass;
import com.stonebreak.core.Game;
import com.stonebreak.mobs.sbe.AnimState;
import com.stonebreak.rendering.gameWorld.shadow.ShadowMapRenderer;
import com.stonebreak.rendering.lighting.DynamicLights;
import com.stonebreak.rendering.lighting.LightProfile;
import com.stonebreak.rendering.lighting.SceneLight;
import com.stonebreak.rendering.lighting.TorchLight;
import com.stonebreak.world.World;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Draws SBE models through the engine's model pass ({@link ModelRenderer}, OpenMason #184), the one the editor draws them
 * with. It knows nothing of any entity type: callers bring the asset, a variant, a pose (a named state at a time, or a
 * palette their animation graph filled) and a transform.
 *
 * <p>What is the game's: the frame's light, fog and shadows ({@link #environment}), a creature's {@link Look} and the
 * GLSL behind it ({@code shaders/world/model_host.glsl}), the sky light at a model, the UI preview rig.
 *
 * <p>Models are uploaded on their first draw. GL thread only. Owned and driven by {@link EntityRenderer}.
 */
public final class SbeEntityRenderer {

    private static final ModelShaderExtension SHADING = new ModelShaderExtension(
            "#define MODEL_HOST_FINISH\n",
            ShaderResourceLoader.load("/shaders/world/model_host.glsl", p -> SbeEntityRenderer.class.getResourceAsStream(p)),
            ShadowMapRenderer.SHADOW_TEXTURE_UNIT);
    /** The key light of a scene without a time of day. */
    private static final Vector3fc DAYLESS_KEY_LIGHT = new Vector3f(0.4f, 0.8f, 0.4f).normalize();
    private static final Vector3fc NO_CAMERA = new Vector3f();
    private static final Vector3f NO_FILL = new Vector3f();

    private final ModelRenderer models = new ModelRenderer(SHADING);

    /** Sun-shadow state provider; null outside the world pipeline (UI previews). */
    private ShadowMapRenderer shadowMapRenderer;

    /** Wires the cascaded-shadow state used when rendering entities in the world. */
    public void setShadowMapRenderer(ShadowMapRenderer renderer) {
        this.shadowMapRenderer = renderer;
    }

    /** True while UI previews draw; see {@link #setUiPreviewLighting}. */
    private boolean uiPreviewLighting;

    /**
     * Switches textured draws between the world's lighting (time of day, sky light, torches, sun shadows, fog) and the
     * engine's preview rig ({@link ModelLighting#preview}). Previews (character creation, character sheet, glossary) draw
     * over the UI, so the world's day/night must not reach them.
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
    public record Look(float bodyAlpha, float shimmer, Set<String> glowParts, float glowAlpha) {
        public static final Look NONE = new Look(1f, 0f, Set.of(), 1f);

        boolean isTranslucent() {
            return bodyAlpha < 1f || glowAlpha < 1f;
        }

        /** Four numbers a part, as {@code model_host.glsl} reads them; null = as authored. */
        private float[] perPart(EntityGeometry geometry) {
            if (this == NONE) return null;
            List<EntityPart> parts = geometry.parts();
            float[] out = new float[parts.size() * 4];
            for (int p = 0; p < parts.size(); p++) {
                boolean glows = glowParts.contains(parts.get(p).name());
                out[p * 4] = glows ? glowAlpha : bodyAlpha;
                out[p * 4 + 1] = glows ? 1f : 0f;
                out[p * 4 + 2] = glows ? 0f : shimmer;
            }
            return out;
        }
    }

    private Look look = Look.NONE;

    /** Sets the {@link Look} of the next draws; callers reset it to {@link Look#NONE} after. */
    public void setLook(Look look) {
        this.look = look != null ? look : Look.NONE;
    }

    /** Extra flat brightness (0 = none) of the next draws: a torch is lit by its flame. */
    private float selfGlow = 0f;

    public void setSelfGlow(float glow) {
        this.selfGlow = Math.max(0f, glow);
    }

    /** The torchlight on every side of the next draws, whichever way they face (see {@link #withTorchFill}). */
    private final Vector3f torchFill = new Vector3f();

    /**
     * Runs {@code draws} with {@code share} of a torch's radiance on every side, on top of the frame's lights: for a
     * torch in someone's hand and the body holding it ({@link TorchLight#HOLDER_FILL}). Daylight suppresses it as it
     * does the torches' own light.
     */
    void withTorchFill(float share, Runnable draws) {
        LightProfile torch = TorchLight.PROFILE;
        torchFill.set(torch.red(), torch.green(), torch.blue()).mul(torch.peak() * share);
        try {
            draws.run();
        } finally {
            torchFill.zero();
        }
    }

    /** Posed joints of the draw in flight. */
    private final JointPalette palette = new JointPalette();

    /** What is on the GPU, by identity: every variant's geometry is a singleton of its cached asset. */
    private final Map<EntityGeometry, UploadedModel> uploaded = new IdentityHashMap<>();

    /** Initialize the shaders. Must run on the GL thread. */
    public void initialize() {
        models.initialize();
    }

    // ─── One model ───────────────────────────────────────────────────────────────────────────────────

    /**
     * Draws one model, textured and lit.
     *
     * @param asset         decoded SBE asset
     * @param variantName   appearance variant (case-insensitive; unknown → default)
     * @param stateName     SBE animation-state name (unknown/null → rest pose)
     * @param animationTime elapsed clip time in seconds
     * @param position      world position the model origin is placed at
     * @param yawDegrees    Y-axis rotation in degrees
     * @param world         for the sky light at the model (may be null: fully lit)
     * @param cameraPos     world position fog is measured from (null: no fog)
     */
    public void render(EntityAsset asset, String variantName, String stateName, float animationTime, Vector3f position,
                       float yawDegrees, Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix, World world,
                       Vector3dc cameraPos) {
        render(asset, variantName, AnimState.single(stateName, animationTime),
                SbePoseSolver.baseMatrix(position, yawDegrees, scale), viewMatrix, projectionMatrix, world, cameraPos, 0f, 0f);
    }

    /** {@link #render(EntityAsset, String, String, float, Vector3f, float, Vector3f, Matrix4f, Matrix4f, World, Vector3dc)}
     *  at a double world position, made camera-relative in double. */
    public void render(EntityAsset asset, String variantName, String stateName, float animationTime, Vector3dc position,
                       float yawDegrees, Vector3f scale, Matrix4f viewMatrix, Matrix4f projectionMatrix, World world,
                       Vector3dc cameraPos) {
        render(asset, variantName, AnimState.single(stateName, animationTime),
                SbePoseSolver.baseMatrix(position, yawDegrees, scale), viewMatrix, projectionMatrix, world, cameraPos, 0f, 0f);
    }

    /**
     * Draws one model under any render-space base transform, playing {@code anim}'s base clip and overlays (null = rest),
     * its head turned by {@code headYawDeg} / {@code headPitchDeg} about the neck.
     */
    public void render(EntityAsset asset, String variantName, AnimState anim, Matrix4f baseMatrix, Matrix4f viewMatrix,
                       Matrix4f projectionMatrix, World world, Vector3dc cameraPos, float headYawDeg, float headPitchDeg) {
        render(asset, variantName, anim, baseMatrix, viewMatrix, projectionMatrix, world, cameraPos, headYawDeg, headPitchDeg,
                null);
    }

    /** .. with code-driven part rotations over the clip ({@link SbePoseSolver.PartOverrides}, may be null). */
    public void render(EntityAsset asset, String variantName, AnimState anim, Matrix4f baseMatrix, Matrix4f viewMatrix,
                       Matrix4f projectionMatrix, World world, Vector3dc cameraPos, float headYawDeg, float headPitchDeg,
                       SbePoseSolver.PartOverrides overrides) {
        UploadedModel model = modelOf(asset, variantName);
        if (model == null) return;
        EntityGeometry geometry = asset.geometryFor(variantName);
        SbePoseSolver.pose(geometry, asset, anim, baseMatrix, headYawDeg, headPitchDeg, overrides, palette);
        lit(model, geometry, palette, null, withClipWeights(model, geometry, asset, anim), baseMatrix, viewMatrix,
                projectionMatrix, world, cameraPos, ModelRenderer.Extras.PLAIN);
    }

    /** Draws one sprite {@code t} (0 .. 1) of the way into another: the model of an engine {@code SpriteTransition}. */
    public void renderTransition(EntityAsset asset, float t, Matrix4f baseMatrix, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                                 World world, Vector3dc cameraPos) {
        UploadedModel model = modelOf(asset, EntityAsset.DEFAULT_VARIANT);
        if (model == null) return;
        EntityGeometry geometry = asset.geometryFor(EntityAsset.DEFAULT_VARIANT);
        SbePoseSolver.pose(geometry, asset, null, baseMatrix, 0f, 0f, null, palette);
        lit(model, geometry, palette, null, null, baseMatrix, viewMatrix, projectionMatrix, world, cameraPos,
                Math.clamp(t, 0f, 1f));
    }

    /**
     * Draws a body posed ahead, in model space, by its animation graph, with its {@link ModelAppearance} (null = the plain
     * model): shape-key weights, hidden parts and groups.
     */
    public void renderPosed(EntityAsset asset, String variantName, JointPalette posed, Matrix4f baseMatrix,
                            Matrix4f viewMatrix, Matrix4f projectionMatrix, World world, Vector3dc cameraPos,
                            ModelAppearance appearance) {
        UploadedModel model = posed == null ? null : modelOf(asset, variantName);
        if (model == null) return;
        lit(model, asset.geometryFor(variantName), posed, baseMatrix, appearance, baseMatrix, viewMatrix, projectionMatrix,
                world, cameraPos, ModelRenderer.Extras.PLAIN);
    }

    private void lit(UploadedModel model, EntityGeometry geometry, JointPalette pose, Matrix4f base,
                     ModelAppearance appearance, Matrix4f place, Matrix4f viewMatrix, Matrix4f projectionMatrix, World world,
                     Vector3dc cameraPos, float transition) {
        // The base matrix is in render space; the sky-light probe looks blocks up in the world.
        float skyLight = uiPreviewLighting ? 1f
                : sampleEntityLight(world, RenderOrigin.toWorld(place.getTranslation(new Vector3f()), new org.joml.Vector3d()));
        models.drawLit(model.mesh(), model.plan(), model, pose, viewMatrix, projectionMatrix,
                lighting(viewMatrix, cameraPos, skyLight), this::environment,
                new ModelRenderer.Extras(base, appearance, look.perPart(geometry), look.isTranslucent(), transition));
    }

    /** The light of the draw: the world's at this moment, or the preview rig's. */
    private ModelLighting lighting(Matrix4f viewMatrix, Vector3dc cameraPos, float skyLight) {
        if (uiPreviewLighting) return ModelLighting.preview(viewMatrix).withSelfGlow(selfGlow);
        boolean day = Game.getTimeOfDay() != null;
        // The air between the eye and the model is the frame's fog block's (AtmosphereFog); without a camera there is none.
        return new ModelLighting(day ? SceneLight.ambient() : 1f, day ? SceneLight.keyDirection() : DAYLESS_KEY_LIGHT,
                skyLight, selfGlow, cameraPos != null,
                cameraPos != null ? RenderOrigin.toRender(cameraPos, new Vector3f()) : NO_CAMERA, ModelLighting.DEFAULT_BASE_COLOR);
    }

    /** The frame's torches and sun shadows on the bound shader; a UI preview has none of them. */
    private void environment(ShaderProgram shader) {
        if (uiPreviewLighting) {
            DynamicLights.applyNoneTo(shader);
        } else {
            DynamicLights.applyTo(shader);
        }
        if (uiPreviewLighting || shadowMapRenderer == null) {
            ShadowUniforms.applyDisabled(shader, ShadowMapRenderer.SHADOW_TEXTURE_UNIT);
        } else {
            shadowMapRenderer.applyToShader(shader);
        }
        shader.setVec3("u_torchFill", uiPreviewLighting ? NO_FILL : torchFill);
        shader.setFloat("u_time", Game.getInstance() != null ? Game.getInstance().getTotalTimeElapsed() : 0f);
    }

    /**
     * Sky-light probe at the entity's mid-body. Fully lit when the world (or the
     * entity's chunk) isn't available so entities are never mysteriously black.
     */
    public static float sampleEntityLight(World world, Vector3dc position) {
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

    /** The poses of an instanced draw, one after another; grow-only. */
    private Arena jointsArena = Arena.ofConfined();
    private MemorySegment joints = jointsArena.allocate(64 * 256, 16);
    private float[] lights = new float[128];

    /**
     * Draws every instance exactly as {@link #render} would draw it alone: the cost of a model is its state changes and
     * draw calls, not its triangles, so a room of chests costs little more than one. For models without shape keys: they
     * are drawn at rest (blocks have none).
     */
    public void renderInstances(EntityAsset asset, List<Instance> instances, Matrix4f viewMatrix, Matrix4f projectionMatrix,
                                Vector3dc cameraPos) {
        UploadedModel model = instances.isEmpty() ? null : modelOf(asset, EntityAsset.DEFAULT_VARIANT);
        if (model == null) return;
        EntityGeometry geometry = asset.geometryFor(EntityAsset.DEFAULT_VARIANT);
        if (lights.length < instances.size() * 2) lights = new float[instances.size() * 3];
        int each = 0;
        for (int i = 0; i < instances.size(); i++) {
            Instance one = instances.get(i);
            each = pose(geometry, asset, one);
            long at = 64L * each * i;
            room(at + 64L * each, at);
            if (one.kept != null) {
                MemorySegment.copy(one.kept, 0, joints, ValueLayout.JAVA_FLOAT, at, one.kept.length);
            } else {
                MemorySegment.copy(palette.nativeSkin(), 0, joints, at, 64L * each);
            }
            lights[i * 2] = one.light;
            lights[i * 2 + 1] = one.glow;
        }
        models.drawInstances(model.mesh(), model.plan(), model, joints, each, instances.size(), lights, viewMatrix,
                projectionMatrix, lighting(viewMatrix, cameraPos, 1f), this::environment);
    }

    private void room(long bytes, long used) {
        if (bytes <= joints.byteSize()) return;
        Arena larger = Arena.ofConfined();
        MemorySegment grown = larger.allocate(Math.max(bytes, joints.byteSize() * 2), 16);
        MemorySegment.copy(joints, 0, grown, 0, used);
        jointsArena.close();
        jointsArena = larger;
        joints = grown;
    }

    /** The instance's pose: in {@code one.kept} if it is kept, else in {@link #palette}. Returns its joints. */
    private int pose(EntityGeometry geometry, EntityAsset asset, Instance one) {
        if (one.kept != null) return one.kept.length / 16;
        SbePoseSolver.pose(geometry, asset, one.anim, one.base, 0f, 0f, null, palette);
        int count = palette.count();
        if (one.still) palette.skinBuffer().get(one.kept = new float[16 * count]);
        return count;
    }

    // ─── Shadow casters: the engine's shadow pass draws them, from the buffers uploaded here ─────────

    /** Gives a shadow caster this model in a pose computed ahead (see {@link #renderPosed}). */
    public void castPosed(ShadowPass pass, int caster, EntityAsset asset, String variantName, JointPalette posed,
                          Matrix4f baseMatrix, ModelAppearance appearance) {
        UploadedModel model = posed == null ? null : modelOf(asset, variantName);
        if (model == null) return;
        pass.addModel(caster, model.mesh(), model.plan().depthRanges(appearance), posed, baseMatrix,
                appearance != null ? appearance.morphWeights() : null);
    }

    /** Gives a shadow caster this model, posed by {@code anim} under {@code baseMatrix} (render space). */
    public void cast(ShadowPass pass, int caster, EntityAsset asset, String variantName, AnimState anim, Matrix4f baseMatrix) {
        UploadedModel model = modelOf(asset, variantName);
        if (model == null) return;
        EntityGeometry geometry = asset.geometryFor(variantName);
        SbePoseSolver.pose(geometry, asset, anim, baseMatrix, 0f, 0f, null, palette);
        ModelAppearance keyed = withClipWeights(model, geometry, asset, anim);
        pass.addModel(caster, model.mesh(), model.plan().depthRanges(null), palette, null,
                keyed != null ? keyed.morphWeights() : null);
    }

    /** Gives a shadow caster this model as {@link #renderInstances} draws {@code one}. */
    public void cast(ShadowPass pass, int caster, EntityAsset asset, Instance one) {
        UploadedModel model = modelOf(asset, EntityAsset.DEFAULT_VARIANT);
        if (model == null) return;
        int[] ranges = model.plan().depthRanges(null);
        pose(asset.geometryFor(EntityAsset.DEFAULT_VARIANT), asset, one);
        if (one.kept != null) pass.addModel(caster, model.mesh(), ranges, one.kept, null, null);
        else pass.addModel(caster, model.mesh(), ranges, palette, null, null);
    }

    // ─── Flat colour and debug shapes ───────────────────────────────────────────────────────────────────

    /**
     * Draws one model in one solid colour, by no light: an asset without textures yet. Geometry, animation and transforms
     * are {@link #render}'s.
     */
    public void renderColored(EntityAsset asset, String variantName, String stateName, float animationTime,
                              Vector3f position, float yawDegrees, Vector3f scale, Matrix4f viewMatrix,
                              Matrix4f projectionMatrix, Vector4f color) {
        renderColored(asset, variantName, AnimState.single(stateName, animationTime),
                SbePoseSolver.baseMatrix(position, yawDegrees, scale), viewMatrix, projectionMatrix, color, 0f, 0f);
    }

    /** .. under any render-space base transform. */
    public void renderColored(EntityAsset asset, String variantName, AnimState anim, Matrix4f baseMatrix,
                              Matrix4f viewMatrix, Matrix4f projectionMatrix, Vector4f color, float headYawDeg,
                              float headPitchDeg) {
        UploadedModel model = modelOf(asset, variantName);
        if (model == null) return;
        EntityGeometry geometry = asset.geometryFor(variantName);
        SbePoseSolver.pose(geometry, asset, anim, baseMatrix, headYawDeg, headPitchDeg, null, palette);
        models.drawFlat(model.mesh(), model.plan(), palette, viewMatrix, projectionMatrix, color,
                withClipWeights(model, geometry, asset, anim));
    }

    /** {@link #renderColored} in a pose computed ahead, with the body's appearance. */
    public void renderColoredPosed(EntityAsset asset, String variantName, JointPalette posed, Matrix4f baseMatrix,
                                   Matrix4f viewMatrix, Matrix4f projectionMatrix, Vector4f color,
                                   ModelAppearance appearance) {
        UploadedModel model = posed == null ? null : modelOf(asset, variantName);
        if (model == null) return;
        models.drawFlat(model.mesh(), model.plan(), posed, baseMatrix, viewMatrix, projectionMatrix, color, appearance);
    }

    /** The model's edges among {@code debug}'s shapes, at a double world position. */
    public void wireframe(DebugDraw debug, EntityAsset asset, String variantName, String stateName, float animationTime,
                          Vector3dc position, float yawDegrees, Vector3f scale, DebugStyle style) {
        UploadedModel model = modelOf(asset, variantName);
        if (model == null) return;
        EntityGeometry geometry = asset.geometryFor(variantName);
        AnimState anim = AnimState.single(stateName, animationTime);
        SbePoseSolver.pose(geometry, asset, anim, SbePoseSolver.baseMatrix(position, yawDegrees, scale), 0f, 0f, null, palette);
        models.wireframe(debug, model.mesh(), model.plan(), palette, null, renderOrigin(),
                withClipWeights(model, geometry, asset, anim), style);
    }

    /** {@link #wireframe} in a pose computed ahead, with the body's appearance (shape keys, hidden parts / groups). */
    public void wireframePosed(DebugDraw debug, EntityAsset asset, String variantName, JointPalette posed, Matrix4f base,
                               ModelAppearance appearance, DebugStyle style) {
        UploadedModel model = posed == null ? null : modelOf(asset, variantName);
        if (model == null) return;
        models.wireframe(debug, model.mesh(), model.plan(), posed, base, renderOrigin(), appearance, style);
    }

    /** What the poses here are relative to. */
    private static Vector3d renderOrigin() {
        return RenderOrigin.toWorld(new Vector3f(), new Vector3d());
    }

    /** Draws the frame's debug shapes, wire models included; the caller ends their frame. */
    public void drawDebug(DebugDraw debug, Matrix4f viewMatrix, Matrix4f projectionMatrix) {
        debug.draw(viewMatrix, projectionMatrix, renderOrigin(), models);
    }

    // ─── Cubes: what has no model ────────────────────────────────────────────────────────────────────

    private static final float[] PLAIN = {1f, 0f, 0f, 1f};
    private ModelGpuMesh cube;
    private ModelDrawPlan cubePlan;
    private int white;

    /**
     * Draws a unit cube around the origin of {@code base} in one colour, r g b a: lit by the world like any entity, or
     * {@code emissive}, in its own colour and no fog but the Shade's. Blending and depth writes are the caller's.
     */
    void renderCube(Matrix4f base, float[] rgba, boolean emissive, Matrix4f viewMatrix, Matrix4f projectionMatrix, World world,
                    Vector3dc cameraPos) {
        if (!models.isInitialized()) return;
        if (cube == null) makeCube();
        MaterialTextures colour = new MaterialTextures() {
            @Override
            public int textureFor(int materialId) {
                return white;
            }

            @Override
            public float[] baseColorFor(int materialId) {
                return rgba;
            }
        };
        float skyLight = emissive ? 1f
                : sampleEntityLight(world, RenderOrigin.toWorld(base.getTranslation(new Vector3f()), new org.joml.Vector3d()));
        models.drawLit(cube, cubePlan, colour, JointPalette.single(base), viewMatrix, projectionMatrix,
                lighting(viewMatrix, cameraPos, skyLight), this::environment,
                new ModelRenderer.Extras(null, null, emissive ? PLAIN : null, false));
    }

    private void makeCube() {
        float[] corners = new float[24];
        for (int c = 0; c < 8; c++) {
            for (int axis = 0; axis < 3; axis++) corners[c * 3 + axis] = (c >> axis & 1) - 0.5f;
        }
        int[] indices = {4, 5, 7, 4, 7, 6, 1, 0, 2, 1, 2, 3, 0, 4, 6, 0, 6, 2, 5, 1, 3, 5, 3, 7, 6, 7, 3, 6, 3, 2, 0, 1, 5, 0, 5, 4};
        ModelDrawPlan.Sorted sorted = ModelDrawPlan.materialSorted(indices, new int[12]);
        cube = new ModelGpuMesh(false, GpuMemoryTracker.Category.ENTITY_MESH);
        cube.upload(corners, new float[16], sorted.indices());
        cubePlan = sorted.plan();
        white = SolidColorTexture.create(255, 255, 255, 255);
    }

    // ─── What is on the GPU ──────────────────────────────────────────────────────────────────────────

    /** The weights the clips of {@code anim} give the model's shape keys, or null when it has none. */
    private ModelAppearance withClipWeights(UploadedModel model, EntityGeometry geometry, EntityAsset asset, AnimState anim) {
        if (!model.mesh().hasMorphs() || anim == null) return null;
        clipWeights = ModelPoseSolver.morphWeights(geometry, SbePoseSolver.clipLayers(asset, anim), clipWeights);
        return clipAppearance.setMorphWeights(clipWeights);
    }

    private float[] clipWeights;
    private final ModelAppearance clipAppearance = new ModelAppearance();

    /** The uploaded variant (an unknown one is the default), or null when there is nothing to draw. */
    private UploadedModel modelOf(EntityAsset asset, String variantName) {
        EntityGeometry geometry = asset == null || !models.isInitialized() ? null : asset.geometryFor(variantName);
        return geometry == null ? null : uploaded.computeIfAbsent(geometry, UploadedModel::upload);
    }

    /** Frees every uploaded model; one that is drawn again uploads again. GL thread. */
    public void forgetModels() {
        uploaded.values().forEach(UploadedModel::close);
        uploaded.clear();
    }

    /** Release all GPU resources. */
    public void cleanup() {
        if (!models.isInitialized()) return;
        forgetModels();
        if (cube != null) {
            cube.close();
            cube = null;
            SolidColorTexture.delete(white);
        }
        models.cleanup();
    }
}
