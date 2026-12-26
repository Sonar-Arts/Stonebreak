package com.stonebreak.rendering.UI;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.ui.chat.ChatSystem;
import com.openmason.engine.rendering.blockdisplay.BlockDisplayMeshes;
import com.openmason.engine.rendering.shaders.ShaderProgram;
import com.stonebreak.ui.crosshair.CrosshairSettings;
import com.stonebreak.rendering.UI.menus.BlockIconRenderer;

/**
 * UIRenderer acts as a controller that delegates rendering tasks to specialized renderers.
 * This follows the controller pattern where the main renderer orchestrates calls to
 * smaller, focused renderers for different UI components.
 */
public class UIRenderer {
    // Specialized renderers
    private BlockIconRenderer blockIconRenderer;
    private final CrosshairSettings crosshairSettings = new CrosshairSettings();
    private final com.stonebreak.ui.crosshair.Crosshair crosshair = new com.stonebreak.ui.crosshair.Crosshair();
    private final com.stonebreak.ui.worldHud.WorldHud worldHud = new com.stonebreak.ui.worldHud.WorldHud();
    private final com.stonebreak.ui.chat.ChatDocument chatDocument = new com.stonebreak.ui.chat.ChatDocument();
    /**
     * Initializes the block icon renderer with the necessary dependencies.
     * This should be called after the main renderer and block renderer have been set up.
     * @param displayMeshes Builds the icons' block cube meshes
     */
    public void initializeBlockIconRenderer(BlockDisplayMeshes displayMeshes,
                                            com.stonebreak.rendering.textures.BlockTextureArray blockTextureArray,
                                            com.stonebreak.rendering.sbo.SBOHandMeshRegistry sboHandMeshRegistry) {
        this.blockIconRenderer = new BlockIconRenderer(displayMeshes, blockTextureArray, sboHandMeshRegistry);
    }

    /** Hot reload: block icons follow the reloaded blocks. */
    public void blocksReloaded() {
        if (blockIconRenderer != null) blockIconRenderer.blocksReloaded();
    }

    // ===== Chat Rendering Delegation =====

    /** Paints the chat document (#301). */
    public void renderChat(ChatSystem chatSystem, int windowWidth, int windowHeight) {
        chatDocument.paint(() -> chatSystem, windowWidth, windowHeight);
    }

    /** Draws a block's icon over the bound thumbnail cell ({@link BlockIconRenderer#draw}). */
    public void drawBlockIcon(ShaderProgram shaderProgram, BlockType type) {
        if (blockIconRenderer != null) blockIconRenderer.draw(shaderProgram, type);
    }

    // ===== Crosshair Rendering Delegation =====

    /**
     * Paints the crosshair document at the center of the screen.
     * @param windowWidth Current window width
     * @param windowHeight Current window height
     */
    public void renderCrosshair(int windowWidth, int windowHeight) {
        crosshair.paint(windowWidth, windowHeight);
    }

    /**
     * The applied crosshair configuration (settings write it, the crosshair document draws it).
     * @return CrosshairSettings instance for customization
     */
    public CrosshairSettings getCrosshairSettings() {
        return crosshairSettings;
    }

    /** The chat's presentation: its shipped document (#301). */
    public com.stonebreak.ui.chat.ChatDocument getChatDocument() {
        return chatDocument;
    }

    /** The world-anchored HUD: its shipped document (#301). */
    public com.stonebreak.ui.worldHud.WorldHud getWorldHud() {
        return worldHud;
    }

    /** The crosshair's presentation: its shipped document (#301). */
    public com.stonebreak.ui.crosshair.Crosshair getCrosshair() {
        return crosshair;
    }

}
