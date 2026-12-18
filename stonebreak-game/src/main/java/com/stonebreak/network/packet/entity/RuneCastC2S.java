package com.stonebreak.network.packet.entity;

import com.openmason.engine.net.protocol.ByteBufIO;
import com.openmason.engine.net.protocol.Packet;
import com.openmason.engine.net.protocol.PacketCodec;
import com.stonebreak.network.packet.NetCoords;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import io.netty.buffer.ByteBuf;

import java.util.ArrayList;
import java.util.List;

/**
 * Client → server: an Arcanist casts a spell slot's spelling from {@code (x,y,z)} along {@code (dx,dy,dz)} (the feet
 * for an area, the eye for bolts, the palm for a stream). The server reads the spelling itself, with the INT it knows,
 * and plays the whole spell out. A held volley or stream sends the same {@code castId} again for each volley or sweep;
 * {@link RuneHoldC2S} says how long its key stays down.
 *
 * @param damageMult Resonance's damage multiplier at the cast (clamped server-side)
 * @param overloaded Resonance's Overloaded discharge
 * @param runes      the spelling, in order
 */
public record RuneCastC2S(int castId, double x, double y, double z, float dx, float dy, float dz,
                          float damageMult, boolean overloaded, List<RuneType> runes) implements Packet {

    public static final PacketCodec<RuneCastC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(ByteBuf out, RuneCastC2S p) {
            out.writeInt(p.castId());
            NetCoords.writePosition(out, p.x(), p.y(), p.z());
            out.writeFloat(p.dx());
            out.writeFloat(p.dy());
            out.writeFloat(p.dz());
            out.writeFloat(p.damageMult());
            out.writeBoolean(p.overloaded());
            ByteBufIO.writeVarInt(out, p.runes().size());
            for (RuneType rune : p.runes()) out.writeByte(rune.ordinal());
        }

        @Override
        public RuneCastC2S decode(ByteBuf in) {
            int castId = in.readInt();
            double x = NetCoords.readPosition(in);
            double y = NetCoords.readPosition(in);
            double z = NetCoords.readPosition(in);
            float dx = in.readFloat();
            float dy = in.readFloat();
            float dz = in.readFloat();
            float damageMult = in.readFloat();
            boolean overloaded = in.readBoolean();
            int n = ByteBufIO.readVarInt(in);
            if (n < 0 || n > SpellPattern.MAX_RUNES) {
                throw new IllegalArgumentException("Invalid rune count: " + n);
            }
            List<RuneType> runes = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                int ordinal = in.readUnsignedByte();
                RuneType rune = RuneType.byOrdinal(ordinal);
                if (rune == null) throw new IllegalArgumentException("Unknown rune: " + ordinal);
                runes.add(rune);
            }
            return new RuneCastC2S(castId, x, y, z, dx, dy, dz, damageMult, overloaded, runes);
        }
    };
}
