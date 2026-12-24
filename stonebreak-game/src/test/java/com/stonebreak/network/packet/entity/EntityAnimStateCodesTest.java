package com.stonebreak.network.packet.entity;

import com.openmason.engine.net.protocol.Packet;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.mobs.sbe.MobStateMapping;
import com.stonebreak.network.EntityStream;
import com.openmason.engine.replication.ReplicationPacket;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #346: mob animation states cross the wire as a one-byte code. A connection gives a clip name
 * its code when it first sends it, so every clip any mob has must fit the table at once.
 */
class EntityAnimStateCodesTest {

    /** Record kind, entity id, field mask, code. */
    private static final int CODED_BYTES = 4;

    private final List<Packet> sent = new ArrayList<>();
    private final EntityStream.Sender server = new EntityStream.Sender(sent::add);

    private int lastSize() {
        return ((ReplicationPacket) sent.getLast()).data().length;
    }

    private static Set<String> clips() {
        Set<String> clips = new TreeSet<>();
        for (EntityType type : EntityType.values()) {
            for (MobBehaviorState state : MobBehaviorState.values()) {
                clips.add(MobStateMapping.sbeState(type, state));
            }
        }
        return clips;
    }

    @Test
    void everyMobClipNameHasACode() {
        server.spawn(7, EntityType.COW, 0, 64, 0, "");
        for (int round = 0; round < 2; round++) {
            for (String clip : clips()) {
                server.anim(7, clip);
                if (round == 1) {
                    assertEquals(CODED_BYTES, lastSize(), "\"" + clip + "\" has no code the second time");
                }
            }
        }
    }

    @Test
    void codesAreUniqueAndBelowTheStringTag() {
        server.spawn(7, EntityType.COW, 0, 64, 0, "");
        List<String> order = new ArrayList<>(clips());
        order.addAll(clips());
        order.forEach(clip -> server.anim(7, clip));
        assertEquals(order, EntityStream.read(sent).stream()
            .filter(e -> e.kind() == EntityStream.Kind.TEXT).map(EntityStream.Event::text).toList());
    }

    @Test
    void aKnownStateIsOneByteOnTheWire() {
        server.spawn(7, EntityType.COW, 0, 64, 0, "");
        server.anim(7, "Wingflap");
        assertTrue(lastSize() > "Wingflap".length());
        server.anim(7, "Idle");
        server.anim(7, "Wingflap");
        assertEquals(CODED_BYTES, lastSize());
    }

    /** Free-form visual states (a dinghy's seats and oars) are sent whole and leave the table alone. */
    @Test
    void freeFormStatesTakeNoCode() {
        server.spawn(7, EntityType.DINGHY, 0, 64, 0, "");
        for (int i = 0; i < 300; i++) {
            server.anim(7, i + ",-2;p7;-");
        }
        assertEquals("299,-2;p7;-", EntityStream.read(sent).getLast().text());
        server.spawn(8, EntityType.COW, 0, 64, 0, "");
        server.anim(8, "Wingflap");
        server.anim(8, "Idle");
        server.anim(8, "Wingflap");
        assertEquals(CODED_BYTES, lastSize());
    }
}
