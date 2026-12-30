package com.stonebreak.audio;

import com.openmason.engine.audio.AssetSounds;
import com.openmason.engine.audio.SoundSystem;
import com.stonebreak.format.sbo.SBOParseResult;
import com.openmason.engine.format.sound.SoundData;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.core.Game;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.rendering.sbo.SBOBlockBridge;

/**
 * Data-driven block sound playback. Every block↔sound association lives in
 * the block's {@code .sbo} manifest ({@code sounds[]}, SBO 1.7+) — there is
 * no hardcoded block→sample table. Blocks whose SBO declares no sounds (or
 * that have no SBO at all) are simply silent, exactly like unlisted blocks
 * were under the old hardcoded switches.
 *
 * <p>Standard events (see {@link SoundData}): {@code step} for footsteps,
 * {@code break} when destroyed, {@code hit} while being demolished, and
 * {@code place} on placement. Assets may declare further events; use
 * {@link #playEventAt(BlockType, String, double, double, double, float)} for those.
 *
 * <p>Resolution is lazy and cached per block type: the first trigger for a
 * block loads its samples into the engine sound system (deduped across blocks
 * that share a sample). Safe from any thread: the
 * native mixer queues plays, so nothing is handed to the main thread.
 */
public final class BlockSounds {

    private static final String ASSET = "block/";

    private BlockSounds() {
    }

    /** Footstep for the local player: 2D, listener-relative. */
    public static void playStepLocal(BlockType block, float volumeScale) {
        SoundSystem sounds = Game.getSoundSystem();
        if (sounds == null || block == null || block == BlockType.AIR) return;
        sounds.playEvent(ASSET + block.name(), SoundData.EVENT_STEP, volumeScale, () -> soundsOf(block));
    }

    /** Footstep at a world position (feet): positional 3D. */
    public static void playStepAt(BlockType block, double x, double y, double z, float volumeScale) {
        playEventAt(block, SoundData.EVENT_STEP, x, y, z, volumeScale);
    }

    /** Block destroyed at block coordinates (played at the cell center). */
    public static void playBreak(BlockType block, long x, long y, long z) {
        playEventAt(block, SoundData.EVENT_BREAK, x + 0.5, y + 0.5, z + 0.5, 1f);
    }

    /** Block being demolished/attacked (crack progress) at block coordinates. */
    public static void playHit(BlockType block, long x, long y, long z) {
        playEventAt(block, SoundData.EVENT_HIT, x + 0.5, y + 0.5, z + 0.5, 1f);
    }

    /** Block placed at block coordinates. */
    public static void playPlace(BlockType block, long x, long y, long z) {
        playEventAt(block, SoundData.EVENT_PLACE, x + 0.5, y + 0.5, z + 0.5, 1f);
    }

    /** Any (possibly custom) event as positional 3D audio at a world position; unbound events no-op. */
    public static void playEventAt(BlockType block, String event,
                                   double x, double y, double z, float volumeScale) {
        SoundSystem sounds = Game.getSoundSystem();
        if (sounds == null || block == null || block == BlockType.AIR) return;
        sounds.playEventAt(ASSET + block.name(), event, AudioSpace.x(x), AudioSpace.y(y), AudioSpace.z(z), volumeScale,
            () -> soundsOf(block));
    }

    /** Drop all cached resolutions (e.g. after the SBO bridge re-initializes). */
    public static void invalidate() {
        SoundSystem sounds = Game.getSoundSystem();
        if (sounds != null) sounds.forgetAssets(ASSET);
    }

    /** Null while the SBO bridge is not up yet: asked again at the next sound. */
    private static AssetSounds soundsOf(BlockType block) {
        Renderer renderer = Game.getRenderer();
        SBOBlockBridge bridge = renderer != null ? renderer.getSBOBlockBridge() : null;
        SBOParseResult sbo = bridge != null ? bridge.getSBODefinition(block) : null;
        return sbo == null ? null : new AssetSounds(sbo.getObjectId(), sbo.sounds(), sbo::soundBytesFor, GameSoundLoader.RESOURCES);
    }
}
