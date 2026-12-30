package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/**
 * Server → client: the joining player's restored {@code PlayerData} JSON blob (inventory +
 * position + stats), loaded from per-username storage. An <b>empty</b> payload means "no saved
 * data" — the client then gives a fresh player its starting items. Sent only to remote (TCP)
 * clients; the in-process local player is restored same-JVM.
 */
public record PlayerDataS2C(byte[] json) implements Packet {

    /** Matches the old PlayerDataC2S budget this payload shares its JSON shape with. */
    public static final int MAX_PLAYER_BYTES = 64 * 1024;

    public static final PacketCodec<PlayerDataS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, PlayerDataS2C p) {
            out.writeByteArray(p.json(), MAX_PLAYER_BYTES);
        }

        @Override
        public PlayerDataS2C decode(PacketBuffer in) {
            return new PlayerDataS2C(in.readByteArray(MAX_PLAYER_BYTES));
        }
    };
}
