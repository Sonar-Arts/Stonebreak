package com.stonebreak.ui.runtime;

import com.openmason.engine.assets.AssetSource;
import com.openmason.engine.ui.runtime.UiContent;
import com.stonebreak.assets.GameAssets;
import com.stonebreak.format.sbt.SBTFormat;

import java.util.List;

/**
 * Where Stonebreak finds its UI content: the screens and every shared resource they depend on. No Open
 * Mason workspace is involved at runtime: it is the packaged root {@value #RESOURCE_ROOT} on the game classpath, laid
 * out {@code <namespace>/<path><ext>} ({@code stonebreak:ui/textures/panel} →
 * {@code ui/content/UI/stonebreak/ui/textures/panel.sbt}): the {@code UI/} folder of the in-repo Open Mason project
 * {@code ui/content} (Unity/Unreal model, 2026-12-03). The screens ({@code stonebreak/ui/screens/<id>.omui}) live
 * there too.
 */
public final class GameUiAssets {

    /** Classpath folder of the game's UI content (the {@code UI/} folder of the {@code ui/content} project). */
    public static final String RESOURCE_ROOT = "ui/content/UI/";

    /** Read through this module (JPMS resource encapsulation). */
    public static final UiContent CONTENT = new UiContent(RESOURCE_ROOT,
        List.of(new UiContent.TextureContainer(SBTFormat.FILE_EXTENSION, SBTFormat.EMBEDDED_OMT_FILENAME,
            SBTFormat.MANIFEST_FILENAME)), reader(GameAssets::open));

    private GameUiAssets() {
    }

    /** {@code resources} by absolute path, as {@link UiContent} asks: without the slash. */
    static UiContent.Opener reader(AssetSource.Opener resources) {
        return path -> resources.open("/" + path);
    }
}
