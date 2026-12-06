package com.stonebreak.core;

public enum GameState {
    STARTUP_INTRO,       // Sonar Arts intro film (pre-rendered), runs once before MAIN_MENU
    MODEL_SETUP,         // Terrain model setup (install + kernel compile), shown after the intro when there is work
    MAIN_MENU,
    WORLD_SELECT,        // State for world selection screen
    CHARACTER_CREATION,  // Character creation screen (shown before terrain mapper for new worlds)
    TERRAIN_MAPPER,      // Terrain preview + world creation screen
    LOADING,             // State for world generation loading screen
    PLAYING,
    PAUSED,
    MULTIPLAYER_MENU,    // Multiplayer top-level menu (Host / Join / Back)
    HOST_WORLD_SELECT,   // Pick a world to host + configure port
    JOIN_WORLD_SCREEN,   // Enter host:port + username and connect
    WORKBENCH_UI,
    FURNACE_UI,     // State for when furnace GUI is open
    CHEST_UI,       // State for when a chest is open
    RUNES_UI,       // The Arcanist's Runes screen (rune pouch, spell slots, rest)
    INVENTORY_UI,    // State for when inventory is open
    RECIPE_BOOK_UI,   // State for Recipe Book UI
    CHARACTER_SHEET_UI, // State for when character screen is open
    STATISTICS,          // Statistics screen (opened from pause menu)
    GLOSSARY,            // Entity Glossary screen (opened from pause menu)
    FOCUS_BATTLE         // Focus battle mode (ATB encounter staged inside the battle-test arena)
}