package com.stonebreak.ui.runtime;

import com.openmason.engine.format.omui.UiHostProfile;
import com.openmason.engine.format.sbui.SbuiArchive;
import com.openmason.engine.ui.assets.AssetResolver;
import com.openmason.engine.ui.assets.AssetSource;
import com.openmason.engine.ui.assets.HostCompatibility;
import com.openmason.engine.ui.assets.MountedAssetSource;
import com.openmason.engine.ui.assets.ResourceOpener;

import com.stonebreak.assets.GameAssets;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Where Stonebreak finds its UI content: the screens and every shared resource they depend on. No Open
 * Mason workspace is involved at runtime: a document's resolution table says whether each dependency is
 * embedded, in the game's packaged content root, or in a named pack.
 *
 * <ul>
 *   <li><b>Packaged root</b>: {@value #RESOURCE_ROOT} on the game classpath, laid out
 *       {@code <namespace>/<path><ext>} ({@code stonebreak:ui/textures/panel} →
 *       {@code ui/content/UI/stonebreak/ui/textures/panel.sbt}). It is the {@code UI/} folder of the in-repo
 *       Open Mason project {@code ui/content} (Unity/Unreal model, 2026-12-03): the screens
 *       ({@code stonebreak/ui/screens/<id>.omui}) live there too. Serves shared rows without a pack.</li>
 *   <li><b>Packs</b>: declared by id, each a directory or ZIP with the same layout. Serves only
 *       rows naming that pack.</li>
 * </ul>
 */
public final class GameUiAssets {

    /** Classpath folder of the game's UI content (the {@code UI/} folder of the {@code ui/content} project). */
    public static final String RESOURCE_ROOT = "ui/content/UI/";

    private GameUiAssets() {
    }

    /** The packaged resource root, read through this module (JPMS resource encapsulation). */
    public static MountedAssetSource packaged() {
        return packaged(GameAssets::open);
    }

    /** The packaged root read through {@code resources} (absolute paths). */
    static MountedAssetSource packaged(com.openmason.engine.assets.AssetSource.Opener resources) {
        return MountedAssetSource.packaged(RESOURCE_ROOT, ResourceOpener.streams(path -> resources.open("/" + path)));
    }

    /**
     * Packaged root plus the declared packs, in deterministic (pack id) order.
     *
     * @param packs pack id → directory or {@code .zip}
     */
    public static List<AssetSource> sources(Map<String, Path> packs) throws IOException {
        List<AssetSource> out = new ArrayList<>();
        out.add(packaged());
        for (Map.Entry<String, Path> pack : new TreeMap<>(packs).entrySet()) {
            Path p = pack.getValue();
            ResourceOpener opener = Files.isDirectory(p) ? ResourceOpener.directory(p) : ResourceOpener.zip(p);
            out.add(MountedAssetSource.pack(pack.getKey(), opener));
        }
        return out;
    }

    public static AssetResolver resolver(SbuiArchive sbui, Map<String, Path> packs) throws IOException {
        return AssetResolver.forExport(sbui, sources(packs));
    }

    /**
     * Whether this game can run {@code sbui}: every required host contract/provider is offered
     * by {@code host} and every required dependency resolves. Callers refuse the screen and
     * show the diagnostics otherwise.
     */
    public static HostCompatibility check(SbuiArchive sbui, UiHostProfile host, Map<String, Path> packs)
            throws IOException {
        return HostCompatibility.check(sbui, host, sources(packs));
    }
}
