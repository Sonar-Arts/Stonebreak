package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;
import com.stonebreak.player.appearance.PlayerAppearance;

/**
 * Client → server (#459): the look this player asks for (binary omlook record). {@code offer} = the client's
 * preferred look sent after joining: the server takes it only for a player whose look was never set (a new player,
 * a save from before #459); otherwise it is a change, checked against the catalog. Either way the server answers with
 * {@link PlayerAppearanceS2C}.
 */
public record PlayerAppearanceC2S(byte[] appearance, boolean offer) implements Packet {

    public static final PacketCodec<PlayerAppearanceC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, PlayerAppearanceC2S p) {
            out.writeByteArray(p.appearance(), PlayerAppearance.MAX_BYTES);
            out.writeBoolean(p.offer());
        }

        @Override
        public PlayerAppearanceC2S decode(PacketBuffer in) {
            return new PlayerAppearanceC2S(in.readByteArray(PlayerAppearance.MAX_BYTES), in.readBoolean());
        }
    };

    /** Value equality (the look bytes compare by content). */
    @Override
    public boolean equals(Object o) {
        return o instanceof PlayerAppearanceC2S p && offer == p.offer && java.util.Arrays.equals(appearance, p.appearance);
    }

    @Override
    public int hashCode() {
        return java.util.Arrays.hashCode(appearance) * 31 + Boolean.hashCode(offer);
    }
}
