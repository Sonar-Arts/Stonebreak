package com.stonebreak.rendering.gameWorld.fastlod;

import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.stonebreak.rendering.gameWorld.ChunkFrustumCuller;
import com.stonebreak.rendering.gameWorld.water.WaterRenderer;
import com.stonebreak.world.fastlod.FastLodManager;
import com.stonebreak.world.fastlod.NodeGroups;
import com.stonebreak.world.fastlod.OctreeLod;
import com.stonebreak.world.operations.WorldConfiguration;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.ArrayList;
import java.util.List;

/**
 * Draws the coarse distant-terrain ring built by {@link FastLodManager}.
 * Runs between the detail opaque pass and the transparent/water pass,
 * reusing the already-bound world shader and texture atlas. LOD geometry is
 * authored in world space, so the caller's existing identity model matrix
 * is correct — no extra uniform work beyond resetting the water/pass state.
 *
 * <p>The manager pre-warms LOD nodes for chunks just inside the native render
 * disk (see {@link com.stonebreak.world.fastlod.FastLodBandPolicy}). Handover
 * between those nodes and full-detail chunks is a per-node crossfade rather
 * than a hard distance cut:
 * <ul>
 *   <li>Once the native chunk mesh at a node's column is on the GPU, the node
 *       dissolves out over ~{@code 1/FADE_OUT_PER_SEC} seconds via a
 *       screen-door dither in the world shader ({@code u_lodFade}) — no
 *       blending, so depth stays correct and the pass ordering is unchanged.
 *       The real chunk renders solid underneath for the whole fade, so the
 *       swap reads as a smooth sharpening instead of a pop.</li>
 *   <li>While the native mesh is still meshing/streaming, the preload node
 *       keeps drawing at full opacity — covering the hole that used to appear
 *       at the ring edge before the detail mesh landed.</li>
 *   <li>When the native chunk covering a node stops drawing — the column left
 *       the native disk, or the chunk unloaded / went back to meshing where it
 *       stands — the node snaps straight to solid. Nothing else draws that
 *       column anymore, so fading in would flash a gap.</li>
 *   <li>Fresh nodes at the far edge dissolve in instead of popping.</li>
 * </ul>
 *
 * <p>Every surviving node is then frustum-tested against its chunk footprint
 * and the mesh's exact Y bounds (tracked at build time) — the resident ring
 * surrounds the player on all sides, so typically well over half the nodes
 * are behind or beside the camera and skipping them cuts thousands of draw
 * calls per frame at large LOD ranges. Fade state still advances for culled
 * nodes so transitions don't stall while the player looks away.
 */
public final class FastLodRenderPass {

    /** Column readiness query — true once the native chunk mesh is uploaded. */
    @FunctionalInterface
    public interface NativeChunkTest {
        boolean isRenderable(int chunkX, int chunkZ);
    }

    /** Dissolve-out speed once the native chunk covers a node (~0.4 s). */
    static final float FADE_OUT_PER_SEC = 2.5f;
    /** Dissolve-in speed for fresh nodes and hole-cover reveals (~0.3 s). */
    static final float FADE_IN_PER_SEC = 3.5f;
    /**
     * Polygon offset for LOD terrain: a constant few depth units behind, no slope term. Native
     * ground it shares a plane with differs from it only by rounding, so units suffice; a slope
     * term pushed grazing tops back much further than the node-border foundation walls flush
     * with them, whose top edges then drew a dark grid along every node border.
     */
    static final float LOD_DEPTH_SLOPE = 0.0f;
    static final float LOD_DEPTH_UNITS = 4.0f;
    /** Clamp for frame delta so hitches don't teleport fades. */
    private static final float MAX_FRAME_DT = 0.1f;

    private final LodDepthPass depthPass;
    private long lastFrameNanos;

    public FastLodRenderPass(LodDepthPass depthPass) {
        this.depthPass = depthPass;
    }

    /** Crossfading region-resident nodes drawn individually after the batches. */
    private final List<FastLodManager.Entry> fadingRegionNodes = new ArrayList<>();
    private final RegionCull regionCull = new RegionCull();
    /** Dev A/B: {@code -Dstonebreak.fastlod.legacyLoop=true} = no coverage cache, no region pre-cull (pre-2026-11-20). */
    private static final boolean LEGACY_LOOP = Boolean.getBoolean("stonebreak.fastlod.legacyLoop");


    /**
     * Per-frame frustum classification of 16x16-chunk regions (full world height), cached in a window around the
     * player (2026-11-20: the per-node box tests were ~30% of FastLOD's render CPU at a 128-chunk ring; most nodes of
     * a wide ring lie in regions wholly outside a 70-90 degree frustum and now skip their own test). GL thread only.
     */
    static final class RegionCull {
        static final int OUTSIDE = 1, INSIDE = 2, PARTIAL = 3;
        private static final int SHIFT = 4;                 // 16 chunks per region side
        private static final int WINDOW = 64;               // regions per window side
        private final int[] state = new int[WINDOW * WINDOW];
        private final int[] frameOf = new int[WINDOW * WINDOW];
        private int frame;
        private int baseRx, baseRz;
        private ChunkFrustumCuller culler;

        void begin(ChunkFrustumCuller culler, int playerChunkX, int playerChunkZ) {
            this.culler = culler;
            frame++;
            baseRx = (playerChunkX >> SHIFT) - WINDOW / 2;
            baseRz = (playerChunkZ >> SHIFT) - WINDOW / 2;
        }

        /** OUTSIDE (skip the node), INSIDE (visible, no node test needed) or PARTIAL (test the node). */
        int classify(int chunkX, int chunkZ) {
            int rx = (chunkX >> SHIFT) - baseRx, rz = (chunkZ >> SHIFT) - baseRz;
            if (culler == null || rx < 0 || rz < 0 || rx >= WINDOW || rz >= WINDOW) {
                return PARTIAL;
            }
            int i = rz * WINDOW + rx;
            if (frameOf[i] != frame) {
                frameOf[i] = frame;
                float side = (float) (WorldConfiguration.CHUNK_SIZE << SHIFT);
                float x0 = (float) (chunkX >> SHIFT) * side, z0 = (float) (chunkZ >> SHIFT) * side;
                int r = culler.intersectAab(x0, WorldConfiguration.MIN_Y, z0, x0 + side, WorldConfiguration.MAX_Y, z0 + side);
                state[i] = r >= 0 ? OUTSIDE : r == org.joml.FrustumIntersection.INSIDE ? INSIDE : PARTIAL;
            }
            return state[i];
        }
    }
    /** Cached region-upload adapter; rebuilt only if the batcher instance changes. */
    private FastLodManager.RegionUploader regionUploader;
    private FastLodRegionBatcher adapterTarget;

    /**
     * Draws the opaque LOD terrain meshes and collects the surviving nodes'
     * water sheets for the dedicated water pass later this frame — fades are
     * advanced here exactly once per frame, so the water pass reads the same
     * opacity the terrain rendered with. Fully-faded sheets are bucketed into
     * {@code batcher}'s water regions (drawn as multidraws under the returned
     * cycle stamp); crossfading sheets go into {@code lodWaterOut} with their
     * opacity.
     *
     * <p>With a non-null {@code batcher}, fully-faded terrain nodes draw as
     * ONE multidraw per 16×16-column LOD region instead of a VAO bind + draw
     * per node — at large LOD ranges this collapses thousands of draws into a
     * few dozen. Only nodes mid-crossfade (ring edges) still draw individually
     * for their {@code u_lodFade} uniform.
     *
     * @return the batcher cycle stamp for this frame's water buckets
     *         (0 when no batcher)
     */
    public int render(ShaderProgram shader, FastLodManager manager,
                      int playerChunkX, int playerChunkZ, ChunkFrustumCuller culler,
                      NativeChunkTest nativeChunks, FastLodRegionBatcher batcher,
                      List<WaterRenderer.LodWaterNode> lodWaterOut) {
        return render(shader, manager, playerChunkX, playerChunkZ, culler, nativeChunks, batcher, lodWaterOut, null);
    }

    /**
     * As above; with a live {@code octree} the FastLOD ring only draws the octree LOD's FALLBACK footprints
     * (never-explored land) - the octree nodes and READY detail cover everything else - and the per-column
     * readiness test is not used.
     */
    public int render(ShaderProgram shader, FastLodManager manager,
                      int playerChunkX, int playerChunkZ, ChunkFrustumCuller culler,
                      NativeChunkTest nativeChunks, FastLodRegionBatcher batcher,
                      List<WaterRenderer.LodWaterNode> lodWaterOut, OctreeLod octree) {
        if (manager == null) return 0;
        if (octree != null && octree.isClosed()) octree = null;
        if (batcher != null && adapterTarget != batcher) {
            adapterTarget = batcher;
            final FastLodRegionBatcher b = batcher;
            regionUploader = (water, cx, cz, mesh, minY, maxY) -> {
                float minX = cx * (float) WorldConfiguration.CHUNK_SIZE;
                float minZ = cz * (float) WorldConfiguration.CHUNK_SIZE;
                return b.upload(water ? FastLodRegionBatcher.LAYER_WATER
                                      : FastLodRegionBatcher.LAYER_TERRAIN,
                        cx, cz, mesh,
                        minX, minY, minZ,
                        minX + WorldConfiguration.CHUNK_SIZE, maxY,
                        minZ + WorldConfiguration.CHUNK_SIZE);
            };
        }
        manager.applyGLUpdates(batcher != null ? regionUploader : null);

        int stamp = (batcher != null) ? batcher.beginCycle() : 0;
        var groups = manager.groups().all();
        if (groups.isEmpty()) return stamp;

        long now = System.nanoTime();
        float dt = (lastFrameNanos == 0L) ? 0f
                : Math.min((now - lastFrameNanos) * 1e-9f, MAX_FRAME_DT);
        lastFrameNanos = now;

        int inner = manager.innerRadius();

        shader.setUniform("u_renderPass", 0);
        // LOD terrain sits a hair behind in depth. A node dissolving out over its native chunk
        // draws the same ground at the same depth, and its screen-door pixels z-fought the
        // chunk's wherever the two textures differ (gravel and clay patches, carved tops).
        // Pushed back, the chunk always wins coplanar ground and the dissolve only shows where
        // the shapes really differ. Distant nodes have nothing coplanar to lose to.
        GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
        GL11.glPolygonOffset(LOD_DEPTH_SLOPE, LOD_DEPTH_UNITS);
        float boundFade = 1.0f;
        fadingRegionNodes.clear();
        long coverStamp = octree != null ? octree.fallbackStamp() : -1;
        regionCull.begin(culler, playerChunkX, playerChunkZ);

        for (NodeGroups.Group group : groups) {
            FastLodManager.Entry[] nodes = group.nodes();
            int region = LEGACY_LOOP ? RegionCull.PARTIAL
                    : regionCull.classify(group.x << NodeGroups.SHIFT, group.z << NodeGroups.SHIFT);
            boolean steady = !LEGACY_LOOP && group.steadyNodes == nodes && group.steadyStamp == coverStamp;
            if (!steady) {
                // Advance the fades of every node here, seen or not, until none is under way.
                boolean settled = octree != null;
                int solid = 0;
                for (FastLodManager.Entry entry : nodes) {
                    advance(entry, octree, coverStamp, nativeChunks, playerChunkX, playerChunkZ, inner, dt);
                    settled &= isSettled(entry);
                    if (entry.fade > 0f) solid++;
                }
                if (settled) {
                    group.steadyNodes = nodes;
                    group.steadyStamp = coverStamp;
                    group.steadyDrawn = new FastLodManager.Entry[solid];
                    for (FastLodManager.Entry entry : nodes) {
                        if (entry.fade > 0f) group.steadyDrawn[--solid] = entry;
                    }
                }
            }
            if (region == RegionCull.OUTSIDE) {
                continue;   // its whole 16x16-chunk region is outside the frustum
            }
            for (FastLodManager.Entry entry : steady ? group.steadyDrawn : nodes) {
                float fade = entry.fade;
                if (fade <= 0f) continue;
                if (region != RegionCull.INSIDE) {
                    float minX = entry.key.chunkX() * (float) WorldConfiguration.CHUNK_SIZE;
                    float minZ = entry.key.chunkZ() * (float) WorldConfiguration.CHUNK_SIZE;
                    if (!culler.isBoxVisible(minX, entry.minY, minZ, minX + WorldConfiguration.CHUNK_SIZE, entry.maxY,
                            minZ + WorldConfiguration.CHUNK_SIZE)) {
                        continue;
                    }
                }

                if (batcher != null && entry.regionHandle != null) {
                    if (fade >= 1f) {
                        batcher.add(FastLodRegionBatcher.LAYER_TERRAIN, entry.regionHandle, stamp);
                    } else {
                        fadingRegionNodes.add(entry);
                    }
                } else if (entry.handle != null) {
                    // Legacy per-node handle (regions disabled or mesh unqualified).
                    if (fade != boundFade) {
                        shader.setUniform("u_lodFade", fade);
                        boundFade = fade;
                    }
                    entry.handle.render();
                }

                if (lodWaterOut != null) {
                    if (batcher != null && entry.regionWaterHandle != null) {
                        if (fade >= 1f) {
                            batcher.add(FastLodRegionBatcher.LAYER_WATER, entry.regionWaterHandle, stamp);
                        } else {
                            lodWaterOut.add(new WaterRenderer.LodWaterNode(
                                    null, entry.regionWaterHandle, fade));
                        }
                    } else if (entry.waterHandle != null) {
                        lodWaterOut.add(new WaterRenderer.LodWaterNode(entry.waterHandle, null, fade));
                    }
                }
            }
        }

        if (batcher != null) {
            // Solid nodes: one multidraw per touched LOD region at full opacity.
            if (boundFade != 1.0f) {
                shader.setUniform("u_lodFade", 1.0f);
                boundFade = 1.0f;
            }
            depthPass.draw(shader, () -> batcher.drawTerrain(stamp, (playerChunkX + 0.5) * WorldConfiguration.CHUNK_SIZE,
                    (playerChunkZ + 0.5) * WorldConfiguration.CHUNK_SIZE));
            // The few crossfading nodes draw individually with their fade.
            for (int i = 0; i < fadingRegionNodes.size(); i++) {
                FastLodManager.Entry entry = fadingRegionNodes.get(i);
                if (entry.regionHandle.isClosed() || entry.regionHandle.region().isDeleted()) {
                    continue;
                }
                if (entry.fade != boundFade) {
                    shader.setUniform("u_lodFade", entry.fade);
                    boundFade = entry.fade;
                }
                entry.regionHandle.render();
            }
            if (!fadingRegionNodes.isEmpty()) {
                GL30.glBindVertexArray(0);
            }
        }

        GL11.glPolygonOffset(0f, 0f);
        GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
        // Everything after this pass renders solid.
        if (boundFade != 1.0f) {
            shader.setUniform("u_lodFade", 1.0f);
        }
        return stamp;
    }

    /** Moves one node's fade on by {@code dt}. */
    private static void advance(FastLodManager.Entry entry, OctreeLod octree, long coverStamp,
                                NativeChunkTest nativeChunks, int playerChunkX, int playerChunkZ, int inner, float dt) {
        int chunkX = entry.key.chunkX(), chunkZ = entry.key.chunkZ();
        // Cubic runtime: the detail cubes of a READY column draw wherever the column is (the stream keeps
        // columns just outside the disc READY until their cubes unload), so readiness alone hands over -
        // not the distance - or a READY column past the disc edge would draw detail AND LOD.
        if (octree != null) {
            if (LEGACY_LOOP || entry.coverStamp != coverStamp) {   // the footprint set changed since this was asked
                entry.fallbackCovered = octree.fallbackCovers(chunkX, chunkZ);
                entry.coverStamp = coverStamp;
            }
            boolean covered = entry.fallbackCovered;
            updateFallbackFade(entry, covered, covered && octree.justUnready(chunkX, chunkZ), dt);
        } else {
            int dist = Math.max(Math.abs(chunkX - playerChunkX), Math.abs(chunkZ - playerChunkZ));
            boolean nativeReady = nativeChunks.isRenderable(chunkX, chunkZ);
            updateFade(entry, nativeReady ? Math.min(dist, inner) : dist, inner, nativeReady, dt);
        }
    }

    /**
     * True when {@link #updateFallbackFade} would leave the node as it is until its footprint's coverage changes:
     * solid and covered, or gone with its hold run out.
     */
    static boolean isSettled(FastLodManager.Entry entry) {
        return entry.fallbackCovered ? entry.fade >= 1f && !entry.nativeCovered && entry.hold == 0f
                : entry.fade <= 0f && entry.nativeCovered && entry.hold <= 0f;
    }

    /** Seconds a node keeps drawing after its footprint stopped being an octree FALLBACK footprint. */
    static final float FALLBACK_HOLD_SECONDS = 0.45f;

    /**
     * Octree handover step (pure, headless-testable): a node in a FALLBACK footprint fades in (or appears solid at
     * once when {@code snap}: the detail under it just stopped drawing); a node whose footprint left the fallback
     * set keeps drawing as it was for {@link #FALLBACK_HOLD_SECONDS} - octree nodes fading in or READY detail are
     * drawn by then - and then stops. Never dissolves out: two screen-door fades at once would leave holes.
     */
    static float updateFallbackFade(FastLodManager.Entry entry, boolean covered, boolean snap, float dt) {
        if (covered) {
            entry.hold = 0f;
            entry.nativeCovered = false;
            entry.fade = snap ? 1f : Math.min(1f, entry.fade + dt * FADE_IN_PER_SEC);
        } else {
            if (!entry.nativeCovered) {
                entry.nativeCovered = true;
                entry.hold = entry.fade > 0f ? FALLBACK_HOLD_SECONDS : 0f;
            }
            if (entry.hold > 0f) {
                entry.hold -= dt;
            } else {
                entry.fade = 0f;
            }
        }
        return entry.fade;
    }

    /**
     * Advances one node's crossfade state for this frame and returns the
     * opacity to draw it at (0 = skip). Pure state-machine step, extracted
     * for headless testing.
     */
    static float updateFade(FastLodManager.Entry entry, int dist, int inner,
                            boolean nativeReady, float dt) {
        if (dist <= inner && nativeReady) {
            // Detail mesh is live underneath — dissolve out over it.
            entry.nativeCovered = true;
            entry.fade = Math.max(0f, entry.fade - dt * FADE_OUT_PER_SEC);
        } else if (entry.nativeCovered) {
            // The native chunk that was covering this column has stopped
            // drawing — because the column left the native disk, or because
            // the chunk unloaded / went back to meshing in place. Either way
            // nothing else covers it now, so appear immediately: fading in
            // from a fully dissolved node flashes ~0.25 s of hole.
            entry.nativeCovered = false;
            entry.fade = 1f;
        } else {
            // Hole cover inside the ring edge, or a fresh/uncovered ring node.
            entry.fade = Math.min(1f, entry.fade + dt * FADE_IN_PER_SEC);
        }
        return entry.fade;
    }
}
