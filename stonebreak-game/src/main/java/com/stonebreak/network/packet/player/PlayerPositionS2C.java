package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;
import com.stonebreak.network.packet.NetCoords;

/**
 * Server → client: put the local player at this position (issue #336). Sent when the server
 * refused a reported move — a jump further than the player could have travelled — so the
 * client returns to where the server holds it instead of drifting out of sync — and when the server
 * moves the player itself (a respawn).
 *
 * @param refused the {@link PlayerStateC2S#number()} of the refused report; 0 = no report, go there
 */
public record PlayerPositionS2C(double x, double y, double z, int refused) implements Packet {

    public PlayerPositionS2C(double x, double y, double z) {
        this(x, y, z, 0);
    }

    public static final PacketCodec<PlayerPositionS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, PlayerPositionS2C p) {
            NetCoords.writePosition(out, p.x(), p.y(), p.z());
            out.writeInt(p.refused());
        }

        @Override
        public PlayerPositionS2C decode(PacketBuffer in) {
            return new PlayerPositionS2C(NetCoords.readPosition(in), NetCoords.readPosition(in), NetCoords.readPosition(in),
                in.readInt());
        }
    };
}
