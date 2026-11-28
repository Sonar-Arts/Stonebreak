package com.stonebreak.openmason.item;

import com.openmason.api.viewport.HeldItemProvider;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.held.HeldGrip;
import com.stonebreak.items.held.HeldGrips;
import com.stonebreak.rendering.models.entities.HeldItemFrames;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Open Mason previews hold Stonebreak's items exactly where the game does (#462): an item's mount is the socket of
 * its game grip and the offset {@code grip . HeldItemFrames.SPRITE} - the game's held-item pass draws a sprite at
 * {@code socket frame . grip . SPRITE} too.
 */
class StonebreakHeldItemsTest {

    private final StonebreakHeldItems provider = new StonebreakHeldItems();

    private static final String TORCH_ID = "stonebreak:torch";

    /** The torch item (TorchBlock is not exported to the plugin). */
    private static ItemType torch() {
        ItemType torch = ItemType.getByObjectId(TORCH_ID);
        assertNotNull(torch, TORCH_ID);
        return torch;
    }

    @Test
    void theHeldSpritesAreListedByTheirItemNames() {
        List<HeldItemProvider.Item> items = provider.items();
        assertTrue(items.size() > 5, "items: " + items);
        for (ItemType type : List.of(ItemType.WOODEN_PICKAXE, ItemType.BOW, ItemType.STAFF, torch())) {
            assertTrue(items.stream().anyMatch(i -> i.id().equals(type.name())), type.name() + " is holdable");
        }
    }

    @Test
    void anItemHangsOnItsGameGripTimesTheCanonicalSpriteFrame() {
        Map<ItemType, String> sockets = Map.of(ItemType.WOODEN_PICKAXE, "grip_r", ItemType.BOW, "grip_l",
                ItemType.STAFF, "grip_r", torch(), "grip_r");
        for (var e : sockets.entrySet()) {
            HeldItemProvider.Mount mount = provider.mount(e.getKey().name());
            assertNotNull(mount, e.getKey().name());
            assertEquals(e.getValue(), mount.socket(), e.getKey().name());
            HeldGrip grip = HeldGrips.of(e.getKey());
            Matrix4f expected = new Matrix4f(grip.local()).mul(HeldItemFrames.SPRITE);
            assertTrue(new Matrix4f(mount.offset()).equals(expected, 1e-6f), e.getKey().name());
        }
    }

    @Test
    void anUnknownItemHasNoMount() {
        assertNull(provider.mount("NO_SUCH_ITEM"));
        assertEquals(StonebreakHeldItems.ID, provider.id());
    }
}
