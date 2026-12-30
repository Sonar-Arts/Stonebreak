package com.stonebreak.network.packet.world;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/**
 * Client → server: set the authoritative world time (the /timeset command). The day/night
 * clock is server-owned — a client mutating only its display clock gets snapped back by the
 * next {@code TimeSyncS2C} — so the command must route here. The server validates (host-only
 * for now), applies to {@code ServerLevel.timeOfDay()}, and broadcasts an immediate
 * {@code TimeSyncS2C} so every client snaps to the new time at once.
 *
 * <p>{@code ticks} is absolute (day × ticks-per-day + tick), so a set can move the moon's phase.
 */
public record TimeSetC2S(long ticks) implements Packet {

    public static final PacketCodec<TimeSetC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, TimeSetC2S p) {
            out.writeLong(p.ticks());
        }

        @Override
        public TimeSetC2S decode(PacketBuffer in) {
            return new TimeSetC2S(in.readLong());
        }
    };
}
