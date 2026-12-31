package com.stonebreak.rendering.gameWorld.clouds;

import com.openmason.engine.diagnostics.GpuMemoryTracker;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.rendering.shaders.ShaderResourceLoader;
import com.openmason.engine.rendering.volume.ColumnCache;
import com.openmason.engine.rendering.volume.ColumnCache.Grid;
import com.openmason.engine.rendering.volume.ColumnCache.Pass;
import com.openmason.engine.rendering.volume.ColumnCache.Target;
import com.openmason.engine.rendering.volume.StreamedMap.Format;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.List;

/**
 * The cloud site cache (2026-11-21): the clouds' columns on an engine {@link ColumnCache}. Resolving a column from its
 * maps takes 13 texture reads, for values that do not change with height, and every step of the march needs one. So once
 * per frame the column ({@code cloudSiteAt}) is resolved on two render-space grids around the camera, and the march
 * reads it with two taps ({@code cloudSiteCached} in cloud_shape.glsl):
 * <ul>
 *   <li>near: texels of {@value #NEAR_TEXEL} blocks (+-2048 blocks), finer than a half-resolution pixel's footprint
 *       out there;</li>
 *   <li>far: texels of {@value #FAR_TEXEL} blocks (+-6144, past the clouds' fade distance), the pattern's own cell
 *       size. Every {@value #FAR_EVERY} frames: the wind moves the clouds well under a block in that time.</li>
 * </ul>
 * A = cover, bottom, top, rain cloud; B = storm less deck, the covers of the middle and the high layer, storms near.
 *
 * <p>The grids are the cloud at the shear's pivot; a sample at height y reads where the wind carried it from.
 * {@code -Dstonebreak.cloudSiteCache=off} resolves every sample from the maps. GL thread only.</p>
 */
final class CloudSiteCache {

    private static final boolean ENABLED = !"off".equalsIgnoreCase(System.getProperty("stonebreak.cloudSiteCache", "on"));
    /** Texels per grid side. */
    private static final int SIZE = 1024;
    private static final float NEAR_TEXEL = 4f;
    private static final float FAR_TEXEL = 12f;
    private static final int FAR_EVERY = 4;
    private static final int[] UNITS = {CloudUniforms.SITE_CACHE_A_TEXTURE_UNIT, CloudUniforms.SITE_CACHE_B_TEXTURE_UNIT};

    private final ColumnCache columns = ENABLED ? new ColumnCache(SIZE,
            List.of(new Grid(NEAR_TEXEL, 1, 1), new Grid(FAR_TEXEL, 1, FAR_EVERY)),
            List.of(new Pass(load("/shaders/clouds/cloud_site_columns.glsl"), List.of(
                    new Target(Format.RGBA16F, 0, -1), new Target(Format.RGBA16F, 0, -1))))) : null;
    private final long bytes = ENABLED ? columns.gpuBytes() : 0;
    private final Vector4f origin = new Vector4f();
    private final Vector2f span = new Vector2f(SIZE * NEAR_TEXEL, SIZE * FAR_TEXEL);

    CloudSiteCache() {
        GpuMemoryTracker.getInstance().track(GpuMemoryTracker.Category.OTHER, bytes);
    }

    /**
     * Rebuilds the cache around {@code renderCam} (render space). Call after the cloud uniforms were prepared and
     * before the march. Leaves no program bound.
     */
    void build(CloudUniforms uniforms, Vector3f renderCam) {
        if (!ENABLED) return;
        columns.place(renderCam.x, renderCam.z);
        origin.set(columns.cornerX(0), columns.cornerZ(0), columns.cornerX(1), columns.cornerZ(1));
        ShaderProgram program = columns.program(0);
        program.bind();
        uniforms.applyTo(program);
        uniforms.applyShapeTo(program);
        uniforms.applyStormsTo(program);
        program.unbind();
        columns.draw();
    }

    /** Binds the cache for a BOUND march shader; otherwise turns its use off. */
    void applyTo(ShaderProgram receiver) {
        receiver.setBool("u_siteCacheOn", ENABLED);
        if (!ENABLED) return;
        for (int i = 0; i < UNITS.length; i++) CloudUniforms.bindTexture(UNITS[i], columns.texture(i));
        setGrid(receiver);
    }

    /** Unbinds the cache's textures from their units (after the march), so no later pass samples a stale cache. */
    void unbind() {
        for (int unit : UNITS) CloudUniforms.bindTexture(unit, 0);
    }

    private void setGrid(ShaderProgram s) {
        s.setVec4("u_siteCacheOrigin", origin);
        s.setVec2("u_siteCacheSpan", span);
        s.setFloat("u_siteCacheTexels", SIZE);
    }

    /** Lambda (not a method reference) so the caller-sensitive lookup happens in this module. */
    @SuppressWarnings("Convert2MethodRef")
    private static String load(String path) {
        return ShaderResourceLoader.load(path, p -> CloudSiteCache.class.getResourceAsStream(p));
    }

    void cleanup() {
        if (columns != null) columns.close();
        GpuMemoryTracker.getInstance().untrack(GpuMemoryTracker.Category.OTHER, bytes);
    }
}
