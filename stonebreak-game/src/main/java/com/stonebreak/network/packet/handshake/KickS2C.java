package com.stonebreak.network.packet.handshake;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;
import com.stonebreak.network.packet.PacketLimits;

/** Server → client refusal (version mismatch, kick, etc.). The client closes after receiving. */
public record KickS2C(String reason) implements Packet {

    public static final PacketCodec<KickS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, KickS2C p) {
            out.writeString(p.reason(), PacketLimits.MAX_REASON_CHARS);
        }

        @Override
        public KickS2C decode(PacketBuffer in) {
            return new KickS2C(in.readString(PacketLimits.MAX_REASON_CHARS));
        }
    };
}
