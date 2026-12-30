package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/**
 * Client → server: the player opened ({@code open}) or closed a container screen on the block at
 * {@code (x, y, z)}. The server keeps who is looking at each container and drives the block's
 * animation state from it (a chest's lid is up while anyone has it open), which then replicates to
 * every client like any animation state ({@code World.setBlockAnimState}). Advisory: it moves no
 * items, and the server checks the block and the player's reach before counting a viewer.
 *
 * @param kind a {@link ContainerActionC2S.ContainerKind} (only CHEST is tracked today)
 */
public record ContainerViewC2S(int x, int y, int z, byte kind, boolean open) implements Packet {

    public static final PacketCodec<ContainerViewC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, ContainerViewC2S p) {
            out.writeInt(p.x());
            out.writeInt(p.y());
            out.writeInt(p.z());
            out.writeByte(p.kind());
            out.writeBoolean(p.open());
        }

        @Override
        public ContainerViewC2S decode(PacketBuffer in) {
            return new ContainerViewC2S(in.readInt(), in.readInt(), in.readInt(), in.readByte(), in.readBoolean());
        }
    };
}
