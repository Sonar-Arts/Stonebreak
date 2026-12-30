package com.stonebreak.ui.inventoryScreen.core;

import com.openmason.engine.input.InputCodes;
import com.openmason.engine.ui.data.UiValue;
import com.openmason.engine.ui.runtime.UiElement;
import com.openmason.engine.ui.runtime.UiDocumentView;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.ItemStack;
import com.stonebreak.ui.fidelity.Elements;
import com.stonebreak.ui.inventoryScreen.handlers.ContainerSlotInput;
import com.stonebreak.ui.inventoryScreen.handlers.InventoryDragDropHandler;
import com.stonebreak.ui.inventoryScreen.handlers.PointerFrame;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Drives one interaction script through a container screen two ways (#300): straight into the screen's
 * rules (pointer frames at the legacy geometry, the geometry the frozen captures were clicked at, and the
 * buttons' rules), and as pointer events on its document (whose Lua routes them to the
 * {@code stonebreak:inventory.slot-*} and button actions), and renders both states as one comparable
 * line. Not a test class.
 */
public final class ContainerParity {

    public static final int LEFT = InputCodes.MOUSE_BUTTON_LEFT;
    public static final int RIGHT = InputCodes.MOUSE_BUTTON_RIGHT;
    public static final int MIDDLE = InputCodes.MOUSE_BUTTON_MIDDLE;
    public static final int SHIFT = 1;

    private ContainerParity() {
    }

    /** One step: a press at {@code at} ({@code shift}-held), optionally swept over more targets before release. */
    public record Step(String at, int button, boolean shift, List<String> sweep) {
        public static Step click(String at) {
            return new Step(at, LEFT, false, List.of());
        }

        public static Step shiftClick(String at) {
            return new Step(at, LEFT, true, List.of());
        }

        public static Step press(String at, int button) {
            return new Step(at, button, false, List.of());
        }

        public static Step rightSweep(String at, String... over) {
            return new Step(at, RIGHT, false, List.of(over));
        }
    }

    /**
     * The rules: pointer frames at the centres of the legacy rects, as the screen's poll used to see them,
     * except a plain left press on Sort with an empty hand, which runs that button's rule
     * ({@link ContainerSlotInput#sort}), as the document's button does.
     */
    public static void rules(ContainerSlotInput input, Map<String, float[]> rects, Step s, int w, int h) {
        if (s.button() == LEFT && !s.shift() && s.sweep().isEmpty() && !input.getDragState().isDragging()) {
            if ("sort".equals(s.at())) {
                input.sort();
                return;
            }
        }
        float[] at = layoutPoint(rects, s.at());
        boolean right = s.button() == RIGHT;
        input.handlePointer(new PointerFrame(at[0], at[1], s.button() == LEFT, right, right, s.button() == MIDDLE,
            s.shift()), w, h);
        float[] end = at;
        for (String over : s.sweep()) {
            end = layoutPoint(rects, over);
            input.handlePointer(new PointerFrame(end[0], end[1], false, false, true, false, false), w, h);
        }
        input.handlePointer(PointerFrame.idle(end[0], end[1]), w, h);
    }

    private static float[] layoutPoint(Map<String, float[]> rects, String name) {
        return switch (name) {
            case "outside" -> new float[]{5, 5};
            case "panel" -> {
                float[] p = rects.get("panel");
                yield new float[]{p[0] + 1, p[1] + 1};
            }
            default -> {
                float[] r = rects.get(name);
                if (r == null) {
                    throw new IllegalArgumentException("no legacy rect " + name);
                }
                yield new float[]{r[0] + r[2] / 2f, r[1] + r[3] / 2f};
            }
        };
    }

    /** Document: a press, the sweep and a release through its router, then a settled frame. */
    public static void document(UiDocumentView view, Function<String, float[]> point, Step s, Runnable settle) {
        float[] at = point.apply(s.at());
        int mods = s.shift() ? SHIFT : 0;
        var router = view.input();
        router.pointerMove(at[0], at[1]);
        router.pointerDown(at[0], at[1], s.button(), mods);
        float[] end = at;
        for (String over : s.sweep()) {
            end = point.apply(over);
            router.pointerMove(end[0], end[1]);
        }
        router.pointerUp(end[0], end[1], s.button(), mods);
        settle.run();
    }

    /** Inventory, hotbar, the two trinket slots and the cursor stack, as one line. */
    public static String snapshot(Inventory inv, InventoryDragDropHandler.DragState drag) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE; i++) {
            b.append('m').append(i).append('=').append(stack(inv.getMainInventorySlot(i))).append(' ');
        }
        for (int i = 0; i < Inventory.HOTBAR_SIZE; i++) {
            b.append('h').append(i).append('=').append(stack(inv.getHotbarSlot(i))).append(' ');
        }
        b.append("| e8=").append(stack(inv.getEquipment(Inventory.EquipmentSlot.TRINKET_1)));
        b.append(" e9=").append(stack(inv.getEquipment(Inventory.EquipmentSlot.TRINKET_2)));
        b.append(" | carried=").append(drag.isDragging() ? stack(drag.draggedItemStack) : "-");
        return b.toString();
    }

    /** The same line read off a document's slot elements: {@code element} maps mainN/hotN/equipN. */
    public static String shown(Function<String, UiElement> element, UiElement carried) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE; i++) {
            b.append('m').append(i).append('=').append(shown(element.apply("main" + i))).append(' ');
        }
        for (int i = 0; i < Inventory.HOTBAR_SIZE; i++) {
            b.append('h').append(i).append('=').append(shown(element.apply("hot" + i))).append(' ');
        }
        b.append("| e8=").append(shown(element.apply("equip8")));
        b.append(" e9=").append(shown(element.apply("equip9")));
        b.append(" | carried=").append(Elements.collapsed(carried) ? "-" : record(carried.prop("stack")));
        return b.toString();
    }

    /** The record an item slot instance's inner {@code ItemSlot} draws. */
    private static String shown(UiElement instance) {
        return record(instance.children().getFirst().prop("stack"));
    }

    private static String record(UiValue v) {
        if (!(v instanceof UiValue.Obj o) || !(o.get("count") instanceof UiValue.Num c) || c.value() <= 0) {
            return "-";
        }
        return (int) ((UiValue.Num) o.get("item")).value() + "x" + (int) c.value();
    }

    public static String stack(ItemStack s) {
        return s == null || s.isEmpty() ? "-" : s.getBlockTypeId() + "x" + s.getCount();
    }

    /** Items held by the inventory, the trinket slots and the cursor. */
    public static int total(Inventory inv, InventoryDragDropHandler.DragState drag) {
        int n = 0;
        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE; i++) {
            n += count(inv.getMainInventorySlot(i));
        }
        for (int i = 0; i < Inventory.HOTBAR_SIZE; i++) {
            n += count(inv.getHotbarSlot(i));
        }
        for (Inventory.EquipmentSlot slot : Inventory.EquipmentSlot.values()) {
            n += count(inv.getEquipment(slot));
        }
        return n + (drag.isDragging() ? count(drag.draggedItemStack) : 0);
    }

    public static int count(ItemStack s) {
        return s == null || s.isEmpty() ? 0 : s.getCount();
    }
}
