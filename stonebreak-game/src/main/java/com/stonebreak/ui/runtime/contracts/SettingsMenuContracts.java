package com.stonebreak.ui.runtime.contracts;

import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.ui.data.ActionSpec;
import com.openmason.engine.ui.data.DataCell;
import com.openmason.engine.ui.data.DataType;
import com.openmason.engine.ui.data.HostContract;
import com.openmason.engine.ui.data.UiHost;
import com.openmason.engine.ui.masonry.MButton;
import com.openmason.engine.ui.masonry.MCategoryButton;
import com.openmason.engine.ui.masonry.MDropdown;
import com.openmason.engine.ui.masonry.MSlider;
import com.openmason.engine.ui.masonry.MWidget;
import com.stonebreak.ui.settingsMenu.SettingsMenu;
import com.stonebreak.ui.settingsMenu.SettingsOverlay;
import com.stonebreak.ui.settingsMenu.config.CategoryState;
import com.stonebreak.ui.settingsMenu.managers.StateManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * The settings sheet's host contract ({@code stonebreak:screen.settings} 2), next to the value
 * contract {@code stonebreak:settings}: {@link SettingsMenu} stays the controller (widgets, values,
 * dropdowns, the UI-scale confirmation and its countdown, Apply's side effects), root
 * {@code settingsMenu} mirrors it and the actions call it. The sheet is an overlay
 * ({@link SettingsOverlay}): the document lays itself out and scrolls, so nothing here is a position.
 *
 * <p>Root {@code settingsMenu}:
 * <ul>
 *   <li>{@code open} - the sheet is open. The menus underneath (main menu, pause) bind it to make
 *       room; it goes false the moment the sheet starts to slide away;</li>
 *   <li>{@code context} - {@code world} over the pause menu, {@code menu} over the main menu;</li>
 *   <li>{@code category} - the selected category's id, and the six {@code categories}
 *       ({@code name}, {@code selected});</li>
 *   <li>{@code rows} of the selected category: {@code id} = the setting, {@code kind}
 *       {@code toggle} / {@code choice} / {@code slider}, its {@code group} (the subheader above
 *       it: set on the first row of a group, else ""), its {@code name} and {@code value} text, a
 *       toggle's {@code on}, a slider's {@code fraction}, a choice's {@code open} and {@code items}
 *       ({@code text}, {@code current}), and {@code focused} (the row the keyboard is on);</li>
 *   <li>{@code focus} - {@code apply} or {@code back} while the keyboard is on that button, else "";</li>
 *   <li>{@code confirm} - the UI-scale confirmation ({@code shown}, {@code pending}, {@code countdown}).</li>
 * </ul>
 *
 * <p>Actions {@code stonebreak:screen.settings.<name>}: {@code press {target, fraction}}
 * ({@link SettingsMenu#press}), {@code drag {fraction}}, {@code release}, {@code key {key, shift}}.
 * Version 2 made the sheet an overlay with its own layout: it dropped the device-px geometry
 * ({@code titleY}, {@code offset}, the scrollbar thumb) and the {@code scrollbar}, {@code scrollbar-drag}
 * and {@code wheel} actions, split each row's label into {@code name} and {@code value}, and added
 * {@code open}, {@code context}, {@code category}, {@code focus} and the rows' {@code on} / {@code focused}.
 */
public final class SettingsMenuContracts {

    public static final HostContract SCREEN = HostContract.of("stonebreak:screen.settings", 2);
    /** The most rows a category has, and the longest dropdown list (the resolutions and the custom one). */
    public static final int MAX_ROWS = 10;
    public static final int MAX_ITEMS = 8;

    static final DataType.Obj ITEM = DataType.object("id", DataType.string(), "text", DataType.string(),
        "current", DataType.bool());
    static final DataType.Obj ROW = DataType.object("id", DataType.string(), "index", DataType.integer(),
        "kind", DataType.string(), "group", DataType.string(), "name", DataType.string(),
        "value", DataType.string(), "on", DataType.bool(), "fraction", DataType.number(), "open", DataType.bool(),
        "focused", DataType.bool(), "items", DataType.list(ITEM, "id"));
    static final DataType.Obj CATEGORY = DataType.object("id", DataType.string(), "index", DataType.integer(),
        "name", DataType.string(), "selected", DataType.bool());
    static final DataType.Obj CONFIRM = DataType.object("shown", DataType.bool(), "pending", DataType.string(),
        "countdown", DataType.string());
    public static final DataType.Obj TYPE = DataType.object("open", DataType.bool(), "context", DataType.string(),
        "category", DataType.string(), "categories", DataType.list(CATEGORY, "id"),
        "rows", DataType.list(ROW, "id"), "focus", DataType.string(), "confirm", CONFIRM);

    /** Each action's parameters. */
    static final Map<String, DataType.Obj> ACTIONS = Map.of(
        "press", DataType.object("target", DataType.string(), "fraction", DataType.number()),
        "drag", DataType.object("fraction", DataType.number()),
        "release", DataType.object(),
        "key", DataType.object("key", DataType.integer(), "shift", DataType.bool()));

    /** The game behind the sheet. */
    public interface Services {
        /** The settings overlay, or null before the screens exist. */
        default SettingsOverlay settingsOverlay() {
            return null;
        }

        /** True when the sheet is (or would be) over a world's pause menu rather than the main menu. */
        default boolean settingsInWorld() {
            return false;
        }

        /** Runs action {@code name} ({@link #perform}); null on success or why it refused. */
        default String settingsAction(String name, UiValue.Obj args) {
            return "no settings sheet is showing";
        }
    }

    private final Services services;
    private final DataCell cell;
    private UiValue last;

    public SettingsMenuContracts(UiHost ui, Services services) {
        this.services = services;
        cell = ui.data().register("settingsMenu", new DataCell(TYPE, value(null, false, false)), SCREEN);
        ACTIONS.forEach((name, params) -> ui.actions().register(ActionSpec.of(SCREEN.id() + "." + name, SCREEN,
            params, DataType.ANY).withReentrancy(ActionSpec.Reentrancy.PARALLEL), (args, ctx) -> {
                try {
                    String problem = services.settingsAction(name, args);
                    publish(); // the document sees the result before the next frame
                    return problem == null ? CompletableFuture.completedFuture(UiValue.NULL)
                        : CompletableFuture.failedFuture(new IllegalStateException(problem));
                } catch (RuntimeException e) {
                    return CompletableFuture.failedFuture(e);
                }
            }));
    }

    /** Action {@code name} on {@code menu} by the menu's rules: null on success, else why not. */
    public static String perform(SettingsMenu menu, String name, UiValue.Obj args) {
        if (menu == null) {
            return "no settings sheet is showing";
        }
        switch (name) {
            case "press" -> {
                return menu.press(str(args, "target"), (float) num(args, "fraction")) ? null : "nothing to press there";
            }
            case "drag" -> menu.drag((float) num(args, "fraction"));
            case "release" -> menu.release();
            case "key" -> menu.key((int) num(args, "key"), args != null && args.get("shift") instanceof UiValue.Bool b
                && b.value());
            default -> throw new IllegalArgumentException("no settings action " + name);
        }
        return null;
    }

    /** UI thread, once per frame: the sheet's clock (the UI-scale countdown, its labels), then what changed. */
    public void poll() {
        SettingsMenu menu = showing();
        if (menu != null) {
            menu.tick();
        }
        publish();
    }

    /** The menu while its sheet is on screen (its slide-out included), else null. */
    private SettingsMenu showing() {
        SettingsOverlay overlay = services.settingsOverlay();
        return overlay != null && overlay.isShowing() ? overlay.menu() : null;
    }

    private void publish() {
        SettingsOverlay overlay = services.settingsOverlay();
        UiValue v = value(showing(), overlay != null && overlay.isOpen(), services.settingsInWorld());
        if (!v.equals(last)) {
            last = v;
            cell.set(v);
        }
    }

    static UiValue.Obj value(SettingsMenu menu, boolean open, boolean inWorld) {
        Map<String, UiValue> m = new LinkedHashMap<>();
        StateManager st = menu == null ? null : menu.getStateManager();
        m.put("open", UiValue.of(open));
        m.put("context", UiValue.of(inWorld ? "world" : "menu"));
        m.put("category", UiValue.of(st == null ? "" : st.getSelectedCategory().name()));
        List<UiValue> categories = new ArrayList<>();
        List<UiValue> rows = new ArrayList<>();
        String focus = "";
        if (st != null) {
            for (MCategoryButton<CategoryState> b : st.getCategoryButtons()) {
                categories.add(obj("id", UiValue.of(b.tag().name()), "index", UiValue.of(b.tag().getIndex()),
                    "name", UiValue.of(b.text()), "selected", UiValue.of(b.tag() == st.getSelectedCategory())));
            }
            CategoryState.SettingType[] settings = st.getSelectedCategory().getSettings();
            int focused = menu.keyboardFocus();
            for (int i = 0; i < settings.length; i++) {
                rows.add(row(settings[i], i, st.getSelectedCategory().groupHeading(settings[i]),
                    st.widget(settings[i]), i == focused));
            }
            focus = focused == settings.length ? "apply" : focused == settings.length + 1 ? "back" : "";
        }
        m.put("categories", new UiValue.Arr(categories));
        m.put("rows", new UiValue.Arr(rows));
        m.put("focus", UiValue.of(focus));
        boolean confirm = st != null && st.isUiScaleConfirmActive();
        m.put("confirm", obj("shown", UiValue.of(confirm),
            "pending", UiValue.of(confirm ? st.uiScalePendingText() : ""),
            "countdown", UiValue.of(confirm ? st.uiScaleCountdownText() : "")));
        return new UiValue.Obj(m);
    }

    private static UiValue row(CategoryState.SettingType type, int index, String group, MWidget w,
                               boolean focused) {
        // every widget's text is "<name>: <value>" (a dropdown's header shows its selected item)
        String label = w instanceof MSlider s ? s.displayLabel() : w instanceof MButton b ? b.text() : "";
        int colon = label.indexOf(": ");
        String name = colon < 0 ? label : label.substring(0, colon);
        String value = colon < 0 ? "" : label.substring(colon + 2);
        String kind = w instanceof MSlider ? "slider" : w instanceof MDropdown ? "choice" : "toggle";
        List<UiValue> items = new ArrayList<>();
        boolean open = false;
        if (w instanceof MDropdown d) {
            open = d.isOpen();
            String[] texts = d.items();
            for (int k = 0; k < texts.length; k++) {
                items.add(obj("id", UiValue.of("item" + k), "text", UiValue.of(texts[k]),
                    "current", UiValue.of(k == d.selectedIndex())));
            }
            String selected = d.selectedItem();
            if (selected != null && !selected.isEmpty()) {
                value = selected;
            }
        }
        return obj("id", UiValue.of(type.name()), "index", UiValue.of(index), "kind", UiValue.of(kind),
            "group", UiValue.of(group), "name", UiValue.of(name), "value", UiValue.of(value),
            "on", UiValue.of(kind.equals("toggle") && value.equals("ON")),
            "fraction", UiValue.of(w instanceof MSlider s ? s.normalized() : 0f),
            "open", UiValue.of(open), "focused", UiValue.of(focused), "items", new UiValue.Arr(items));
    }

    private static UiValue.Obj obj(Object... kv) {
        Map<String, UiValue> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], (UiValue) kv[i + 1]);
        }
        return new UiValue.Obj(m);
    }

    private static String str(UiValue.Obj args, String k) {
        return args != null && args.get(k) instanceof UiValue.Str s ? s.value() : "";
    }

    private static double num(UiValue.Obj args, String k) {
        return args != null && args.get(k) instanceof UiValue.Num n ? n.value() : 0;
    }
}
