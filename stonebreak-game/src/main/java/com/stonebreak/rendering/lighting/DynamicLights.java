package com.stonebreak.rendering.lighting;

import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.torch.TorchBlock;
import com.stonebreak.items.ItemStack;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.player.Camera;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.models.blocks.AnimatedBlockRenderer;
import com.stonebreak.world.World;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;

import static org.lwjgl.opengl.GL20.*;

/**
 * Render-thread snapshot shared by terrain, water and entity lighting, in two tiers ranked
 * together by distance. The near tier is the {@link PointLightGlsl#MAX_LIGHTS} nearest within
 * 64 blocks, each with a point shadow and bounce light. The far tier is the next
 * {@link #MAX_FAR_LIGHTS}, unshadowed, which keeps torches lit past that reach and on the
 * FastLOD terrain of unloaded chunks ({@link RememberedLights}); only the world shader reads it.
 */
public final class DynamicLights {
    private static final float MAX_DISTANCE_SQ = 64f * 64f;
    /** Held-torch ember offset in the camera's own basis (right hand, below the view axis). */
    private static final float HELD_FORWARD = 0.35f;
    private static final float HELD_RIGHT = 0.30f;
    private static final float HELD_UP = -0.25f;
    /** The flame sits this far above the torch sprite's tip (blocks, world up). */
    private static final float FLAME_ABOVE_TIP = 0.02f;
    /** A held torch falls back to its holder's chest (this much of their height) when the flame is in a wall. */
    private static final float CHEST_FRACTION = 0.7f;
    /** Distant, unshadowed lights; matches {@code MAX_FAR_POINT_LIGHTS} in far_lights.glsl. */
    public static final int MAX_FAR_LIGHTS = 64;
    /** An orb of light dimmer than this (just summoned, or nearly out) lights nothing. */
    private static final float MIN_ORB_BRIGHTNESS = 0.02f;
    private static final NearestLightSources nearest =
            new NearestLightSources(PointLightGlsl.MAX_LIGHTS + MAX_FAR_LIGHTS);
    private static final Vector3d[] positions = new Vector3d[PointLightGlsl.MAX_LIGHTS];
    /** Who carries each light: a remote player for their held torch, null otherwise. */
    private static final Entity[] holders = new Entity[PointLightGlsl.MAX_LIGHTS];
    /**
     * What each light is, for consumers that follow the same selection (ambient FX, #437): the placed block or,
     * for a torch someone carries, the torch block; null for the local held torch (a view-model, not in the world).
     */
    private static final BlockType[] sourceBlocks = new BlockType[PointLightGlsl.MAX_LIGHTS];
    /** Stable identity of each light across frames: a packed block position, or the carrying player. */
    private static final long[] sourceKeys = new long[PointLightGlsl.MAX_LIGHTS];
    /** Each light's flicker pulse this frame, {@code [0, 1]} ({@link LightProfile#pulse}). */
    private static final float[] pulses = new float[PointLightGlsl.MAX_LIGHTS];
    private static final Vector3d scratch = new Vector3d();
    private static final Vector3f emitterScratch = new Vector3f();
    private static final Vector3f renderScratch = new Vector3f();
    private static final FloatBuffer positionData = BufferUtils.createFloatBuffer(PointLightGlsl.MAX_LIGHTS * 4);
    private static final FloatBuffer colorData = BufferUtils.createFloatBuffer(PointLightGlsl.MAX_LIGHTS * 4);
    private static final FloatBuffer farPositionData = BufferUtils.createFloatBuffer(MAX_FAR_LIGHTS * 4);
    private static final FloatBuffer farColorData = BufferUtils.createFloatBuffer(MAX_FAR_LIGHTS * 4);
    private static final Map<ShaderProgram, Upload> uploads = new WeakHashMap<>();
    private static int count;
    private static int farCount;
    private static long frame;
    private static boolean held;
    private static boolean shadowsEnabled;
    private static boolean indirectEnabled;

    /** Cached locations and last uploaded frame; repeated entity draws need no light uploads. */
    private static final class Upload {
        final int countLocation, positionLocation, colorLocation, shadowLocation, samplerLocation;
        final int indirectLocation, indirectSamplerLocation;
        final int farCountLocation, farPositionLocation, farColorLocation;
        long frame = -1;
        Upload(ShaderProgram shader) {
            int program = shader.getProgramId();
            countLocation = glGetUniformLocation(program, "u_pointLightCount");
            positionLocation = glGetUniformLocation(program, "u_pointLightPos[0]");
            colorLocation = glGetUniformLocation(program, "u_pointLightColor[0]");
            shadowLocation = glGetUniformLocation(program, "u_pointShadowsEnabled");
            samplerLocation = glGetUniformLocation(program, "u_pointShadowMap");
            indirectLocation = glGetUniformLocation(program, "u_pointIndirectEnabled");
            indirectSamplerLocation = glGetUniformLocation(program, "u_pointIndirectMap");
            // -1 in shaders without far_lights.glsl (water, entities); GL ignores those uploads.
            farCountLocation = glGetUniformLocation(program, "u_farLightCount");
            farPositionLocation = glGetUniformLocation(program, "u_farLightPos[0]");
            farColorLocation = glGetUniformLocation(program, "u_farLightColor[0]");
        }
    }

    static {
        for (int i = 0; i < positions.length; i++) positions[i] = new Vector3d();
    }

    private DynamicLights() {}

    /** {@link #update(World, Player, Vector3dc, float, Iterable)} without other players' torches. */
    public static void update(World world, Player player, Vector3dc cameraPos, float totalTime) {
        update(world, player, cameraPos, totalTime, null);
    }

    /**
     * Select the nearest emitting lights, reserving one near slot for the held torch: placed
     * {@link BlockLightSource}s, those remembered in unloaded chunks, and the torches
     * {@code remotePlayers} hold (issue #344 — their held item arrives with
     * {@code PlayerHeldItemS2C}), ranked together by distance. The nearest fill the shadowed
     * near tier; the rest, and any past its reach, fall to the far tier.
     */
    public static void update(World world, Player player, Vector3dc cameraPos, float totalTime,
                              Iterable<RemotePlayer> remotePlayers) {
        frame++;
        count = 0;
        farCount = 0;
        Arrays.fill(holders, null);
        Arrays.fill(sourceBlocks, null);
        shadowsEnabled = false;
        indirectEnabled = false;
        held = world != null && player != null && !player.getCamera().isCinematicActive() && isHoldingTorch(player);
        positionData.clear();
        colorData.clear();
        farPositionData.clear();
        farColorData.clear();
        int nearLimit = PointLightGlsl.MAX_LIGHTS - (held ? 1 : 0);
        nearest.clear(nearLimit + MAX_FAR_LIGHTS);
        if (world != null && cameraPos != null) {
            for (BlockLightSource source : BlockLightSource.VALUES) {
                for (BlockPos pos : source.candidates(world)) {
                    float distance = distanceSquared(pos, cameraPos);
                    // Reject sources that can't make the list before querying blocks or parsing their state.
                    if (nearest.wouldAccept(distance) && source.isEmitting(world, pos)) {
                        nearest.offer(pos, distance);
                    }
                }
            }
            RememberedLights remembered = world.getRememberedLights();
            if (remembered != null) {
                for (RememberedLights.Light[] lights : remembered.chunks()) {
                    for (RememberedLights.Light light : lights) {
                        nearest.offer(light.pos(), distanceSquared(light.pos(), cameraPos));
                    }
                }
            }
            if (remotePlayers != null) {
                for (RemotePlayer rp : remotePlayers) {
                    if (!isHoldingTorch(rp) || !com.stonebreak.rendering.models.entities.EntityRenderer
                            .isInRenderableChunk(rp, world)) continue;
                    float distance = (float) heldFlame(rp, scratch).distanceSquared(cameraPos);
                    if (distance <= MAX_DISTANCE_SQ) nearest.offer(rp, distance);
                }
            }
            // The Glint cantrip's orbs of light (#runes): each where it is seen, as bright as it shines.
            for (com.stonebreak.mobs.entities.LightOrb orb : com.stonebreak.mobs.entities.LightOrb.lit()) {
                if (!orb.isAlive() || orb.shownBrightness() < MIN_ORB_BRIGHTNESS) continue;
                float distance = (float) orb.shownPosition(scratch).distanceSquared(cameraPos);
                if (distance <= MAX_DISTANCE_SQ) nearest.offer(orb, distance);
            }
            if (held) {
                heldTorchPosition(world, player, positions[count]);
                addLight(TorchLight.PROFILE, totalTime);
            }
            for (int i = 0; i < nearest.size(); i++) {
                // Sorted by distance, so once one light is far every later one is too.
                boolean near = i < nearLimit && nearest.distance(i) <= MAX_DISTANCE_SQ;
                // Near slots left empty by distant lights leave the list longer than the far tier.
                if (!near && farCount == MAX_FAR_LIGHTS) break;
                Vector3d out = near ? positions[count] : scratch;
                LightProfile profile;
                float elapsed;
                BlockType sourceBlock;
                long sourceKey;
                if (nearest.holder(i) instanceof com.stonebreak.mobs.entities.LightOrb orb) {
                    orb.shownPosition(out);
                    profile = LightOrbLight.profile(orb.shownBrightness());
                    sourceBlock = null; // nothing to start ambient FX on
                    sourceKey = com.stonebreak.fx.bindings.AmbientSources.holderKey(-1 - orb.getNetworkId());
                    elapsed = totalTime + (orb.getNetworkId() & 0xFF) / 256f * profile.period();
                } else if (nearest.holder(i) instanceof RemotePlayer rp) {
                    remoteTorchPosition(world, rp, out);
                    if (near) holders[count] = rp;
                    profile = TorchLight.PROFILE;
                    sourceBlock = BlockType.TORCH_PLACED;
                    sourceKey = com.stonebreak.fx.bindings.AmbientSources.holderKey(rp.getPlayerId());
                    // Each holder flickers on its own phase, as placed torches do.
                    elapsed = totalTime + (rp.getPlayerId() & 0xFF) / 256f * profile.period();
                } else {
                    BlockPos pos = nearest.get(i);
                    RememberedLights.Light light = remembered != null ? remembered.find(pos) : null;
                    if (light != null) {
                        out.set(light.x(), light.y(), light.z());
                        profile = light.source().profile();
                        // Its chunk is unloaded: nothing there to start ambient FX on.
                        sourceBlock = null;
                    } else {
                        sourceBlock = world.getBlockAt(pos.x(), pos.y(), pos.z());
                        BlockLightSource source = BlockLightSource.of(sourceBlock);
                        if (source == null) continue;
                        out.set(source.emitterPosition(world, pos, emitterScratch));
                        profile = source.profile();
                    }
                    sourceKey = com.stonebreak.fx.bindings.AmbientSources.blockKey(pos.x(), pos.y(), pos.z());
                    elapsed = totalTime + AnimatedBlockRenderer.loopPhaseOffset(pos, profile.period());
                }
                if (near) {
                    // Ambient FX (#437) follow the near tier only.
                    sourceBlocks[count] = sourceBlock;
                    sourceKeys[count] = sourceKey;
                    addLight(profile, elapsed);
                } else {
                    putLight(farPositionData, farColorData, out, profile, elapsed, 0f);
                    farCount++;
                }
            }
        }
        positionData.flip();
        colorData.flip();
        farPositionData.flip();
        farColorData.flip();
    }

    private static float distanceSquared(BlockPos pos, Vector3dc cameraPos) {
        double dx = pos.x() + 0.5 - cameraPos.x();
        double dy = pos.y() + 0.5 - cameraPos.y();
        double dz = pos.z() + 0.5 - cameraPos.z();
        return (float) (dx * dx + dy * dy + dz * dz);
    }

    /**
     * The held torch's ember, built in the camera's own basis so it tracks pitch as well
     * as yaw. The rendered torch is view-space geometry; the previous world-space offset
     * used the unflattened forward vector, so looking up or down collapsed the ember onto
     * the eye and the light appeared to swim (and sat inside the player's own head).
     * Pulled back toward the eye when the offset would land inside a block, which would
     * otherwise black the torch out whenever the player faces a nearby wall.
     */
    private static void heldTorchPosition(World world, Player player, Vector3d out) {
        if (player.isThirdPerson()) {
            // Third person (#458): from the torch in the body's hand, like everyone else's (#459: its flame point).
            flameOrChest(world, com.stonebreak.rendering.models.entities.HeldItemFrames.point(player,
                    com.stonebreak.rendering.models.entities.HeldItemFrames.FLAME, new Vector3d()),
                    player.getPosition(), out);
            return;
        }
        Camera camera = player.getCamera();
        Vector3d eye = camera.getPosition();
        // First person from the body (#462): the flame of the torch in the first-person hand, where it really is.
        Vector3d flame = com.stonebreak.rendering.models.entities.HeldItemFrames.firstPersonPoint(player,
                com.stonebreak.rendering.models.entities.HeldItemFrames.FLAME, new Vector3d());
        if (flame != null) {
            out.set(flame);
            out.y += FLAME_ABOVE_TIP;
            if (!isSolidAt(world, out)) return;
        }
        for (float scale = 1f; scale >= 0.5f; scale *= 0.5f) {
            out.set(eye)
                    .fma(HELD_FORWARD * scale, camera.getFront())
                    .fma(HELD_RIGHT * scale, camera.getRight())
                    .fma(HELD_UP * scale, camera.getUp());
            if (!isSolidAt(world, out)) return;
        }
        out.set(eye);
    }

    /**
     * A remote player's or decoy's torch flame (#458): just past the tip of the torch on their grip socket, falling
     * back to their chest when it would sit inside a block (a player hugging a wall would otherwise black their own
     * torch out) or before their body is posed.
     */
    private static void remoteTorchPosition(World world, RemotePlayer rp, Vector3d out) {
        flameOrChest(world, heldFlamePoint(rp), rp.getPosition(), out);
    }

    /** The held torch's {@code flame} point (null = not posed / no point), else the holder's chest. */
    private static void flameOrChest(World world, Vector3d flame, Vector3d feet, Vector3d out) {
        if (flame != null) {
            out.set(flame);
            out.y += FLAME_ABOVE_TIP;
            if (!isSolidAt(world, out)) return;
        }
        out.set(feet.x, feet.y + com.stonebreak.player.PlayerCharacter.get().height() * CHEST_FRACTION, feet.z);
    }

    /** {@code rp}'s held flame for distance ranking (the chest before its body is posed). */
    private static Vector3d heldFlame(RemotePlayer rp, Vector3d out) {
        Vector3d flame = heldFlamePoint(rp);
        if (flame != null) return out.set(flame.x, flame.y + FLAME_ABOVE_TIP, flame.z);
        Vector3d feet = rp.getPosition();
        return out.set(feet.x, feet.y + com.stonebreak.player.PlayerCharacter.get().height() * CHEST_FRACTION, feet.z);
    }

    /** {@code rp}'s held torch flame point (world), or null before its body is posed. */
    private static Vector3d heldFlamePoint(RemotePlayer rp) {
        return com.stonebreak.rendering.models.entities.HeldItemFrames.point(rp,
                com.stonebreak.rendering.models.entities.HeldItemFrames.FLAME, new Vector3d());
    }

    private static boolean isSolidAt(World world, Vector3d p) {
        BlockType block = world.getBlockAt((long) Math.floor(p.x), (long) Math.floor(p.y), (long) Math.floor(p.z));
        return block != null && block.isSolid();
    }

    /** A near light at {@code positions[count]}, whose shadow slot is its index. */
    private static void addLight(LightProfile profile, float elapsed) {
        pulses[count] = profile.pulse(elapsed);
        putLight(positionData, colorData, positions[count], profile, elapsed, count);
        count++;
    }

    private static void putLight(FloatBuffer posOut, FloatBuffer colorOut, Vector3dc world,
                                 LightProfile profile, float elapsed, float slot) {
        // positions[] stay in world space (double: shadow views, indirect volumes and cube lookups
        // want that); the uniform goes up in render space, because the shaders subtract it from a
        // render-space fragment position. The origin is fixed for the frame before update() runs
        // (Renderer.renderWorld).
        Vector3f p = RenderOrigin.toRender(world, renderScratch);
        posOut.put(p.x).put(p.y).put(p.z).put(PointLightGlsl.RADIUS);
        float k = profile.peak() * profile.intensity(elapsed);
        colorOut.put(profile.red() * k).put(profile.green() * k).put(profile.blue() * k).put(slot);
    }

    /** Whether a player figure (a remote player or a decoy) is alive and holding a torch. */
    public static boolean isHoldingTorch(RemotePlayer rp) {
        return rp != null && rp.isAlive() && TorchBlock.isTorchItem(rp.getHeldItem());
    }

    public static boolean isHoldingTorch(Player player) {
        if (player == null || player.getInventory() == null) return false;
        ItemStack selected = player.getInventory().getSelectedHotbarSlot();
        return selected != null && !selected.isEmpty() && TorchBlock.isTorchItem(selected.getItem());
    }

    public static int count() { return count; }

    /** Distant, unshadowed lights selected this frame; never given a shadow slot. */
    public static int farCount() { return farCount; }

    /**
     * Slot of the held torch's light, or {@code -1} when none is held. Always slot 0 —
     * {@link #update} reserves it before the placed sources. Callers that draw the local
     * player as a shadow caster must skip this light: it rides the camera, so the player's
     * own body would stamp a head/torso shadow over everything they look at.
     */
    public static int heldTorchIndex() { return held && count > 0 ? 0 : -1; }

    public static Vector3d position(int index, Vector3d out) { return out.set(positions[index]); }

    /** World position as floats (callers near world zero only, e.g. the FX ambient sources). */
    public static Vector3f position(int index, Vector3f out) {
        Vector3d p = positions[index];
        return out.set((float) p.x, (float) p.y, (float) p.z);
    }

    /** Render-space (camera-relative) position of light {@code index}: exact at any distance from zero. */
    public static Vector3f renderPosition(int index, Vector3f out) {
        return RenderOrigin.toRender(positions[index], out);
    }

    /**
     * The entity carrying light {@code index}, or null for a placed source or the local held
     * torch. Its own body must not cast a shadow from its own torch, for the same reason the
     * local player's must not ({@link #heldTorchIndex}).
     */
    public static Entity holder(int index) { return holders[index]; }

    /**
     * The block light {@code index} comes from (a carried torch reports the torch block), or null for the local
     * held torch. Ambient FX (#437) start their block's {@code ambient} bindings from this selection.
     */
    public static BlockType sourceBlock(int index) { return sourceBlocks[index]; }

    /** Stable identity of light {@code index} across frames (see {@link #sourceBlock}). */
    public static long sourceKey(int index) { return sourceKeys[index]; }

    /**
     * Light {@code index}'s flicker pulse this frame, {@code [0, 1]}: for a torch, where its ember is in the
     * {@code flicker} clip's swell (same per-position phase the model renders with). Ambient FX follow it.
     */
    public static float pulse(int index) { return pulses[index]; }

    /** Called after the depth pass, before any receiver renders. */
    public static void enableShadows() { shadowsEnabled = true; }
    public static void enableIndirectLight() { indirectEnabled = true; }

    /** Two packed array uploads per shader per frame, regardless of entity/draw count. */
    public static void applyTo(ShaderProgram shader) {
        if (shader == null) return;
        Upload upload = uploads.computeIfAbsent(shader, Upload::new);
        if (upload.frame == frame) return;
        glUniform1i(upload.countLocation, count);
        if (count > 0) {
            glUniform4fv(upload.positionLocation, positionData);
            glUniform4fv(upload.colorLocation, colorData);
        }
        glUniform1i(upload.shadowLocation, shadowsEnabled ? 1 : 0);
        glUniform1i(upload.samplerLocation, POINT_SHADOW_TEXTURE_UNIT);
        glUniform1i(upload.indirectLocation, indirectEnabled ? 1 : 0);
        glUniform1i(upload.indirectSamplerLocation, INDIRECT_TEXTURE_UNIT);
        glUniform1i(upload.farCountLocation, farCount);
        if (farCount > 0) {
            glUniform4fv(upload.farPositionLocation, farPositionData);
            glUniform4fv(upload.farColorLocation, farColorData);
        }
        upload.frame = frame;
    }

    /**
     * No point lights, torch shadows or bounce light — for draws outside the world
     * (UI model previews). Drops the per-frame cache so the next {@link #applyTo}
     * re-uploads this frame's lights instead of trusting the zeroed uniforms.
     */
    public static void applyNoneTo(ShaderProgram shader) {
        if (shader == null) return;
        Upload upload = uploads.computeIfAbsent(shader, Upload::new);
        glUniform1i(upload.countLocation, 0);
        glUniform1i(upload.shadowLocation, 0);
        // Samplers keep their own units even while unused: two sampler types on one unit
        // (these defaulting to the albedo's unit 0) fail every draw on strict drivers.
        glUniform1i(upload.samplerLocation, POINT_SHADOW_TEXTURE_UNIT);
        glUniform1i(upload.indirectLocation, 0);
        glUniform1i(upload.indirectSamplerLocation, INDIRECT_TEXTURE_UNIT);
        glUniform1i(upload.farCountLocation, 0);
        upload.frame = -1;
    }

    /** Separate from the sun map (5), pulled quads (7), block textures (0/1) and water's scene depth (9). */
    public static final int POINT_SHADOW_TEXTURE_UNIT = 6;
    public static final int INDIRECT_TEXTURE_UNIT = 8;

    /** Light level supplied to the player's arm/item, whose vertices aren't in world space. */
    public static float heldTorchLight() { return 0.9f; }
}
