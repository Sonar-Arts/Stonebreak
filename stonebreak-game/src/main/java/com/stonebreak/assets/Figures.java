package com.stonebreak.assets;

import com.openmason.engine.anim.AnimClipDocument;
import com.openmason.engine.animgraph.AnimGraph;
import com.openmason.engine.assets.AssetException;
import com.openmason.engine.assets.AssetLoad;
import com.openmason.engine.assets.AssetRegistry;
import com.openmason.engine.cenda.NativeApi;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.entity.model.EntityModelLoader;
import com.openmason.engine.format.container.AssetFile;
import com.openmason.engine.format.sound.SoundDef;
import com.openmason.engine.rig.RigClip;
import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.FiguresAbi.sbg_figure;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;

import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The models of creatures, players and vehicles, and of what they wear, as libstonebreak has them loaded ({@code stonebreak/figures.h}, #481). What draws
 * them and plays their sounds is Java and wants the engine's {@link EntityAsset}: {@link #view} makes one of the file that is open already, and
 * {@link #of} goes back.
 */
public final class Figures {

    /** The figure of each asset, which goes with it. */
    private static final Map<EntityAsset, MemorySegment> FIGURES = Collections.synchronizedMap(new WeakHashMap<>());
    /** By the figure's address. */
    private static final Map<Long, WeakReference<EntityAsset>> VIEWS = new HashMap<>();

    /**
     * The models figures were given, by address, until the last figure of one goes. The engine's {@link EntityGeometry} cannot show a model that
     * somebody else has read, so the figures borrow it from the one that is made here.
     */
    private static final Map<Long, EntityGeometry> LENT = new ConcurrentHashMap<>();
    private static final MemorySegment READ = FiguresAbi.sbg_model_read_fn.pointer((user, omo, size, called, error) -> read(omo, size, error), Arena.global());
    private static final MemorySegment RELEASE = FiguresAbi.sbg_model_release_fn.pointer((user, model) -> LENT.remove(model.address()), Arena.global());

    static {
        AssetCaches.onReload(AssetCaches.From.MODELS, () -> FiguresAbi.sbg_figures_forget(content()));
    }

    private Figures() {
    }

    /** {@code sbg_content*}, for what asks about figures; blocks and items may still be loading. */
    public static MemorySegment content() {
        return GameContent.get().content();
    }

    /** Whether a model's file was reloaded since {@link AssetCaches} last dropped what was made of them. */
    static boolean changed() {
        return FiguresAbi.sbg_figures_changed(content()) != 0;
    }

    /** The value of a {@link GameAssets} model: it loads again with its file. */
    static EntityAsset require(AssetLoad load, String path) throws AssetException {
        AssetRegistry.Required required = load.require(FiguresAbi.sbg_figure_type(content()), path);
        return view(given(FiguresAbi.sbg_figure_value(content(), required.asset(), required.staged() ? 1 : 0)));
    }

    /** The paths of every creature's and vehicle's file. */
    static List<String> catalog(AssetLoad load) throws AssetException {
        AssetRegistry.Required required = load.require(FiguresAbi.sbg_figure_catalog_type(content()), FiguresAbi.SBG_FIGURES);
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> FiguresAbi.sbg_figure_catalog_value(content(), required.asset(), required.staged() ? 1 : 0, out, cap)).lines().toList();
        }
    }

    /** One that is no asset of the game's. @param name decides by its extension, and stands in messages */
    public static EntityAsset read(String name, byte[] bytes) throws IOException {
        try (Arena once = Arena.ofConfined()) {
            MemorySegment made = FiguresAbi.sbg_figure_read(content(), once.allocateFrom(ValueLayout.JAVA_BYTE, bytes), bytes.length, once.allocateFrom(name));
            if (made.equals(MemorySegment.NULL)) throw new IOException(GameLibrary.error());
            return view(made);
        }
    }

    /** An animation graph's file as the engine's Java reads it, by its resource path: what runs is libstonebreak's own. */
    public static AnimGraph graph(String path) {
        String resource = path.startsWith("/") ? path : "/" + path;
        try (InputStream in = GameAssets.open(resource)) {
            if (in == null) throw new IllegalStateException("animation graph not found: " + resource);
            return AnimGraph.read(in.readAllBytes());
        } catch (IOException e) {
            throw new IllegalStateException("animation graph " + resource + " does not read", e);
        }
    }

    private static MemorySegment given(MemorySegment figure) {
        if (figure.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        return figure;
    }

    /** The {@code sbg_figure*} {@code asset} shows; it stays for as long as the segment is held. */
    public static MemorySegment of(EntityAsset asset) {
        MemorySegment figure = FIGURES.get(asset);
        if (figure == null) throw new IllegalArgumentException(asset.objectId() + " was not loaded by the game");
        return figure;
    }

    /** What shows {@code figure}, always the same object. The caller's hold on the figure goes over to it. */
    public static EntityAsset view(MemorySegment figure) {
        long address = figure.address();
        MemorySegment mine = figure.reinterpret(sbg_figure.BYTES, Arena.ofAuto(), f -> FiguresAbi.sbg_figure_drop(MemorySegment.ofAddress(address)));
        EntityAsset known = known(address);
        if (known != null) return known;
        EntityAsset made = show(mine);
        synchronized (VIEWS) {
            known = known(address);
            if (known != null) return known;
            FIGURES.put(made, mine);
            VIEWS.values().removeIf(v -> v.refersTo(null));
            VIEWS.put(address, new WeakReference<>(made));
            return made;
        }
    }

    private static EntityAsset known(long address) {
        synchronized (VIEWS) {
            WeakReference<EntityAsset> view = VIEWS.get(address);
            return view == null ? null : view.get();
        }
    }

    private static EntityAsset show(MemorySegment figure) {
        MemorySegment opened = sbg_figure.get_file(figure);
        String id = NativeApi.text(sbg_figure.get_id(figure));
        Map<String, EntityGeometry> looks = new LinkedHashMap<>();
        looks.put(EntityAsset.DEFAULT_VARIANT, model(figure, null));
        if (opened.equals(MemorySegment.NULL)) return new EntityAsset(id, looks, Map.of());
        FiguresAbi.sbg_figure_keep(figure);
        long address = figure.address();
        AssetFile file = AssetFile.of(opened, () -> FiguresAbi.sbg_figure_drop(MemorySegment.ofAddress(address)));
        for (String look : file.variants().keySet()) looks.put(look, model(figure, look));
        Map<String, RigClip> clips = new LinkedHashMap<>();
        for (AssetFile.State state : file.states()) {
            if (state.clip() == null) continue;
            try (Scratch s = Scratch.open()) {
                clips.put(state.name(), RigClip.of(AnimClipDocument.adopt(given(FiguresAbi.sbg_figure_new_clip(figure, s.of(state.name()))))));
            }
        }
        Map<String, byte[]> samples = new LinkedHashMap<>();
        if (file.sounds() != null) {
            for (SoundDef sound : file.sounds().sounds()) {
                if (sound.isEmbedded()) samples.put(sound.filename(), file.sample(sound.filename()));
            }
        }
        return new EntityAsset(id, looks, clips, file.sounds(), samples, file.fx(), file.character() == null ? null : file.character().bytes());
    }

    private static EntityGeometry model(MemorySegment figure, String look) {
        try (Scratch s = Scratch.open()) {
            return LENT.get(given(FiguresAbi.sbg_figure_model(figure, s.of(look))).address());
        }
    }

    /** From now on the models of {@code content}'s figures are read here, where the renderer finds them. */
    static void lend(MemorySegment content) {
        GameLibrary.check(FiguresAbi.sbg_figure_models(content, READ, RELEASE, MemorySegment.NULL));
    }

    /** How many models the figures have from here. For tests. */
    static int lent() {
        FIGURES.size(); // a weak map lets go of what is gone when it is used
        return LENT.size();
    }

    private static MemorySegment read(MemorySegment omo, long size, MemorySegment error) {
        try {
            EntityGeometry model = EntityModelLoader.geometry(omo.reinterpret(size).toArray(ValueLayout.JAVA_BYTE));
            LENT.put(model.nativeHandle().address(), model);
            return model.nativeHandle();
        } catch (Throwable t) {
            byte[] why = String.valueOf(t.getMessage()).getBytes(StandardCharsets.UTF_8);
            try (Arena once = Arena.ofConfined()) {
                GameAbi.sbg_bytes_put(error, once.allocateFrom(ValueLayout.JAVA_BYTE, why), why.length);
            }
            return MemorySegment.NULL;
        }
    }
}
