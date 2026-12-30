package com.stonebreak.network.packet.chat;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;
import com.stonebreak.network.packet.PacketLimits;

/** Server → all clients chat broadcast. */
public record ChatMessageS2C(int senderId, String senderName, String text) implements Packet {

    public static final PacketCodec<ChatMessageS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, ChatMessageS2C p) {
            out.writeInt(p.senderId());
            out.writeString(p.senderName(), PacketLimits.MAX_USERNAME_CHARS);
            out.writeString(p.text(), PacketLimits.MAX_CHAT_CHARS);
        }

        @Override
        public ChatMessageS2C decode(PacketBuffer in) {
            return new ChatMessageS2C(
                in.readInt(),
                in.readString(PacketLimits.MAX_USERNAME_CHARS),
                in.readString(PacketLimits.MAX_CHAT_CHARS));
        }
    };
}
