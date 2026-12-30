package com.stonebreak.network.packet.entity;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/**
 * Client → server: the local player sheared a replicated sheep with shears. The server
 * is authoritative — it validates range/species and shears the real entity, then
 * replicates the variant to everyone; the client never mutates its
 * shadow's variant as anything more than a predicted visual swap.
 *
 * @param targetNetworkId network id of the sheep that was sheared
 */
public record EntityShearC2S(int targetNetworkId) implements Packet {

    public static final PacketCodec<EntityShearC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, EntityShearC2S p) {
            out.writeInt(p.targetNetworkId());
        }

        @Override
        public EntityShearC2S decode(PacketBuffer in) {
            return new EntityShearC2S(in.readInt());
        }
    };
}
