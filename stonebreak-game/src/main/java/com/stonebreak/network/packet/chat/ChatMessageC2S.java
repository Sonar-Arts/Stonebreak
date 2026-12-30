package com.stonebreak.network.packet.chat;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;
import com.stonebreak.network.packet.PacketLimits;

/** Client → server chat submission. The server attaches the sender name and broadcasts. */
public record ChatMessageC2S(String text) implements Packet {

    public static final PacketCodec<ChatMessageC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, ChatMessageC2S p) {
            out.writeString(p.text(), PacketLimits.MAX_CHAT_CHARS);
        }

        @Override
        public ChatMessageC2S decode(PacketBuffer in) {
            return new ChatMessageC2S(in.readString(PacketLimits.MAX_CHAT_CHARS));
        }
    };
}
