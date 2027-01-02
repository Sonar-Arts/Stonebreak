package com.stonebreak.network.server;

import com.openmason.engine.net.ConnectionRegistry;
import com.openmason.engine.net.Packet;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.world.World;
import com.stonebreak.world.generation.TerrainGeneratorType;
import org.joml.Vector3f;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The authoritative-world view that every server handler operates on, in place of direct
 * {@code Game.get*()} calls. Backed by the headless {@link ServerLevel} (the two-world model):
 * {@link #world()}/{@link #entityManager()}/{@link #worldSeed()} resolve to the server's own
 * instances, never the client's render world.
 *
 * <p>Every player — including the in-process local (host) player — is a normal client with an
 * id allocated from {@code 1} upward; there is no reserved host id.
 */
public final class ServerWorldContext {

    private final ConnectionRegistry connections;
    /** By id: who comes first decides dice and who is served first. */
    private final Map<Integer, ServerPlayer> players = new ConcurrentSkipListMap<>();
    private final AtomicInteger nextPlayerId = new AtomicInteger(1);

    /** The authoritative headless server world. Set by {@code IntegratedServer.start}. */
    private volatile ServerLevel serverLevel;

    public ServerWorldContext(ConnectionRegistry connections) {
        this.connections = connections;
    }

    // ─── Authoritative world ──────────────────────────────────────────────────
    public World world() {
        ServerLevel level = serverLevel;
        return level != null ? level.world() : null;
    }

    public EntityManager entityManager() {
        ServerLevel level = serverLevel;
        return level != null ? level.entityManager() : null;
    }

    public long worldSeed() {
        ServerLevel level = serverLevel;
        return level != null ? level.seed() : 0L;
    }

    /** The world's terrain generator, so the client builds the same one for its view. */
    public TerrainGeneratorType generatorType() {
        ServerLevel level = serverLevel;
        return level != null ? level.world().getGeneratorType() : TerrainGeneratorType.STANDARD;
    }

    /** The world's terrain scale (1:4 / 1:2), so the client's generator (far terrain, queries) matches. */
    public com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset terrainScale() {
        ServerLevel level = serverLevel;
        return level != null ? level.world().getTerrainScale() : com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset.ONE_TO_FOUR;
    }

    /** The world's climate layout, so a DaedalusTGM-Exp world's client generator (far terrain, queries) matches. */
    public com.stonebreak.world.generation.ClimateLayout climateLayout() {
        ServerLevel level = serverLevel;
        return level != null ? level.world().getClimateLayout() : com.stonebreak.world.generation.ClimateLayout.DEFAULT;
    }

    /** The world's height-curve version, so a DaedalusTGM-Exp world's client generator (far terrain, queries) matches. */
    public com.stonebreak.world.generation.HeightCurveVersion heightCurve() {
        ServerLevel level = serverLevel;
        return level != null ? level.world().getHeightCurve() : com.stonebreak.world.generation.HeightCurveVersion.CURRENT;
    }

    /** The world's Standard shape, so a Standard world's client generator (far terrain, queries) matches. */
    public com.stonebreak.world.generation.StandardShapeVersion standardShape() {
        ServerLevel level = serverLevel;
        return level != null ? level.world().getStandardShape()
                             : com.stonebreak.world.generation.StandardShapeVersion.CURRENT;
    }

    /** The world's feature set, so a client's generator (The Shade: night fog, LOD) matches the server world's. */
    public com.stonebreak.world.generation.WorldFeatureVersion worldFeatures() {
        ServerLevel level = serverLevel;
        return level != null ? level.world().getWorldFeatures() : com.stonebreak.world.generation.WorldFeatureVersion.CURRENT;
    }

    /** The world's terrain model, so a DaedalusTGM-Exp client's TGMPipe (far terrain, queries) runs the same one. */
    public com.stonebreak.world.generation.TerrainModelRef terrainModel() {
        ServerLevel level = serverLevel;
        return level != null && level.worldData() != null ? level.worldData().getTerrainModel()
            : com.stonebreak.world.generation.TerrainModelRef.LEGACY;
    }

    /** Authoritative world spawn (saved player/world spawn), or a sane default. */
    public org.joml.Vector3d spawn() {
        ServerLevel level = serverLevel;
        return level != null ? level.spawn() : new org.joml.Vector3d(0, 80, 0);
    }

    public ServerLevel serverLevel() { return serverLevel; }

    /** The world's cheats flag (false before the level is booted). */
    public boolean cheatsEnabled() {
        ServerLevel level = serverLevel;
        return level != null && level.cheatsEnabled();
    }

    public void setServerLevel(ServerLevel serverLevel) { this.serverLevel = serverLevel; }

    // ─── Player registry ──────────────────────────────────────────────────────

    /**
     * Provisional connection id, assigned at CONNECT before the handshake reveals the
     * username. Always negative so it can never collide with a real (stable) player id;
     * the handshake replaces it via {@link ServerPlayer#assignPlayerId}.
     */
    public int allocatePlayerId() { return -nextPlayerId.getAndIncrement(); }

    /**
     * Stable player id derived from the username (FNV-1a, masked positive): the same name
     * always maps to the same id, across reconnects AND server restarts — so saves, kill
     * credit, and client-side rosters keyed by id survive a rejoin. Collisions between two
     * DIFFERENT names are astronomically unlikely at co-op scale; the handshake resolves
     * them by refusing the second name while the first is online.
     */
    public static int stablePlayerIdFor(String username) {
        int h = 0x811C9DC5;
        for (int i = 0; i < username.length(); i++) {
            h ^= username.charAt(i);
            h *= 0x01000193;
        }
        h &= 0x7FFFFFFF; // ids are positive; negatives are provisional/synthetic (decoys)
        return h == 0 ? 1 : h;
    }

    public void addPlayer(ServerPlayer p) { players.put(p.playerId(), p); ServerPlayer.seenChanged(); }
    /** Instance-guarded: a stale session must never evict the live session that took
     *  over its id (same player reconnecting before the old channel died). */
    public void removePlayer(ServerPlayer p) { players.remove(p.playerId(), p); ServerPlayer.seenChanged(); }
    public ServerPlayer player(int id) { return players.get(id); }
    public Collection<ServerPlayer> players() { return players.values(); }

    // ─── Broadcast helpers ────────────────────────────────────────────────────
    public ConnectionRegistry connections() { return connections; }

    public void broadcast(Packet packet, boolean droppable) {
        connections.broadcast(packet, droppable);
    }

    public void broadcastExcept(ServerPlayer except, Packet packet, boolean droppable) {
        connections.broadcastExcept(except.connection(), packet, droppable);
    }
}
