package com.stonebreak.network.client.handlers;

import com.openmason.engine.replication.ReplicationClient;
import com.openmason.engine.replication.ReplicationPacket;
import com.stonebreak.core.Game;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.network.EntityReplicationRegistry;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.client.NetworkInterpolator;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client-side replication of non-player entities: the engine's {@link ReplicationClient} mirrors
 * what the server sends, and this keeps a "shadow" entity per mirrored one in the client world. Its
 * position goes through a {@link NetworkInterpolator} so motion is smooth between 20 Hz snapshots.
 *
 * <p>While the client world is being built, new entities wait in the mirror, which keeps folding
 * their updates in: a shadow appears where and as the mob is by then.
 */
public final class ClientEntityHandler {

    /** Network id → local shadow entity. Concurrent: session-end teardown can race the tick. */
    private final Map<Integer, Entity> byNetworkId = new ConcurrentHashMap<>();
    private final ReplicationClient mirror = new ReplicationClient(EntityReplicationRegistry.SCHEMA);
    private final ReplicationClient.Listener shadows = new Shadows();

    /** Moves for unknown ids in the current window — a sustained burst means the mirror diverged
     *  (a spawn was somehow lost), so ask for a full entity resync. */
    private static final int UNKNOWN_MOVE_RESYNC_THRESHOLD = 20;
    private static final long UNKNOWN_MOVE_WINDOW_NS = 5_000_000_000L; // 5 s
    private long unknownMovesAtWindowStart = 0L;
    private long unknownMoveWindowStartNs = 0L;

    public void receive(ReplicationPacket packet) {
        if (!mirror.receive(packet, shadows)) {
            System.err.println("[CLIENT-ENTITY] Malformed entity update — asking for a resync.");
            MultiplayerSession.requestEntityResync();
        }
        watchUnknownMoves();
    }

    private void watchUnknownMoves() {
        long unknown = mirror.unknownMoves();
        if (unknown == unknownMovesAtWindowStart) {
            return;
        }
        long now = System.nanoTime();
        if (now - unknownMoveWindowStartNs > UNKNOWN_MOVE_WINDOW_NS) {
            unknownMoveWindowStartNs = now;
            unknownMovesAtWindowStart = unknown - 1;
        } else if (unknown - unknownMovesAtWindowStart >= UNKNOWN_MOVE_RESYNC_THRESHOLD) {
            unknownMoveWindowStartNs = 0L; // the next one starts a new window
            unknownMovesAtWindowStart = unknown;
            MultiplayerSession.requestEntityResync();
        }
    }

    /** Creates the shadows that waited for the client world. */
    public void tick() {
        mirror.update(shadows);
    }

    /** The live shadow with {@code networkId}, or null (unknown / despawned / not yet spawned). */
    public Entity shadow(int networkId) {
        return networkId >= 0 ? byNetworkId.get(networkId) : null;
    }

    /** Number of live replicated entity shadows this client tracks (debug overlay). */
    public int trackedShadowCount() {
        return byNetworkId.size();
    }

    public void onSessionEnd() {
        mirror.clear();
        unknownMovesAtWindowStart = 0L;
        EntityManager em = Game.getEntityManager();
        if (em != null) {
            for (Entity e : byNetworkId.values()) {
                if (e.isNetworkShadow()) {
                    e.setAlive(false);
                    em.removeEntity(e);
                }
            }
        }
        byNetworkId.clear();
    }

    private final class Shadows implements ReplicationClient.Listener {

        /**
         * Not bare null checks on the world: during a world REBUILD (rejoin) the old world/manager
         * are still non-null — spawning into them orphans the shadow in an entity manager that is
         * about to be replaced (permanently invisible entity).
         */
        @Override
        public boolean ready() {
            return Game.isClientWorldReady();
        }

        @Override
        public boolean spawned(int id, int typeOrdinal, double x, double y, double z, float yaw, String metadata) {
            if (!ready()) {
                return false; // the world-build thread flipped it since this batch began
            }
            EntityType type = EntityType.values()[typeOrdinal]; // the schema only has real types
            Entity entity = EntityReplicationRegistry.createShadow(type, Game.getWorld(), new Vector3d(x, y, z), metadata);
            if (entity == null) {
                // A replicated type without a shadow factory is a wiring bug, not a normal case —
                // this entity would silently never exist on this client.
                System.err.println("[CLIENT-ENTITY] No shadow factory for replicated type " + type
                    + " (netId=" + id + ") — entity will be invisible on this client!");
                return true;
            }
            if (type == EntityType.BLOCK_DROP || type == EntityType.ITEM_DROP) {
                // Client half of the drop-replication diagnosis (pairs with the server line).
                System.out.printf("[CLIENT-ENTITY] Drop shadow %s netId=%d at (%.1f, %.1f, %.1f)%n", type, id, x, y, z);
            }
            entity.setNetworkId(id);
            entity.setNetworkShadow(true);
            entity.setRotation(new Vector3f(0f, yaw, 0f));
            NetworkInterpolator interp = new NetworkInterpolator();
            interp.seed(x, y, z, yaw, 0f);
            entity.setInterpolator(interp);
            Game.getEntityManager().addEntity(entity);
            byNetworkId.put(id, entity);
            return true;
        }

        @Override
        public void despawned(int id) {
            Entity e = byNetworkId.remove(id);
            if (e != null) {
                // The copy is gone for good — a returning mob gets a new copy object — so anything
                // still holding it (Quarry mark, Doubt targets) must see it as dead (#371).
                e.setAlive(false);
                if (Game.getEntityManager() != null) {
                    Game.getEntityManager().removeEntity(e);
                }
            }
        }

        @Override
        public void moved(int id, double x, double y, double z, float yaw, boolean absolute) {
            Entity e = byNetworkId.get(id);
            if (e == null) {
                return;
            }
            if (absolute) {
                e.getInterpolator().receiveAbsolute(x, y, z, yaw, e);
            } else {
                e.getInterpolator().receive(x, y, z, yaw, e);
            }
        }

        @Override
        public void integer(int id, int field, long value) {
            Entity e = byNetworkId.get(id);
            if (e != null) {
                EntityReplicationRegistry.applyInteger(e, field, value);
            }
        }

        /**
         * The shadow's AI is otherwise frozen (shadows skip local update), so its replicated state is
         * what makes its animation, debug wireframe and debug overlay track the server's.
         */
        @Override
        public void text(int id, int field, String value) {
            Entity e = byNetworkId.get(id);
            if (e != null) {
                EntityReplicationRegistry.applyText(e, field, value);
            }
        }
    }
}
