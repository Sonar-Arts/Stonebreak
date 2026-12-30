package com.stonebreak.ui.runtime.contracts;

import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.settings.Setting;
import com.openmason.engine.ui.data.DataType;
import com.openmason.engine.ui.data.SettingData;
import com.stonebreak.config.Settings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every player setting the {@code stonebreak:settings} contract (version 2) exposes: its name in
 * {@link Settings}, what messages call it, and whether the legacy settings menu applies it immediately
 * (before Apply). Type, value, range and choices come from the setting itself ({@link SettingData}); a value the
 * setting would adjust is refused up front, so a document shows the problem instead of a silently clamped value.
 *
 * <p>Semantics, matching the legacy menu: {@link Live} fields take effect as soon as they are
 * changed ({@code stonebreak:settings.set-live}, nothing saved); everything is written, pushed to
 * the game systems and saved by {@code stonebreak:settings.apply}; a UI-scale change applied
 * there is held for confirmation ({@code keep-ui-scale} / {@code revert-ui-scale}) and not saved
 * until kept.
 */
public final class SettingsContract {

    /** What changing a field does before Apply. */
    public enum Live {
        /** Stored; takes effect on Apply (world distances, crosshair, master volume, resolution, UI). */
        ON_APPLY,
        /** Read by the game every frame: storing it is enough. */
        READ_LIVE,
        /** Stored and pushed to its system at once ({@link Effects}). */
        PUSHED
    }

    /**
     * One setting.
     *
     * @param label what messages call it
     * @param min   the least a document may ask for where the setting itself has no limit
     */
    public record Field(String name, String label, Live live, double min) {

        Setting<?> of(Settings settings) {
            return settings.store().setting(name);
        }

        DataType type() {
            return SettingData.type(of(DECLARED));
        }
    }

    /** The side effects of {@link Live#PUSHED} fields (the game: {@code SettingsEffects}). */
    public interface Effects {
        void pushed(String field, Settings settings);
    }

    /** Never changed: what the settings are, for schemas and checks. */
    private static final Settings DECLARED = Settings.defaults();
    private static final Map<String, Field> FIELDS = new LinkedHashMap<>();

    static {
        // display
        add("windowWidth", "window width", Live.ON_APPLY, 320);
        add("windowHeight", "window height", Live.ON_APPLY, 240);
        add("vsyncEnabled", "VSync", Live.PUSHED);
        add("maxFps", "max FPS", Live.READ_LIVE);
        // audio
        add("masterVolume", "master volume", Live.ON_APPLY);
        add("musicVolume", "music volume", Live.PUSHED);
        add("musicEnabled", "music", Live.PUSHED);
        // (#459: the player's look is no longer a setting: it is the look record the server keeps, edited in the
        //  character screens; selectedHat / selectedHair were bound by no shipped document.)
        // crosshair
        add("crosshairStyle", "crosshair style", Live.ON_APPLY);
        add("crosshairSize", "crosshair size", Live.ON_APPLY);
        add("crosshairThickness", "crosshair thickness", Live.ON_APPLY);
        add("crosshairGap", "crosshair gap", Live.ON_APPLY);
        add("crosshairOpacity", "crosshair opacity", Live.ON_APPLY);
        add("crosshairColorR", "crosshair red", Live.ON_APPLY);
        add("crosshairColorG", "crosshair green", Live.ON_APPLY);
        add("crosshairColorB", "crosshair blue", Live.ON_APPLY);
        add("crosshairOutline", "crosshair outline", Live.ON_APPLY);
        // graphics (the renderers read these every frame)
        add("leafTransparency", "leaf transparency", Live.PUSHED);
        add("cosmeticShapes", "cosmetic shapes", Live.PUSHED);
        add("waterShaderEnabled", "water shader", Live.READ_LIVE);
        add("cloudQuality", "cloud quality", Live.READ_LIVE);
        add("godRaysEnabled", "god rays", Live.READ_LIVE);
        add("bloomEnabled", "bloom", Live.READ_LIVE);
        add("ambientOcclusionEnabled", "ambient occlusion", Live.READ_LIVE);
        add("antiAliasing", "anti-aliasing", Live.READ_LIVE);
        add("toneMapping", "tone mapping", Live.READ_LIVE);
        add("shadowsEnabled", "shadows", Live.READ_LIVE);
        add("playerNameTagsEnabled", "player name tags", Live.READ_LIVE);
        add("pauseSingleplayerWorld", "pause world", Live.READ_LIVE);
        add("hideArmWithHud", "hide arm with HUD", Live.READ_LIVE);
        add("liveMenuBackground", "live menu background", Live.READ_LIVE);
        add("shadowQuality", "shadow quality", Live.READ_LIVE);
        add("shadowDistance", "shadow distance", Live.READ_LIVE);
        add("maxLightSources", "max light sources", Live.READ_LIVE);
        add("particlesEnabled", "particles", Live.READ_LIVE);
        add("particleDensity", "particle density", Live.READ_LIVE);
        add("smoothLightingEnabled", "smooth lighting", Live.PUSHED);
        // world
        add("renderDistance", "render distance", Live.ON_APPLY);
        add("verticalRenderDistance", "vertical render distance", Live.ON_APPLY);
        add("lodDistance", "LOD distance", Live.ON_APPLY);
        add("lodEnabled", "LOD", Live.PUSHED);
        add("lodQuality", "LOD quality", Live.PUSHED);
        // UI
        add("uiScale", "UI scale", Live.ON_APPLY);
        add("uiTextScale", "text scale", Live.ON_APPLY);
        add("reducedMotion", "reduced motion", Live.ON_APPLY);
    }

    /** The {@code settings} root: every field, all required. */
    public static final DataType.Obj TYPE;
    /** The commit argument: any subset of the fields (a whole draft or only the staged ones). */
    public static final DataType.Obj PARTIAL;

    static {
        Map<String, DataType> all = new LinkedHashMap<>();
        Map<String, DataType> partial = new LinkedHashMap<>();
        FIELDS.forEach((k, f) -> {
            all.put(k, f.type());
            partial.put(k, f.type().orNull());
        });
        TYPE = DataType.object(all);
        PARTIAL = DataType.object(partial);
    }

    private SettingsContract() {
    }

    public static Map<String, Field> fields() {
        return Collections.unmodifiableMap(FIELDS);
    }

    /** Names of the fields that take effect before Apply. */
    public static Set<String> liveFields() {
        Set<String> out = new LinkedHashSet<>();
        FIELDS.forEach((k, f) -> {
            if (f.live() != Live.ON_APPLY) {
                out.add(k);
            }
        });
        return out;
    }

    /** The current settings as the {@code settings} root value. */
    public static UiValue.Obj read(Settings s) {
        Map<String, UiValue> m = new LinkedHashMap<>();
        FIELDS.forEach((k, f) -> m.put(k, SettingData.read(f.of(s))));
        return new UiValue.Obj(m);
    }

    /** Why {@code value} is not acceptable for {@code field}, or null. Unknown fields are a problem. */
    public static String problem(String field, UiValue value) {
        Field f = FIELDS.get(field);
        if (f == null) {
            return "unknown setting '" + field + "'";
        }
        if (value == null || value instanceof UiValue.Null) {
            return null; // absent from a partial commit
        }
        String typeProblem = f.type().problem(value);
        if (typeProblem != null) {
            return field + ": " + typeProblem;
        }
        if (value instanceof UiValue.Num n && n.value() < f.min()) {
            return f.label() + " must be at least " + (long) f.min();
        }
        String broken = SettingData.problem(f.of(DECLARED), value);
        return broken == null ? null : f.label() + " " + broken;
    }

    /** First problem among the present fields of {@code partial}, or null. */
    public static String problem(UiValue.Obj partial) {
        for (Map.Entry<String, UiValue> e : partial.fields().entrySet()) {
            String p = problem(e.getKey(), e.getValue());
            if (p != null) {
                return p;
            }
        }
        return null;
    }

    /**
     * Writes the present, non-null fields of {@code partial} into {@code s} (already validated).
     *
     * @return the names of the fields that changed
     */
    public static List<String> write(Settings s, UiValue.Obj partial) {
        List<String> changed = new ArrayList<>();
        FIELDS.forEach((name, f) -> {
            UiValue v = partial.get(name);
            if (v != null && !(v instanceof UiValue.Null) && SettingData.write(f.of(s), v)) {
                changed.add(name);
            }
        });
        return changed;
    }

    /**
     * Applies one live field now, as the legacy menu does when its widget changes.
     *
     * @return null, or why the field cannot be set live
     */
    public static String setLive(Settings s, String field, UiValue value, Effects effects) {
        Field f = FIELDS.get(field);
        if (f == null) {
            return "unknown setting '" + field + "'";
        }
        if (f.live() == Live.ON_APPLY) {
            return "setting '" + field + "' takes effect on apply";
        }
        String p = problem(field, value);
        if (p != null) {
            return p;
        }
        SettingData.write(f.of(s), value);
        if (f.live() == Live.PUSHED) {
            effects.pushed(field, s);
        }
        return null;
    }

    /** A float as its shortest decimal, so it round-trips through a document unchanged. */
    public static UiValue exact(float f) {
        return SettingData.number(f);
    }

    private static void add(String name, String label, Live live) {
        add(name, label, live, Double.NEGATIVE_INFINITY);
    }

    private static void add(String name, String label, Live live, double min) {
        FIELDS.put(name, new Field(name, label, live, min));
    }
}
