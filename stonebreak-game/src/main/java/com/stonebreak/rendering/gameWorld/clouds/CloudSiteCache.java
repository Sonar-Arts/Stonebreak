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
 * The cloud site cache (2026-11-21): the clouds' columns on an engine {@link ColumnCache}. Every cloud sample (each view
 * step, each of its sun steps) used to resolve its column from scratch: terrain relief, local weather, the bicubic cloud
 * map and the terrain flow, 7 to 11 texture reads, about 80% of a sample's reads, for values that do not change with
 * height. Once per frame the column ({@code cloudSiteAt}) is resolved on two render-space grids around the camera, and
 * the march reads a site with one bilinear tap per texture ({@code cloudSiteCached} in cloud_shape.glsl):
 * <ul>
 *   <li>near: texels of {@value #NEAR_TEXEL} blocks (+-2048 blocks), finer than a half-resolution pixel's footprint
 *       out there;</li>
 *   <li>far: texels of {@value #FAR_TEXEL} blocks (+-6144, past the clouds' fade distance), the cloud map's own cell
 *       size. Every {@value #FAR_EVERY} frames: the wind moves the clouds well under a block in that time.</li>
 * </ul>
 * A = bottom, top, density, wetness; B = terrain-flow shift, anvil mass, anvil mass * top; C = anvil amount, anvil top,
 * curl xz; D = how far an inversion has levelled the column into a deck, and whether its cloud is growing or fading. The noise
 * that carves the body is still read per sample, at full detail, so the clouds keep every billow; only the smooth column is interpolated.
 *
 * <p>B's mips blur the storms' mass, which the second pass reads smoothly into C's anvils together with the column's curl
 * noise, so a sample reads its anvil and curl with one tap (measured: per-sample anvil taps cost 0.85 ms and the
 * per-sample curl fetch 0.33 ms in a storm view from above, more than the cache saved). (Empty-space skipping over A's
 * density mips was tried and removed: 8-15% slower in fair weather.)</p>
 *
 * <p>Grids are in the unleaned field (the cloud at the shear pivot); a sample at height y reads the cache at its leaned
 * position. {@code -Dstonebreak.cloudSiteCache=off} takes the exact path everywhere (no anvils then: they are built from
 * the cache). GL thread only.</p>
 */
final class CloudSiteCache {

    private static final boolean ENABLED = !"off".equalsIgnoreCase(System.getProperty("stonebreak.cloudSiteCache", "on"));
    /** Texels per grid side. */
    private static final int SIZE = 1024;
    private static final float NEAR_TEXEL = 4f;
    private static final float FAR_TEXEL = 12f;
    private static final int FAR_EVERY = 4;
    /** The coarsest mip the anvils read (4 near, 2 far), and the texels a cell of it spans: grids move by those. */
    private static final int MAX_LEVEL = 4;
    private static final int SNAP = 1 << MAX_LEVEL;

    private static final int[] UNITS = {CloudUniforms.SITE_CACHE_A_TEXTURE_UNIT, CloudUniforms.SITE_CACHE_B_TEXTURE_UNIT,
            CloudUniforms.SITE_CACHE_C_TEXTURE_UNIT, CloudUniforms.SITE_CACHE_D_TEXTURE_UNIT};

    private final ColumnCache columns = ENABLED ? new ColumnCache(SIZE,
            List.of(new Grid(NEAR_TEXEL, SNAP, 1), new Grid(FAR_TEXEL, SNAP, FAR_EVERY)),
            List.of(new Pass(load("/shaders/clouds/cloud_site_columns.glsl"), List.of(
                            new Target(Format.RGBA16F, 0, -1),
                            new Target(Format.RGBA16F, MAX_LEVEL, CloudUniforms.SITE_CACHE_B_TEXTURE_UNIT))),
                    new Pass(load("/shaders/clouds/cloud_anvil_columns.glsl"), List.of(
                            new Target(Format.RGBA16F, 0, -1), new Target(Format.RGBA8, 0, -1))))) : null;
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
        for (int pass = 0; pass < 2; pass++) {
            ShaderProgram program = columns.program(pass);
            program.bind();
            uniforms.applyTo(program);
            uniforms.applyShapeTo(program);
            setGrid(program);
        }
        columns.program(1).unbind();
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
