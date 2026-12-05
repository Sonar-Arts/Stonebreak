package com.stonebreak.items.held;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.torch.TorchBlock;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;
import com.stonebreak.player.PlayerCharacter;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** #458: held grips are data - a default per held kind plus SBO {@code held} overrides - on the character's sockets. */
class HeldGripsTest {

    @Test
    void everyDrawableKindHasADefaultGripOnASocketThePlayerHas() {
        for (HeldKind kind : HeldKind.values()) {
            if (kind == HeldKind.NONE) continue;
            HeldGrip grip = HeldGrips.defaultFor(kind);
            assertTrue(PlayerCharacter.get().socket(grip.socket()).isPresent(),
                    kind + " grips socket " + grip.socket() + " the player character lacks");
        }
    }

    @Test
    void everyHoldableObjectResolvesAGripOnAPlayerSocket() {
        List<Item> holdable = new ArrayList<>();
        for (ItemType t : ItemType.values()) holdable.add(t);
        for (BlockType b : BlockType.values()) holdable.add(b);
        int drawn = 0;
        for (Item item : holdable) {
            HeldKind kind = HeldKind.of(item);
            HeldGrip grip = HeldGrips.of(item);
            if (kind == HeldKind.NONE) {
                assertEquals(null, grip, item + " is not drawable in a hand");
                continue;
            }
            drawn++;
            assertNotNull(grip, item + " (" + kind + ") has no grip");
            assertTrue(PlayerCharacter.get().socket(grip.socket()).isPresent(),
                    item + " is held on socket " + grip.socket() + " the player character lacks");
        }
        assertTrue(drawn > 50, "blocks and items are drawable in a hand: " + drawn);
    }

    /**
     * The items whose sprites do not follow the default (handle bottom-left, tip top-right, symmetric about the blade)
     * carry their own grips; the sides are part of the data: a bow in the left hand (a right-handed archer), every
     * other one in the right.
     */
    @Test
    void theShippedOverridesAndTheirSides() {
        Map<Item, String> sides = Map.of(ItemType.BOW, "grip_l", ItemType.FISHING_ROD, "grip_r",
                ItemType.STAFF, "grip_r", TorchBlock.item(), "grip_r");
        sides.forEach((item, socket) -> {
            SboGameplay.HeldData held = HeldGrips.heldData(item).orElse(null);
            assertNotNull(held, item + " ships a held override");
            assertEquals(socket, held.socket(), item + " is held on " + socket);
            assertEquals(socket, HeldGrips.of(item).socket());
        });
        assertTrue(HeldGrips.heldData(ItemType.SWORD).isEmpty(), "the sword keeps the tool default");
        assertEquals(HeldKind.TOOL, HeldKind.of(ItemType.SWORD), "weapons are held like a handle");
        assertEquals(HeldKind.TWO_HANDED, HeldKind.of(ItemType.WOODEN_PICKAXE), "mining tools are held in both hands");
        assertEquals(HeldKind.ITEM, HeldKind.of(ItemType.WOODEN_BUCKET), "a bucket is an item (gripped like the sword)");
        assertEquals(HeldKind.BOW, HeldKind.of(ItemType.BOW), "an item gripped in the left hand is held like a bow");
        assertEquals("grip_r", HeldGrips.of(ItemType.SWORD).socket(), "tools are held in the right hand");
    }

    /**
     * Which way each grip faces, in the socket frame (at rest = the model axes: forward -Z, the right hand's outside
     * +X, the left hand's -X). Canonical sprite frame (version 2: the model standard): +Y handle to tip, -Z the image's
     * front, +X the image's upper-left side (an axe's blade, a bow's limbs, the rod's line), -X its lower-right side (a
     * bow's string).
     */
    @Test
    void gripsFaceTheRightWay() {
        // Tools (2026-11-29: held in the fist): the handle runs through the fist's finger tunnel, out of its index side
        // - at rest (hanging hand, knuckles down) that is forward and a little up - the blade side along the knuckles
        // (down at rest: an axe chops with it) and the image's front toward the palm (the body's midline at rest).
        HeldGrip tool = HeldGrips.defaultFor(HeldKind.TOOL);
        Vector3f tip = dir(tool, 0, 1, 0);
        assertTrue(tip.z < -0.9f && tip.y > 0.1f, "a tool's handle points out of the fist's index side: " + tip);
        Vector3f blade = dir(tool, 1, 0, 0);
        assertTrue(blade.y < -0.8f, "a tool's blade side follows the knuckles: " + blade);
        assertTrue(dir(tool, 0, 0, -1).x < -0.9f, "a tool shows its front toward the palm: " + dir(tool, 0, 0, -1));
        // Two-handed (mining) tools: the same grip, larger.
        HeldGrip two = HeldGrips.defaultFor(HeldKind.TWO_HANDED);
        assertTrue(dir(two, 0, 1, 0).angle(tip) < Math.toRadians(2), "a two-handed tool is gripped like a one-handed one"
                + " (its looser hand pose turns the tunnel a fraction of a degree)");
        assertTrue(two.local().getScale(new Vector3f()).x > tool.local().getScale(new Vector3f()).x,
                "a two-handed tool is larger than a one-handed one");
        // Blocks (palm-down hold): the top face on the palm, i.e. toward the back of the hand at rest (+X), the block
        // itself on the palm side (-X) of the grip socket.
        HeldGrip block = HeldGrips.defaultFor(HeldKind.BLOCK);
        assertTrue(dir(block, 0, 1, 0).x > 0.8f, "a block's top faces the palm: " + dir(block, 0, 1, 0));
        assertTrue(block.local().getTranslation(new Vector3f()).x < -0.08f, "a block hangs under the palm");
        // Items (2026-11-29, user: "all items should assume the grip of the sword by default"): the sword's grip.
        assertEquals(tool.local(), HeldGrips.defaultFor(HeldKind.ITEM).local(), "an item is gripped like the sword");
        // Bow (left hand, `grip` pose): its length along the left fist's tunnel, turned in the fist so the bow lies
        // diagonally across the palm - forward and a little up at rest. Not tied to the sword any more: tools moved to a
        // palm grip on 2026-11-30 (held_grips.json), the bow's grip did not.
        HeldGrip bow = HeldGrips.of(ItemType.BOW);
        assertEquals("grip_l", bow.socket());
        Vector3f bowLength = dir(bow, 0, 1, 0);
        assertTrue(bowLength.z < -0.9f && bowLength.y > 0.1f && Math.abs(bowLength.x) < 0.2f,
                "a bow runs forward and a little up along the left fist: " + bowLength);
        // Rod: tip forward and up, the line (upper-left side of the image) hanging down.
        HeldGrip rod = HeldGrips.of(ItemType.FISHING_ROD);
        assertTrue(dir(rod, 0, 1, 0).z < -0.5f && dir(rod, 0, 1, 0).y > 0.5f, "the rod points forward and up");
        assertTrue(dir(rod, 1, 0, 0).y < -0.5f, "the rod's line hangs down");
        // Torch (the sword's grip): its image's own up (a vertical stick) runs along the handle axis, flame on top.
        assertTrue(dir(HeldGrips.of(TorchBlock.item()), 1, 1, 0).angle(tip) < Math.toRadians(3), "a torch is held like a handle");
        // Staff (a weapon, so held with the tool animations): its shaft through the fist like a tool's handle.
        assertTrue(dir(HeldGrips.of(ItemType.STAFF), 0, 1, 0).z < -0.9f, "a staff is held like a tool");
    }

    /**
     * A canonical-frame direction under the grip (normalised). The image's own up is the canonical {@code (1, 1, 0)}
     * (the sprite frame turns the image 45 degrees so its diagonal stands on +Y; seen from its front, -Z, the image's
     * up-left is +X).
     */
    private static Vector3f dir(HeldGrip grip, float x, float y, float z) {
        return grip.local().transformDirection(new Vector3f(x, y, z).normalize()).normalize();
    }

    @Test
    void aMalformedDefaultsFileFailsLoudly() throws Exception {
        ObjectMapper json = new ObjectMapper();
        assertThrows(IllegalStateException.class, () -> HeldGrips.parseDefaults(json.readTree(
                "{\"format\":\"other\",\"version\":2,\"kinds\":{}}")));
        assertThrows(IllegalStateException.class, () -> HeldGrips.parseDefaults(json.readTree(
                "{\"format\":\"stonebreak.heldGrips\",\"version\":2,\"kinds\":{\"block\":{\"socket\":\"grip_r\"}}}")));
        assertThrows(IllegalStateException.class, () -> HeldGrips.parseDefaults(json.readTree(
                "{\"format\":\"stonebreak.heldGrips\",\"version\":2,\"kinds\":{"
                        + "\"block\":{\"socket\":\"grip_r\",\"scale\":0},"
                        + "\"tool\":{\"socket\":\"grip_r\"},\"item\":{\"socket\":\"grip_r\"},"
                        + "\"model\":{\"socket\":\"grip_r\"}}}")));
        Map<HeldKind, HeldGrip> ok = HeldGrips.parseDefaults(json.readTree(
                "{\"format\":\"stonebreak.heldGrips\",\"version\":2,\"kinds\":{"
                        + "\"block\":{\"socket\":\"grip_r\"},\"tool\":{\"socket\":\"grip_l\",\"scale\":0.5},"
                        + "\"item\":{\"socket\":\"grip_r\"},"
                        + "\"model\":{\"socket\":\"back\",\"position\":[1,2,3]},"
                        + "\"two_handed\":{\"socket\":\"grip_r\",\"scale\":0.6},"
                        + "\"bow\":{\"socket\":\"grip_l\"}}}"));
        assertEquals(Set.of(HeldKind.BLOCK, HeldKind.TOOL, HeldKind.ITEM, HeldKind.MODEL, HeldKind.TWO_HANDED,
                HeldKind.BOW), ok.keySet());
        assertFalse(ok.containsKey(HeldKind.NONE));
        assertEquals(3f, ok.get(HeldKind.MODEL).local().m32(), 1e-6f, "position is the grip's translation");
        // Version 1 put the canonical sprite front on +Z: never read (old data is re-authored, not corrected).
        assertThrows(IllegalStateException.class, () -> HeldGrips.parseDefaults(json.readTree(
                "{\"format\":\"stonebreak.heldGrips\",\"version\":1,\"kinds\":{"
                        + "\"block\":{\"socket\":\"grip_r\"},\"tool\":{\"socket\":\"grip_r\"},"
                        + "\"item\":{\"socket\":\"grip_r\"},\"model\":{\"socket\":\"grip_r\"},"
                        + "\"two_handed\":{\"socket\":\"grip_r\"},\"bow\":{\"socket\":\"grip_l\"}}}")));
    }
}
