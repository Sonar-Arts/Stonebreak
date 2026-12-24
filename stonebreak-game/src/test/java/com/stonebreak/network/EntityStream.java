package com.stonebreak.network;

import com.openmason.engine.net.protocol.Packet;
import com.openmason.engine.replication.ReplicationClient;
import com.openmason.engine.replication.ReplicationPacket;
import com.openmason.engine.replication.ReplicationServer;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.status.StatusEffectBits;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Test access to the replicated entity stream: what packets say, and packets that say something. */
public final class EntityStream {

    public enum Kind { SPAWN, DESPAWN, MOVE, ABSOLUTE, NUMBER, TEXT }

    /** {@code field}, {@code number} and {@code text} (also a spawn's metadata) as far as the kind has them. */
    public record Event(Kind kind, int id, double x, double y, double z, float yaw, int field, long number, String text) {

        public boolean isStatus() {
            return kind == Kind.NUMBER && field == EntityReplicationRegistry.STATUS;
        }

        public float healthFraction() {
            return EntityReplicationRegistry.healthFraction(number);
        }

        public int statusBits() {
            return EntityReplicationRegistry.statusBits(number);
        }
    }

    private EntityStream() {}

    /** What a fresh client makes of everything sent on one connection; other packets are skipped. */
    public static List<Event> read(List<? extends Packet> sent) {
        List<Event> events = new ArrayList<>();
        ReplicationClient client = new ReplicationClient(EntityReplicationRegistry.SCHEMA);
        ReplicationClient.Listener log = new ReplicationClient.Listener() {
            @Override
            public boolean ready() {
                return true;
            }

            @Override
            public boolean spawned(int id, int type, double x, double y, double z, float yaw, String data) {
                return events.add(new Event(Kind.SPAWN, id, x, y, z, yaw, 0, type, data));
            }

            @Override
            public void despawned(int id) {
                events.add(new Event(Kind.DESPAWN, id, 0, 0, 0, 0, 0, 0, null));
            }

            @Override
            public void moved(int id, double x, double y, double z, float yaw, boolean absolute) {
                events.add(new Event(absolute ? Kind.ABSOLUTE : Kind.MOVE, id, x, y, z, yaw, 0, 0, null));
            }

            @Override
            public void integer(int id, int field, long value) {
                events.add(new Event(Kind.NUMBER, id, 0, 0, 0, 0, field, value, null));
            }

            @Override
            public void text(int id, int field, String value) {
                events.add(new Event(Kind.TEXT, id, 0, 0, 0, 0, field, 0, value));
            }
        };
        for (Packet p : sent) {
            if (p instanceof ReplicationPacket rp && !client.receive(rp, log)) {
                throw new AssertionError("malformed entity stream");
            }
        }
        return events;
    }

    /** A server world of made-up entities with one player who sees them all; every change is sent at once. */
    public static final class Sender {

        private static final class State {
            final EntityType type;
            final double x, y, z;
            final String metadata;
            String anim = "";
            String variant = "Default";
            long status = EntityReplicationRegistry.packStatus(1f, 0);
            int awareness;

            State(EntityType type, double x, double y, double z, String metadata) {
                this.type = type;
                this.x = x;
                this.y = y;
                this.z = z;
                this.metadata = metadata;
            }
        }

        private final ReplicationServer server = new ReplicationServer(EntityReplicationRegistry.SCHEMA,
                new ReplicationServer.Settings(16, 2, 1000, 10, 0.005f, 0.5f));
        private final Map<Integer, State> entities = new HashMap<>();
        private final Consumer<ReplicationPacket> client;

        public Sender(Consumer<ReplicationPacket> client) {
            this.client = client;
            server.viewer(1, 0, 0, 1000);
            server.resetViewer(1);
        }

        public void spawn(int id, EntityType type, double x, double y, double z, String metadata) {
            State s = new State(type, x, y, z, metadata);
            entities.put(id, s);
            write(id, s);
            server.track();
            flush();
        }

        /** Spawns everything again, as a server does that was asked for a resync. */
        public void resync() {
            server.resendTo(1);
            flush();
        }

        public void despawn(int id) {
            entities.remove(id);
            server.untrack(id);
            flush();
        }

        public void anim(int id, String state) {
            entities.get(id).anim = state;
            update(id);
        }

        public void variant(int id, String variant) {
            entities.get(id).variant = variant;
            update(id);
        }

        public void status(int id, float healthFraction, int statusBits) {
            entities.get(id).status = EntityReplicationRegistry.packStatus(healthFraction,
                    StatusEffectBits.sanitize(statusBits));
            update(id);
        }

        private void update(int id) {
            write(id, entities.get(id));
            server.tick();
            flush();
        }

        private void write(int id, State s) {
            ReplicationServer.States out = server.states().entity(id, s.type.ordinal(), s.x, s.y, s.z, 0f).text(s.anim);
            if (s.type.isLiving()) {
                out.text(s.variant).integer(s.status).integer(s.awareness);
            }
        }

        private void flush() {
            server.flush(new ReplicationServer.Host() {
                @Override
                public String spawnData(int id) {
                    return entities.get(id).metadata;
                }

                @Override
                public boolean send(int viewer, ReplicationPacket packet, boolean droppable) {
                    client.accept(packet);
                    return true;
                }
            });
        }
    }
}
