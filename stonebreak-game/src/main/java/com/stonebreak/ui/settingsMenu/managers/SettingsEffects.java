package com.stonebreak.ui.settingsMenu.managers;

import com.stonebreak.core.Game;

/**
 * The settings whose change takes effect immediately, before Apply, and what "immediately"
 * does for each. Shared by the settings menu's handlers and the {@code stonebreak:settings}
 * UI-document contract (#289), so both behave alike.
 * Each method assumes the value is already stored in {@link com.stonebreak.config.Settings};
 * persistence still waits for Apply.
 */
public final class SettingsEffects {

    private SettingsEffects() {
    }

    /** Music is audibly playing while the slider moves. */
    public static void musicVolume(float volume) {
        com.stonebreak.audio.MusicManager musicManager = Game.getMusicManager();
        if (musicManager != null) {
            musicManager.setVolume(volume);
        }
    }

    public static void musicEnabled(boolean enabled) {
        com.stonebreak.audio.MusicManager musicManager = Game.getMusicManager();
        if (musicManager != null) {
            musicManager.setEnabled(enabled);
        }
    }

    /** Pushes the LOD toggle to the live world config. */
    public static void lodEnabled(boolean enabled) {
        com.stonebreak.world.World world = Game.getWorld();
        if (world != null && world.getConfig() != null) {
            world.getConfig().setLodEnabled(enabled);
        }
    }

    /** Pushes the LOD preset to the live world config; the ring re-levels node by node. */
    public static void lodQuality(String quality) {
        com.stonebreak.world.World world = Game.getWorld();
        if (world != null && world.getConfig() != null) {
            world.getConfig().setLodQuality(com.stonebreak.world.fastlod.FastLodQuality.parse(quality));
        }
    }

    /** The frame limiter picks VSync up next frame; this also tells GLFW. */
    public static void vsync() {
        com.stonebreak.core.Main.applyVsyncSetting();
    }

    /**
     * Leaf transparency changes face culling and render layers. {@code BlockType}
     * reads the setting live, so only the meshes need rebuilding.
     */
    public static void leafTransparency() {
        rebuildLoadedChunks("leaf transparency");
    }

    /**
     * Cosmetic neighbour shapes (rounded leaves) are bound to the native mesher, which
     * draws them only within the detail radius: rebinding happens in
     * {@code CubeRenderAssets.reapply}, then loaded cubes re-mesh. Far near-meshes and
     * the LOD keep the cube either way.
     */
    public static void cosmeticShapes() {
        rebuildLoadedChunks("cosmetic shapes");
    }

    /** Smooth lighting is baked into meshes: remesh so the change is visible at once. */
    public static void smoothLighting() {
        rebuildLoadedChunks("smooth lighting");
    }

    private static void rebuildLoadedChunks(String why) {
        try {
            if (Game.getWorld() != null && Game.getPlayer() != null) {
                org.joml.Vector3d playerPos = Game.getPlayer().getPosition();
                int playerChunkX = (int) Math.floor(playerPos.x / 16);
                int playerChunkZ = (int) Math.floor(playerPos.z / 16);
                Game.getWorld().rebuildAllLoadedChunks(playerChunkX, playerChunkZ);
            }
        } catch (Exception e) {
            System.err.println("Failed to rebuild chunks after " + why + " change: " + e.getMessage());
        }
    }
}
