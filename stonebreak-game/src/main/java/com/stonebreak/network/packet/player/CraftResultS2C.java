package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

import java.util.ArrayList;
import java.util.List;

/**
 * Server → client: how a {@link CraftC2S} went, attempt by attempt in the order they were rolled. Each entry
 * of {@code landings} is the inventory slot (0-35) the item went to, {@link #DROPPED} when there was no room
 * for it, or {@link #FAILED} when the attempt used up its parts for nothing. Empty: it was refused.
 */
public record CraftResultS2C(String recipeId, List<Integer> landings) implements Packet {

    public static final int FAILED = -1;
    public static final int DROPPED = -2;

    private static final int MAX_ID_CHARS = 256;
    private static final int MAX_ATTEMPTS = 256;

    public CraftResultS2C {
        landings = List.copyOf(landings);
    }

    public int failed() {
        return (int) landings.stream().filter(slot -> slot == FAILED).count();
    }

    public int made() {
        return landings.size() - failed();
    }

    public static final PacketCodec<CraftResultS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, CraftResultS2C p) {
            out.writeString(p.recipeId(), MAX_ID_CHARS);
            out.writeVarInt(p.landings().size());
            p.landings().forEach(out::writeByte);
        }

        @Override
        public CraftResultS2C decode(PacketBuffer in) {
            String recipeId = in.readString(MAX_ID_CHARS);
            int n = in.readVarInt();
            if (n < 0 || n > MAX_ATTEMPTS) {
                throw new IllegalArgumentException("Invalid craft attempt count: " + n);
            }
            List<Integer> landings = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                landings.add((int) in.readByte());
            }
            return new CraftResultS2C(recipeId, landings);
        }
    };
}
