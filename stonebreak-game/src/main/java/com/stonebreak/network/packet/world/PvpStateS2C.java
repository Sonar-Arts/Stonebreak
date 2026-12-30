package com.stonebreak.network.packet.world;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/**
 * Server → all clients: whether the world lets players hurt each other (issue #343). The flag
 * lives in the world's save and changes only through the server's {@code /pvp} command; clients
 * mirror it to decide whether another player is a combat target at all. Sent on join and on change.
 */
public record PvpStateS2C(boolean enabled) implements Packet {

    public static final PacketCodec<PvpStateS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, PvpStateS2C p) {
            out.writeBoolean(p.enabled());
        }

        @Override
        public PvpStateS2C decode(PacketBuffer in) {
            return new PvpStateS2C(in.readBoolean());
        }
    };
}
