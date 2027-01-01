package com.stonebreak.network.server.recording;

import com.openmason.engine.net.Packet;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.HitKind;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.network.packet.chat.ChatMessageC2S;
import com.stonebreak.network.packet.entity.EntityDamageC2S;
import com.stonebreak.network.packet.player.PlayerStateC2S;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.network.packet.world.BlockBreakStartC2S;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.world.World;

import java.util.List;
import java.util.function.Consumer;

/** What a {@link Scene} can do: act as the player, through the packets a client sends, and set blocks in the world. */
final class Stage {

    private final World world;
    private final Consumer<Packet> client;
    private final Recording recording;
    /** The spawn, where the scene is built around. */
    final int x0, y0, z0;
    private double x, y, z;
    private float yaw;
    private int moves;

    Stage(World world, Consumer<Packet> client, Recording recording, double x, double y, double z) {
        this.world = world;
        this.client = client;
        this.recording = recording;
        this.x = x;
        this.y = y;
        this.z = z;
        x0 = (int) Math.floor(x);
        y0 = (int) Math.floor(y);
        z0 = (int) Math.floor(z);
    }

    /** For what no packet reaches; the calls themselves are not written down. */
    World world() {
        return world;
    }

    void send(Packet packet) {
        recording.input(packet);
        client.accept(packet);
    }

    /** A chat line; with a slash, a command. */
    void say(String line) {
        send(new ChatMessageC2S(line));
    }

    /** A block set by the scene itself, as the simulation would set it. */
    void set(int bx, int by, int bz, BlockType type) {
        recording.input(bx, by, bz, type);
        world.setBlockAt(bx, by, bz, type);
    }

    /** First free height over a column. */
    int ground(int bx, int bz) {
        int by = y0 + 24;
        while (by > y0 - 40 && !world.getBlockAt(bx, by - 1, bz).isSolid()) by--;
        return by;
    }

    /** A flat floor of {@code type}, {@code half} blocks to each side, with air over it: the scene's own ground. */
    void floor(int half, BlockType type) {
        for (int bx = x0 - half; bx <= x0 + half; bx++) {
            for (int bz = z0 - half; bz <= z0 + half; bz++) {
                for (int by = y0 + 12; by >= y0; by--) {
                    if (world.getBlockAt(bx, by, bz) != BlockType.AIR) set(bx, by, bz, BlockType.AIR);
                }
                set(bx, y0 - 1, bz, type);
            }
        }
    }

    /** The player stands at this spot now and looks along {@code yaw}, degrees. */
    void stand(double nx, double ny, double nz, float yaw) {
        x = nx;
        y = ny;
        z = nz;
        this.yaw = yaw;
        send(new PlayerStateC2S(x, y, z, yaw, 0f, (short) PlayerStateFlags.ON_GROUND, (byte) 0, ++moves));
    }

    void startBreak(int bx, int by, int bz) {
        send(new BlockBreakStartC2S(bx, by, bz));
    }

    void finishBreak(int bx, int by, int bz) {
        send(new BlockChangeC2S(bx, by, bz, (short) BlockType.AIR.getId(), (short) world.getBlockAt(bx, by, bz).getId()));
    }

    void place(int bx, int by, int bz, BlockType type) {
        send(new BlockChangeC2S(bx, by, bz, (short) type.getId(), (short) BlockType.AIR.getId()));
    }

    /** Strikes the nearest creature within {@code reach}, if there is one. */
    void strike(double reach, float damage) {
        LivingEntity nearest = null;
        double best = reach;
        for (Entity e : List.copyOf(world.getEntityManager().getAllEntities())) {
            if (!(e instanceof LivingEntity living) || !living.isAlive() || living.getNetworkId() < 0) continue;
            double d = living.getPosition().distance(x, y, z);
            if (d < best) {
                best = d;
                nearest = living;
            }
        }
        if (nearest != null) {
            send(new EntityDamageC2S(nearest.getNetworkId(), damage, (byte) LivingEntity.DamageSource.PLAYER.ordinal(),
                (byte) 0, HitKind.MELEE.wireId(), false));
        }
    }

    double x() { return x; }

    double y() { return y; }

    double z() { return z; }

    float yaw() { return yaw; }
}
