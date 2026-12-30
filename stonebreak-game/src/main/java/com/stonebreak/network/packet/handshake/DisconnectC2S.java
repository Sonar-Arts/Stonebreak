package com.stonebreak.network.packet.handshake;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;
import com.stonebreak.network.packet.PacketLimits;

/** Client → server: graceful disconnect notice. */
public record DisconnectC2S(String reason) implements Packet {

    public static final PacketCodec<DisconnectC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, DisconnectC2S p) {
            out.writeString(p.reason(), PacketLimits.MAX_REASON_CHARS);
        }

        @Override
        public DisconnectC2S decode(PacketBuffer in) {
            return new DisconnectC2S(in.readString(PacketLimits.MAX_REASON_CHARS));
        }
    };
}
