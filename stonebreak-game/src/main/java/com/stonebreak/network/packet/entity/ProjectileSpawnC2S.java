package com.stonebreak.network.packet.entity;

import com.openmason.engine.net.protocol.ByteBufIO;
import com.openmason.engine.net.protocol.Packet;
import com.openmason.engine.net.protocol.PacketCodec;
import com.stonebreak.network.packet.SequencedIntent;
import com.stonebreak.network.packet.NetCoords;
import io.netty.buffer.ByteBuf;

/**
 * Client → server: intent to launch a projectile / place an ability entity. The SERVER
 * spawns and simulates the authoritative entity (its EntityManager listener replicates it
 * to every client, originator included — no client-local spawn, so everyone sees it).
 *
 * <p>{@code (x,y,z)} is the spawn position, {@code (vx,vy,vz)} the direction or velocity
 * depending on kind, and {@code params} kind-specific extras (validated + clamped
 * server-side):
 * <ul>
 *   <li>{@link #KIND_ARROW}: v = full velocity (speed encodes bow draw); no params</li>
 *   <li>{@link #KIND_FIRE_BOLT}: v = direction; no params</li>
 *   <li>{@link #KIND_CALTROP}: (x,y,z) = ground pos, v unused; params = [duration]</li>
 *   <li>{@link #KIND_RUNE_BOLT}: v = direction; params = [element, damage, range, radius, zoneDuration, pulseDamage]</li>
 *   <li>{@link #KIND_RUNE_ZONE}: (x,y,z) = zone center, v unused; params = [element, damage, radius, duration, pulseDamage]</li>
 *   <li>{@link #KIND_RUNE_FLAME}: (x,y,z) = the caster's palm, v = the flame's direction; params = [damage]</li>
 * </ul>
 *
 * <p>{@code seq} numbers an arrow ({@link SequencedIntent}): the client took the arrow out of
 * its mirror when it fired. Other kinds cost nothing and send 0.
 */
public record ProjectileSpawnC2S(byte kind, double x, double y, double z,
                                 float vx, float vy, float vz, float[] params, int seq)
        implements Packet, SequencedIntent {

    public static final byte KIND_ARROW = 1;
    public static final byte KIND_FIRE_BOLT = 2;
    // 3 and 4 were Null Spike and Leyline Breach (replaced by runic spells): never reuse them.
    public static final byte KIND_CALTROP = 5;
    /** An Arcanist runic spell with Projectile runes. {@code element} is a RuneType ordinal. */
    public static final byte KIND_RUNE_BOLT = 6;
    /** An Arcanist runic spell's area at a point: a self-burst or a lingering zone. */
    public static final byte KIND_RUNE_ZONE = 7;
    /**
     * One tick of the Ember cantrip's flame (a held flamethrower): the server burns what the cone reaches at once
     * ({@code RuneFlameSweep}); nothing is spawned (every client draws the flame from the caster's gesture).
     */
    public static final byte KIND_RUNE_FLAME = 8;

    /** Params bound (largest kind uses 6). */
    public static final int MAX_PARAMS = 8;

    /** An unnumbered launch. */
    public ProjectileSpawnC2S(byte kind, double x, double y, double z,
                              float vx, float vy, float vz, float[] params) {
        this(kind, x, y, z, vx, vy, vz, params, 0);
    }

    public static final PacketCodec<ProjectileSpawnC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(ByteBuf out, ProjectileSpawnC2S p) {
            out.writeByte(p.kind());
            NetCoords.writePosition(out, p.x(), p.y(), p.z());
            out.writeFloat(p.vx());
            out.writeFloat(p.vy());
            out.writeFloat(p.vz());
            float[] params = p.params();
            ByteBufIO.writeVarInt(out, params.length);
            for (float v : params) {
                out.writeFloat(v);
            }
            ByteBufIO.writeVarInt(out, p.seq());
        }

        @Override
        public ProjectileSpawnC2S decode(ByteBuf in) {
            byte kind = in.readByte();
            double x = NetCoords.readPosition(in);
            double y = NetCoords.readPosition(in);
            double z = NetCoords.readPosition(in);
            float vx = in.readFloat();
            float vy = in.readFloat();
            float vz = in.readFloat();
            int n = ByteBufIO.readVarInt(in);
            if (n < 0 || n > MAX_PARAMS) {
                throw new IllegalArgumentException("Invalid projectile param count: " + n);
            }
            float[] params = new float[n];
            for (int i = 0; i < n; i++) {
                params[i] = in.readFloat();
            }
            return new ProjectileSpawnC2S(kind, x, y, z, vx, vy, vz, params, ByteBufIO.readVarInt(in));
        }
    };
}
