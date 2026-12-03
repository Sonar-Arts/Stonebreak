package com.stonebreak.ui.runtime.screens;

/**
 * Where the game's screen documents live: every screen is its source document
 * {@code screens/<id>.omui} (id {@code stonebreak:ui/screens/<id>}) in the UI content root
 * ({@link com.stonebreak.ui.runtime.GameUiAssets#RESOURCE_ROOT}), imported when it is opened. Screens ship
 * as source since 2026-12-03 (Unity/Unreal model): the in-repo Open Mason project edits these very files.
 * The legacy renderers were retired in #302, so there is nothing else to fall back to.
 */
public final class ShippedDocuments {

    /** Logical id prefix of every screen: {@code stonebreak:ui/screens/<id>}. */
    public static final String ID_PREFIX = "stonebreak:ui/screens/";

    private ShippedDocuments() {
    }

    /** Classpath resource of a screen's source ({@code ui/content/UI/stonebreak/ui/screens/<id>.omui}). */
    public static String resourcePath(String id) {
        return com.stonebreak.ui.runtime.GameUiAssets.RESOURCE_ROOT + "stonebreak/ui/screens/" + id + ".omui";
    }

    /** The document id screen {@code id} must declare. */
    public static String documentId(String id) {
        return ID_PREFIX + id;
    }

    /** Whether the game ships a document for {@code id}. */
    public static boolean shipped(String id) {
        return id != null && !id.isBlank()
            && ShippedDocuments.class.getResource("/" + resourcePath(id)) != null;
    }
}
