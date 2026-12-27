package com.stonebreak.openmason.assets;

import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.format.sbo.SBOFormat;
import com.openmason.main.systems.mortar.core.MortarFrameResult;
import com.openmason.main.systems.mortar.core.MortarRegion;
import com.openmason.main.systems.mortar.core.PartState;
import com.openmason.main.systems.mortar.paint.MortarPainter;
import com.openmason.main.systems.mortar.parts.MortarBadge;
import com.openmason.main.systems.mortar.theme.Argb;
import com.openmason.main.systems.skija.SkijaFontStore.Weight;
import com.openmason.main.systems.mortar.theme.MortarType;
import imgui.ImGui;
import imgui.flag.ImGuiKey;
import imgui.type.ImInt;
import io.github.humbleui.skija.Image;
import io.github.humbleui.types.Rect;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Recipes tab body for the SBO editor.
 *
 * <p>Edits the {@link SboGameplay.RecipeData} of an SBO: a list of recipes whose output is the SBO's
 * own item. A recipe is the ingredients one craft uses up (an objectId or a {@code #dictionary}, each
 * with a count), how many items it makes, and whether it can ever fail when crafted by hand.
 *
 * <p>The tab is a MortarUI surface (with a plain-ImGui fallback when no Skija
 * context exists): recipes appear as selectable pills, the ingredients are a row of
 * icon tiles with a count stepper each, flowing into an output tile, and a
 * "recent ingredients" strip adds one with a click. Ingredient copy/paste rides
 * {@link RecipeClipboard} (Ctrl+C/V, context menu) and whole
 * recipes copy/paste across SBO editors via the same clipboard.
 *
 * <p>Pure UI — never touches disk. The owning editor reads the result via
 * {@link #toRecipeData()} on save and provides initial state via
 * {@link #setFromRecipeData}.
 */
public class SBORecipeSection implements AutoCloseable {

    /** One ingredient of the working copy. */
    private static final class Entry {
        String item;
        int count;

        Entry(String item, int count) {
            this.item = item;
            this.count = Math.max(1, count);
        }
    }

    /** Mutable working copy of one recipe. No item is listed twice. */
    private static final class EditableRecipe {
        final List<Entry> ingredients = new ArrayList<>();
        int outputCount = 1;
        boolean alwaysSucceeds;

        EditableRecipe() {
        }

        EditableRecipe(SboGameplay.AssemblyRecipe r) {
            set(r.ingredients(), r.outputCount(), r.alwaysSucceeds());
        }

        EditableRecipe(EditableRecipe other) {
            set(other.toIngredients(), other.outputCount, other.alwaysSucceeds);
        }

        private void set(List<SboGameplay.RecipeIngredient> from, int outputCount, boolean alwaysSucceeds) {
            ingredients.clear();
            for (SboGameplay.RecipeIngredient i : from) ingredients.add(new Entry(i.item(), i.count()));
            this.outputCount = Math.max(1, outputCount);
            this.alwaysSucceeds = alwaysSucceeds;
        }

        /** Adds {@code count} of {@code item}, on top of what the recipe already asks for. */
        void add(String item, int count) {
            for (Entry e : ingredients) {
                if (e.item.equals(item)) {
                    e.count += count;
                    return;
                }
            }
            ingredients.add(new Entry(item, count));
        }

        /** Makes ingredient {@code idx} another item; merges with a row that already asks for it. */
        void replace(int idx, String item) {
            Entry e = ingredients.get(idx);
            if (e.item.equals(item)) return;
            for (Entry other : ingredients) {
                if (other != e && other.item.equals(item)) {
                    other.count += e.count;
                    ingredients.remove(idx);
                    return;
                }
            }
            e.item = item;
        }

        List<SboGameplay.RecipeIngredient> toIngredients() {
            List<SboGameplay.RecipeIngredient> out = new ArrayList<>(ingredients.size());
            for (Entry e : ingredients) out.add(new SboGameplay.RecipeIngredient(e.item, e.count));
            return out;
        }

        SboGameplay.AssemblyRecipe toAssembly() {
            return new SboGameplay.AssemblyRecipe(toIngredients(), outputCount, alwaysSucceeds);
        }

        RecipeClipboard.RecipeClip toClip() {
            return new RecipeClipboard.RecipeClip(toIngredients(), outputCount, alwaysSucceeds);
        }

        void applyClip(RecipeClipboard.RecipeClip clip) {
            set(clip.ingredients(), clip.outputCount(), clip.alwaysSucceeds());
        }
    }

    // Ingredient tile geometry (Mortar surface).
    private static final float CELL = 56f;
    private static final float CELL_GAP = 8f;
    private static final float CELL_RADIUS = 8f;
    private static final float GRID_PAD = 4f;
    private static final float COUNT_H = 20f;
    private static final float ROW_H = CELL + 4f + COUNT_H;
    /** Tiles in one row; more ingredients wrap. */
    private static final int PER_ROW = 5;
    private static final float ARROW_ZONE = 44f;
    private static final float PILL_W = 92f;
    private static final float PILL_H = 26f;
    private static final float PILL_GAP = 6f;
    private static final float CHIP_W = 118f;
    private static final float CHIP_H = 26f;
    private static final float CHIP_GAP = 6f;

    private static final String CELL_CTX_POPUP = "##recipe_cell_ctx";
    private static final String PILL_CTX_POPUP = "##recipe_pill_ctx";

    private final List<EditableRecipe> recipes = new ArrayList<>();
    private final ImInt selected = new ImInt(0);
    private final SBOObjectPickerPopup picker = new SBOObjectPickerPopup();
    private final Runnable onDirty;
    /** objectId of the SBO being edited — the recipe's implicit output. May be null. */
    private final Supplier<String> selfObjectId;

    private final MortarRegion pillRegion = new MortarRegion();
    private final MortarRegion toolbarRegion = new MortarRegion();
    private final MortarRegion gridRegion = new MortarRegion();
    private final MortarRegion paletteRegion = new MortarRegion();

    /** Ingredient the open context menu targets. */
    private int contextCellIdx = -1;
    /** Fallback UI: a row asked for the context menu this frame. */
    private boolean openCellMenu;
    /** Recipe index the open pill context menu targets. */
    private int pillContextIdx = -1;
    /**
     * @param onDirty callback fired whenever the user mutates recipe state.
     *                Owning editor uses this to flip its dirty flag.
     */
    public SBORecipeSection(Runnable onDirty) {
        this(onDirty, null);
    }

    /**
     * @param onDirty      dirty callback, as above.
     * @param selfObjectId live supplier of the edited SBO's objectId, used to
     *                     draw the output tile's icon. Null-safe.
     */
    public SBORecipeSection(Runnable onDirty, Supplier<String> selfObjectId) {
        this.onDirty = onDirty != null ? onDirty : () -> {};
        this.selfObjectId = selfObjectId != null ? selfObjectId : () -> "";
    }

    public void setFromRecipeData(SboGameplay.RecipeData data) {
        recipes.clear();
        if (data != null) {
            for (SboGameplay.AssemblyRecipe r : data.assembly()) {
                recipes.add(new EditableRecipe(r));
            }
        }
        selected.set(0);
    }

    /**
     * Returns null when there are no recipes (so the manifest field stays absent). A recipe still
     * without ingredients is left out: it would make the item from nothing.
     */
    public SboGameplay.RecipeData toRecipeData() {
        List<SboGameplay.AssemblyRecipe> assembly = new ArrayList<>(recipes.size());
        for (EditableRecipe r : recipes) {
            if (!r.ingredients.isEmpty()) assembly.add(r.toAssembly());
        }
        return assembly.isEmpty() ? null : new SboGameplay.RecipeData(assembly);
    }

    public void render() {
        boolean mortar = gridRegion.isAvailable();

        renderRecipeBar(mortar);

        if (recipes.isEmpty()) {
            ImGui.dummy(0, 4);
            ImGui.textDisabled("No recipes yet - add one to define how this object is crafted.");
            picker.render();
            return;
        }
        if (selected.get() >= recipes.size()) selected.set(recipes.size() - 1);

        EditableRecipe r = recipes.get(selected.get());

        ImGui.dummy(0, 4);
        if (mortar) {
            renderToolbarMortar(r);
        } else {
            renderToolbarFallback(r);
        }
        ImGui.dummy(0, 6);

        if (mortar) {
            renderIngredientsMortar(r);
        } else {
            renderIngredientsFallback(r);
        }
        if (r.ingredients.isEmpty()) {
            ImGui.textDisabled("A recipe without ingredients is not saved.");
        }

        ImGui.dummy(0, 8);
        renderPalette(r, mortar);

        renderCellContextMenu(r);
        renderPillContextMenu();

        // Picker is a singleton popup — must render every frame regardless of
        // whether a cell triggered open() this frame.
        picker.render();
    }

    // ---- recipe pill bar ---------------------------------------------------

    private void renderRecipeBar(boolean mortar) {
        if (!mortar) {
            // Plain ImGui fallback: combo + add/delete buttons.
            if (ImGui.button("+ Add Recipe")) addRecipe();
            if (recipes.isEmpty()) return;
            ImGui.sameLine();
            String[] labels = new String[recipes.size()];
            for (int i = 0; i < recipes.size(); i++) labels[i] = "Recipe " + (i + 1);
            ImGui.pushItemWidth(160);
            ImGui.combo("##recipe_picker", selected, labels);
            ImGui.popItemWidth();
            ImGui.sameLine();
            if (ImGui.button("Delete Recipe")) deleteRecipe(selected.get());
            return;
        }

        float availW = Math.max(1f, MortarRegion.availWidth());
        int perRow = Math.max(1, (int) ((availW + PILL_GAP) / (PILL_W + PILL_GAP)));
        // The trailing "+" pill occupies slot index recipes.size().
        int totalSlots = recipes.size() + 1;
        int rows = (totalSlots + perRow - 1) / perRow;
        float height = rows * (PILL_H + PILL_GAP) - PILL_GAP + 2f;

        pillRegion.begin(availW, height);
        for (int i = 0; i < recipes.size(); i++) {
            float x = (i % perRow) * (PILL_W + PILL_GAP);
            float y = (float) (i / perRow) * (PILL_H + PILL_GAP);
            final String label = "Recipe " + (i + 1);
            pillRegion.add("pill." + i, x, y, PILL_W, PILL_H, i == selected.get(),
                    (g, px, py, pw, ph, state) -> paintPill(g, px, py, pw, ph, state, label));
        }
        int n = recipes.size();
        float addX = (n % perRow) * (PILL_W + PILL_GAP);
        float addY = (float) (n / perRow) * (PILL_H + PILL_GAP);
        pillRegion.add("pill.add", addX, addY, PILL_H + 6f, PILL_H,
                (g, px, py, pw, ph, state) -> paintAddPill(g, px, py, pw, ph, state));

        MortarFrameResult input = pillRegion.render();
        String clicked = input.clicked();
        if (clicked != null) {
            if (clicked.equals("pill.add")) {
                addRecipe();
            } else if (clicked.startsWith("pill.")) {
                selected.set(Integer.parseInt(clicked.substring(5)));
            }
        }
        String rightClicked = input.rightClicked();
        if (rightClicked != null && rightClicked.startsWith("pill.") && !rightClicked.equals("pill.add")) {
            pillContextIdx = Integer.parseInt(rightClicked.substring(5));
            ImGui.openPopup(PILL_CTX_POPUP);
        }
        pillRegion.update(ImGui.getIO().getDeltaTime());
    }

    private static void paintPill(MortarPainter g, float x, float y, float w, float h,
                                  PartState state, String label) {
        float sel = state.selected();
        float hover = state.hover();
        float press = state.press();

        int fill = Argb.lerp(g.theme().surface, g.theme().surfaceHover, hover);
        fill = Argb.lerp(fill, g.theme().accent, sel);
        fill = Argb.shade(fill, -0.06f * press);
        g.fillRoundRect(x, y, w, h, h / 2f, fill);
        if (sel < 0.5f) {
            g.strokeRoundRect(x, y, w, h, h / 2f, 1f, g.theme().border);
        }
        int textColor = Argb.lerp(g.theme().textDim, g.theme().onAccent, sel);
        textColor = Argb.lerp(textColor, g.theme().text, Math.max(0f, hover - sel));
        g.text(label, x + w / 2f, y + h / 2f, MortarPainter.Align.CENTER,
                Weight.MEDIUM, MortarType.LABEL, textColor);
    }

    private static void paintAddPill(MortarPainter g, float x, float y, float w, float h,
                                     PartState state) {
        float hover = state.hover();
        int fill = Argb.lerp(Argb.withAlpha(g.theme().surface, 0.6f), g.theme().surfaceHover, hover);
        g.fillRoundRect(x, y, w, h, h / 2f, fill);
        g.strokeRoundRect(x, y, w, h, h / 2f, 1f,
                Argb.lerp(g.theme().border, g.theme().borderStrong, hover));
        g.text("+", x + w / 2f, y + h / 2f, MortarPainter.Align.CENTER,
                Weight.MEDIUM, 14f, Argb.lerp(g.theme().textDim, g.theme().text, hover));
    }

    // ---- toolbar -----------------------------------------------------------

    // Toolbar geometry (Mortar strip).
    private static final float TB_H = 26f;
    private static final float TB_GAP = 10f;
    private static final float SEG_W = 22f;
    private static final float VAL_W = 30f;
    private static final float TB_LABEL_PAD = 10f;
    private static final float SAFE_W = 100f;

    /**
     * The recipe toolbar as one Mortar strip: a segmented [label − value +]
     * stepper pill for the output count, the "Never fails" switch, a hairline divide, then
     * secondary action pills (Copy / Paste / Duplicate / Delete). Wraps onto a
     * second row when the panel is narrow.
     */
    private void renderToolbarMortar(EditableRecipe r) {
        float availW = Math.max(1f, MortarRegion.availWidth());

        float oGroup = stepperGroupWidth("Output");
        float steppersW = oGroup + TB_GAP + SAFE_W;

        float copyW = 56f, pasteW = 58f, dupW = 92f, delW = 62f;
        float actionsW = copyW + pasteW + dupW + delW + 6f * 3;

        boolean twoRows = steppersW + TB_GAP + 12f + actionsW > availW;
        float height = twoRows ? TB_H * 2 + 6f : TB_H;

        toolbarRegion.begin(availW, height);

        float x = 0f;
        x = addStepperGroup("o", x, 0f, "Output", r.outputCount, 1, Integer.MAX_VALUE);
        x += TB_GAP;
        toolbarRegion.add("safe", x, 0f, SAFE_W, TB_H, r.alwaysSucceeds,
                (g, px, py, pw, ph, state) -> paintPill(g, px, py, pw, ph, state, "Never fails"));
        x += SAFE_W;

        float ax;
        float ay;
        if (twoRows) {
            ax = 0f;
            ay = TB_H + 6f;
        } else {
            // Hairline divide between the steppers and the actions.
            float sepX = x + TB_GAP;
            toolbarRegion.add("deco.sep", sepX, 4f, 1f, TB_H - 8f,
                    (g, px, py, pw, ph, state) -> g.fillRect(px, py, 1f, ph, g.theme().separator));
            ax = sepX + 12f;
            ay = 0f;
        }

        boolean canPaste = RecipeClipboard.hasRecipe();
        addActionPill("act.copy", ax, ay, copyW, "Copy", true);
        addActionPill("act.paste", ax + copyW + 6f, ay, pasteW, "Paste", canPaste);
        addActionPill("act.dup", ax + copyW + pasteW + 12f, ay, dupW, "Duplicate", true);
        addActionPill("act.del", ax + copyW + pasteW + dupW + 18f, ay, delW, "Delete", true);

        MortarFrameResult input = toolbarRegion.render();
        handleToolbarInput(r, input, canPaste);
        toolbarRegion.update(ImGui.getIO().getDeltaTime());
    }

    private static float stepperGroupWidth(String label) {
        // JetBrains Mono at 11px is ~6.8px/char; padding on both sides.
        return TB_LABEL_PAD + label.length() * 6.8f + 6f + SEG_W + VAL_W + SEG_W;
    }

    /**
     * One [label − value +] pill: a rounded surface group whose −/+ segments
     * are their own hit-tested parts. Returns the x just past the group.
     */
    private float addStepperGroup(String prefix, float x, float y, String label,
                                  int value, int min, int max) {
        float groupW = stepperGroupWidth(label);
        float labelZone = TB_LABEL_PAD + label.length() * 6.8f + 6f;
        float decX = x + labelZone;
        float valX = decX + SEG_W;
        float incX = valX + VAL_W;

        toolbarRegion.add(prefix + ".bg", x, y, groupW, TB_H, (g, px, py, pw, ph, state) -> {
            g.fillRoundRect(px, py, pw, ph, ph / 2f, Argb.withAlpha(g.theme().surface, 0.75f));
            g.strokeRoundRect(px, py, pw, ph, ph / 2f, 1f, g.theme().border);
            g.text(label, px + TB_LABEL_PAD, py + ph / 2f, MortarPainter.Align.LEFT,
                    Weight.REGULAR, MortarType.CAPTION, g.theme().textDim);
        });
        boolean canDec = value > min;
        boolean canInc = value < max;
        toolbarRegion.add(prefix + ".dec", decX, y, SEG_W, TB_H, (g, px, py, pw, ph, state) ->
                paintStepperSegment(g, px, py, pw, ph, state, "−", canDec));
        toolbarRegion.add(prefix + ".val", valX, y, VAL_W, TB_H, (g, px, py, pw, ph, state) ->
                g.text(String.valueOf(value), px + pw / 2f, py + ph / 2f,
                        MortarPainter.Align.CENTER, Weight.MEDIUM, MortarType.CONTROL, g.theme().text));
        toolbarRegion.add(prefix + ".inc", incX, y, SEG_W, TB_H, (g, px, py, pw, ph, state) ->
                paintStepperSegment(g, px, py, pw, ph, state, "+", canInc));
        return x + groupW;
    }

    private static void paintStepperSegment(MortarPainter g, float x, float y, float w, float h,
                                            PartState state, String glyph, boolean enabled) {
        float hover = enabled ? state.hover() : 0f;
        float press = enabled ? state.press() : 0f;
        if (hover > 0.02f) {
            g.fillRoundRect(x + 2f, y + 3f, w - 4f, h - 6f, (h - 6f) / 2f,
                    Argb.withAlpha(g.theme().surfaceHover, hover));
        }
        int color = enabled
                ? Argb.lerp(g.theme().textDim, g.theme().text, Math.max(hover, press))
                : g.theme().textFaint;
        g.text(glyph, x + w / 2f, y + h / 2f, MortarPainter.Align.CENTER,
                Weight.MEDIUM, 13f, color);
    }

    /** A secondary action pill in the MortarButton idiom; dims when disabled. */
    private void addActionPill(String id, float x, float y, float w, String label, boolean enabled) {
        toolbarRegion.add(id, x, y, w, TB_H, (g, px, py, pw, ph, state) -> {
            float hover = enabled ? state.hover() : 0f;
            float press = enabled ? state.press() : 0f;
            float inset = press;
            float bx = px + inset;
            float by = py + inset;
            float bw = pw - inset * 2f;
            float bh = ph - inset * 2f;

            int fill = Argb.lerp(g.theme().surface, g.theme().surfaceHover, hover);
            fill = Argb.shade(fill, -0.05f * press);
            if (!enabled) fill = Argb.withAlpha(g.theme().surface, 0.45f);
            g.fillRoundRect(bx, by, bw, bh, bh / 2f, fill);
            g.strokeRoundRect(bx, by, bw, bh, bh / 2f, 1f,
                    enabled ? Argb.lerp(g.theme().border, g.theme().borderStrong, hover * 0.6f)
                            : Argb.withAlpha(g.theme().border, 0.5f));
            g.text(label, bx + bw / 2f, by + bh / 2f, MortarPainter.Align.CENTER,
                    Weight.MEDIUM, MortarType.LABEL, enabled
                            ? Argb.lerp(g.theme().textDim, g.theme().text, hover)
                            : g.theme().textFaint);
        });
    }

    private void handleToolbarInput(EditableRecipe r, MortarFrameResult input, boolean canPaste) {
        String hovered = input.hovered();
        if (hovered != null) {
            switch (hovered) {
                case "act.copy" -> ImGui.setTooltip("Copy this whole recipe.\nPaste it into any SBO's recipe editor.");
                case "act.paste" -> ImGui.setTooltip(canPaste
                        ? "Replace this recipe with the copied one"
                        : "Nothing copied yet");
                case "act.dup" -> ImGui.setTooltip("Add a copy of this recipe");
                case "act.del" -> ImGui.setTooltip("Delete this recipe");
                case "safe" -> ImGui.setTooltip("On: crafting this by hand always works.\n"
                        + "Off: away from a workbench it can fail and use up the ingredients.");
                case "o.dec", "o.inc" -> ImGui.setTooltip("Output count - Shift+Click steps by 10");
                default -> { }
            }
        }

        String clicked = input.clicked();
        if (clicked == null) return;
        boolean shift = ImGui.getIO().getKeyShift();
        int step = shift ? 10 : 1;
        switch (clicked) {
            case "safe" -> { r.alwaysSucceeds = !r.alwaysSucceeds; onDirty.run(); }
            case "o.dec" -> {
                int next = Math.max(1, r.outputCount - step);
                if (next != r.outputCount) { r.outputCount = next; onDirty.run(); }
            }
            case "o.inc" -> { r.outputCount += step; onDirty.run(); }
            case "act.copy" -> RecipeClipboard.copyRecipe(r.toClip());
            case "act.paste" -> {
                if (canPaste) {
                    r.applyClip(RecipeClipboard.recipe());
                    onDirty.run();
                }
            }
            case "act.dup" -> {
                recipes.add(selected.get() + 1, new EditableRecipe(r));
                selected.set(selected.get() + 1);
                onDirty.run();
            }
            case "act.del" -> deleteRecipe(selected.get());
            default -> { }
        }
    }

    /** Plain-ImGui toolbar for when no Skija context exists. */
    private void renderToolbarFallback(EditableRecipe r) {
        ImGui.text("Output");
        ImGui.sameLine();
        ImInt count = new ImInt(r.outputCount);
        ImGui.pushItemWidth(84);
        if (ImGui.inputInt("##output_count", count)) {
            r.outputCount = Math.max(1, count.get());
            onDirty.run();
        }
        ImGui.popItemWidth();

        ImGui.sameLine();
        if (ImGui.checkbox("Never fails", r.alwaysSucceeds)) {
            r.alwaysSucceeds = !r.alwaysSucceeds;
            onDirty.run();
        }

        ImGui.sameLine();
        ImGui.textDisabled("  |  ");
        ImGui.sameLine();
        if (ImGui.smallButton("Copy")) {
            RecipeClipboard.copyRecipe(r.toClip());
        }
        if (ImGui.isItemHovered()) {
            ImGui.setTooltip("Copy this whole recipe. Paste it into any SBO's recipe editor.");
        }
        ImGui.sameLine();
        boolean canPaste = RecipeClipboard.hasRecipe();
        if (!canPaste) ImGui.beginDisabled();
        if (ImGui.smallButton("Paste")) {
            r.applyClip(RecipeClipboard.recipe());
            onDirty.run();
        }
        if (!canPaste) ImGui.endDisabled();
        ImGui.sameLine();
        if (ImGui.smallButton("Duplicate")) {
            recipes.add(selected.get() + 1, new EditableRecipe(r));
            selected.set(selected.get() + 1);
            onDirty.run();
        }
        ImGui.sameLine();
        if (ImGui.smallButton("Delete")) {
            deleteRecipe(selected.get());
        }
    }

    // ---- ingredients (Mortar) -------------------------------------------------

    private static final String INGREDIENTS_HINT =
            "(click a tile to change it - Shift+Click - or + steps by 10 - right-click for more)";

    private void renderIngredientsMortar(EditableRecipe r) {
        ImGui.text("Ingredients");
        ImGui.sameLine();
        ImGui.textDisabled(INGREDIENTS_HINT);

        int tiles = r.ingredients.size() + 1; // the trailing "+" tile
        int rows = (tiles + PER_ROW - 1) / PER_ROW;
        int columns = Math.min(PER_ROW, tiles);
        float gridW = columns * (CELL + CELL_GAP) - CELL_GAP;
        float gridH = rows * (ROW_H + CELL_GAP) - CELL_GAP;
        float outputX = GRID_PAD + gridW + ARROW_ZONE + 8f;
        float regionW = outputX + CELL + GRID_PAD;
        float regionH = gridH + GRID_PAD * 2;

        gridRegion.begin(regionW, regionH);

        for (int i = 0; i < tiles; i++) {
            float x = GRID_PAD + (i % PER_ROW) * (CELL + CELL_GAP);
            float y = GRID_PAD + (float) (i / PER_ROW) * (ROW_H + CELL_GAP);
            if (i == r.ingredients.size()) {
                gridRegion.add("cell.add", x, y, CELL, CELL,
                        (g, px, py, pw, ph, state) -> paintCell(g, px, py, pw, ph, state, ""));
                break;
            }
            Entry e = r.ingredients.get(i);
            String item = e.item;
            String count = String.valueOf(e.count);
            boolean canDec = e.count > 1;
            float cy = y + CELL + 4f;
            gridRegion.add("cell." + i, x, y, CELL, CELL,
                    (g, px, py, pw, ph, state) -> paintCell(g, px, py, pw, ph, state, item));
            gridRegion.add("dec." + i, x, cy, 18f, COUNT_H, (g, px, py, pw, ph, state) ->
                    paintStepperSegment(g, px, py, pw, ph, state, "−", canDec));
            gridRegion.add("count." + i, x + 18f, cy, CELL - 36f, COUNT_H, (g, px, py, pw, ph, state) ->
                    g.text(count, px + pw / 2f, py + ph / 2f, MortarPainter.Align.CENTER,
                            Weight.MEDIUM, MortarType.CONTROL, g.theme().text));
            gridRegion.add("inc." + i, x + CELL - 18f, cy, 18f, COUNT_H, (g, px, py, pw, ph, state) ->
                    paintStepperSegment(g, px, py, pw, ph, state, "+", true));
        }

        // Arrow + output tile (decorative — not hit-tested targets we act on).
        float arrowCx = GRID_PAD + gridW + ARROW_ZONE / 2f + 4f;
        float centerY = GRID_PAD + CELL / 2f;
        String self = selfObjectId.get();
        int outCount = r.outputCount;
        gridRegion.add("deco.arrow", arrowCx - ARROW_ZONE / 2f, centerY - 14f, ARROW_ZONE, 28f,
                (g, px, py, pw, ph, state) ->
                        g.text("→", px + pw / 2f, py + ph / 2f, MortarPainter.Align.CENTER,
                                Weight.MEDIUM, 20f, g.theme().textDim));
        gridRegion.add("deco.out", outputX, centerY - CELL / 2f, CELL, CELL,
                (g, px, py, pw, ph, state) -> paintOutputTile(g, px, py, pw, ph, self, outCount));

        handleIngredientInput(r, gridRegion.render());
        gridRegion.update(ImGui.getIO().getDeltaTime());
    }

    private void paintCell(MortarPainter g, float x, float y, float w, float h, PartState state, String item) {
        float hover = state.hover();
        float press = state.press();
        boolean filled = !item.isEmpty();

        float inset = press; // 1px settle when held down
        float bx = x + inset;
        float by = y + inset;
        float bw = w - inset * 2f;
        float bh = h - inset * 2f;

        int fill = Argb.lerp(Argb.shade(g.theme().surface, -0.03f), g.theme().surfaceHover, hover);
        g.fillRoundRect(bx, by, bw, bh, CELL_RADIUS, fill);
        int border = filled
                ? Argb.lerp(g.theme().border, g.theme().borderStrong, hover)
                : Argb.lerp(Argb.withAlpha(g.theme().border, 0.8f), g.theme().borderStrong, hover * 0.7f);
        g.strokeRoundRect(bx, by, bw, bh, CELL_RADIUS, 1f, border);

        if (filled) {
            drawIngredient(g, item, bx, by, bw, bh);
        } else {
            g.text("+", bx + bw / 2f, by + bh / 2f, MortarPainter.Align.CENTER,
                    Weight.REGULAR, 16f,
                    Argb.lerp(g.theme().textFaint, g.theme().textDim, hover));
        }
    }

    /** Icon (or short-label text when no icon exists) centered in a cell. */
    private static void drawIngredient(MortarPainter g, String objectId, float x, float y, float w, float h) {
        Image icon = SBOIngredientIcons.skijaIcon(objectId);
        if (icon != null) {
            g.canvas().drawImageRect(icon, Rect.makeXYWH(x + 8f, y + 8f, w - 16f, h - 16f));
        } else {
            g.textEllipsized(shortLabel(objectId), x + 5f, y + h / 2f, w - 10f,
                    Weight.REGULAR, MortarType.CAPTION, g.theme().text);
        }
        if (SBODictionaryIndex.isRef(objectId)) {
            // Dictionary slot: the icon cycles through the members; badge it so it reads as "any".
            g.textEllipsized("#", x + 4f, y + 9f, 12f, Weight.BOLD, MortarType.CAPTION, g.theme().accent);
        }
    }

    private static void paintOutputTile(MortarPainter g, float x, float y, float w, float h,
                                        String selfId, int outputCount) {
        g.fillRoundRect(x, y, w, h, CELL_RADIUS, Argb.shade(g.theme().surface, 0.04f));
        g.strokeRoundRect(x, y, w, h, CELL_RADIUS, 1.4f, Argb.withAlpha(g.theme().accent, 0.55f));
        if (selfId != null && !selfId.isEmpty()) {
            drawIngredient(g, selfId, x, y, w, h);
        }
        if (outputCount > 1) {
            String badge = "x" + outputCount;
            float badgeW = MortarBadge.measureWidth(g, badge);
            MortarBadge.paint(g, x + w - badgeW - 3f, y + h - 12f, badge);
        }
    }

    private void handleIngredientInput(EditableRecipe r, MortarFrameResult input) {
        boolean overAdd = "cell.add".equals(input.hovered());
        int hovered = index(input.hovered(), "cell.");
        int right = index(input.rightClicked(), "cell.");
        if (hovered >= 0) showIngredientTooltip(r.ingredients.get(hovered));
        if (right >= 0) {
            contextCellIdx = right;
            ImGui.openPopup(CELL_CTX_POPUP);
        }

        String clicked = input.clicked();
        int step = ImGui.getIO().getKeyShift() ? 10 : 1;
        int dec = index(clicked, "dec.");
        int inc = index(clicked, "inc.");
        int cell = index(clicked, "cell.");
        if (dec >= 0) {
            changeCount(r, dec, -step);
        } else if (inc >= 0) {
            changeCount(r, inc, step);
        } else if (cell >= 0) {
            openPickerFor(r, cell);
        } else if ("cell.add".equals(clicked)) {
            openPickerFor(r, r.ingredients.size());
        }
        // Last: the keys can remove or merge a row, which moves the indices above.
        if (hovered >= 0 || overAdd) handleCellKeyboard(r, overAdd ? r.ingredients.size() : hovered);
    }

    private static void showIngredientTooltip(Entry e) {
        ImGui.setTooltip(SBODictionaryIndex.shared().describe(e.item)
                + "\nCtrl+C copy - Ctrl+V paste - Del remove");
    }

    /** Keys for the hovered tile; {@code idx == ingredients.size()} is the "+" tile. */
    private void handleCellKeyboard(EditableRecipe r, int idx) {
        boolean filled = idx < r.ingredients.size();
        boolean ctrl = ImGui.getIO().getKeyCtrl();
        if (ctrl && filled && ImGui.isKeyPressed(ImGuiKey.C)) {
            RecipeClipboard.copyIngredient(r.ingredients.get(idx).item);
        }
        if (ctrl && ImGui.isKeyPressed(ImGuiKey.V) && RecipeClipboard.hasIngredient()) {
            putIngredient(r, idx, RecipeClipboard.ingredient());
        } else if (filled && (ImGui.isKeyPressed(ImGuiKey.Delete) || ImGui.isKeyPressed(ImGuiKey.Backspace))) {
            removeIngredient(r, idx);
        }
    }

    private void openPickerFor(EditableRecipe r, int idx) {
        picker.open(picked -> putIngredient(r, idx, picked));
    }

    /** Puts {@code objectId} on tile {@code idx}, or adds one of it when that is the "+" tile. */
    private void putIngredient(EditableRecipe r, int idx, String objectId) {
        if (objectId == null || objectId.isBlank()) return;
        if (idx < r.ingredients.size()) {
            r.replace(idx, objectId);
        } else {
            r.add(objectId, 1);
        }
        IngredientMru.shared().touch(objectId);
        onDirty.run();
    }

    private void changeCount(EditableRecipe r, int idx, int by) {
        Entry e = r.ingredients.get(idx);
        int next = Math.max(1, e.count + by);
        if (next == e.count) return;
        e.count = next;
        onDirty.run();
    }

    private void removeIngredient(EditableRecipe r, int idx) {
        r.ingredients.remove(idx);
        onDirty.run();
    }

    /** "cell.4" with prefix "cell." -> 4; -1 for any other (or null) part id. */
    private static int index(String partId, String prefix) {
        if (partId == null || !partId.startsWith(prefix)) return -1;
        try {
            return Integer.parseInt(partId.substring(prefix.length()));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ---- ingredients (ImGui fallback) ------------------------------------------

    private void renderIngredientsFallback(EditableRecipe r) {
        ImGui.text("Ingredients");
        ImGui.dummy(0, 4);
        int remove = -1;
        for (int i = 0; i < r.ingredients.size(); i++) {
            Entry e = r.ingredients.get(i);
            ImGui.pushID("ingredient_" + i);
            int icon = SBOIngredientIcons.glIcon(e.item);
            boolean clicked = icon > 0
                    ? ImGui.imageButton("##icon", icon, 24, 24)
                    : ImGui.button(shortLabel(e.item));
            if (ImGui.isItemHovered()) showIngredientTooltip(e);
            if (ImGui.isItemClicked(1)) {
                contextCellIdx = i;
                openCellMenu = true;
            }
            if (clicked) openPickerFor(r, i);
            ImGui.sameLine();
            ImInt count = new ImInt(e.count);
            ImGui.pushItemWidth(84);
            if (ImGui.inputInt("##count", count)) changeCount(r, i, count.get() - e.count);
            ImGui.popItemWidth();
            ImGui.sameLine();
            ImGui.text(shortLabel(e.item));
            ImGui.sameLine();
            if (ImGui.smallButton("Remove")) remove = i;
            ImGui.popID();
        }
        if (remove >= 0) removeIngredient(r, remove);
        if (ImGui.button("+ Add Ingredient")) openPickerFor(r, r.ingredients.size());
        if (openCellMenu) {
            openCellMenu = false;
            ImGui.openPopup(CELL_CTX_POPUP); // outside pushID, where the menu looks for it
        }
    }

    // ---- recent-ingredients palette ------------------------------------------

    private void renderPalette(EditableRecipe r, boolean mortar) {
        List<String> recents = IngredientMru.shared().list();
        ImGui.text("Recent ingredients");
        ImGui.sameLine();
        ImGui.textDisabled("(click one to add it)");
        if (recents.isEmpty()) {
            ImGui.textDisabled("Pick ingredients to build your palette.");
            return;
        }

        if (!mortar) {
            renderPaletteFallback(r, recents);
            return;
        }

        float availW = Math.max(1f, MortarRegion.availWidth());
        int fit = Math.max(1, (int) ((availW + CHIP_GAP) / (CHIP_W + CHIP_GAP)));
        int count = Math.min(recents.size(), fit);

        paletteRegion.begin(availW, CHIP_H + 2f);
        for (int i = 0; i < count; i++) {
            String id = recents.get(i);
            float x = i * (CHIP_W + CHIP_GAP);
            paletteRegion.add("chip." + i, x, 0f, CHIP_W, CHIP_H,
                    (g, px, py, pw, ph, state) -> paintChip(g, px, py, pw, ph, state, id));
        }
        MortarFrameResult input = paletteRegion.render();
        String hovered = input.hovered();
        if (hovered != null && hovered.startsWith("chip.")) {
            int i = Integer.parseInt(hovered.substring(5));
            if (i < count) ImGui.setTooltip(recents.get(i));
        }
        String clicked = input.clicked();
        if (clicked != null && clicked.startsWith("chip.")) {
            int i = Integer.parseInt(clicked.substring(5));
            if (i < count) putIngredient(r, r.ingredients.size(), recents.get(i));
        }
        paletteRegion.update(ImGui.getIO().getDeltaTime());
    }

    private static void paintChip(MortarPainter g, float x, float y, float w, float h,
                                  PartState state, String objectId) {
        float hover = state.hover();
        float sel = state.selected();

        int fill = Argb.lerp(g.theme().surface, g.theme().surfaceHover, hover);
        fill = Argb.lerp(fill, Argb.withAlpha(g.theme().accent, 0.25f), sel);
        g.fillRoundRect(x, y, w, h, h / 2f, fill);
        int border = Argb.lerp(g.theme().border, g.theme().borderStrong, Math.max(hover * 0.6f, sel));
        g.strokeRoundRect(x, y, w, h, h / 2f, sel > 0.5f ? 1.5f : 1f, border);

        float iconSize = h - 8f;
        Image icon = SBOIngredientIcons.skijaIcon(objectId);
        if (icon != null) {
            g.canvas().drawImageRect(icon, Rect.makeXYWH(x + 6f, y + 4f, iconSize, iconSize));
        }
        float textX = x + 6f + iconSize + 5f;
        g.textEllipsized(shortLabel(objectId), textX, y + h / 2f, x + w - textX - 8f,
                Weight.REGULAR, MortarType.CAPTION, Argb.lerp(g.theme().textDim, g.theme().text, Math.max(hover, sel)));
    }

    private void renderPaletteFallback(EditableRecipe r, List<String> recents) {
        ImGui.pushStyleVar(imgui.flag.ImGuiStyleVar.ItemSpacing, 4, 4);
        float avail = ImGui.getContentRegionAvailX();
        float used = 0;
        String added = null; // applied after the loop: adding reorders the list being drawn
        for (int i = 0; i < recents.size(); i++) {
            String id = recents.get(i);
            if (used + 34 > avail && used > 0) break;
            if (i > 0) ImGui.sameLine();
            used += 34;
            ImGui.pushID("pal_" + i);
            int icon = SBOIngredientIcons.glIcon(id);
            boolean clicked = icon > 0
                    ? ImGui.imageButton("##pimg", icon, 24, 24)
                    : ImGui.button(shortLabel(id).substring(0, 1).toUpperCase(), 30, 30);
            if (ImGui.isItemHovered()) ImGui.setTooltip(id);
            if (clicked) added = id;
            ImGui.popID();
        }
        ImGui.popStyleVar();
        if (added != null) putIngredient(r, r.ingredients.size(), added);
    }

    // ---- context menus --------------------------------------------------------

    private void renderCellContextMenu(EditableRecipe r) {
        if (!ImGui.beginPopup(CELL_CTX_POPUP)) return;
        int idx = contextCellIdx;
        if (idx < 0 || idx >= r.ingredients.size()) {
            ImGui.endPopup();
            return;
        }
        if (ImGui.menuItem("Pick ingredient...")) {
            openPickerFor(r, idx);
        }
        if (ImGui.menuItem("Copy", "Ctrl+C")) {
            RecipeClipboard.copyIngredient(r.ingredients.get(idx).item);
        }
        String pasteLabel = RecipeClipboard.hasIngredient()
                ? "Paste " + shortLabel(RecipeClipboard.ingredient())
                : "Paste";
        boolean paste = ImGui.menuItem(pasteLabel, "Ctrl+V", false, RecipeClipboard.hasIngredient());
        ImGui.separator();
        boolean remove = ImGui.menuItem("Remove", "Del");
        ImGui.endPopup();
        if (paste) {
            putIngredient(r, idx, RecipeClipboard.ingredient());
        } else if (remove) {
            removeIngredient(r, idx);
        }
    }

    private void renderPillContextMenu() {
        if (!ImGui.beginPopup(PILL_CTX_POPUP)) return;
        int idx = pillContextIdx;
        if (idx < 0 || idx >= recipes.size()) {
            ImGui.endPopup();
            return;
        }
        if (ImGui.menuItem("Duplicate")) {
            recipes.add(idx + 1, new EditableRecipe(recipes.get(idx)));
            selected.set(idx + 1);
            onDirty.run();
        }
        if (ImGui.menuItem("Copy recipe")) {
            RecipeClipboard.copyRecipe(recipes.get(idx).toClip());
        }
        ImGui.separator();
        if (ImGui.menuItem("Delete")) {
            deleteRecipe(idx);
        }
        ImGui.endPopup();
    }

    // ---- mutations --------------------------------------------------------------

    private void addRecipe() {
        recipes.add(new EditableRecipe());
        selected.set(recipes.size() - 1);
        onDirty.run();
    }

    private void deleteRecipe(int idx) {
        if (idx < 0 || idx >= recipes.size()) return;
        recipes.remove(idx);
        selected.set(Math.max(0, Math.min(selected.get(), recipes.size() - 1)));
        onDirty.run();
    }

    /** Render a slot's objectId compactly (drop namespace; a dictionary keeps its {@code #}). */
    private static String shortLabel(String objectId) {
        if (objectId == null) return "";
        int colon = objectId.indexOf(':');
        String local = colon >= 0 ? objectId.substring(colon + 1) : objectId;
        return SBODictionaryIndex.isRef(objectId) && !local.startsWith("#") ? "#" + local : local;
    }

    /** Test/util hook — allows clearing all recipes (e.g. on editor close). */
    public void clear(Consumer<Void> ack) {
        recipes.clear();
        selected.set(0);
        if (ack != null) ack.accept(null);
    }

    /** Release the Mortar Skija regions. Must run before the SkijaContext closes. */
    @Override
    public void close() {
        pillRegion.close();
        toolbarRegion.close();
        gridRegion.close();
        paletteRegion.close();
    }
}
