package com.stonebreak.network.packet.entity;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;
import com.stonebreak.network.packet.NetCoords;

/**
 * Server → nearby clients: an Electricity rune jumped between two soaked creatures (protocol 45), from the middle of
 * one to the middle of the other. Cosmetic: the client draws the arc
 * ({@link com.stonebreak.mobs.entities.runes.RuneSpellFx#arc}). A rune spell's other looks come from its replicated
 * bolt or zone, but a jump has no entity. Droppable.
 */
public record RuneArcS2C(double fromX, double fromY, double fromZ, double toX, double toY, double toZ)
        implements Packet {

    public static final PacketCodec<RuneArcS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, RuneArcS2C p) {
            NetCoords.writePosition(out, p.fromX(), p.fromY(), p.fromZ());
            NetCoords.writePosition(out, p.toX(), p.toY(), p.toZ());
        }

        @Override
        public RuneArcS2C decode(PacketBuffer in) {
            return new RuneArcS2C(NetCoords.readPosition(in), NetCoords.readPosition(in), NetCoords.readPosition(in),
                    NetCoords.readPosition(in), NetCoords.readPosition(in), NetCoords.readPosition(in));
        }
    };
}
