package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;
import com.stonebreak.network.packet.NetCoords;
import com.stonebreak.network.packet.SequencedIntent;

/**
 * Client → server: the player used the fishing rod in the selected hotbar slot (issue #341).
 * The SERVER decides what that means: with its bobber for this player out, it reels in —
 * rolling a catch when a fish is biting and spawning the drop in the server world — and
 * otherwise casts a new bobber from {@code (x,y,z)} along {@code (dx,dy,dz)}. Either way it
 * flips the rod's state on its own inventory replica and answers with a sync, so the sync
 * never reverts a cast. {@code seq} numbers the request ({@link SequencedIntent}): the client
 * predicts the rod state flip on its mirror.
 */
public record FishingRodC2S(double x, double y, double z, float dx, float dy, float dz, int seq)
        implements Packet, SequencedIntent {

    public static final PacketCodec<FishingRodC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, FishingRodC2S p) {
            NetCoords.writePosition(out, p.x(), p.y(), p.z());
            out.writeFloat(p.dx());
            out.writeFloat(p.dy());
            out.writeFloat(p.dz());
            out.writeVarInt(p.seq());
        }

        @Override
        public FishingRodC2S decode(PacketBuffer in) {
            return new FishingRodC2S(NetCoords.readPosition(in), NetCoords.readPosition(in), NetCoords.readPosition(in),
                    in.readFloat(), in.readFloat(), in.readFloat(), in.readVarInt());
        }
    };
}
