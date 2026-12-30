package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/**
 * Client → server: the joining player's character creation data. Contains all RPG
 * stats (class, ability scores, CP, skills, feats, background, etc.) that the client
 * has configured in the character creation UI. The server validates and applies this
 * data before welcoming the player into the world.
 */
public record CharacterCreationC2S(byte[] json) implements Packet {

    public static final int MAX_BYTES = 32 * 1024;

    public static final PacketCodec<CharacterCreationC2S> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, CharacterCreationC2S p) {
            out.writeByteArray(p.json(), MAX_BYTES);
        }

        @Override
        public CharacterCreationC2S decode(PacketBuffer in) {
            return new CharacterCreationC2S(in.readByteArray(MAX_BYTES));
        }
    };
}
