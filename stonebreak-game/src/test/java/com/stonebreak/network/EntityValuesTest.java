package com.stonebreak.network;

import com.openmason.engine.replication.ReplicationPacket;
import com.openmason.engine.replication.ReplicationServer;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.bass.Bass;
import com.stonebreak.mobs.bass.BassSize;
import com.stonebreak.mobs.cow.Cow;
import com.stonebreak.mobs.entities.Arrow;
import com.stonebreak.mobs.entities.BlockDrop;
import com.stonebreak.mobs.entities.CaltropCluster;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.FireBolt;
import com.stonebreak.mobs.entities.FishingBobber;
import com.stonebreak.mobs.entities.IllusionDecoy;
import com.stonebreak.mobs.entities.ItemDrop;
import com.stonebreak.mobs.entities.LightOrb;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.mobs.sheep.Sheep;
import com.stonebreak.mobs.vulture.DireVulture;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.network.server.combat.CombatRules;
import com.stonebreak.player.PlayerCharacter;
import com.stonebreak.vehicles.Dinghy;
import com.stonebreak.vehicles.OarInput;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

/**
 * What clients are told of entities, as bytes: the schema, by how each type's fields go over the wire, and some entities as they appear. libstonebreak's
 * {@code game_server_entities} is held to the same file. At the end what the server lets weapons do. {@code -Dstonebreak.packetBytes.record=true} writes it again, which needs a new protocol version.
 */
class EntityValuesTest {

    private static final Vector3d AT = new Vector3d(3.5, 64.25, -2.5);

    private final List<String> lines = new ArrayList<>();

    /** One player who sees everything, and the bytes he is sent: a {@code /} after each flush. */
    private static final class Wire implements ReplicationServer.Host {
        final ReplicationServer server;
        final List<ReplicationPacket> sent = new ArrayList<>();
        final StringBuilder hex = new StringBuilder();
        String metadata = "data";

        Wire(int resyncTicks) {
            server = new ReplicationServer(EntityReplicationRegistry.SCHEMA, new ReplicationServer.Settings(16, 2, resyncTicks, 10, 0.005f, 0.5f));
            server.viewer(1, 0, 0, 8);
        }

        @Override
        public String spawnData(int id) {
            return metadata;
        }

        @Override
        public boolean send(int viewer, ReplicationPacket packet, boolean droppable) {
            sent.add(packet);
            hex.append(HexFormat.of().formatHex(packet.data()));
            return true;
        }

        void flush() {
            server.flush(this);
            hex.append('/');
        }
    }

    @Test
    void entitiesAreToldAsRecorded() throws Exception {
        for (EntityType type : EntityType.values()) {
            if (type.replicates()) schema(type);
        }
        for (float health : new float[] {1f, 0.5f, 0.3333f, 1e-6f, 0f, -1f, 2f, Float.NaN}) {
            lines.add("status " + HexFormat.of().toHexDigits(Float.floatToRawIntBits(health)) + " -2147483647 "
                + EntityReplicationRegistry.packStatus(health, -2147483647));
        }
        World world = mock(World.class);
        entity("block", new BlockDrop(world, AT, BlockType.DIRT));
        entity("item", new ItemDrop(world, AT, new ItemStack(ItemType.STICK, 5)));
        ItemDrop bucket = new ItemDrop(world, AT, new ItemStack(ItemType.WOODEN_BUCKET, 1, ItemType.BUCKET_STATE_WATER));
        entity("bucket", bucket);
        entity("arrow", new Arrow(world, AT, new Vector3f(0, 0, 1)));
        entity("bolt", new FireBolt(world, AT, new Vector3f(0, 0, 1)));
        entity("caltrops", new CaltropCluster(world, AT, 75f));
        FishingBobber bobber = new FishingBobber(world, AT, new Vector3f(0, 0, 1));
        bobber.setOwnerPlayerId(9);
        entity("bobber", bobber);
        bobber.setSubmersion(1f);
        bobber.update(0.05f);
        bobber.setPosition(AT.x, AT.y, AT.z);
        entity("bobber-float", bobber);
        bobber.update(20f);
        bobber.setPosition(AT.x, AT.y, AT.z);
        entity("bobber-bite", bobber);
        LightOrb orb = new LightOrb(null, AT, null);
        orb.setOwnerPlayerId(4);
        entity("orb", orb);
        orb.refresh();
        orb.refresh();
        entity("orb-relit", orb);
        orb.shatter();
        entity("orb-out", orb);
        Dinghy dinghy = new Dinghy(world, AT, 30f);
        entity("dinghy", dinghy);
        dinghy.boardPlayer(7);
        dinghy.boardPlayer(12);
        dinghy.applyDriverMove(AT.x, AT.y, AT.z, 30f, new OarInput(1f, -0.5f));
        entity("dinghy-rowed", dinghy);

        // A script's: what it says of them is in the line.
        entity("script", new Cow(world, AT, "Angus"));
        Sheep sheep = new Sheep(world, AT, "default");
        sheep.setTextureVariant("Sheared");
        sheep.setHealth(3.7f);
        sheep.applyStatusEffect(StatusEffectType.FLAT_FOOTED, 3f, 0f);
        entity("script", sheep);
        entity("script", new Bass(world, AT, new BassSize(0.7f)));
        entity("script", new DireVulture(world, AT));
        IllusionDecoy decoy = new IllusionDecoy(null, AT, null, 120f);
        decoy.setOwnerPlayerId(3);
        decoy.setHeldItem(ItemType.STICK);
        entity("script", decoy);

        combat();

        Path file = Path.of("src/test/resources/network/entity-values.txt");
        if (Boolean.getBoolean("stonebreak.packetBytes.record")) Files.write(file, lines);
        assertEquals(String.join("\n", Files.readAllLines(file)), String.join("\n", lines));
    }

    /** What the server lets a weapon do, a bow and a staff shoot, and how far a blow reaches. */
    private void combat() {
        for (ItemType item : ItemType.values()) {
            lines.add("melee " + item.getId() + " " + bits(CombatRules.maxMeleeDamage(item.getId(), null, false)) + " "
                + bits(CombatRules.maxMeleeDamage(item.getId(), null, true)));
        }
        lines.add("swing " + CombatRules.MELEE_MIN_INTERVAL_NANOS + " " + bits(CombatRules.MELEE_MAX_REACH) + " " + bits(PlayerCharacter.get().eyeHeight()));
        for (byte kind : new byte[] {ProjectileSpawnC2S.KIND_ARROW, ProjectileSpawnC2S.KIND_FIRE_BOLT}) {
            CombatRules.ProjectileRule r = CombatRules.projectileRule(kind);
            lines.add("shot " + kind + " " + r.liveType().ordinal() + " " + r.maxLive() + " " + r.burst() + " " + bits(r.refillPerSecond()) + " " + r.heldItemId());
        }
        Random random = new Random(482);
        for (int i = 0; i < 60; i++) {
            double[] at = new double[9];
            for (int k = 0; k < 6; k++) at[k] = random.nextDouble() * 10 - 5;
            for (int k = 6; k < 9; k++) at[k] = at[k - 3] + random.nextDouble() * 2;
            Entity.BoundingBox box = new Entity.BoundingBox(at[3], at[4], at[5], at[6], at[7], at[8]);
            StringBuilder line = new StringBuilder("reach ").append(CombatRules.withinMeleeReach(at[0], at[1], at[2], box) ? 1 : 0);
            for (double v : at) line.append(' ').append(HexFormat.of().toHexDigits(Double.doubleToRawLongBits(v)));
            lines.add(line.toString());
        }
    }

    private static String bits(float v) {
        return HexFormat.of().toHexDigits(Float.floatToRawIntBits(v));
    }

    /** At the defaults, changed, changed back to a value that was sent before, and then only what is sent again by itself. */
    private void schema(EntityType type) {
        Wire usual = new Wire(1000), wire = new Wire(2);
        row(usual, type, "", "Default", EntityReplicationRegistry.packStatus(1f, 0), 0, ReplicationServer::track);
        row(wire, type, "one", "Look", 7, 1, ReplicationServer::track);
        row(wire, type, "two", "Other", 8, 2, ReplicationServer::tick);
        row(wire, type, "one", "Look", 9, 3, ReplicationServer::tick);
        for (int i = 0; i < 4; i++) row(wire, type, "one", "Look", 9, 3, ReplicationServer::tick);
        lines.add("schema " + type.ordinal() + " " + (type.isLiving() ? 4 : 1) + " " + usual.hex + " " + wire.hex);
    }

    private static void row(Wire wire, EntityType type, String anim, String look, long status, long awareness, Consumer<ReplicationServer> push) {
        ReplicationServer.States out = wire.server.states().entity(1, type.ordinal(), 1, 2, 3, 45f).text(anim);
        if (type.isLiving()) out.text(look).integer(status).integer(awareness);
        push.accept(wire.server);
        wire.flush();
    }

    /** label, number of the type, metadata, state, look, awareness, health and effects, and the packet it appears with. */
    private void entity(String label, Entity e) {
        e.setNetworkId(1);
        e.setYaw(30f);
        Wire wire = new Wire(1000);
        wire.metadata = EntityReplicationRegistry.metadataFor(e);
        EntityReplicationRegistry.writeState(e, wire.server.states());
        wire.server.track();
        wire.flush();
        String state = "", look = "Default";
        long awareness = 0;
        for (EntityStream.Event said : EntityStream.read(wire.sent)) {
            if (said.kind() == EntityStream.Kind.TEXT && said.field() == EntityReplicationRegistry.ANIM) state = said.text();
            if (said.kind() == EntityStream.Kind.TEXT && said.field() == EntityReplicationRegistry.VARIANT) look = said.text();
            if (said.kind() == EntityStream.Kind.NUMBER && said.field() == EntityReplicationRegistry.AWARENESS) awareness = said.number();
        }
        LivingEntity living = e instanceof LivingEntity le ? le : null;
        lines.add(String.join(" ", "entity", label, Integer.toString(e.getType().ordinal()), PacketWords.text(wire.metadata), PacketWords.text(state),
            PacketWords.text(look), Long.toString(awareness), HexFormat.of().toHexDigits(Float.floatToRawIntBits(living == null ? 0f : living.getHealth())),
            HexFormat.of().toHexDigits(Float.floatToRawIntBits(living == null ? 0f : living.getMaxHealth())),
            Integer.toString(living == null ? 0 : living.getStatusEffectBits()), wire.hex));
    }
}
