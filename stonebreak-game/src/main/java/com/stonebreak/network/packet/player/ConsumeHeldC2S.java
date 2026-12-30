package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/**
 * Client → server: the player consumed (ate) one {@code itemId} from the selected hotbar
 * slot (issue #355). The server debits its own replica and applies the same depletion
 * auto-switch the client predicted, so the next {@code InventorySyncS2C} neither restores
 * the eaten item nor reverts the switched-in stack. {@code seq} is a {@code SlotIntentSeq}
 * number, acknowledged by the reply sync like a container action.
 */
public record ConsumeHeldC2S(int itemId, int seq)
        implements Packet, com.stonebreak.network.packet.SequencedIntent {

    public static final PacketCodec<ConsumeHeldC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, ConsumeHeldC2S p) {
            out.writeVarInt(p.itemId());
            out.writeVarInt(p.seq());
        }

        @Override
        public ConsumeHeldC2S decode(PacketBuffer in) {
            return new ConsumeHeldC2S(in.readVarInt(), in.readVarInt());
        }
    };
}
