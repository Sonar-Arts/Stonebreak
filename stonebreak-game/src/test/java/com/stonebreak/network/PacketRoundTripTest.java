package com.stonebreak.network;

import com.openmason.engine.net.protocol.ByteBufIO;
import com.openmason.engine.net.protocol.Packet;
import com.openmason.engine.net.protocol.PacketCodec;
import com.openmason.engine.net.protocol.PacketRegistry;
import com.stonebreak.network.packet.chat.ChatMessageC2S;
import com.stonebreak.network.packet.chat.ChatMessageS2C;
import com.stonebreak.network.packet.entity.EntityAnimS2C;
import com.stonebreak.network.packet.entity.EntityDamageC2S;
import com.stonebreak.network.packet.entity.EntityDespawnS2C;
import com.stonebreak.network.packet.entity.EntityMoveS2C;
import com.stonebreak.network.packet.entity.EntitySpawnS2C;
import com.stonebreak.network.packet.entity.EntityTeleportS2C;
import com.stonebreak.network.packet.handshake.DisconnectC2S;
import com.stonebreak.network.packet.handshake.HandshakeC2S;
import com.stonebreak.network.packet.handshake.KeepAliveC2S;
import com.stonebreak.network.packet.handshake.KeepAliveS2C;
import com.stonebreak.network.packet.handshake.KickS2C;
import com.stonebreak.network.packet.handshake.WelcomeS2C;
import com.stonebreak.world.generation.TerrainGeneratorType;
import com.stonebreak.network.packet.player.DropItemC2S;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.player.GiveItemS2C;
import com.stonebreak.network.packet.player.HotbarSelectC2S;
import com.stonebreak.network.packet.player.InventorySyncS2C;
import com.stonebreak.network.packet.player.KillCreditS2C;
import com.stonebreak.network.packet.player.PlayerDataS2C;
import com.stonebreak.network.packet.player.PlayerHeldItemS2C;
import com.stonebreak.network.packet.player.PlayerJoinS2C;
import com.stonebreak.network.packet.player.PlayerLeaveS2C;
import com.stonebreak.network.packet.player.PlayerStateC2S;
import com.stonebreak.network.packet.player.PlayerStateS2C;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.network.packet.world.BlockChangeS2C;
import com.stonebreak.network.packet.world.BlockMetaS2C;
import com.stonebreak.network.packet.world.BlockStateS2C;
import com.stonebreak.network.packet.entity.EntityResyncC2S;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.network.packet.world.BlockStateNamesS2C;
import com.stonebreak.network.packet.world.CubeAckC2S;
import com.stonebreak.network.packet.world.CubeDataS2C;
import com.stonebreak.network.packet.world.CubeHashesC2S;
import com.stonebreak.network.packet.world.CubeRequestC2S;
import com.stonebreak.network.packet.world.CubeUnloadC2S;
import com.stonebreak.network.packet.world.MultiBlockChangeS2C;
import com.stonebreak.network.packet.world.SnowLayerC2S;
import com.stonebreak.network.packet.world.TimeSyncS2C;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static com.openmason.engine.net.protocol.PacketDirection.CLIENTBOUND;
import static com.openmason.engine.net.protocol.PacketDirection.SERVERBOUND;
import static com.openmason.engine.net.protocol.ProtocolPhase.PLAY;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * §5d — every packet's codec round-trips, and the {@link StonebreakProtocol} registry maps
 * ids ↔ codecs without collisions. The "no leftover bytes" check catches field drift
 * between encode and decode.
 */
@Tag("regression")
class PacketRoundTripTest {

    private static <T extends Packet> T roundTrip(PacketCodec<T> codec, T value) {
        ByteBuf buf = Unpooled.buffer();
        try {
            codec.encode(buf, value);
            T decoded = codec.decode(buf);
            assertEquals(0, buf.readableBytes(),
                "codec left unread bytes for " + value.getClass().getSimpleName());
            return decoded;
        } finally {
            buf.release();
        }
    }

    @Test
    void scalarPacketsRoundTrip() {
        assertEquals(new HandshakeC2S(1, "player"), roundTrip(HandshakeC2S.CODEC, new HandshakeC2S(1, "player")));
        assertEquals(new WelcomeS2C(7, 123456789L, TerrainGeneratorType.DIFFUSION, 1f, 64f, 2f), roundTrip(WelcomeS2C.CODEC, new WelcomeS2C(7, 123456789L, TerrainGeneratorType.DIFFUSION, 1f, 64f, 2f)));
        // Join secrets (issue #335): issued in the welcome, presented in the next handshake.
        assertEquals(new HandshakeC2S(1, "Bob", "Zx9-_secret"), roundTrip(HandshakeC2S.CODEC, new HandshakeC2S(1, "Bob", "Zx9-_secret")));
        assertEquals("", roundTrip(HandshakeC2S.CODEC, new HandshakeC2S(1, "Bob", null)).clientSecret());
        // A pre-v16 handshake (no secret) still decodes, so the server can kick it with
        // "Protocol mismatch" instead of the decoder closing the channel.
        ByteBuf legacy = Unpooled.buffer();
        legacy.writeInt(15);
        com.openmason.engine.net.protocol.ByteBufIO.writeString(legacy, "Bob",
                com.openmason.engine.net.protocol.ByteBufIO.MAX_USERNAME_CHARS);
        assertEquals(new HandshakeC2S(15, "Bob", ""), HandshakeC2S.CODEC.decode(legacy));
        legacy.release();
        // Compression codecs the client decodes (issue #346); a pre-v20 handshake lists none.
        assertEquals(new HandshakeC2S(20, "Bob", "s", 0b110), roundTrip(HandshakeC2S.CODEC, new HandshakeC2S(20, "Bob", "s", 0b110)));
        assertEquals(0, new HandshakeC2S(20, "Bob", "s").compressionCodecs());
        var half = com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset.ONE_TO_TWO;
        WelcomeS2C scaled = new WelcomeS2C(7, 1L, TerrainGeneratorType.STANDARD, half, 1, 2, 3, "s");
        assertEquals(scaled, roundTrip(WelcomeS2C.CODEC, scaled));
        assertEquals(half, roundTrip(WelcomeS2C.CODEC, scaled).terrainScale());
        // Protocol 27: 1:1 (15 m blocks) is a terrain scale on the wire too.
        var one = com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset.ONE_TO_ONE;
        WelcomeS2C fine = new WelcomeS2C(7, 1L, TerrainGeneratorType.DIFFUSION, one, 1, 2, 3, "s");
        assertEquals(one, roundTrip(WelcomeS2C.CODEC, fine).terrainScale());
        assertEquals(com.stonebreak.world.generation.ClimateLayout.BELTS, scaled.climateLayout());
        WelcomeS2C zoned = new WelcomeS2C(7, 1L, TerrainGeneratorType.DIFFUSION, half,
                com.stonebreak.world.generation.ClimateLayout.LATITUDE, 1, 2, 3, "s");
        assertEquals(zoned, roundTrip(WelcomeS2C.CODEC, zoned));
        assertEquals(com.stonebreak.world.generation.ClimateLayout.LATITUDE,
                roundTrip(WelcomeS2C.CODEC, zoned).climateLayout());
        // Protocol 26: the world's height-curve version (a saved v1 world keeps v1 on its clients).
        assertEquals(com.stonebreak.world.generation.HeightCurveVersion.CURRENT, zoned.heightCurve());
        for (var curve : com.stonebreak.world.generation.HeightCurveVersion.values()) {
            WelcomeS2C curved = new WelcomeS2C(7, 1L, TerrainGeneratorType.DIFFUSION, half,
                    com.stonebreak.world.generation.ClimateLayout.ZONES, curve, 1, 2, 3, "s");
            assertEquals(curved, roundTrip(WelcomeS2C.CODEC, curved));
            assertEquals(curve, roundTrip(WelcomeS2C.CODEC, curved).heightCurve());
        }
        // Protocol 28: the world's terrain model (the server's record travels as is; a saved pre-model world = LEGACY, v4,
        // which every side resolves to the default since v4 was retired); none given = LEGACY.
        assertEquals(com.stonebreak.world.generation.TerrainModelRef.LEGACY, zoned.terrainModel());
        for (var model : new com.stonebreak.world.generation.TerrainModelRef[]{
                com.stonebreak.world.generation.TerrainModelRef.LEGACY,
                new com.stonebreak.world.generation.TerrainModelRef("checkpoints/exp2-r1", "ceafecb2d1cfd794eabaf176"),
                new com.stonebreak.world.generation.TerrainModelRef("/abs/dev folder/world_exp2b", "")}) {
            WelcomeS2C modelled = new WelcomeS2C(7, 1L, TerrainGeneratorType.DIFFUSION, half,
                    com.stonebreak.world.generation.ClimateLayout.BELTS,
                    com.stonebreak.world.generation.HeightCurveVersion.V2, model, 1, 2, 3, "s");
            assertEquals(modelled, roundTrip(WelcomeS2C.CODEC, modelled));
            assertEquals(model, roundTrip(WelcomeS2C.CODEC, modelled).terrainModel());
        }
        // protocol 29: the world's Standard shape (a Standard client's FastLOD builds the server world's shape)
        for (var shape : com.stonebreak.world.generation.StandardShapeVersion.values()) {
            WelcomeS2C shaped = new WelcomeS2C(7, 1L, TerrainGeneratorType.STANDARD, half,
                    com.stonebreak.world.generation.ClimateLayout.BELTS,
                    com.stonebreak.world.generation.HeightCurveVersion.V2,
                    com.stonebreak.world.generation.TerrainModelRef.LEGACY, shape, 1, 2, 3, "s");
            assertEquals(shape, roundTrip(WelcomeS2C.CODEC, shaped).standardShape());
        }
        assertEquals(new WelcomeS2C(7, 1L, TerrainGeneratorType.STANDARD, 1f, 2f, 3f, "Zx9-_secret"),
                roundTrip(WelcomeS2C.CODEC, new WelcomeS2C(7, 1L, TerrainGeneratorType.STANDARD, 1f, 2f, 3f, "Zx9-_secret")));
        assertEquals(new KickS2C("bye"), roundTrip(KickS2C.CODEC, new KickS2C("bye")));
        assertEquals(new DisconnectC2S("leaving"), roundTrip(DisconnectC2S.CODEC, new DisconnectC2S("leaving")));
        assertEquals(new BlockChangeC2S(10, 64, -5, (short) 3, (short) 1), roundTrip(BlockChangeC2S.CODEC, new BlockChangeC2S(10, 64, -5, (short) 3, (short) 1)));
        assertEquals(new BlockChangeC2S(10, 64, -5, (short) 43, (short) 0, "torch:state=Side;facing=WEST"),
                roundTrip(BlockChangeC2S.CODEC, new BlockChangeC2S(10, 64, -5, (short) 43, (short) 0, "torch:state=Side;facing=WEST")));
        assertEquals("", roundTrip(BlockChangeC2S.CODEC, new BlockChangeC2S(1, 2, 3, (short) 4, (short) 5, null)).placementState());
        assertEquals(new BlockChangeS2C(10, 64, -5, (short) 3), roundTrip(BlockChangeS2C.CODEC, new BlockChangeS2C(10, 64, -5, (short) 3)));
        assertEquals(new PlayerStateC2S(1f, 2f, 3f, 90f, -10f, (byte) 0), roundTrip(PlayerStateC2S.CODEC, new PlayerStateC2S(1f, 2f, 3f, 90f, -10f, (byte) 0)));
        assertEquals(new PlayerStateC2S(1f, 2f, 3f, 90f, -10f, (short) 0x7FF), roundTrip(PlayerStateC2S.CODEC, new PlayerStateC2S(1f, 2f, 3f, 90f, -10f, (short) 0x7FF)));
        assertEquals(new PlayerStateS2C(4, 1f, 2f, 3f, 90f, -10f, (short) 0x5BF), roundTrip(PlayerStateS2C.CODEC, new PlayerStateS2C(4, 1f, 2f, 3f, 90f, -10f, (short) 0x5BF)));
        // The arm gesture rides along as its own byte, past all 16 flag bits.
        byte gust = com.stonebreak.player.animation.PlayerGesture.CAST_GUST.wire();
        assertEquals(gust, roundTrip(PlayerStateC2S.CODEC, new PlayerStateC2S(1f, 2f, 3f, 0f, 0f, (short) -1, gust)).gesture());
        assertEquals(gust, roundTrip(PlayerStateS2C.CODEC, new PlayerStateS2C(4, 1f, 2f, 3f, 0f, 0f, (short) -1, gust)).gesture());
        assertEquals(com.stonebreak.player.animation.PlayerGesture.NONE,
                com.stonebreak.player.animation.PlayerGesture.fromWire(99), "an unknown gesture is none");
        assertEquals(new HotbarSelectC2S(5), roundTrip(HotbarSelectC2S.CODEC, new HotbarSelectC2S(5)));
        for (com.stonebreak.mobs.entities.ai.AwarenessController.AwarenessState state
                : com.stonebreak.mobs.entities.ai.AwarenessController.AwarenessState.values()) {
            var awareness = new com.stonebreak.network.packet.entity.EntityAwarenessS2C(42, state);
            assertEquals(awareness, roundTrip(com.stonebreak.network.packet.entity.EntityAwarenessS2C.CODEC, awareness));
        }
        assertEquals(new com.stonebreak.network.packet.player.ConsumeHeldC2S(1032, 70_000),
            roundTrip(com.stonebreak.network.packet.player.ConsumeHeldC2S.CODEC,
                new com.stonebreak.network.packet.player.ConsumeHeldC2S(1032, 70_000)));
        assertEquals(new com.stonebreak.network.packet.player.PlayerLifeC2S(true, 1.5f, -64f, 3f),
            roundTrip(com.stonebreak.network.packet.player.PlayerLifeC2S.CODEC,
                new com.stonebreak.network.packet.player.PlayerLifeC2S(true, 1.5f, -64f, 3f)));
        assertEquals(new com.stonebreak.network.packet.player.PlayerLifeC2S(false, 0f, 70f, 0f),
            roundTrip(com.stonebreak.network.packet.player.PlayerLifeC2S.CODEC,
                new com.stonebreak.network.packet.player.PlayerLifeC2S(false, 0f, 70f, 0f)));
        assertEquals(new ContainerActionC2S(10, 64, -5, ContainerActionC2S.ContainerKind.FURNACE,
                ContainerActionC2S.Region.FURNACE_ING, (byte) 0, ContainerActionC2S.Action.PUT_ALL, (short) 8, true),
            roundTrip(ContainerActionC2S.CODEC, new ContainerActionC2S(10, 64, -5,
                ContainerActionC2S.ContainerKind.FURNACE, ContainerActionC2S.Region.FURNACE_ING,
                (byte) 0, ContainerActionC2S.Action.PUT_ALL, (short) 8, true)));
        assertEquals(new PlayerHeldItemS2C(2, 5), roundTrip(PlayerHeldItemS2C.CODEC, new PlayerHeldItemS2C(2, 5)));
        assertEquals(new GiveItemS2C(3, 64), roundTrip(GiveItemS2C.CODEC, new GiveItemS2C(3, 64)));
        assertEquals(new PlayerJoinS2C(2, "bob", 1f, 2f, 3f), roundTrip(PlayerJoinS2C.CODEC, new PlayerJoinS2C(2, "bob", 1f, 2f, 3f)));
        byte[] look = {'O', 'L', 1, 0, 2, 7, 9};
        assertEquals(new PlayerJoinS2C(2, "bob", 1f, 2f, 3f, look),
            roundTrip(PlayerJoinS2C.CODEC, new PlayerJoinS2C(2, "bob", 1f, 2f, 3f, look)));
        assertEquals(new com.stonebreak.network.packet.player.PlayerAppearanceC2S(look, true),
            roundTrip(com.stonebreak.network.packet.player.PlayerAppearanceC2S.CODEC,
                new com.stonebreak.network.packet.player.PlayerAppearanceC2S(look, true)));
        assertEquals(new com.stonebreak.network.packet.player.PlayerAppearanceS2C(5, look),
            roundTrip(com.stonebreak.network.packet.player.PlayerAppearanceS2C.CODEC,
                new com.stonebreak.network.packet.player.PlayerAppearanceS2C(5, look)));
        assertEquals(new PlayerLeaveS2C(2), roundTrip(PlayerLeaveS2C.CODEC, new PlayerLeaveS2C(2)));
        assertEquals(new ChatMessageC2S("hi"), roundTrip(ChatMessageC2S.CODEC, new ChatMessageC2S("hi")));
        assertEquals(new ChatMessageS2C(1, "bob", "hi"), roundTrip(ChatMessageS2C.CODEC, new ChatMessageS2C(1, "bob", "hi")));
        assertEquals(new EntitySpawnS2C(9, 1, 1f, 2f, 3f, 90f, "variant"), roundTrip(EntitySpawnS2C.CODEC, new EntitySpawnS2C(9, 1, 1f, 2f, 3f, 90f, "variant")));
        assertEquals(new EntityDespawnS2C(9), roundTrip(EntityDespawnS2C.CODEC, new EntityDespawnS2C(9)));
        assertEquals(new EntityDamageC2S(9, 4.5f, (byte) 1, (byte) 2, (byte) 0, true), roundTrip(EntityDamageC2S.CODEC, new EntityDamageC2S(9, 4.5f, (byte) 1, (byte) 2, (byte) 0, true)));
        assertEquals(new EntityDamageC2S(9, 4.5f, (byte) 9, (byte) 2, (byte) 1, false), roundTrip(EntityDamageC2S.CODEC, new EntityDamageC2S(9, 4.5f, (byte) 9, (byte) 2, (byte) 1, false)));
        assertEquals(new EntityMoveS2C(9, (short) 1, (short) 2, (short) 3, (short) 900), roundTrip(EntityMoveS2C.CODEC, new EntityMoveS2C(9, (short) 1, (short) 2, (short) 3, (short) 900)));
        assertEquals(new EntityTeleportS2C(9, 1f, 2f, 3f, 90f), roundTrip(EntityTeleportS2C.CODEC, new EntityTeleportS2C(9, 1f, 2f, 3f, 90f)));
        assertEquals(new EntityAnimS2C(9, "Grazing"), roundTrip(EntityAnimS2C.CODEC, new EntityAnimS2C(9, "Grazing")));
        // Free-form visual states (a dinghy's seats and oars) still travel as strings.
        assertEquals(new EntityAnimS2C(9, "3,-2;p7;-"), roundTrip(EntityAnimS2C.CODEC, new EntityAnimS2C(9, "3,-2;p7;-")));
        assertEquals(new KeepAliveC2S(0x1122334455667788L), roundTrip(KeepAliveC2S.CODEC, new KeepAliveC2S(0x1122334455667788L)));
        assertEquals(new KeepAliveS2C(Long.MIN_VALUE, 250), roundTrip(KeepAliveS2C.CODEC, new KeepAliveS2C(Long.MIN_VALUE, 250)));
        assertEquals(new TimeSyncS2C(23_999L, 1.0f, false), roundTrip(TimeSyncS2C.CODEC, new TimeSyncS2C(23_999L, 1.0f, false)));
        assertEquals(new TimeSyncS2C(0L, 2.5f, true), roundTrip(TimeSyncS2C.CODEC, new TimeSyncS2C(0L, 2.5f, true)));
        assertEquals(new com.stonebreak.network.packet.world.TimeSetC2S(18_000L),
            roundTrip(com.stonebreak.network.packet.world.TimeSetC2S.CODEC,
                new com.stonebreak.network.packet.world.TimeSetC2S(18_000L)));
        for (boolean enabled : new boolean[] {true, false}) {
            assertEquals(new com.stonebreak.network.packet.world.CheatsSetC2S(enabled),
                roundTrip(com.stonebreak.network.packet.world.CheatsSetC2S.CODEC,
                    new com.stonebreak.network.packet.world.CheatsSetC2S(enabled)));
            assertEquals(new com.stonebreak.network.packet.world.CheatsStateS2C(enabled),
                roundTrip(com.stonebreak.network.packet.world.CheatsStateS2C.CODEC,
                    new com.stonebreak.network.packet.world.CheatsStateS2C(enabled)));
        }
        java.util.List<com.stonebreak.world.weather.WeatherZone> zones = java.util.List.of(
            new com.stonebreak.world.weather.WeatherZone(-1234.5, 6789.25, 1500f, com.stonebreak.world.weather.WeatherMode.STORM),
            new com.stonebreak.world.weather.WeatherZone(10, -20, 800f, com.stonebreak.world.weather.WeatherMode.CLEAR));
        for (com.stonebreak.world.weather.WeatherMode mode : com.stonebreak.world.weather.WeatherMode.values()) {
            assertEquals(new com.stonebreak.network.packet.world.WeatherSyncS2C(123_456.75, mode, zones),
                roundTrip(com.stonebreak.network.packet.world.WeatherSyncS2C.CODEC,
                    new com.stonebreak.network.packet.world.WeatherSyncS2C(123_456.75, mode, zones)));
            assertEquals(new com.stonebreak.network.packet.world.WeatherSetC2S(mode, mode.ordinal() % 2 == 0),
                roundTrip(com.stonebreak.network.packet.world.WeatherSetC2S.CODEC,
                    new com.stonebreak.network.packet.world.WeatherSetC2S(mode, mode.ordinal() % 2 == 0)));
        }
        assertEquals(new DropItemC2S(12, 64), roundTrip(DropItemC2S.CODEC, new DropItemC2S(12, 64)));
        // Intent seqs (protocol 13): placements, tosses, snow, toggles, death drops.
        assertEquals(new BlockChangeC2S(10, 64, -5, (short) 3, (short) 1, "", 2_000_000),
            roundTrip(BlockChangeC2S.CODEC, new BlockChangeC2S(10, 64, -5, (short) 3, (short) 1, "", 2_000_000)));
        assertEquals(new DropItemC2S(12, 64, 77), roundTrip(DropItemC2S.CODEC, new DropItemC2S(12, 64, 77)));
        assertEquals(new SnowLayerC2S(1, 2, 3, (byte) 4, 78), roundTrip(SnowLayerC2S.CODEC, new SnowLayerC2S(1, 2, 3, (byte) 4, 78)));
        assertEquals(new com.stonebreak.network.packet.world.BlockToggleC2S(1, 2, 3, 79),
            roundTrip(com.stonebreak.network.packet.world.BlockToggleC2S.CODEC,
                new com.stonebreak.network.packet.world.BlockToggleC2S(1, 2, 3, 79)));
        assertEquals(new com.stonebreak.network.packet.player.InventoryResyncC2S(),
            roundTrip(com.stonebreak.network.packet.player.InventoryResyncC2S.CODEC,
                new com.stonebreak.network.packet.player.InventoryResyncC2S()));
        assertEquals(new SnowLayerC2S(10, 64, -5, (byte) 8), roundTrip(SnowLayerC2S.CODEC, new SnowLayerC2S(10, 64, -5, (byte) 8)));
        assertEquals(new SnowLayerC2S(0, 0, 0, (byte) 0), roundTrip(SnowLayerC2S.CODEC, new SnowLayerC2S(0, 0, 0, (byte) 0)));
        assertEquals(new BlockStateS2C(10, 64, -5, "furnace:state=Lit;ing=B:1:3;fuel=I:20:2;out=B:5:1;burn=100;burnTotal=200;cook=40"),
            roundTrip(BlockStateS2C.CODEC, new BlockStateS2C(10, 64, -5, "furnace:state=Lit;ing=B:1:3;fuel=I:20:2;out=B:5:1;burn=100;burnTotal=200;cook=40")));
        assertEquals(new InventorySyncS2C("B:1:3|I:20:2|B:0:0", 7_000),
            roundTrip(InventorySyncS2C.CODEC, new InventorySyncS2C("B:1:3|I:20:2|B:0:0", 7_000)));
        assertEquals(new BlockStateS2C(10, 64, -5, "workbench:grid=", 300_000),
            roundTrip(BlockStateS2C.CODEC, new BlockStateS2C(10, 64, -5, "workbench:grid=", 300_000)));
        assertEquals(new KillCreditS2C(2, 7.5f, true, 15, 42, (byte) 7, (byte) 2, true, false, 1f, 65.5f, -3f), roundTrip(KillCreditS2C.CODEC, new KillCreditS2C(2, 7.5f, true, 15, 42, (byte) 7, (byte) 2, true, false, 1f, 65.5f, -3f)));
        assertEquals(new KillCreditS2C(0, 1f, false, 0, -1, (byte) 1, (byte) 0, false, true, 0f, 0f, 0f), roundTrip(KillCreditS2C.CODEC, new KillCreditS2C(0, 1f, false, 0, -1, (byte) 1, (byte) 0, false, true, 0f, 0f, 0f)));
        assertEquals(new com.stonebreak.network.packet.player.StatCreditS2C(com.stonebreak.network.packet.player.StatCreditS2C.STAT_ITEMS_CRAFTED, 64),
                roundTrip(com.stonebreak.network.packet.player.StatCreditS2C.CODEC,
                        new com.stonebreak.network.packet.player.StatCreditS2C(com.stonebreak.network.packet.player.StatCreditS2C.STAT_ITEMS_CRAFTED, 64)));
        assertEquals(new EntityResyncC2S(), roundTrip(EntityResyncC2S.CODEC, new EntityResyncC2S()));
        assertEquals(new com.stonebreak.network.packet.player.PlayerPrefsC2S(7, "{\"k\":1}"),
            roundTrip(com.stonebreak.network.packet.player.PlayerPrefsC2S.CODEC,
                new com.stonebreak.network.packet.player.PlayerPrefsC2S(7, "{\"k\":1}")));
        // #421: the provisional (respec window) flag survives the wire.
        assertEquals(new com.stonebreak.network.packet.player.PlayerPrefsC2S(8, true, "{}"),
            roundTrip(com.stonebreak.network.packet.player.PlayerPrefsC2S.CODEC,
                new com.stonebreak.network.packet.player.PlayerPrefsC2S(8, true, "{}")));
    }

    @Test
    void oversizedPlayerPrefsEncodeAsAnEmptyPayloadNotAnUndecodableFrame() {
        // 40k three-byte characters: under 64 K chars (the old char-based truncation let it
        // through) but 120 KB of UTF-8 — the decoder's byte cap used to kill the connection.
        String big = "\u20ac".repeat(40_000);
        assertFalse(com.stonebreak.network.packet.player.PlayerPrefsC2S.fits(big));
        com.stonebreak.network.packet.player.PlayerPrefsC2S decoded =
            roundTrip(com.stonebreak.network.packet.player.PlayerPrefsC2S.CODEC,
                new com.stonebreak.network.packet.player.PlayerPrefsC2S(3, big));
        assertEquals(3, decoded.seq(), "the seq survives so the server can still ack it");
        assertEquals("", decoded.json(), "oversized payload -> empty (refused + answered)");
        // Nothing is silently truncated into invalid JSON any more.
        String fits = "{\"k\":\"" + "a".repeat(1000) + "\"}";
        assertEquals(fits, new com.stonebreak.network.packet.player.PlayerPrefsC2S(1, fits).json());
    }

    /**
     * World positions travel as int64 cell + float offset (#445): far from the origin and below
     * y = 0 they keep sub-millimetre precision, which a float position lost past ~2^17 blocks.
     */
    @Test
    void positionsKeepPrecisionFarFromTheOriginAndBelowZero() {
        double x = 3.0e9 + 0.371, y = -300.25, z = -7_500_000_123.875;
        PlayerStateC2S state = roundTrip(PlayerStateC2S.CODEC, new PlayerStateC2S(x, y, z, 45f, -5f, (short) 1));
        assertEquals(x, state.x(), 1e-6);
        assertEquals(y, state.y(), 1e-6);
        assertEquals(z, state.z(), 1e-6);
        assertEquals(45f, state.yaw());

        PlayerStateS2C remote = roundTrip(PlayerStateS2C.CODEC, new PlayerStateS2C(3, x, y, z, 1f, 2f, (short) 0));
        assertEquals(x, remote.x(), 1e-6);
        assertEquals(z, remote.z(), 1e-6);

        EntitySpawnS2C spawn = roundTrip(EntitySpawnS2C.CODEC, new EntitySpawnS2C(9, 1, x, y, z, 90f, ""));
        assertEquals(x, spawn.x(), 1e-6);
        assertEquals(y, spawn.y(), 1e-6);
        EntityTeleportS2C tp = roundTrip(EntityTeleportS2C.CODEC, new EntityTeleportS2C(9, x, y, z, 0f));
        assertEquals(z, tp.z(), 1e-6);
        PlayerJoinS2C join = roundTrip(PlayerJoinS2C.CODEC, new PlayerJoinS2C(2, "bob", x, y, z));
        assertEquals(x, join.x(), 1e-6);
        var pos = roundTrip(com.stonebreak.network.packet.player.PlayerPositionS2C.CODEC,
            new com.stonebreak.network.packet.player.PlayerPositionS2C(x, y, z));
        assertEquals(y, pos.y(), 1e-6);
        var life = roundTrip(com.stonebreak.network.packet.player.PlayerLifeC2S.CODEC,
            new com.stonebreak.network.packet.player.PlayerLifeC2S(false, x, y, z));
        assertEquals(x, life.x(), 1e-6);
        KillCreditS2C credit = roundTrip(KillCreditS2C.CODEC,
            new KillCreditS2C(1, 2f, false, 0, 5, (byte) 0, (byte) 0, false, false, x, y, z));
        assertEquals(z, credit.z(), 1e-6);
        ProjectileSpawnC2S shot = roundTrip(ProjectileSpawnC2S.CODEC, new ProjectileSpawnC2S(
            ProjectileSpawnC2S.KIND_ARROW, x, y, z, 0f, 30f, 0f, new float[0], 4));
        assertEquals(x, shot.x(), 1e-6);
        assertEquals(30f, shot.vy());
        var rod = roundTrip(com.stonebreak.network.packet.player.FishingRodC2S.CODEC,
            new com.stonebreak.network.packet.player.FishingRodC2S(x, y, z, 0f, 0f, 1f, 3));
        assertEquals(y, rod.y(), 1e-6);
        var place = roundTrip(com.stonebreak.network.packet.vehicle.VehicleActionC2S.CODEC,
            com.stonebreak.network.packet.vehicle.VehicleActionC2S.place(x, y, z, 10f, 2));
        assertEquals(z, place.z(), 1e-6);
        var row = roundTrip(com.stonebreak.network.packet.vehicle.VehicleMoveC2S.CODEC,
            new com.stonebreak.network.packet.vehicle.VehicleMoveC2S(7, x, y, z, 10f, (byte) 1, (byte) 0));
        assertEquals(x, row.x(), 1e-6);
        var sound = roundTrip(com.stonebreak.network.packet.world.SoundEventS2C.CODEC,
            com.stonebreak.network.packet.world.SoundEventS2C.block(1, "break", x, y, z));
        assertEquals(z, sound.z(), 1e-6);
    }

    @Test
    void runeSpellPackets() {
        var runes = java.util.List.of(com.stonebreak.player.combat.magic.runes.RuneType.FIRE,
            com.stonebreak.player.combat.magic.runes.RuneType.PROJECTILE,
            com.stonebreak.player.combat.magic.runes.RuneType.WIND);
        var cast = new com.stonebreak.network.packet.entity.RuneCastC2S(7, 1.5, 65, -3.25, 0f, 0.6f, 0.8f, 0.9f,
            true, runes);
        assertEquals(cast, roundTrip(com.stonebreak.network.packet.entity.RuneCastC2S.CODEC, cast));
        var hold = new com.stonebreak.network.packet.entity.RuneHoldC2S(7, true);
        assertEquals(hold, roundTrip(com.stonebreak.network.packet.entity.RuneHoldC2S.CODEC, hold));
    }

    @Test
    void positionCellAndOffsetEncodingIsCompactAndRejectsBadOffsets() {
        ByteBuf buf = Unpooled.buffer();
        try {
            com.stonebreak.network.packet.NetCoords.writePosition(buf, 0.5);
            assertEquals(5, buf.readableBytes(), "a cell near the origin is one varint byte + a float");
            assertEquals(0.5, com.stonebreak.network.packet.NetCoords.readPosition(buf));
            // A just-below-integer value whose float offset rounds to 1 moves to the next cell.
            com.stonebreak.network.packet.NetCoords.writePosition(buf, 4.999999999);
            assertEquals(5.0, com.stonebreak.network.packet.NetCoords.readPosition(buf), 1e-6);
            com.stonebreak.network.packet.NetCoords.writeVarLong(buf, 3);
            buf.writeFloat(1.5f); // offset outside [0, 1)
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> com.stonebreak.network.packet.NetCoords.readPosition(buf));
            buf.clear();
            for (long v : new long[]{0, -1, 1, Long.MIN_VALUE, Long.MAX_VALUE, -384, 3_000_000_000L}) {
                com.stonebreak.network.packet.NetCoords.writeVarLong(buf, v);
                assertEquals(v, com.stonebreak.network.packet.NetCoords.readVarLong(buf));
            }
        } finally {
            buf.release();
        }
    }

    @Test
    void projectileSpawnRoundTrips() {
        ProjectileSpawnC2S p = new ProjectileSpawnC2S(
            ProjectileSpawnC2S.KIND_RUNE_BOLT, 1f, 65f, -3f, 0.5f, 0.1f, -0.8f,
            new float[]{0f, 12.5f, 40f, 2f, 6f, 4f});
        ProjectileSpawnC2S decoded = roundTrip(ProjectileSpawnC2S.CODEC, p);
        assertEquals(p.kind(), decoded.kind());
        assertEquals(p.x(), decoded.x());
        assertEquals(p.vz(), decoded.vz());
        assertArrayEquals(p.params(), decoded.params());
        // Empty params (arrow/fire bolt) survive too.
        assertArrayEquals(new float[0],
            roundTrip(ProjectileSpawnC2S.CODEC, new ProjectileSpawnC2S(
                ProjectileSpawnC2S.KIND_ARROW, 0f, 0f, 0f, 0f, 30f, 0f, new float[0])).params());
        // An arrow carries its intent seq (protocol 13).
        assertEquals(81, roundTrip(ProjectileSpawnC2S.CODEC, new ProjectileSpawnC2S(
                ProjectileSpawnC2S.KIND_ARROW, 0f, 0f, 0f, 0f, 30f, 0f, new float[0], 81)).seq());
    }

    @Test
    void cubeListsRoundTripWithFullLongCoordinates() {
        long[] cubes = {1, -2, 3, Long.MIN_VALUE, Long.MAX_VALUE, 0, -12, 19, 1L << 40};
        assertArrayEquals(cubes, roundTrip(CubeRequestC2S.CODEC, new CubeRequestC2S(cubes)).cubes());
        assertArrayEquals(cubes, roundTrip(CubeUnloadC2S.CODEC, new CubeUnloadC2S(cubes)).cubes());
        int[] hashes = {7, 0xDEADBEEF, -1};
        CubeHashesC2S h = roundTrip(CubeHashesC2S.CODEC, new CubeHashesC2S(cubes, hashes));
        assertArrayEquals(cubes, h.cubes());
        assertArrayEquals(hashes, h.hashes());
        // Small coordinates stay small on the wire (zigzag varlongs: one byte each near the origin).
        ByteBuf buf = Unpooled.buffer();
        CubeRequestC2S.CODEC.encode(buf, new CubeRequestC2S(new long[]{1, -1, 0}));
        assertEquals(4, buf.readableBytes());
        buf.release();
    }

    @Test
    void cubeListsRejectOversizedLists() {
        long[] tooMany = new long[(CubeRequestC2S.MAX_CUBES + 1) * 3];
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> roundTrip(CubeRequestC2S.CODEC, new CubeRequestC2S(tooMany)));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> roundTrip(CubeUnloadC2S.CODEC, new CubeUnloadC2S(tooMany)));
    }

    @Test
    void cubeAckRoundTripsAndRejectsHostileValues() {
        CubeAckC2S ack = roundTrip(CubeAckC2S.CODEC, new CubeAckC2S(12, 300, 9.5f));
        assertEquals(new CubeAckC2S(12, 300, 9.5f), ack);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> roundTrip(CubeAckC2S.CODEC, new CubeAckC2S(-1, 0, 1f)));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> roundTrip(CubeAckC2S.CODEC, new CubeAckC2S(1, -5, 1f)));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> roundTrip(CubeAckC2S.CODEC, new CubeAckC2S(1, 0, Float.NaN)));
    }

    @Test
    void blockStateNamesRoundTripAndRejectBadIds() {
        BlockStateNamesS2C names = new BlockStateNamesS2C(27, java.util.List.of("facing=north", "lit=true", ""));
        assertEquals(names, roundTrip(BlockStateNamesS2C.CODEC, names));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> roundTrip(BlockStateNamesS2C.CODEC, new BlockStateNamesS2C(0, java.util.List.of("x"))));
    }

    @Test
    void viewDistanceCarriesTheVerticalRadius() {
        var vd = new com.stonebreak.network.packet.player.ViewDistanceC2S(12, 192);
        assertEquals(vd, roundTrip(com.stonebreak.network.packet.player.ViewDistanceC2S.CODEC, vd));
    }

    @Test
    void entityStatusEffectIntentRoundTrips() {
        var se = roundTrip(com.stonebreak.network.packet.entity.EntityStatusEffectC2S.CODEC,
            new com.stonebreak.network.packet.entity.EntityStatusEffectC2S(7, (byte) 4, 3.5f, 0.25f));
        assertEquals(new com.stonebreak.network.packet.entity.EntityStatusEffectC2S(7, (byte) 4, 3.5f, 0.25f), se);
    }

    @Test
    void entityStatusRoundTripsEveryEffectBitAndQuantizesHealth() {
        int all = com.stonebreak.mobs.entities.status.StatusEffectBits.sanitize(0xFFFF_FFFF);
        var st = roundTrip(com.stonebreak.network.packet.entity.EntityStatusS2C.CODEC,
            new com.stonebreak.network.packet.entity.EntityStatusS2C(12, 0.3f, all));
        assertEquals(12, st.networkId());
        assertEquals(all, st.statusBits(), "every effect's bit survives the wire");
        assertEquals(0x8001_0000, roundTrip(com.stonebreak.network.packet.entity.EntityStatusS2C.CODEC,
            new com.stonebreak.network.packet.entity.EntityStatusS2C(1, 1f, 0x8001_0000)).statusBits(),
            "all 32 bits of the field");
        assertEquals(0.3f, st.healthFraction(), 1e-4f);
        assertEquals(1f, roundTrip(com.stonebreak.network.packet.entity.EntityStatusS2C.CODEC,
            new com.stonebreak.network.packet.entity.EntityStatusS2C(1, 1f, 0)).healthFraction());
        assertEquals(0f, roundTrip(com.stonebreak.network.packet.entity.EntityStatusS2C.CODEC,
            new com.stonebreak.network.packet.entity.EntityStatusS2C(1, Float.NaN, 0)).healthFraction(),
            "a NaN fraction reads as empty, never garbage");
        assertEquals(1f, roundTrip(com.stonebreak.network.packet.entity.EntityStatusS2C.CODEC,
            new com.stonebreak.network.packet.entity.EntityStatusS2C(1, 7f, 0)).healthFraction(),
            "over-full clamps to full");
    }

    @Test
    void runeArcRoundTrips() {
        var arc = new com.stonebreak.network.packet.entity.RuneArcS2C(-12.25, 64.5, 1_000_000.75, -9.5, 65.125, 1_000_003);
        assertEquals(arc, roundTrip(com.stonebreak.network.packet.entity.RuneArcS2C.CODEC, arc));
        assertEquals(arc, viaRegistry(StonebreakProtocol.registry(), PLAY, CLIENTBOUND, arc));
    }

    @Test
    void entityKnockbackRoundTrips() {
        var kb = roundTrip(com.stonebreak.network.packet.entity.EntityKnockbackC2S.CODEC,
            new com.stonebreak.network.packet.entity.EntityKnockbackC2S(7, 0.6f, -0.8f, 9f, 4f));
        org.junit.jupiter.api.Assertions.assertEquals(7, kb.targetNetworkId());
        org.junit.jupiter.api.Assertions.assertEquals(-0.8f, kb.dirZ());
        org.junit.jupiter.api.Assertions.assertEquals(4f, kb.vertical());
    }

    @Test
    void blockMetaRoundTrips() {
        int[] packed = {(0x123 << 16) | 1, (0x456 << 16) | 8, (0x789 << 16)};
        BlockMetaS2C decoded = roundTrip(BlockMetaS2C.CODEC,
            new BlockMetaS2C(1, -2, 3, BlockMetaS2C.KIND_SNOW_LAYERS, packed));
        assertEquals(1, decoded.sectionX());
        assertEquals(-2, decoded.sectionY());
        assertEquals(3, decoded.sectionZ());
        assertEquals(BlockMetaS2C.KIND_SNOW_LAYERS, decoded.metaKind());
        assertArrayEquals(packed, decoded.packed());
    }

    @Test
    void blockMetaWaterLevelRoundTrips() {
        // Water layer values: 1..7 flowing, 8 falling, 0 = removed/became-source.
        int[] packed = {(0x0F0 << 16) | 1, (0xFFF << 16) | 8, (0x001 << 16) | 7, (0x234 << 16)};
        BlockMetaS2C decoded = roundTrip(BlockMetaS2C.CODEC,
            new BlockMetaS2C(-4, 2, 9, BlockMetaS2C.KIND_WATER_LEVEL, packed));
        assertEquals(-4, decoded.sectionX());
        assertEquals(2, decoded.sectionY());
        assertEquals(9, decoded.sectionZ());
        assertEquals(BlockMetaS2C.KIND_WATER_LEVEL, decoded.metaKind());
        assertArrayEquals(packed, decoded.packed());
    }

    private static CubeDataS2C sampleBatch() {
        byte[] terrain = new byte[20_000];
        for (int i = 0; i < terrain.length; i++) {
            terrain[i] = (byte) ((i * 7) % 5); // compressible, like real palette words
        }
        return new CubeDataS2C(
            java.util.List.of(new CubeDataS2C.Column(-3, 1L << 33, new byte[]{1, 2, 3, 4})),
            java.util.List.of(
                new CubeDataS2C.CubeRecord(-3, -12, 1L << 33, terrain, new int[0], new String[0]),
                new CubeDataS2C.CubeRecord(-3, 19, 1L << 33, new byte[]{9, 8},
                    new int[]{0, 32767}, new String[]{"furnace:state=Lit;burn=4", "workbench:grid=B:1:1"})));
    }

    private static void assertSameBatch(CubeDataS2C expected, CubeDataS2C actual) {
        assertEquals(expected.columns().size(), actual.columns().size());
        for (int i = 0; i < expected.columns().size(); i++) {
            CubeDataS2C.Column e = expected.columns().get(i);
            CubeDataS2C.Column a = actual.columns().get(i);
            assertEquals(e.cx(), a.cx());
            assertEquals(e.cz(), a.cz());
            assertArrayEquals(e.bytes(), a.bytes());
        }
        assertEquals(expected.cubes().size(), actual.cubes().size());
        for (int i = 0; i < expected.cubes().size(); i++) {
            CubeDataS2C.CubeRecord e = expected.cubes().get(i);
            CubeDataS2C.CubeRecord a = actual.cubes().get(i);
            assertEquals(e.cx(), a.cx());
            assertEquals(e.cy(), a.cy());
            assertEquals(e.cz(), a.cz());
            assertArrayEquals(e.bytes(), a.bytes());
            assertArrayEquals(e.stateCells(), a.stateCells());
            assertArrayEquals(e.stateValues(), a.stateValues());
        }
    }

    @Test
    void cubeDataRoundTrips() {
        CubeDataS2C batch = sampleBatch();
        assertSameBatch(batch, roundTrip(CubeDataS2C.CODEC, batch));
        CubeDataS2C empty = new CubeDataS2C(java.util.List.of(), java.util.List.of());
        assertSameBatch(empty, roundTrip(CubeDataS2C.CODEC, empty));
    }

    @Test
    void cubeDataCompressesForAPeerThatDecodesIt() {
        // Issue #346 / #447: over TCP the whole batch is one blob compressed with a negotiated codec.
        CubeDataS2C batch = sampleBatch();
        int deflateOnly = com.openmason.engine.net.protocol.codec.WireCompression.bit(
                com.openmason.engine.net.protocol.codec.WireCompression.DEFLATE);
        for (int peer : new int[]{0, deflateOnly, com.openmason.engine.net.protocol.codec.WireCompression.localDecodeMask()}) {
            ByteBuf buf = Unpooled.buffer();
            try {
                CubeDataS2C.CODEC.encode(buf, batch, peer);
                int wireBytes = buf.readableBytes();
                CubeDataS2C decoded = CubeDataS2C.CODEC.decode(buf);
                assertEquals(0, buf.readableBytes());
                assertSameBatch(batch, decoded);
                int raw = batch.rawSize();
                assertTrue(peer == 0 ? wireBytes > 20_000 : wireBytes < raw / 2,
                        "codec mask " + peer + ": " + wireBytes + " wire bytes for ~" + raw);
            } finally {
                buf.release();
            }
        }
    }

    @Test
    void blockDeltasCarryFullLongCoordinates() {
        long far = 3_000_000_000L;
        assertEquals(new BlockChangeS2C(far, -384, -far, (short) 7),
            roundTrip(BlockChangeS2C.CODEC, new BlockChangeS2C(far, -384, -far, (short) 7)));
        assertEquals(new BlockStateS2C(-far, 639, far, "lit=true", 3),
            roundTrip(BlockStateS2C.CODEC, new BlockStateS2C(-far, 639, far, "lit=true", 3)));
        int[] packed = {(0x123 << 16) | 5};
        MultiBlockChangeS2C m = roundTrip(MultiBlockChangeS2C.CODEC, new MultiBlockChangeS2C(far >> 4, -24, -(far >> 4), packed));
        assertEquals(far >> 4, m.sectionX());
        assertEquals(-24, m.sectionY());
        assertEquals(-(far >> 4), m.sectionZ());
        assertArrayEquals(packed, m.packed());
        BlockMetaS2C meta = roundTrip(BlockMetaS2C.CODEC, new BlockMetaS2C(far >> 4, -24, 0, BlockMetaS2C.KIND_SNOW_LAYERS, packed));
        assertEquals(far >> 4, meta.sectionX());
        assertArrayEquals(packed, meta.packed());
    }

    @Test
    void playerDataBlobsRoundTrip() {
        // PlayerData{C2S,S2C} carry an opaque JSON blob; byte[] needs array equality (record
        // equals() compares array identity, so assertEquals would falsely fail here).
        byte[] blob = "{\"inv\":[1,2,3]}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertArrayEquals(blob, roundTrip(PlayerDataS2C.CODEC, new PlayerDataS2C(blob)).json());
        // Empty blob (S2C "no saved data" sentinel) must survive the round-trip too.
        assertArrayEquals(new byte[0], roundTrip(PlayerDataS2C.CODEC, new PlayerDataS2C(new byte[0])).json());
    }

    @Test
    void multiBlockChangeRoundTrips() {
        int[] packed = {0x010203, 0x040506, 0x070809, 0xABCDEF};
        MultiBlockChangeS2C decoded = roundTrip(MultiBlockChangeS2C.CODEC, new MultiBlockChangeS2C(1, 2, 3, packed));
        assertEquals(1, decoded.sectionX());
        assertEquals(2, decoded.sectionY());
        assertEquals(3, decoded.sectionZ());
        assertArrayEquals(packed, decoded.packed());
    }

    @Test
    void itemStackPacketsKeepTheStackState() {
        // #342: every packet that carries a stack writes it with the one NetItemStack codec.
        var water = new com.stonebreak.network.packet.NetItemStack(1040, 1, "sb_wooden_bucket_water");
        assertEquals(new GiveItemS2C(water), roundTrip(GiveItemS2C.CODEC, new GiveItemS2C(water)));
        assertEquals("sb_wooden_bucket_water",
            roundTrip(GiveItemS2C.CODEC, new GiveItemS2C(water)).stack().state());
        assertEquals(new DropItemC2S(water, 81), roundTrip(DropItemC2S.CODEC, new DropItemC2S(water, 81)));
        var rod = new com.stonebreak.network.packet.NetItemStack(1031, 1, "Reeled in");
        assertEquals(new DropItemC2S(rod, 0), roundTrip(DropItemC2S.CODEC, new DropItemC2S(rod, 0)));
        org.junit.jupiter.api.Assertions.assertNull(
            roundTrip(DropItemC2S.CODEC, new DropItemC2S(12, 64)).stack().state(),
            "no state on the wire = the item's default state");
    }

    @Test
    void serverSideActionPacketsRoundTrip() {
        // #341: fishing and Mirrored Deceit are server actions now.
        var use = new com.stonebreak.network.packet.player.FishingRodC2S(1f, 65.5f, -3f, 0f, -0.5f, 1f, 82);
        assertEquals(use, roundTrip(com.stonebreak.network.packet.player.FishingRodC2S.CODEC, use));
        assertEquals(new com.stonebreak.network.packet.entity.DecoyCastC2S(),
            roundTrip(com.stonebreak.network.packet.entity.DecoyCastC2S.CODEC,
                new com.stonebreak.network.packet.entity.DecoyCastC2S()));

        PacketRegistry reg = StonebreakProtocol.registry();
        assertEquals(use, viaRegistry(reg, PLAY, SERVERBOUND, use));
        assertEquals(new com.stonebreak.network.packet.entity.DecoyCastC2S(),
            viaRegistry(reg, PLAY, SERVERBOUND, new com.stonebreak.network.packet.entity.DecoyCastC2S()));
        var water = new com.stonebreak.network.packet.NetItemStack(1040, 1, "sb_wooden_bucket_water");
        assertEquals(new GiveItemS2C(water), viaRegistry(reg, PLAY, CLIENTBOUND, new GiveItemS2C(water)));
        assertEquals(new DropItemC2S(water, 3), viaRegistry(reg, PLAY, SERVERBOUND, new DropItemC2S(water, 3)));
    }

    @Test
    void registryRoundTripsById() {
        PacketRegistry reg = StonebreakProtocol.registry();
        assertEquals(new HandshakeC2S(1, "p"), viaRegistry(reg, PLAY, SERVERBOUND, new HandshakeC2S(1, "p")));
        assertEquals(new WelcomeS2C(1, 2L, TerrainGeneratorType.STANDARD, 3f, 4f, 5f), viaRegistry(reg, PLAY, CLIENTBOUND, new WelcomeS2C(1, 2L, TerrainGeneratorType.STANDARD, 3f, 4f, 5f)));
        assertEquals(new BlockChangeC2S(1, 2, 3, (short) 4, (short) 5), viaRegistry(reg, PLAY, SERVERBOUND, new BlockChangeC2S(1, 2, 3, (short) 4, (short) 5)));
        assertEquals(new PlayerLeaveS2C(8), viaRegistry(reg, PLAY, CLIENTBOUND, new PlayerLeaveS2C(8)));
        assertEquals(new EntityDamageC2S(9, 4.5f, (byte) 1, (byte) 2, (byte) 1, false), viaRegistry(reg, PLAY, SERVERBOUND, new EntityDamageC2S(9, 4.5f, (byte) 1, (byte) 2, (byte) 1, false)));
        assertEquals(new com.stonebreak.network.packet.entity.EntityStatusEffectC2S(9, (byte) 1, 1.5f, 0f),
            viaRegistry(reg, PLAY, SERVERBOUND, new com.stonebreak.network.packet.entity.EntityStatusEffectC2S(9, (byte) 1, 1.5f, 0f)));
        assertEquals(new com.stonebreak.network.packet.entity.EntityStatusS2C(9, 1f, 0x41),
            viaRegistry(reg, PLAY, CLIENTBOUND, new com.stonebreak.network.packet.entity.EntityStatusS2C(9, 1f, 0x41)));
        assertEquals(new KeepAliveC2S(42L), viaRegistry(reg, PLAY, SERVERBOUND, new KeepAliveC2S(42L)));
        assertEquals(new DropItemC2S(3, 5), viaRegistry(reg, PLAY, SERVERBOUND, new DropItemC2S(3, 5)));
        assertEquals(new com.stonebreak.network.packet.player.InventoryResyncC2S(),
            viaRegistry(reg, PLAY, SERVERBOUND, new com.stonebreak.network.packet.player.InventoryResyncC2S()));
        assertEquals(new com.stonebreak.network.packet.world.BlockBreakStartC2S(-7, 300, 12),
            viaRegistry(reg, PLAY, SERVERBOUND, new com.stonebreak.network.packet.world.BlockBreakStartC2S(-7, 300, 12)));
        assertEquals(new KeepAliveS2C(42L, 17), viaRegistry(reg, PLAY, CLIENTBOUND, new KeepAliveS2C(42L, 17)));
        assertEquals(new TimeSyncS2C(6000L, 1f, false), viaRegistry(reg, PLAY, CLIENTBOUND, new TimeSyncS2C(6000L, 1f, false)));
        assertEquals(new com.stonebreak.network.packet.world.CheatsSetC2S(true),
            viaRegistry(reg, PLAY, SERVERBOUND, new com.stonebreak.network.packet.world.CheatsSetC2S(true)));
        assertEquals(new com.stonebreak.network.packet.world.CheatsStateS2C(true),
            viaRegistry(reg, PLAY, CLIENTBOUND, new com.stonebreak.network.packet.world.CheatsStateS2C(true)));
        assertEquals(new com.stonebreak.network.packet.world.WeatherSyncS2C(42.5, com.stonebreak.world.weather.WeatherMode.STORM, java.util.List.of()),
            viaRegistry(reg, PLAY, CLIENTBOUND,
                new com.stonebreak.network.packet.world.WeatherSyncS2C(42.5, com.stonebreak.world.weather.WeatherMode.STORM, java.util.List.of())));
        assertEquals(new com.stonebreak.network.packet.world.WeatherSetC2S(com.stonebreak.world.weather.WeatherMode.CLEAR, false),
            viaRegistry(reg, PLAY, SERVERBOUND,
                new com.stonebreak.network.packet.world.WeatherSetC2S(com.stonebreak.world.weather.WeatherMode.CLEAR, false)));
        assertEquals(new com.stonebreak.network.packet.player.ProgressS2C(9, 3, 40, 1, 2, 1, 5),
            viaRegistry(reg, PLAY, CLIENTBOUND,
                new com.stonebreak.network.packet.player.ProgressS2C(9, 3, 40, 1, 2, 1, 5)));
        com.stonebreak.network.packet.world.SoundEventS2C sound =
            com.stonebreak.network.packet.world.SoundEventS2C.entity(3, "death", -12.5f, 70.25f, 400f);
        assertEquals(sound, viaRegistry(reg, PLAY, CLIENTBOUND, sound));
        assertEquals(sound, roundTrip(com.stonebreak.network.packet.world.SoundEventS2C.CODEC, sound));
        // #343: server-owned player health.
        var health = new com.stonebreak.network.packet.player.PlayerHealthS2C(9, 12.5f, 22f, true,
            com.stonebreak.network.packet.player.PlayerHealthS2C.CAUSE_MOB);
        assertEquals(health, viaRegistry(reg, PLAY, CLIENTBOUND, health));
        var knockback = new com.stonebreak.network.packet.player.PlayerKnockbackS2C(-3f, 4f, 0.5f);
        assertEquals(knockback, viaRegistry(reg, PLAY, CLIENTBOUND, knockback));
        var pvp = new com.stonebreak.network.packet.world.PvpStateS2C(true);
        assertEquals(pvp, viaRegistry(reg, PLAY, CLIENTBOUND, pvp));
        var hit = new com.stonebreak.network.packet.player.PlayerDamageC2S(77, 6.5f, (byte) 1, (byte) 2, (byte) 0, true);
        assertEquals(hit, viaRegistry(reg, PLAY, SERVERBOUND, hit));
    }

    @Test
    void theGoblinWatchRoundTripsThroughTheRegistry() {
        PacketRegistry reg = StonebreakProtocol.registry();
        var watch = new com.stonebreak.network.packet.world.GoblinWatchS2C(true, java.util.List.of(
                new com.stonebreak.network.packet.world.GoblinWatchS2C.Card("Camp 1 64 -3", java.util.List.of(
                        new com.stonebreak.network.packet.world.GoblinWatchS2C.Row(false, "food", "2.0 meals cooked", 2),
                        new com.stonebreak.network.packet.world.GoblinWatchS2C.Row(true, "Pack of 2 - hunt", "", 0))),
                new com.stonebreak.network.packet.world.GoblinWatchS2C.Card("Band of 3 (no camp)", java.util.List.of())));
        assertEquals(watch, viaRegistry(reg, PLAY, CLIENTBOUND, watch));
        assertEquals(watch, roundTrip(com.stonebreak.network.packet.world.GoblinWatchS2C.CODEC, watch));

        var sleep = new com.stonebreak.network.packet.player.PlayerSleepS2C(-7, true, 12, -40, 600, 270f);
        assertEquals(sleep, roundTrip(com.stonebreak.network.packet.player.PlayerSleepS2C.CODEC, sleep));
        var off = com.stonebreak.network.packet.world.GoblinWatchS2C.off();
        assertEquals(off, roundTrip(com.stonebreak.network.packet.world.GoblinWatchS2C.CODEC, off));
    }

    /** Encode/decode through the registry exactly as the pipeline does (id varint + codec). */
    private static Packet viaRegistry(PacketRegistry reg,
                                      com.openmason.engine.net.protocol.ProtocolPhase phase,
                                      com.openmason.engine.net.protocol.PacketDirection dir,
                                      Packet packet) {
        ByteBuf buf = Unpooled.buffer();
        try {
            int id = reg.idForClass(phase, dir, packet.getClass());
            ByteBufIO.writeVarInt(buf, id);
            @SuppressWarnings("unchecked")
            PacketCodec<Packet> enc = (PacketCodec<Packet>) reg.codecForClass(phase, dir, packet.getClass());
            enc.encode(buf, packet);

            int readId = ByteBufIO.readVarInt(buf);
            assertEquals(id, readId, "id mismatch for " + packet.getClass().getSimpleName());
            return reg.codecForId(phase, dir, readId).decode(buf);
        } finally {
            buf.release();
        }
    }
    @Test
    void containerViewRoundTrips() {
        com.stonebreak.network.packet.player.ContainerViewC2S open =
                new com.stonebreak.network.packet.player.ContainerViewC2S(-12, 300, 7, (byte) 3, true);
        assertEquals(open, roundTrip(com.stonebreak.network.packet.player.ContainerViewC2S.CODEC, open));
        com.stonebreak.network.packet.player.ContainerViewC2S close =
                new com.stonebreak.network.packet.player.ContainerViewC2S(1, 2, 3, (byte) 3, false);
        assertEquals(close, roundTrip(com.stonebreak.network.packet.player.ContainerViewC2S.CODEC, close));
    }

    @Test
    void aBlockStateWithBlockMetaRoundTripsWhole() {
        com.stonebreak.network.packet.world.BlockStateS2C s = new com.stonebreak.network.packet.world.BlockStateS2C(
                4, 70, -9, "chest:grid=B:0:0|B:0:0^facing=EAST,anim=Open");
        assertEquals(s, roundTrip(com.stonebreak.network.packet.world.BlockStateS2C.CODEC, s));
    }
}
