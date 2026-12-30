package com.stonebreak.audio;

import com.openmason.engine.audio.AssetSounds;
import com.openmason.engine.audio.SoundSystem;
import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.openmason.engine.entity.model.EntityAsset;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.world.ServerMutationSinks;
import com.stonebreak.world.World;

/**
 * Data-driven entity sound playback from an SBE's {@code sounds[]} section
 * (SBE 1.4+). Like {@link BlockSounds}, there is no hardcoded table: an
 * entity whose SBE declares a {@code hurt}/{@code death}/{@code ambient}/…
 * event plays it, everything else is silent.
 *
 * <p>Note that footsteps stay block-driven ({@code step} on the block walked
 * on, via {@link MobSounds}); the events here are the entity's own voice.
 */
public final class EntitySounds {

    /** Standard entity event: took damage. */
    public static final String EVENT_HURT = "hurt";
    /** Standard entity event: died. */
    public static final String EVENT_DEATH = "death";
    /** Standard entity event: idle/ambient vocalization. */
    public static final String EVENT_AMBIENT = "ambient";

    private static final String ASSET = "entity/";

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.MODELS, EntitySounds::invalidate);
    }

    private EntitySounds() {
    }

    /**
     * Makes {@code entity} sound {@code event} wherever it lives (issue #344): in the world this
     * client renders it plays here ({@link #playAt(Entity, String)}); on the authoritative server
     * world it goes to the world's sound sink, which replicates it to the players near it. The
     * server tick thread never plays into this client's mixer (#340). Any other world is silent.
     */
    public static void emit(Entity entity, String event) {
        if (entity == null) return;
        World world = entity.getWorld();
        if (world == null) return;
        if (world == Game.getWorld()) {
            playAt(entity, event);
            com.stonebreak.fx.bindings.EntityFx.playAtFeet(entity, event);
            return;
        }
        ServerMutationSinks sinks = world.serverSinks();
        ServerMutationSinks.SoundSink sink = sinks != null ? sinks.sounds() : null;
        if (sink != null && entity.getType() != null) {
            org.joml.Vector3d pos = entity.getPosition();
            sink.onServerEntitySound(entity.getType(), event,
                    pos.x, pos.y + entity.getHeight() * 0.5, pos.z);
        }
    }

    /**
     * Plays {@code event} from the entity's SBE at the entity's position
     * (positional 3D). Unbound events and non-SBE entities no-op. Safe from any thread.
     */
    public static void playAt(Entity entity, String event) {
        if (entity == null) return;
        org.joml.Vector3d pos = entity.getPosition();
        playAt(entity.getType(), event, pos.x, pos.y + entity.getHeight() * 0.5, pos.z);
    }

    /**
     * Plays {@code event} from {@code type}'s SBE at a world position — a replicated sound
     * ({@code SoundEventS2C}) needs no live copy of the entity, so a death voice still plays
     * after the despawn that follows it.
     */
    public static void playAt(EntityType type, String event, double x, double y, double z) {
        if (type == null) return;
        SoundSystem sounds = Game.getSoundSystem();
        String objectId = type.getSbeObjectId();
        if (sounds == null || objectId == null) return;
        sounds.playEventAt(ASSET + objectId, event, AudioSpace.x(x), AudioSpace.y(y), AudioSpace.z(z), 1f,
            () -> soundsOf(objectId));
    }

    /** Drop all cached resolutions (e.g. after the SBE registry reloads). */
    public static void invalidate() {
        SoundSystem sounds = Game.getSoundSystem();
        if (sounds != null) sounds.forgetAssets(ASSET);
    }

    /** Null while the SBE registry is not up yet: asked again at the next sound. */
    private static AssetSounds soundsOf(String objectId) {
        EntityAsset asset = SbeEntityRegistry.get(objectId);
        return asset == null ? null : new AssetSounds(objectId, asset.sounds(), asset::soundBytesFor, GameSoundLoader.RESOURCES);
    }
}
