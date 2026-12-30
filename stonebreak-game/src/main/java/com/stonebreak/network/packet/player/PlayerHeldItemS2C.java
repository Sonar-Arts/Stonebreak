package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/** Server → all: a player's held item changed (or initial snapshot on join). */
public record PlayerHeldItemS2C(int playerId, int itemId) implements Packet {

    public static final PacketCodec<PlayerHeldItemS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, PlayerHeldItemS2C p) {
            out.writeInt(p.playerId());
            out.writeInt(p.itemId());
        }

        @Override
        public PlayerHeldItemS2C decode(PacketBuffer in) {
            return new PlayerHeldItemS2C(in.readInt(), in.readInt());
        }
    };
}
