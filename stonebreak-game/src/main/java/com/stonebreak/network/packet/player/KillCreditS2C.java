package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;
import com.stonebreak.network.packet.NetCoords;

/**
 * Server → attacker: the result of an authoritative hit YOU dealt (melee/ability intent or a
 * server-simulated projectile you launched). Sent per hit that applied damage; a hit the
 * server refused, or one swallowed by the target's invulnerability, sends nothing. Replaces
 * the old host-only local credit — every client, host included, is credited through this
 * uniform path, so remote kills no longer credit nobody (and never mis-credit the host).
 *
 * <p>It is also the attacker's hit feedback (#374/#371): the damage number and hurt sound
 * play from it, melee results drive Rage and lifesteal, and arrow results build the Ranger's
 * Quarry — all keyed off the target's network id.
 *
 * @param entityTypeOrdinal victim's {@code EntityType} ordinal (per-type kill stats)
 * @param damageDealt       effective damage applied after server-side multipliers
 * @param killed            true when the hit was lethal
 * @param xpReward          XP to grant on a kill (0 otherwise)
 * @param targetNetworkId   victim's network id (-1 when it has none)
 * @param sourceOrdinal     {@code LivingEntity.DamageSource} ordinal the server applied
 * @param hitKind           {@code HitKind} wire id of the hit
 * @param crit              whether the hit was a critical (its number shows the burst)
 * @param saved             whether the victim's saving throw halved it (its number is small and grey)
 * @param x                 damage-number anchor (victim head height); carried rather than read
 * @param y                 from the shadow because a lethal hit can despawn it first
 * @param z
 */
public record KillCreditS2C(int entityTypeOrdinal, float damageDealt, boolean killed, int xpReward,
                            int targetNetworkId, byte sourceOrdinal, byte hitKind, boolean crit, boolean saved,
                            double x, double y, double z) implements Packet {

    /** Credit for a hit of {@code source}/{@code kind} that landed on {@code victim}, anchored at its head. */
    public static KillCreditS2C forHit(com.stonebreak.mobs.entities.LivingEntity victim, float dealt,
                                       boolean killed,
                                       com.stonebreak.mobs.entities.LivingEntity.DamageSource source,
                                       com.stonebreak.mobs.entities.HitKind kind,
                                       com.stonebreak.items.weapon.DamageRoll roll) {
        org.joml.Vector3d p = victim.getPosition();
        return new KillCreditS2C(victim.getType().ordinal(), dealt, killed,
            killed ? victim.getXpReward() : 0, victim.getNetworkId(),
            (byte) source.ordinal(), kind.wireId(), roll.crit(), roll.saved(),
            p.x, p.y + victim.getHeight() * 0.9f, p.z);
    }

    public static final PacketCodec<KillCreditS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, KillCreditS2C p) {
            out.writeInt(p.entityTypeOrdinal());
            out.writeFloat(p.damageDealt());
            out.writeBoolean(p.killed());
            out.writeInt(p.xpReward());
            out.writeInt(p.targetNetworkId());
            out.writeByte(p.sourceOrdinal());
            out.writeByte(p.hitKind());
            out.writeBoolean(p.crit());
            out.writeBoolean(p.saved());
            NetCoords.writePosition(out, p.x(), p.y(), p.z());
        }

        @Override
        public KillCreditS2C decode(PacketBuffer in) {
            return new KillCreditS2C(in.readInt(), in.readFloat(), in.readBoolean(), in.readInt(),
                in.readInt(), in.readByte(), in.readByte(), in.readBoolean(), in.readBoolean(),
                NetCoords.readPosition(in), NetCoords.readPosition(in), NetCoords.readPosition(in));
        }
    };
}
