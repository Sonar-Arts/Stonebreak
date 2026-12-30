package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/**
 * Client → server: make a recipe up to {@code count} times. The server decides everything from its
 * own state (the parts, the workbench, the crafter, the dice) and answers with an
 * {@link InventorySyncS2C} and a {@link CraftResultS2C}; the client predicts nothing.
 */
public record CraftC2S(String recipeId, int count) implements Packet {

    private static final int MAX_ID_CHARS = 256;

    public static final PacketCodec<CraftC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, CraftC2S p) {
            out.writeString(p.recipeId(), MAX_ID_CHARS);
            out.writeVarInt(p.count());
        }

        @Override
        public CraftC2S decode(PacketBuffer in) {
            return new CraftC2S(in.readString(MAX_ID_CHARS), in.readVarInt());
        }
    };
}
