package com.stonebreak.network.server.recording;

import com.openmason.engine.entity.ClipState;
import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketDirection;
import com.openmason.engine.voxel.world.CubeWorld;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.mobs.entities.BlockDrop;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.ItemDrop;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.ai.MobAI;
import com.stonebreak.mobs.entities.status.StatusEffectBits;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.network.StonebreakProtocol;
import com.stonebreak.network.server.ServerLevel;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.world.voxel.BlockStateRegistry;
import com.stonebreak.world.voxel.VoxelLayers;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * The text of a recording. One line per thing, its kind first, words separated by blanks. Every floating point number
 * is its IEEE bits in hex (8 digits for a float, 16 for a double), so that a program in another language writes the same
 * text without formatting numbers the way Java does. {@code Testing/recording.py} reads them back.
 *
 * <pre>
 * recording 2                                       format
 * scene / world-seed / chance-seed                  what was recorded
 * cubes n sha                                       the loaded world before the first tick
 * tick n                                            what follows belongs to this tick
 * in Packet hex | in set x y z BLOCK                what the scene did before it (in2 = the second player)
 * in do text                                        what it did by a call instead of a packet
 * world ticks weather-seconds
 * player id x y z health
 * held id n | boat id n                             who or what holds the player, what it sits in (entity numbers)
 * entity n TYPE x y z vx vy vz yaw health age ground state      in live order; n = the order they appeared in
 * body n pitch yaw roll submersion in-water alive net-id owner vehicle seat visual
 * living n status-bits magnitudes stateTimer behaviour clip clip-flags clip-time clip-total maxHealth move-speed moving variant
 * drop n THING count despawn hover
 * block x y z BLOCK water state snow                a cell that changed
 * out Packet hex | out Packet #length sha           what the client was sent, as on the wire (out2 = the second one)
 * end cubes n sha
 * </pre>
 */
final class Recording {

    private static final int LONG_PACKET = 256;
    private static final int[] LAYERS = {VoxelLayers.WATER, VoxelLayers.STATE, VoxelLayers.SNOW};

    private final Appendable out;
    private final Map<Entity, Integer> numbers = new java.util.IdentityHashMap<>();
    private final Map<Key, Cells> before = new HashMap<>();

    private record Key(long x, long y, long z) {}

    /** A cube as last seen; null arrays = uniform {@code fill} without layer values. */
    private record Cells(long revision, short[] ids, short[][] layers) {}

    Recording(Appendable out) {
        this.out = out;
    }

    void header(String scene, long worldSeed, long chanceSeed) {
        line("recording 2");
        line("scene " + scene);
        line("world-seed " + worldSeed);
        line("chance-seed " + chanceSeed);
    }

    void tick(int n) {
        line("tick " + n);
    }

    void input(int player, Packet packet) {
        line((player == 0 ? "in " : "in2 ") + bytes(PacketDirection.SERVERBOUND, packet));
    }

    void input(String done) {
        line("in do " + done);
    }

    void input(int x, int y, int z, BlockType type) {
        line("in set " + x + " " + y + " " + z + " " + type.name());
    }

    void sent(int player, Packet packet) {
        line((player == 0 ? "out " : "out2 ") + bytes(PacketDirection.CLIENTBOUND, packet));
    }

    private static String bytes(PacketDirection direction, Packet packet) {
        PacketBuffer buffer = new PacketBuffer();
        StonebreakProtocol.registry().encode(direction, packet, buffer);
        byte[] b = buffer.toByteArray();
        return packet.getClass().getSimpleName() + " "
            + (b.length <= LONG_PACKET ? HexFormat.of().formatHex(b) : "#" + b.length + " " + digest(b));
    }

    void state(ServerLevel level, Collection<ServerPlayer> players, EntityManager entities) {
        line("world " + level.timeOfDay().getTotalTicks() + " " + bits(level.weather().seconds()));
        for (ServerPlayer p : players) {
            line("player " + p.playerId() + " " + bits(p.x()) + " " + bits(p.y()) + " " + bits(p.z()) + " " + bits(p.health()));
            if (p.captor() instanceof Entity e) line("held " + p.playerId() + " " + number(e));
            if (p.seatedVehicle() != null) line("boat " + p.playerId() + " " + number(p.seatedVehicle()));
        }
        for (Entity e : entities.getAllEntities()) {
            Vector3d at = e.getPosition();
            Vector3f v = e.getVelocity();
            String mind = e instanceof LivingEntity l && l.getAI() != null ? l.getAI().getCurrentState().name() : "-";
            int n = number(e);
            line("entity " + n + " " + e.getType().name()
                + " " + bits(at.x) + " " + bits(at.y) + " " + bits(at.z) + " " + bits(v.x) + " " + bits(v.y) + " " + bits(v.z)
                + " " + bits(e.getYaw()) + " " + bits(e.getHealth()) + " " + bits(e.getAge())
                + " " + (e.isOnGround() ? 1 : 0) + " " + mind);
            Vector3f r = e.getRotation();
            String visual = e.networkVisualState();
            line("body " + n + " " + bits(r.x) + " " + bits(r.y) + " " + bits(r.z) + " " + bits(e.getSubmersion())
                + " " + (e.isInWater() ? 1 : 0) + " " + (e.isAlive() ? 1 : 0) + " " + e.getNetworkId() + " " + e.getOwnerPlayerId()
                + " " + (e.getVehicle() instanceof Entity vehicle ? number(vehicle) : "-") + " " + e.getSeatIndex() + " " + word(visual));
            if (e instanceof LivingEntity l) living(n, l);
            if (e instanceof ItemDrop d) {
                line("drop " + n + " " + d.getItemStack().getItem().getName().replace(' ', '_') + " " + d.getStackCount()
                    + " " + bits(d.getDespawnTimer()) + " " + bits(d.getHoverPhase()));
            } else if (e instanceof BlockDrop d) {
                line("drop " + n + " " + d.getBlockType().name() + " " + d.getStackCount()
                    + " " + bits(d.getDespawnTimer()) + " " + bits(d.getHoverPhase()));
            }
        }
    }

    private void living(int n, LivingEntity l) {
        int bits = l.getStatusEffectBits();
        StringBuilder strengths = new StringBuilder();
        for (StatusEffectType type : StatusEffectType.values()) {
            if (StatusEffectBits.has(bits, type)) strengths.append(strengths.isEmpty() ? "" : ",").append(bits(l.getStatusEffectMagnitude(type)));
        }
        ClipState clip = l.getClipClock().snapshot();
        MobAI ai = l.getAI();
        line("living " + n + " " + HexFormat.of().toHexDigits(bits) + " " + word(strengths.toString())
            + " " + bits(ai != null ? ai.getStateTimer() : 0f) + " " + word(ai != null ? ai.activeBehaviorName() : null)
            + " " + clip.clip() + " " + clip.flags() + " " + bits(clip.stateTime()) + " " + bits(clip.totalTime())
            + " " + bits(l.getMaxHealth()) + " " + bits(l.getMoveSpeed()) + " " + (l.isMoving() ? 1 : 0) + " " + word(l.getTextureVariant()));
    }

    private int number(Entity e) {
        return numbers.computeIfAbsent(e, k -> numbers.size());
    }

    private static String word(String text) {
        return text == null || text.isEmpty() ? "-" : text.replace(' ', '_').replace('\n', '_');
    }

    /** Takes the world as it is now for what later changes are told from. */
    void cubes(String title, CubeWorld voxels) {
        MessageDigest all = sha256();
        List<Key> keys = keys(voxels);
        before.clear();
        for (Key k : keys) {
            Cells c = read(voxels, k);
            before.put(k, c);
            all.update((k.x + " " + k.y + " " + k.z + " ").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            update(all, c.ids);
            for (short[] layer : c.layers) update(all, layer);
        }
        line(title + " " + keys.size() + " " + HexFormat.of().formatHex(all.digest(), 0, 16));
    }

    void changes(CubeWorld voxels, BlockStateRegistry states) {
        for (Key k : keys(voxels)) {
            Cells was = before.get(k);
            if (was != null && was.revision == voxels.cubeRevision(k.x, k.y, k.z)) continue;
            Cells is = read(voxels, k);
            before.put(k, is);
            if (was == null) {
                MessageDigest d = sha256();
                update(d, is.ids);
                for (short[] layer : is.layers) update(d, layer);
                line("cube " + k.x + " " + k.y + " " + k.z + " " + HexFormat.of().formatHex(d.digest(), 0, 16));
                continue;
            }
            for (int ly = 0; ly < CubeWorld.CUBE_EDGE; ly++) {
                for (int lz = 0; lz < CubeWorld.CUBE_EDGE; lz++) {
                    for (int lx = 0; lx < CubeWorld.CUBE_EDGE; lx++) {
                        int i = CubeWorld.cellIndex(lx, ly, lz);
                        if (was.ids[i] == is.ids[i] && was.layers[0][i] == is.layers[0][i]
                                && was.layers[1][i] == is.layers[1][i] && was.layers[2][i] == is.layers[2][i]) continue;
                        String state = states.nameOf(is.layers[1][i] & 0xFFFF);
                        line("block " + ((k.x << CubeWorld.CUBE_SHIFT) + lx) + " " + ((k.y << CubeWorld.CUBE_SHIFT) + ly) + " "
                            + ((k.z << CubeWorld.CUBE_SHIFT) + lz) + " " + BlockType.getById(is.ids[i] & 0xFFFF).name() + " "
                            + is.layers[0][i] + " " + (state == null || state.isEmpty() ? "-" : state) + " " + is.layers[2][i]);
                    }
                }
            }
        }
    }

    private static List<Key> keys(CubeWorld voxels) {
        long[] xyz = voxels.listCubes();
        List<Key> keys = new java.util.ArrayList<>(xyz.length / 3);
        for (int i = 0; i + 2 < xyz.length; i += 3) keys.add(new Key(xyz[i], xyz[i + 1], xyz[i + 2]));
        keys.sort(java.util.Comparator.comparingLong(Key::y).thenComparingLong(Key::z).thenComparingLong(Key::x));
        return keys;
    }

    private static Cells read(CubeWorld voxels, Key k) {
        int cells = CubeWorld.CUBE_EDGE * CubeWorld.CUBE_EDGE * CubeWorld.CUBE_EDGE;
        long revision = voxels.cubeRevision(k.x, k.y, k.z);
        short[] ids = new short[cells];
        voxels.readIds(k.x, k.y, k.z, ids);
        short[][] layers = new short[LAYERS.length][cells];
        for (int i = 0; i < LAYERS.length; i++) voxels.readLayer(LAYERS[i], k.x, k.y, k.z, layers[i]);
        return new Cells(revision, ids, layers);
    }

    private static void update(MessageDigest d, short[] values) {
        byte[] b = new byte[values.length * 2];
        java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(values);
        d.update(b);
    }

    private static String digest(byte[] bytes) {
        return HexFormat.of().formatHex(sha256().digest(bytes), 0, 16);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String bits(float v) {
        return HexFormat.of().toHexDigits(Float.floatToIntBits(v));
    }

    private static String bits(double v) {
        return HexFormat.of().toHexDigits(Double.doubleToLongBits(v));
    }

    private void line(String text) {
        try {
            out.append(text).append('\n');
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
