package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;
import com.stonebreak.network.packet.NetCoords;

/**
 * Client → server: local player position + orientation + movement/action flags
 * ({@link PlayerStateFlags}) and the arm gesture playing ({@code PlayerGesture.wire()}), sent at 20 Hz.
 * {@code number} is what a {@link PlayerPositionS2C} refusing the move refers to; 0 = not numbered.
 */
public record PlayerStateC2S(double x, double y, double z, float yaw, float pitch, short flags, byte gesture,
                             int number) implements Packet {

    public PlayerStateC2S(double x, double y, double z, float yaw, float pitch, short flags, byte gesture) {
        this(x, y, z, yaw, pitch, flags, gesture, 0);
    }

    /** No gesture playing. */
    public PlayerStateC2S(double x, double y, double z, float yaw, float pitch, short flags) {
        this(x, y, z, yaw, pitch, flags, (byte) 0);
    }

    public static final PacketCodec<PlayerStateC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, PlayerStateC2S p) {
            NetCoords.writePosition(out, p.x(), p.y(), p.z());
            out.writeFloat(p.yaw());
            out.writeFloat(p.pitch());
            out.writeShort(p.flags());
            out.writeByte(p.gesture());
            out.writeInt(p.number());
        }

        @Override
        public PlayerStateC2S decode(PacketBuffer in) {
            return new PlayerStateC2S(
                NetCoords.readPosition(in), NetCoords.readPosition(in), NetCoords.readPosition(in),
                in.readFloat(), in.readFloat(), in.readShort(), in.readByte(), in.readInt());
        }
    };
}
