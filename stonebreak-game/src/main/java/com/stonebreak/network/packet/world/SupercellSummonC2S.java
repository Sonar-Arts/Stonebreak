package com.stonebreak.network.packet.world;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/**
 * Client → server: {@code /weather supercell}. Host-only, like {@link WeatherSetC2S}: the server places the storm near
 * the sender, keeps it, and broadcasts a {@code WeatherSyncS2C}.
 *
 * @param seed draws its shape
 */
public record SupercellSummonC2S(long seed) implements Packet {

    public static final PacketCodec<SupercellSummonC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, SupercellSummonC2S p) {
            out.writeLong(p.seed());
        }

        @Override
        public SupercellSummonC2S decode(PacketBuffer in) {
            return new SupercellSummonC2S(in.readLong());
        }
    };
}
