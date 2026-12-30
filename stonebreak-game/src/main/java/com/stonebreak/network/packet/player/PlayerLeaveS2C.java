package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/** Server → all: a player left. */
public record PlayerLeaveS2C(int playerId) implements Packet {

    public static final PacketCodec<PlayerLeaveS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, PlayerLeaveS2C p) {
            out.writeInt(p.playerId());
        }

        @Override
        public PlayerLeaveS2C decode(PacketBuffer in) {
            return new PlayerLeaveS2C(in.readInt());
        }
    };
}
