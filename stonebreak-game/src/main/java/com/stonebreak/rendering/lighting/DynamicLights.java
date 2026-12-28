package com.stonebreak.rendering.lighting;

import com.openmason.engine.rendering.RenderOrigin;
import com.openmason.engine.rendering.lighting.MasonLights;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.torch.TorchBlock;
import com.stonebreak.config.Settings;
import com.stonebreak.items.ItemStack;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.RemotePlayer;
import com.stonebreak.player.Camera;
import com.stonebreak.player.Player;
import com.stonebreak.rendering.models.blocks.AnimatedBlockRenderer;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Render-thread snapshot shared by terrain, water and entity lighting, in two tiers ranked
 * together by distance. The near tier is the {@link PointLightGlsl#MAX_LIGHTS} nearest within
 * 64 blocks, each with a point shadow and bounce light. The far tier is the next
 * ones (at most {@link #MAX_FAR_LIGHTS}), unshadowed, which keeps torches lit past that reach and on the
 * FastLOD terrain of unloaded chunks ({@link RememberedLights}); only the world shader reads it.
 * The player's "Max Light Sources" setting caps both tiers together, keeping the nearest.
 *
 * <p>The ranking, the tiers, the flicker and the shaders' light block are the engine's (OpenMason #131,
 * {@link MasonLights}): this class lists the game's candidates (placed {@link BlockLightSource}s, the ones
 * remembered in unloaded cubes, torches other players carry, orbs of light), turns the selected ones into lights
 * (emission point, {@link LightProfile}, phase) and keeps the per-slot facts its consumers read (holders, source
 * blocks, keys, pulses).
 */
public final class DynamicLights {
    /** Near-tier reach and carried lights' cut, blocks. */
    private static final float LOCAL_REACH = 64f;
    /** Held-torch ember offset in the camera's own basis (right hand, below the view axis). */
    private static final float HELD_FORWARD = 0.35f;
    private static final float HELD_RIGHT = 0.30f;
    private static final float HELD_UP = -0.25f;
    /** The flame sits this far above the torch sprite's tip (blocks, world up). */
    private static final float FLAME_ABOVE_TIP = 0.02f;
    /** A held torch falls back to its holder's chest (this much of their height) when the flame is in a wall. */
    private static final float CHEST_FRACTION = 0.7f;
    /** Distant, unshadowed lights; the engine block's far capacity ({@code MAX_FAR_POINT_LIGHTS}). */
    public static final int MAX_FAR_LIGHTS = MasonLights.MAX_FAR;
    /** An orb of light dimmer than this (just summoned, or nearly out) lights nothing. */
    private static final float MIN_ORB_BRIGHTNESS = 0.02f;
    /** The summed torchlight's ceiling (x albedo) and the ambient range over which daylight suppresses it. */
    static final float SOFT_CAP = 0.95f;
    static final float NIGHT_AMBIENT = 0.3f;
    static final float DAY_AMBIENT = 1.0f;
    /** Candidate tie classes: placed (and remembered) blocks before carried lights at equal distance. */
    private static final int TIE_BLOCK = 0;
    private static final int TIE_CARRIED = 1;

    private static MasonLights.Selector selector;
    private static MasonLights.LightBuffer lights;
    /** What each candidate is: a placed source's BlockPos, a RememberedLights.Light, or the Entity carrying it. */
    private static final ArrayList<Object> candidates = new ArrayList<>();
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
    /** Programs already pointed at the engine's light block and sampler units. */
    private static final Set<ShaderProgram> attached = Collections.newSetFromMap(new WeakHashMap<>());
    private static int count;
    private static int farCount;
    private static long frame;
    private static long publishedFrame = -1;
    private static boolean held;
    private static boolean shadowsEnabled;
    private static boolean indirectEnabled;
    private static boolean flagsShadows;
    private static boolean flagsIndirect;
    private static boolean noneBound;

    static {
        for (int i = 0; i < positions.length; i++) positions[i] = new Vector3d();
    }

    private DynamicLights() {}

    private static void ensureNative() {
        if (selector == null) {
            selector = MasonLights.Selector.create();
            lights = MasonLights.LightBuffer.create();
        }
    }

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
        ensureNative();
        frame++;
        count = 0;
        farCount = 0;
        Arrays.fill(holders, null);
        Arrays.fill(sourceBlocks, null);
        shadowsEnabled = false;
        indirectEnabled = false;
        held = world != null && player != null && !player.getCamera().isCinematicActive() && isHoldingTorch(player);
        lights.clear();
        if (world != null && cameraPos != null) {
            selector.clear();
            candidates.clear();
            for (BlockLightSource source : BlockLightSource.VALUES) {
                for (BlockPos pos : source.candidates(world)) {
                    if (source.isEmitting(world, pos)) offerBlock(pos, pos);
                }
            }
            RememberedLights remembered = world.getRememberedLights();
            if (remembered != null) {
                for (RememberedLights.Light[] cube : remembered.chunks()) {
                    for (RememberedLights.Light light : cube) offerBlock(light.pos(), light);
                }
            }
            if (remotePlayers != null) {
                for (RemotePlayer rp : remotePlayers) {
                    if (!isHoldingTorch(rp) || !com.stonebreak.rendering.models.entities.EntityRenderer
                            .isInRenderableChunk(rp, world)) continue;
                    offerCarried(heldFlame(rp, scratch), rp);
                }
            }
            // The Glint cantrip's orbs of light (#runes): each where it is seen, as bright as it shines.
            for (com.stonebreak.mobs.entities.LightOrb orb : com.stonebreak.mobs.entities.LightOrb.lit()) {
                if (!orb.isAlive() || orb.shownBrightness() < MIN_ORB_BRIGHTNESS) continue;
                offerCarried(orb.shownPosition(scratch), orb);
            }
            // Each tier may take the whole budget (all lights can be near, or all far); the selection comes
            // nearest first, so cutting it at the budget drops the farthest.
            int budget = Settings.getInstance().getMaxLightSources();
            int reserved = held ? 1 : 0;
            MasonLights.SelectSettings tiers = new MasonLights.SelectSettings(
                    Math.min(budget, PointLightGlsl.MAX_LIGHTS), Math.min(budget, MAX_FAR_LIGHTS), LOCAL_REACH);
            int selected = Math.min(budget - reserved,
                    selector.select(tiers, cameraPos.x(), cameraPos.y(), cameraPos.z(), reserved));
            if (held) {
                heldTorchPosition(world, player, positions[count]);
                addNear(positions[count], TorchLight.PROFILE, totalTime, null, 0L);
            }
            for (int i = 0; i < selected; i++) {
                boolean near = selector.near(i);
                Vector3d out = near ? positions[count] : scratch;
                LightProfile profile;
                float elapsed;
                BlockType sourceBlock;
                long sourceKey;
                Object candidate = candidates.get(selector.candidate(i));
                if (candidate instanceof com.stonebreak.mobs.entities.LightOrb orb) {
                    orb.shownPosition(out);
                    profile = LightOrbLight.profile(orb.shownBrightness());
                    sourceBlock = null; // nothing to start ambient FX on
                    sourceKey = com.stonebreak.fx.bindings.AmbientSources.holderKey(-1 - orb.getNetworkId());
                    elapsed = totalTime + (orb.getNetworkId() & 0xFF) / 256f * profile.period();
                } else if (candidate instanceof RemotePlayer rp) {
                    remoteTorchPosition(world, rp, out);
                    if (near) holders[count] = rp;
                    profile = TorchLight.PROFILE;
                    sourceBlock = BlockType.TORCH_PLACED;
                    sourceKey = com.stonebreak.fx.bindings.AmbientSources.holderKey(rp.getPlayerId());
                    // Each holder flickers on its own phase, as placed torches do.
                    elapsed = totalTime + (rp.getPlayerId() & 0xFF) / 256f * profile.period();
                } else {
                    BlockPos pos;
                    if (candidate instanceof RememberedLights.Light light) {
                        pos = light.pos();
                        out.set(light.x(), light.y(), light.z());
                        profile = light.source().profile();
                        // Its chunk is unloaded: nothing there to start ambient FX on.
                        sourceBlock = null;
                    } else {
                        pos = (BlockPos) candidate;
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
                    if (count < PointLightGlsl.MAX_LIGHTS) addNear(out, profile, elapsed, sourceBlock, sourceKey);
                } else {
                    addLight(out, profile, elapsed, true);
                    farCount++;
                }
            }
        }
    }

    /** A placed (or remembered) source, ranked from its cell's centre. */
    private static void offerBlock(BlockPos pos, Object candidate) {
        selector.add(pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5, TIE_BLOCK, pos.x(), pos.y(), pos.z(), 0);
        candidates.add(candidate);
    }

    /** A light an entity carries: only lit within the local reach; ties broken by identity, as before. */
    private static void offerCarried(Vector3d at, Entity holder) {
        selector.add(at.x, at.y, at.z, TIE_CARRIED, System.identityHashCode(holder), 0L, 0L,
                MasonLights.CANDIDATE_LOCAL);
        candidates.add(holder);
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
    private static void addNear(Vector3dc at, LightProfile profile, float elapsed, BlockType sourceBlock,
                                long sourceKey) {
        sourceBlocks[count] = sourceBlock;
        sourceKeys[count] = sourceKey;
        pulses[count] = profile.pulse(elapsed);
        addLight(at, profile, elapsed, false);
        count++;
    }

    private static void addLight(Vector3dc world, LightProfile profile, float elapsed, boolean far) {
        // World position (double); the engine turns it into render space at publish, because the
        // shaders subtract it from a render-space fragment position. The origin is fixed for the
        // frame before update() runs (Renderer.renderWorld).
        lights.add(world.x(), world.y(), world.z(), profile.red(), profile.green(), profile.blue(), profile.peak(),
                profile.period(), profile.floor(), elapsed, far);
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

    /**
     * Makes the frame's lights visible to {@code shader}: points it at the engine's light block once, publishes
     * the frame's lights once a frame (one buffer upload shared by every program, whatever the draw count) and
     * brings the block's shadow / bounce flags up to date. Needs the GL context.
     */
    public static void applyTo(ShaderProgram shader) {
        if (shader == null) return;
        MasonLights.Block block = MasonLights.Block.shared();
        if (attached.add(shader)) block.attach(shader.getProgramId(), POINT_SHADOW_TEXTURE_UNIT, INDIRECT_TEXTURE_UNIT);
        if (publishedFrame != frame) {
            ensureNative();
            block.publish(lights, RenderOrigin.blockX(), RenderOrigin.blockY(), RenderOrigin.blockZ(),
                    PointLightGlsl.RADIUS, SOFT_CAP, NIGHT_AMBIENT, DAY_AMBIENT);
            publishedFrame = frame;
            noneBound = false;
        }
        if (flagsShadows != shadowsEnabled || flagsIndirect != indirectEnabled) {
            block.setFlags(shadowsEnabled, indirectEnabled);
            flagsShadows = shadowsEnabled;
            flagsIndirect = indirectEnabled;
        }
        if (noneBound) {
            block.bind(false);
            noneBound = false;
        }
    }

    /**
     * No point lights, torch shadows or bounce light — for draws outside the world (UI model previews): the
     * engine's empty block takes the binding point until the next {@link #applyTo}.
     */
    public static void applyNoneTo(ShaderProgram shader) {
        if (shader == null) return;
        MasonLights.Block block = MasonLights.Block.shared();
        if (attached.add(shader)) block.attach(shader.getProgramId(), POINT_SHADOW_TEXTURE_UNIT, INDIRECT_TEXTURE_UNIT);
        if (!noneBound) {
            block.bind(true);
            noneBound = true;
        }
    }

    /** Separate from the sun map (5), pulled quads (7), block textures (0/1) and water's scene depth (9). */
    public static final int POINT_SHADOW_TEXTURE_UNIT = MasonLights.POINT_SHADOW_UNIT;
    public static final int INDIRECT_TEXTURE_UNIT = MasonLights.INDIRECT_UNIT;
}
