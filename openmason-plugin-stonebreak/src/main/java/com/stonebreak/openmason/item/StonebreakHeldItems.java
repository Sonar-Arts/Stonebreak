package com.stonebreak.openmason.item;

import com.openmason.api.viewport.HeldItemProvider;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.held.HeldGrip;
import com.stonebreak.items.held.HeldGrips;
import com.stonebreak.rendering.models.entities.HeldItemFrames;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Stonebreak's held items for the Open Mason Animation / Animation Graph previews (#462): every sprite item on
 * the socket its game grip names ({@link HeldGrips}: the defaults per kind + the SBO {@code held} overrides), placed
 * exactly like the game's held-item pass - {@code socket frame . grip . HeldItemFrames.SPRITE} - and drawn as its
 * mesh ({@link ItemRenderer}). Ids are {@link ItemType} names.
 */
public final class StonebreakHeldItems implements HeldItemProvider, AutoCloseable {

    public static final String ID = "stonebreak.held";

    private ItemRenderer renderer;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String label() {
        return "Stonebreak items";
    }

    @Override
    public List<Item> items() {
        List<Item> out = new ArrayList<>();
        for (ItemType type : ItemType.values()) {
            if (type.entry().isPresent() && HeldGrips.of(type) != null) {
                out.add(new Item(type.name(), type.getName()));
            }
        }
        out.sort(Comparator.comparing(Item::label, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    private static ItemType type(String itemId) {
        try {
            return ItemType.valueOf(itemId);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public Mount mount(String itemId) {
        ItemType type = type(itemId);
        if (type == null || type.entry().isEmpty()) return null;
        HeldGrip grip = HeldGrips.of(type);
        if (grip == null) return null;
        // Socket frame -> the item's canonical held frame (its grip) -> the item's mesh space.
        return new Mount(grip.socket(), new Matrix4f(grip.local()).mul(HeldItemFrames.SPRITE));
    }

    @Override
    public void render(String itemId, Matrix4fc model, Matrix4fc view, Matrix4fc projection) {
        ItemType type = type(itemId);
        if (type == null) return;
        if (renderer == null) renderer = new ItemRenderer();
        renderer.render(type, model, view, projection);
    }

    @Override
    public void close() {
        if (renderer != null) renderer.close();
        renderer = null;
    }
}
