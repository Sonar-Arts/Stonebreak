package com.stonebreak.network.packet.player;

import com.openmason.engine.net.protocol.ByteBufIO;
import com.openmason.engine.net.protocol.Packet;
import com.openmason.engine.net.protocol.PacketCodec;
import io.netty.buffer.ByteBuf;

/**
 * Client → server: make a recipe up to {@code count} times. The server decides everything from its
 * own state (the parts, the workbench, the crafter, the dice) and answers with an
 * {@link InventorySyncS2C} and a {@link CraftResultS2C}; the client predicts nothing.
 */
public record CraftC2S(String recipeId, int count) implements Packet {

    private static final int MAX_ID_CHARS = 256;

    public static final PacketCodec<CraftC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(ByteBuf out, CraftC2S p) {
            ByteBufIO.writeString(out, p.recipeId(), MAX_ID_CHARS);
            ByteBufIO.writeVarInt(out, p.count());
        }

        @Override
        public CraftC2S decode(ByteBuf in) {
            return new CraftC2S(ByteBufIO.readString(in, MAX_ID_CHARS), ByteBufIO.readVarInt(in));
        }
    };
}
