package com.stonebreak.network.server.recording;

import com.openmason.engine.net.Packet;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.BlockDrop;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.HitKind;
import com.stonebreak.mobs.entities.ItemDrop;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.status.StatusEffectBits;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.network.ProtocolVersion;
import com.stonebreak.network.packet.chat.ChatMessageC2S;
import com.stonebreak.network.packet.entity.EntityDamageC2S;
import com.stonebreak.network.packet.entity.EntityStatusEffectC2S;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.network.packet.handshake.DisconnectC2S;
import com.stonebreak.network.packet.handshake.HandshakeC2S;
import com.stonebreak.network.packet.handshake.KeepAliveC2S;
import com.stonebreak.network.packet.player.PlayerStateC2S;
import com.stonebreak.network.packet.player.PlayerStateFlags;
import com.stonebreak.network.packet.player.ViewDistanceC2S;
import com.stonebreak.network.packet.world.BlockBreakStartC2S;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.network.server.ServerLevel;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.player.CharacterStats;
import com.stonebreak.rpg.classes.ClassRegistry;
import com.stonebreak.rpg.classes.TalentPath;
import com.stonebreak.vehicles.Dinghy;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.List;

/**
 * What a {@link Scene} can do: act as a player, through the packets a client sends, set blocks in the world, and put
 * creatures and things into it. Each player has a stage of its own over the same world.
 */
final class Stage {

    /** The connection a stage speaks through. */
    interface Line {
        void send(Packet packet);

        /** Gone without a word. */
        void hangUp();

        boolean isOpen();

        /** The server's record of who it is; null before the handshake and after it left. */
        ServerPlayer self();

        /** What the server gave this name to come back with; "" for nobody it knows. */
        String secretOf(String name);

        /** The number the server asked with last whether anybody is there. */
        long asked();

        /** One more connection, and the stage for it. */
        Stage another(boolean remote);
    }

    private ServerLevel level;
    private World world;
    private final int index;
    private final Runnable restart;
    private Stage other;
    private Line line;
    private final Recording recording;
    /** The spawn, where the scene is built around. */
    final int x0, y0, z0;
    private double x, y, z;
    private float yaw, pitch;
    private int moves;
    private int seq = 1;
    private long answered;

    Stage(int index, Recording recording, Runnable restart, double x, double y, double z) {
        this.index = index;
        this.restart = restart;
        this.recording = recording;
        this.x = x;
        this.y = y;
        this.z = z;
        x0 = (int) Math.floor(x);
        y0 = (int) Math.floor(y);
        z0 = (int) Math.floor(z);
    }

    /** Whom and what this stage speaks to from now on: another server after {@link #restart}. */
    void play(ServerLevel level, Line line) {
        this.level = level;
        this.world = level.world();
        this.line = line;
    }

    /** For what no packet reaches; the calls themselves are not written down. */
    World world() {
        return world;
    }

    ServerLevel level() {
        return level;
    }

    EntityManager entities() {
        return level.entityManager();
    }

    /** The server's record of this player. */
    ServerPlayer self() {
        return line.self();
    }

    /** The second player's stage, in a scene for two. */
    Stage other() {
        return other;
    }

    void setOther(Stage other) {
        this.other = other;
    }

    /** After this call of {@link Scene#play}: the world is saved and closed, and opened again. Nothing of it may be kept. */
    void restart() {
        recording.input("restart");
        restart.run();
    }

    /** Writes down something the scene does by a call. */
    void done(String what) {
        recording.input(what);
    }

    /** The number for the next packet the server answers by number. */
    int seq() {
        return seq++;
    }

    void send(Packet packet) {
        recording.input(index, packet);
        line.send(packet);
    }

    // ---- Who comes and goes

    /** Somebody else connects, over TCP or inside this process, and has said nothing yet: {@link #greet} is next. */
    Stage another(boolean remote) {
        return line.another(remote);
    }

    /** The handshake, with the secret this server gave the name before, if it did. */
    void greet(String name) {
        greet(ProtocolVersion.CURRENT, name, line.secretOf(name));
    }

    void greet(int protocol, String name, String secret) {
        send(new HandshakeC2S(protocol, name, secret, 0));
    }

    /** What a client says once it was welcomed: how far it sees, where it stands, and which land it wants. */
    void arrive() {
        send(new ViewDistanceC2S(SceneRecorder.VIEW_CHUNKS, SceneRecorder.VIEW_BLOCKS_UP));
        stand(x, y, z, 0f);
        send(SceneRecorder.landAround(world.getSpawnPosition()));
    }

    void leave() {
        send(new DisconnectC2S("Left"));
    }

    void hangUp() {
        recording.input("close " + index);
        line.hangUp();
    }

    /** Whether the server has not closed it yet. */
    boolean isOpen() {
        return line.isOpen();
    }

    /** Yes, still there: once for each time the server asked. */
    void answer() {
        if (!line.isOpen() || line.asked() == answered) return;
        answered = line.asked();
        send(new KeepAliveC2S(answered));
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

    /** A box of {@code type}, both corners in it, relative to the scene's ground. */
    void fill(int dx0, int dy0, int dz0, int dx1, int dy1, int dz1, BlockType type) {
        for (int dy = dy0; dy <= dy1; dy++) for (int dz = dz0; dz <= dz1; dz++) for (int dx = dx0; dx <= dx1; dx++) {
            if (world.getBlockAt(x0 + dx, y0 + dy, z0 + dz) != type) set(x0 + dx, y0 + dy, z0 + dz, type);
        }
    }

    /** A basin sunk into the scene's ground: {@code depth} blocks of water from the floor's height down, on stone. */
    void pond(int dx0, int dz0, int dx1, int dz1, int depth) {
        fill(dx0 - 1, -depth - 1, dz0 - 1, dx1 + 1, -1, dz1 + 1, BlockType.STONE);
        fill(dx0, -depth, dz0, dx1, -1, dz1, BlockType.WATER);
    }

    /** A creature, where {@code /spawn} would put it, relative to the scene's ground. */
    LivingEntity spawn(EntityType type, double dx, double dy, double dz) {
        recording.input("spawn " + type + " " + dx + " " + dy + " " + dz);
        Entity e = entities().spawnEntity(type, new Vector3d(x0 + dx, y0 + dy, z0 + dz));
        if (e == null) throw new IllegalStateException("no land for a " + type);
        e.setCommandSpawned(true);
        return (LivingEntity) e;
    }

    /** A dropped stack; {@code way} is its velocity, or null for the one it gets by itself. */
    void drop(Vector3d at, ItemStack stack, Vector3f way) {
        Entity e;
        recording.input("drop " + (stack.getItem() instanceof BlockType ? "block " : "item ") + stack.getItem().getId() + " " + stack.getCount() + " "
            + Recording.bits(at.x) + " " + Recording.bits(at.y) + " " + Recording.bits(at.z)
            + (way == null ? "" : " " + Recording.bits(way.x) + " " + Recording.bits(way.y) + " " + Recording.bits(way.z)));
        if (stack.getItem() instanceof BlockType block) e = new BlockDrop(world, at, block);
        else e = new ItemDrop(world, at, stack);
        if (way != null) e.setVelocity(way);
        add(e);
    }

    /** A boat, out of the air. */
    void dinghy(Vector3d at, float yaw) {
        recording.input("dinghy " + Recording.bits(at.x) + " " + Recording.bits(at.y) + " " + Recording.bits(at.z) + " " + Recording.bits(yaw));
        add(new Dinghy(world, at, yaw));
    }

    private void add(Entity e) {
        e.setCommandSpawned(true);
        entities().addEntity(e);
    }

    /** So many seconds are left to a drop. */
    void timeLeft(Entity drop, float seconds) {
        recording.input("left " + recording.number(drop) + " " + Recording.bits(seconds));
        if (drop instanceof ItemDrop d) d.setDespawnTimer(seconds);
        else ((BlockDrop) drop).setDespawnTimer(seconds);
    }

    /** A cell's state, as the world writes it; null: none. */
    void state(int bx, int by, int bz, String state) {
        recording.input("state " + bx + " " + by + " " + bz + " " + (state == null ? "-" : state));
        world.setBlockStateAt(bx, by, bz, state);
    }

    /** So many layers of snow lie in a cell. */
    void snow(int bx, int by, int bz, int layers) {
        recording.input("snow " + bx + " " + by + " " + bz + " " + layers);
        if (layers == 0) world.getSnowLayerManager().removeSnowLayers(bx, by, bz);
        else world.getSnowLayerManager().setSnowLayers(bx, by, bz, layers);
    }

    /** Something bites this player. */
    void bite(Vector3d from, float amount, float knockback) {
        recording.input("hurt " + index + " " + Recording.bits(from.x) + " " + Recording.bits(from.y) + " " + Recording.bits(from.z) + " "
            + Recording.bits(amount) + " " + Recording.bits(knockback));
        world.getPlayerLocator().hurtPlayer(self().playerId(), from, amount, knockback);
    }

    /** This player is on fire: for so long, with so much damage a second. */
    void burn(float seconds, float damage) {
        recording.input("burn " + index + " " + Recording.bits(seconds) + " " + Recording.bits(damage));
        self().vitals().ignite(seconds, damage);
    }

    /** A hotbar or bag slot of this player holds this from now on; null: nothing. */
    void slot(int slot, ItemStack stack) {
        recording.input("slot " + index + " " + slot + " " + (stack == null ? "-" : (stack.getItem() instanceof BlockType ? "block " : "item ")
            + stack.getItem().getId() + " " + stack.getCount() + (stack.getState() == null ? "" : " " + stack.getState())));
        self().inventory().setSlot(slot, stack);
        self().queueInventorySync();
    }

    /** Something that is no creature: an arrow. What it is made with is not written down. */
    <T extends Entity> T put(T e) {
        recording.input("put " + e.getType());
        e.setCommandSpawned(true); // not taken away when no player is near
        entities().addEntity(e);
        return e;
    }

    /** A spot relative to the scene's ground. */
    Vector3d at(double dx, double dy, double dz) {
        return new Vector3d(x0 + dx, y0 + dy, z0 + dz);
    }

    /** Of a class, high enough for its abilities, as the character screen would leave it. */
    void become(String classId, String... abilities) {
        recording.input("class " + classId);
        CharacterStats stats = self().serverStats();
        stats.setLevel(40);
        for (String key : List.copyOf(stats.getSpentAbilityCp().keySet())) while (stats.removeRank(key)) { } // the first class learnt would stay the primary one
        stats.selectClass(classId);
        for (String key : abilities) {
            for (TalentPath path : ClassRegistry.pathsGranting(key)) {
                if (!stats.hasAbility(key)) stats.addRank(path.nodes().getFirst().key());
            }
            if (!stats.hasAbility(key) || !classId.equals(stats.getSelectedClassId())) throw new IllegalStateException("cannot learn " + key + ": " + stats.lockReason(key));
        }
        self().refreshProgressionBaseline();
    }

    /** Holds this item, out of the air. */
    void hold(ItemType item, int count) {
        recording.input("hold " + index + " " + item.getId() + " " + count);
        self().inventory().setSlot(self().inventory().selectedHotbarSlot(), new ItemStack(item, count));
        self().queueInventorySync();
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
        move(nx, ny, nz, yaw, 0f, PlayerStateFlags.ON_GROUND);
    }

    /** The same relative to the scene's ground. */
    void at(double dx, double dy, double dz, float yaw) {
        stand(x0 + dx, y0 + dy, z0 + dz, yaw);
    }

    void move(double nx, double ny, double nz, float yaw, float pitch, int flags) {
        x = nx;
        y = ny;
        z = nz;
        this.yaw = yaw;
        this.pitch = pitch;
        send(new PlayerStateC2S(x, y, z, yaw, pitch, (short) flags, (byte) 0, ++moves));
    }

    /** Turns to look at {@code target}'s middle from where the player stands. */
    void face(Entity target) {
        Vector3d p = target.getPosition();
        double dx = p.x - x, dy = p.y + target.getHeight() * 0.5 - (y + 1.6), dz = p.z - z;
        move(x, y, z, (float) Math.toDegrees(Math.atan2(dz, dx)), (float) Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))),
            PlayerStateFlags.ON_GROUND);
    }

    /** Where the player looks. */
    Vector3f look() {
        double yr = Math.toRadians(yaw), pr = Math.toRadians(pitch);
        return new Vector3f((float) (Math.cos(yr) * Math.cos(pr)), (float) Math.sin(pr), (float) (Math.sin(yr) * Math.cos(pr)));
    }

    /** Where the player's eye is, near enough. */
    Vector3d eye() {
        return new Vector3d(x, y + 1.6, z);
    }

    /** An arrow, a bolt, a cantrip: {@code kind} of {@link ProjectileSpawnC2S}, from the eye along the look. */
    void launch(byte kind, float speed, float... params) {
        Vector3d from = eye();
        Vector3f v = look().mul(speed);
        send(new ProjectileSpawnC2S(kind, from.x, from.y, from.z, v.x, v.y, v.z, params, kind == ProjectileSpawnC2S.KIND_ARROW ? seq() : 0));
    }

    /** Hits {@code target} with what the hand holds. */
    void hit(LivingEntity target, float damage) {
        send(new EntityDamageC2S(target.getNetworkId(), damage, (byte) LivingEntity.DamageSource.PLAYER.ordinal(),
            (byte) 0, HitKind.MELEE.wireId(), false));
    }

    /** An ability's effect on {@code target}. */
    void afflict(LivingEntity target, StatusEffectType type, float seconds, float magnitude) {
        send(new EntityStatusEffectC2S(target.getNetworkId(), (byte) StatusEffectBits.wireId(type), seconds, magnitude));
    }

    /** The first creature of this kind that lives, or null. */
    LivingEntity first(EntityType type) {
        for (Entity e : entities().getAllEntities()) {
            if (e.getType() == type && e.isAlive()) return (LivingEntity) e;
        }
        return null;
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
        if (nearest != null) hit(nearest, damage);
    }

    double x() { return x; }

    double y() { return y; }

    double z() { return z; }

    float yaw() { return yaw; }

    float pitch() { return pitch; }
}
