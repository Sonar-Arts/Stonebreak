package com.stonebreak.rendering.gameWorld.clouds;

import com.openmason.engine.diagnostics.GpuMemoryTracker;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.rendering.shaders.ShaderResourceLoader;
import com.openmason.engine.rendering.volume.ColumnCache;
import com.openmason.engine.rendering.volume.StreamedMap;
import org.joml.Vector2f;
import org.joml.Vector3f;

import java.util.List;

/**
 * The cloud-shadow column cache (2026-11-20) on an engine {@link ColumnCache}. A cloud shadow is a ring of eight taps per
 * lit pixel, and every tap was a full cloud-column lookup (terrain relief, weather, bicubic cloud map, terrain flow):
 * measured ~1 ms of GPU per frame on the LOD rings alone, ~30% of the frame rate under clouds. Once per frame the same
 * column - the values a tap needs: reach, base and sigma * clip at the cloud layer - is resolved on a render-space grid
 * around where nearby pixels' taps land, and the world shader's taps read it with one bilinear fetch
 * ({@code cloud_shadow.glsl}).
 *
 * <p>Only past the detail terrain ({@code near}: the render distance + 64 blocks, at least 192, cross-faded over
 * {@value #BLEND_BLOCKS}): near the ground terrain relief and flow vary the column faster than the grid follows (measured
 * up to ~0.1 of the shadow on near cliffs), and the cost was in the LOD rings anyway. Same picture far out: the per-pixel
 * geometry (sun-ray projection, penumbra ring, Beer-Lambert path through the column) is unchanged; only the column's three
 * values are interpolated over {@value #TEXEL_BLOCKS}-block texels, finer than the cloud map's own texels and well inside
 * the penumbra (radius >= 3 blocks). Taps outside the grid take the exact path.
 * {@code -Dstonebreak.cloudShadowCache=off} disables it; the world shader's {@code -Dstonebreak.debugShade=16} shows
 * |cached - exact| (red, x10) per pixel. GL thread only.
 */
public final class CloudShadowCache {

    private static final boolean ENABLED = !"off".equalsIgnoreCase(System.getProperty("stonebreak.cloudShadowCache", "on"));
    /** Texels per side (RGBA16F: 8 MiB at 1024). */
    private static final int SIZE = Integer.getInteger("stonebreak.cloudShadowCache.size", 1024);
    /** Blocks per texel: SIZE x TEXEL covers +-2048 blocks around the centre. */
    private static final float TEXEL_BLOCKS = 4f;
    /** Texture unit the receivers sample it on (clear of 5-17, see CloudUniforms). */
    public static final int TEXTURE_UNIT = 18;
    /** How far the centre follows the sun-ray projection (low sun: the rest takes the exact path). */
    private static final float MAX_SHIFT = 1024f;
    /** Cross-fade from the exact shadow to the cache (blocks). */
    private static final float BLEND_BLOCKS = 64f;
    /** Exact at least this far (blocks), whatever the render distance. */
    private static final float MIN_NEAR_BLOCKS = 192f;

    private final ColumnCache columns = ENABLED ? new ColumnCache(SIZE, List.of(new ColumnCache.Grid(TEXEL_BLOCKS, 1, 1)),
            List.of(new ColumnCache.Pass(load("/shaders/clouds/cloud_shadow_columns.glsl"),
                    List.of(new ColumnCache.Target(StreamedMap.Format.RGBA16F, 0, -1))))) : null;
    private final long bytes = ENABLED ? columns.gpuBytes() : 0;
    private boolean valid;
    private final Vector2f origin = new Vector2f();
    private final Vector3f eye = new Vector3f();
    private float near;

    public CloudShadowCache() {
        GpuMemoryTracker.getInstance().track(GpuMemoryTracker.Category.OTHER, bytes);
    }

    /**
     * Rebuilds the cache for this frame. Call after the cloud uniforms were prepared ({@code CloudRenderer.prepareFrame})
     * and before any receiver is set up; {@code renderCam} = the camera in render space. Leaves no program bound.
     */
    public void build(CloudUniforms uniforms, Vector3f renderCam, float detailRadiusBlocks) {
        valid = false;
        eye.set(renderCam);
        near = Math.max(MIN_NEAR_BLOCKS, detailRadiusBlocks + 64f);
        if (!ENABLED || !uniforms.shadowsActive()) {
            return;
        }
        Vector3f sun = uniforms.sunDirection();
        if (sun.y < 0.05f) {
            return;   // the receivers skip cloud shadows below this sun height anyway
        }
        // Centre: where the camera's own sun ray crosses the cloud layer (nearby pixels' taps land around it).
        float rise = Math.max(CloudUniforms.shadowY() - renderCam.y, 0f);
        float sx = sun.x * rise / sun.y, sz = sun.z * rise / sun.y;
        float len = (float) Math.sqrt(sx * sx + sz * sz);
        if (len > MAX_SHIFT) {
            sx *= MAX_SHIFT / len;
            sz *= MAX_SHIFT / len;
        }
        columns.place(renderCam.x + sx, renderCam.z + sz);
        origin.set(columns.cornerX(0), columns.cornerZ(0));
        ShaderProgram program = columns.program(0);
        program.bind();
        uniforms.applyTo(program);
        program.setBool("u_cloudCacheEnabled", false);   // the builder itself evaluates the exact column
        program.unbind();
        columns.draw();
        valid = true;
    }

    /** Binds the cache (when built this frame) for a BOUND receiver shader; otherwise turns its use off. */
    public void applyTo(ShaderProgram receiver) {
        receiver.setBool("u_cloudCacheEnabled", valid);
        if (!valid) {
            return;
        }
        CloudUniforms.bindTexture(TEXTURE_UNIT, columns.texture(0));
        receiver.setInt("u_cloudShadowCache", TEXTURE_UNIT);
        receiver.setVec2("u_cloudCacheOrigin", origin);
        receiver.setFloat("u_cloudCacheInvSpan", 1f / (SIZE * TEXEL_BLOCKS));
        receiver.setFloat("u_cloudCacheHalfTexel", 0.5f / SIZE);
        receiver.setVec3("u_cloudCacheEye", eye);
        receiver.setFloat("u_cloudCacheNear", near);
        receiver.setFloat("u_cloudCacheBlend", BLEND_BLOCKS);
    }

    /** Lambda (not a method reference) so the caller-sensitive lookup happens in this module. */
    @SuppressWarnings("Convert2MethodRef")
    private static String load(String path) {
        return ShaderResourceLoader.load(path, p -> CloudShadowCache.class.getResourceAsStream(p));
    }

    public void cleanup() {
        if (columns != null) columns.close();
        GpuMemoryTracker.getInstance().untrack(GpuMemoryTracker.Category.OTHER, bytes);
        valid = false;
    }
}
