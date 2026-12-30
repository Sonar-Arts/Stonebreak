package com.stonebreak.network.packet.player;

import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketCodec;

/**
 * Server → every client: a player lay down in a bed, or got up (protocol 36). The server owns who is asleep
 * ({@code SleepCoordinator}); this is what lets every client pose that player's body lying in the bed.
 * {@code bedX/Y/Z} is the bed's block (its foot cell) and {@code yaw} the model yaw (degrees, {@code ModelFacing})
 * of the bed's front: the body lies on it turned that way, head toward the pillow. The sleeper's own client also
 * steps into the bed's cell when it hears this. Waking carries the same bed and is otherwise ignored.
 */
public record PlayerSleepS2C(int playerId, boolean sleeping, int bedX, int bedY, int bedZ, float yaw) implements Packet {

    public static final PacketCodec<PlayerSleepS2C> CODEC = new PacketCodec<>() {
        @Override
        public void encode(PacketBuffer out, PlayerSleepS2C p) {
            out.writeInt(p.playerId());
            out.writeBoolean(p.sleeping());
            out.writeInt(p.bedX());
            out.writeInt(p.bedY());
            out.writeInt(p.bedZ());
            out.writeFloat(p.yaw());
        }

        @Override
        public PlayerSleepS2C decode(PacketBuffer in) {
            return new PlayerSleepS2C(in.readInt(), in.readBoolean(), in.readInt(), in.readInt(), in.readInt(),
                    in.readFloat());
        }
    };
}
