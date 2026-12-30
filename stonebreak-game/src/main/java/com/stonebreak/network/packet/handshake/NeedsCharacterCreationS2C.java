package com.stonebreak.network.packet.handshake;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/**
 * Server → client: the joining player has no saved data and must create a character
 * before entering the world. Carries the world seed so the client can build the world
 * after character creation is complete.
 */
public record NeedsCharacterCreationS2C(int playerId, long worldSeed) implements Packet {

    public static final PacketCodec<NeedsCharacterCreationS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, NeedsCharacterCreationS2C p) {
            out.writeInt(p.playerId());
            out.writeLong(p.worldSeed());
        }

        @Override
        public NeedsCharacterCreationS2C decode(PacketBuffer in) {
            return new NeedsCharacterCreationS2C(in.readInt(), in.readLong());
        }
    };
}
