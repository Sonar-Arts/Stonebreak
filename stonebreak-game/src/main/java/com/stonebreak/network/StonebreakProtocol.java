package com.stonebreak.network;

import com.openmason.engine.net.PacketRegistry;
import com.stonebreak.network.packet.chat.ChatMessageC2S;
import com.stonebreak.network.packet.chat.ChatMessageS2C;
import com.stonebreak.network.packet.entity.EntityDamageC2S;
import com.stonebreak.network.packet.entity.EntityResyncC2S;
import com.stonebreak.network.packet.entity.EntityShearC2S;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.network.packet.handshake.DisconnectC2S;
import com.stonebreak.network.packet.handshake.HandshakeC2S;
import com.stonebreak.network.packet.handshake.KeepAliveC2S;
import com.stonebreak.network.packet.handshake.KeepAliveS2C;
import com.stonebreak.network.packet.handshake.KickS2C;
import com.stonebreak.network.packet.handshake.NeedsCharacterCreationS2C;
import com.stonebreak.network.packet.handshake.WelcomeS2C;
import com.stonebreak.network.packet.player.CharacterCreationC2S;
import com.stonebreak.network.packet.player.ConsumeHeldC2S;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.player.DropItemC2S;
import com.stonebreak.network.packet.player.GiveItemS2C;
import com.stonebreak.network.packet.player.HotbarSelectC2S;
import com.stonebreak.network.packet.player.InventorySyncS2C;
import com.stonebreak.network.packet.player.KillCreditS2C;
import com.stonebreak.network.packet.player.PlayerDataS2C;
import com.stonebreak.network.packet.player.PlayerHeldItemS2C;
import com.stonebreak.network.packet.player.PlayerJoinS2C;
import com.stonebreak.network.packet.player.PlayerLeaveS2C;
import com.stonebreak.network.packet.player.PlayerLifeC2S;
import com.stonebreak.network.packet.player.PlayerPrefsC2S;
import com.stonebreak.network.packet.player.PlayerStateC2S;
import com.stonebreak.network.packet.player.PlayerStateS2C;
import com.stonebreak.network.packet.player.ViewDistanceC2S;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.network.packet.world.BlockChangeS2C;
import com.stonebreak.network.packet.world.BlockMetaS2C;
import com.stonebreak.network.packet.world.BlockStateNamesS2C;
import com.stonebreak.network.packet.world.BlockStateS2C;
import com.stonebreak.network.packet.world.BlockToggleC2S;
import com.stonebreak.network.packet.world.CheatsSetC2S;
import com.stonebreak.network.packet.world.CheatsStateS2C;
import com.stonebreak.network.packet.world.CubeAckC2S;
import com.stonebreak.network.packet.world.CubeDataS2C;
import com.stonebreak.network.packet.world.CubeHashesC2S;
import com.stonebreak.network.packet.world.CubeRequestC2S;
import com.stonebreak.network.packet.world.CubeUnloadC2S;
import com.stonebreak.network.packet.world.MultiBlockChangeS2C;
import com.stonebreak.network.packet.world.SnowLayerC2S;
import com.stonebreak.network.packet.world.TimeSetC2S;
import com.stonebreak.network.packet.world.TimeSyncS2C;
import com.stonebreak.network.packet.world.WeatherSetC2S;
import com.stonebreak.network.packet.world.WeatherSyncS2C;

import static com.openmason.engine.net.PacketDirection.CLIENTBOUND;
import static com.openmason.engine.net.PacketDirection.SERVERBOUND;

/**
 * Registers every concrete Stonebreak packet into a {@link PacketRegistry}, keyed by
 * direction. Ids are explicit per-slot constants (varint on the
 * wire) so gaps can be left for future / dedicated-server-only packets without shifting
 * existing ids.
 *
 * <p>Built once at class load; the registry is then read-only and thread-safe.
 */
public final class StonebreakProtocol {

    private static final PacketRegistry REGISTRY = build();

    /** The shared, fully-populated registry. */
    public static PacketRegistry registry() {
        return REGISTRY;
    }

    private static PacketRegistry build() {
        PacketRegistry r = new PacketRegistry();

        // ── serverbound (C2S) ──────────────────────────────────────────────
        r.register(SERVERBOUND, 1, BlockChangeC2S.class, BlockChangeC2S.CODEC);
        r.register(SERVERBOUND, 2, PlayerStateC2S.class, PlayerStateC2S.CODEC);
        // id 3 retired (PlayerHeldItemC2S — held item is server-derived now; removed in protocol v8).
        r.register(SERVERBOUND, 4, ChatMessageC2S.class, ChatMessageC2S.CODEC);
        r.register(SERVERBOUND, 5, DisconnectC2S.class, DisconnectC2S.CODEC);
        r.register(SERVERBOUND, 6, HandshakeC2S.class, HandshakeC2S.CODEC);
        // id 7 retired (PlayerDataC2S — replaced by the validated PlayerPrefsC2S; v8).
        r.register(SERVERBOUND, 8, ViewDistanceC2S.class, ViewDistanceC2S.CODEC);
        r.register(SERVERBOUND, 9, EntityDamageC2S.class, EntityDamageC2S.CODEC);
        r.register(SERVERBOUND, 10, KeepAliveC2S.class, KeepAliveC2S.CODEC);
        // 11: was ChunkResyncRequestC2S (v22); cube requests double as resyncs since v23.
        r.register(SERVERBOUND, 11, CubeRequestC2S.class, CubeRequestC2S.CODEC);
        r.register(SERVERBOUND, 12, SnowLayerC2S.class, SnowLayerC2S.CODEC);
        // id 13 retired (FurnaceSlotsC2S — replaced by ContainerActionC2S; v8).
        r.register(SERVERBOUND, 14, ProjectileSpawnC2S.class, ProjectileSpawnC2S.CODEC);
        r.register(SERVERBOUND, 15, CubeHashesC2S.class, CubeHashesC2S.CODEC);
        r.register(SERVERBOUND, 16, DropItemC2S.class, DropItemC2S.CODEC);
        r.register(SERVERBOUND, 17, EntityResyncC2S.class, EntityResyncC2S.CODEC);
        r.register(SERVERBOUND, 18, TimeSetC2S.class, TimeSetC2S.CODEC);
        r.register(SERVERBOUND, 19, BlockToggleC2S.class, BlockToggleC2S.CODEC);
        r.register(SERVERBOUND, 20, CharacterCreationC2S.class, CharacterCreationC2S.CODEC);
        r.register(SERVERBOUND, 21, EntityShearC2S.class, EntityShearC2S.CODEC);
        // id 22 retired (WorkbenchSlotsC2S — replaced by ContainerActionC2S; v8).
        r.register(SERVERBOUND, 23, CheatsSetC2S.class, CheatsSetC2S.CODEC);
        r.register(SERVERBOUND, 24, ContainerActionC2S.class, ContainerActionC2S.CODEC);
        r.register(SERVERBOUND, 25, HotbarSelectC2S.class, HotbarSelectC2S.CODEC);
        r.register(SERVERBOUND, 26, PlayerPrefsC2S.class, PlayerPrefsC2S.CODEC);
        // id 27 retired (DeathDropC2S — the server scatters the inventory at the death it decides; v22).
        r.register(SERVERBOUND, 28, PlayerLifeC2S.class, PlayerLifeC2S.CODEC);
        r.register(SERVERBOUND, 29, ConsumeHeldC2S.class, ConsumeHeldC2S.CODEC);
        r.register(SERVERBOUND, 30, CubeUnloadC2S.class, CubeUnloadC2S.CODEC);
        r.register(SERVERBOUND, 31, com.stonebreak.network.packet.player.InventoryResyncC2S.class,
                com.stonebreak.network.packet.player.InventoryResyncC2S.CODEC);
        r.register(SERVERBOUND, 32, com.stonebreak.network.packet.world.BlockBreakStartC2S.class,
                com.stonebreak.network.packet.world.BlockBreakStartC2S.CODEC);
        r.register(SERVERBOUND, 33, CubeAckC2S.class, CubeAckC2S.CODEC);
        r.register(SERVERBOUND, 34, com.stonebreak.network.packet.entity.EntityKnockbackC2S.class,
                com.stonebreak.network.packet.entity.EntityKnockbackC2S.CODEC);
        r.register(SERVERBOUND, 35, com.stonebreak.network.packet.entity.EntityStatusEffectC2S.class,
                com.stonebreak.network.packet.entity.EntityStatusEffectC2S.CODEC);
        r.register(SERVERBOUND, 36, com.stonebreak.network.packet.player.FishingRodC2S.class,
                com.stonebreak.network.packet.player.FishingRodC2S.CODEC);
        r.register(SERVERBOUND, 37, com.stonebreak.network.packet.entity.DecoyCastC2S.class,
                com.stonebreak.network.packet.entity.DecoyCastC2S.CODEC);
        r.register(SERVERBOUND, 38, WeatherSetC2S.class, WeatherSetC2S.CODEC);
        r.register(SERVERBOUND, 39, com.stonebreak.network.packet.vehicle.VehicleActionC2S.class,
                com.stonebreak.network.packet.vehicle.VehicleActionC2S.CODEC);
        r.register(SERVERBOUND, 40, com.stonebreak.network.packet.vehicle.VehicleMoveC2S.class,
                com.stonebreak.network.packet.vehicle.VehicleMoveC2S.CODEC);
        r.register(SERVERBOUND, 41, com.stonebreak.network.packet.player.PlayerDamageC2S.class,
                com.stonebreak.network.packet.player.PlayerDamageC2S.CODEC);
        r.register(SERVERBOUND, 42, com.stonebreak.network.packet.player.PlayerAppearanceC2S.class,
                com.stonebreak.network.packet.player.PlayerAppearanceC2S.CODEC);
        r.register(SERVERBOUND, 43, com.stonebreak.network.packet.player.ContainerViewC2S.class,
                com.stonebreak.network.packet.player.ContainerViewC2S.CODEC);
        r.register(SERVERBOUND, 44, com.stonebreak.network.packet.entity.RuneCastC2S.class,
                com.stonebreak.network.packet.entity.RuneCastC2S.CODEC);
        r.register(SERVERBOUND, 45, com.stonebreak.network.packet.entity.RuneHoldC2S.class,
                com.stonebreak.network.packet.entity.RuneHoldC2S.CODEC);
        r.register(SERVERBOUND, 46, com.stonebreak.network.packet.player.CraftC2S.class,
                com.stonebreak.network.packet.player.CraftC2S.CODEC);
        r.register(SERVERBOUND, 47, com.stonebreak.network.packet.world.SupercellSummonC2S.class,
            com.stonebreak.network.packet.world.SupercellSummonC2S.CODEC);

        // ── clientbound (S2C) ──────────────────────────────────────────────
        r.register(CLIENTBOUND, 1, CubeDataS2C.class, CubeDataS2C.CODEC);
        r.register(CLIENTBOUND, 2, BlockChangeS2C.class, BlockChangeS2C.CODEC);
        r.register(CLIENTBOUND, 3, MultiBlockChangeS2C.class, MultiBlockChangeS2C.CODEC);
        r.register(CLIENTBOUND, 4, PlayerStateS2C.class, PlayerStateS2C.CODEC);
        r.register(CLIENTBOUND, 5, PlayerHeldItemS2C.class, PlayerHeldItemS2C.CODEC);
        r.register(CLIENTBOUND, 6, GiveItemS2C.class, GiveItemS2C.CODEC);
        r.register(CLIENTBOUND, 7, PlayerJoinS2C.class, PlayerJoinS2C.CODEC);
        r.register(CLIENTBOUND, 8, PlayerLeaveS2C.class, PlayerLeaveS2C.CODEC);
        r.register(CLIENTBOUND, 9, ChatMessageS2C.class, ChatMessageS2C.CODEC);
        // ids 10-14, 18, 25, 29 and 38 retired (one packet per entity spawn, despawn, move, animation state,
        // variant, status, awareness): the engine's ReplicationPacket carries them all since v48.
        r.register(CLIENTBOUND, 15, KickS2C.class, KickS2C.CODEC);
        r.register(CLIENTBOUND, 16, WelcomeS2C.class, WelcomeS2C.CODEC);
        r.register(CLIENTBOUND, 17, PlayerDataS2C.class, PlayerDataS2C.CODEC);
        r.register(CLIENTBOUND, 19, TimeSyncS2C.class, TimeSyncS2C.CODEC);
        r.register(CLIENTBOUND, 20, KeepAliveS2C.class, KeepAliveS2C.CODEC);
        r.register(CLIENTBOUND, 21, BlockMetaS2C.class, BlockMetaS2C.CODEC);
        r.register(CLIENTBOUND, 22, BlockStateS2C.class, BlockStateS2C.CODEC);
        r.register(CLIENTBOUND, 23, KillCreditS2C.class, KillCreditS2C.CODEC);
        r.register(CLIENTBOUND, 24, NeedsCharacterCreationS2C.class, NeedsCharacterCreationS2C.CODEC);
        r.register(CLIENTBOUND, 26, CheatsStateS2C.class, CheatsStateS2C.CODEC);
        r.register(CLIENTBOUND, 27, InventorySyncS2C.class, InventorySyncS2C.CODEC);
        r.register(CLIENTBOUND, 28, com.stonebreak.network.packet.player.ProgressS2C.class,
                com.stonebreak.network.packet.player.ProgressS2C.CODEC);
        r.register(CLIENTBOUND, 30, com.stonebreak.network.packet.player.PlayerPositionS2C.class,
                com.stonebreak.network.packet.player.PlayerPositionS2C.CODEC);
        r.register(CLIENTBOUND, 31, WeatherSyncS2C.class, WeatherSyncS2C.CODEC);
        r.register(CLIENTBOUND, 32, com.stonebreak.network.packet.world.SoundEventS2C.class,
                com.stonebreak.network.packet.world.SoundEventS2C.CODEC);
        r.register(CLIENTBOUND, 33, com.stonebreak.network.packet.player.PlayerHealthS2C.class,
                com.stonebreak.network.packet.player.PlayerHealthS2C.CODEC);
        r.register(CLIENTBOUND, 34, com.stonebreak.network.packet.player.PlayerKnockbackS2C.class,
                com.stonebreak.network.packet.player.PlayerKnockbackS2C.CODEC);
        r.register(CLIENTBOUND, 35, com.stonebreak.network.packet.world.PvpStateS2C.class,
                com.stonebreak.network.packet.world.PvpStateS2C.CODEC);
        r.register(CLIENTBOUND, 36, BlockStateNamesS2C.class, BlockStateNamesS2C.CODEC);
        r.register(CLIENTBOUND, 37, com.stonebreak.network.packet.player.StatCreditS2C.class,
                com.stonebreak.network.packet.player.StatCreditS2C.CODEC);
        r.register(CLIENTBOUND, 39, com.stonebreak.network.packet.player.PlayerAppearanceS2C.class,
                com.stonebreak.network.packet.player.PlayerAppearanceS2C.CODEC);
        r.register(CLIENTBOUND, 40, com.stonebreak.network.packet.world.GoblinWatchS2C.class,
                com.stonebreak.network.packet.world.GoblinWatchS2C.CODEC);
        r.register(CLIENTBOUND, 41, com.stonebreak.network.packet.player.PlayerSleepS2C.class,
                com.stonebreak.network.packet.player.PlayerSleepS2C.CODEC);
        r.register(CLIENTBOUND, 42, com.stonebreak.network.packet.entity.RuneArcS2C.class,
                com.stonebreak.network.packet.entity.RuneArcS2C.CODEC);
        r.register(CLIENTBOUND, 43, com.openmason.engine.replication.ReplicationPacket.class,
                com.openmason.engine.replication.ReplicationPacket.CODEC);
        r.register(CLIENTBOUND, 44, com.stonebreak.network.packet.player.CraftResultS2C.class,
                com.stonebreak.network.packet.player.CraftResultS2C.CODEC);

        return r;
    }

    private StonebreakProtocol() {}
}
