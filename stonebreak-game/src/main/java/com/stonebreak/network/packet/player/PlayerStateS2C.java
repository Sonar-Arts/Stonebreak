package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;
import com.stonebreak.network.packet.NetCoords;

/**
 * Server → client: a remote player's position + orientation + movement/action flags
 * ({@link PlayerStateFlags}) and arm gesture, relayed verbatim from that player's {@link PlayerStateC2S}.
 */
public record PlayerStateS2C(int playerId,
                             double x, double y, double z,
                             float yaw, float pitch, short flags, byte gesture) implements Packet {

    /** No gesture playing. */
    public PlayerStateS2C(int playerId, double x, double y, double z, float yaw, float pitch, short flags) {
        this(playerId, x, y, z, yaw, pitch, flags, (byte) 0);
    }

    public static final PacketCodec<PlayerStateS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, PlayerStateS2C p) {
            out.writeInt(p.playerId());
            NetCoords.writePosition(out, p.x(), p.y(), p.z());
            out.writeFloat(p.yaw());
            out.writeFloat(p.pitch());
            out.writeShort(p.flags());
            out.writeByte(p.gesture());
        }

        @Override
        public PlayerStateS2C decode(PacketBuffer in) {
            return new PlayerStateS2C(
                in.readInt(),
                NetCoords.readPosition(in), NetCoords.readPosition(in), NetCoords.readPosition(in),
                in.readFloat(), in.readFloat(), in.readShort(), in.readByte());
        }
    };
}
