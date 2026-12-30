package com.stonebreak.network.packet.entity;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/**
 * Client → server, a few times a second while a held runic spell's cast key is down, and once when it is let go: whether
 * {@code castId} (see {@link RuneCastC2S}) is still held. Silence lets it go too.
 */
public record RuneHoldC2S(int castId, boolean holding) implements Packet {

    public static final PacketCodec<RuneHoldC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, RuneHoldC2S p) {
            out.writeInt(p.castId());
            out.writeBoolean(p.holding());
        }

        @Override
        public RuneHoldC2S decode(PacketBuffer in) {
            return new RuneHoldC2S(in.readInt(), in.readBoolean());
        }
    };
}
