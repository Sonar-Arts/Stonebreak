package com.stonebreak.openmason;

import com.openmason.api.OpenMasonPlugin;
import com.openmason.api.PluginContext;
import com.openmason.api.ServiceRegistry;
import com.openmason.api.knowledge.KnowledgePack;
import com.openmason.api.knowledge.ResourceText;
import com.openmason.api.lifecycle.LifecycleListener;
import com.openmason.main.systems.ViewportController;
import com.openmason.main.plugins.PluginManager;
import com.openmason.engine.ui.theme.UiThemes;
import com.stonebreak.openmason.assets.StonebreakAssetSections;
import com.stonebreak.openmason.assets.mcp.StonebreakMcpTools;
import com.stonebreak.openmason.item.StonebreakItemContent;
import com.stonebreak.ui.theme.StonebreakUiTheme;

import java.util.Set;

/**
 * Stonebreak's tooling for Open Mason (#382, epic #390): the Stonebreak game target (#380: its
 * folders, UI host and numeric-id registries), the SBO/SBE/SBT asset kinds (OpenMason#88: file types,
 * codecs, the editor/export windows and their menus), the game-data sections of those windows (#431:
 * game properties, mining, fuel, recipes, smelting, drops, tool, weapon, entity type), the asset export
 * and asset-lens MCP tools, the {@code assets} guide topic, the {@code stonebreak_conventions} knowledge
 * pack, the game-item viewport content and the New Biome template.
 *
 * <p>This module depends on the tool and on {@code stonebreak-game}; the tool never depends on it.
 * The tool finds it on the module path ({@code provides com.openmason.api.OpenMasonPlugin}) or the
 * class path ({@code META-INF/services}); without it Open Mason runs as a generic editor.
 */
public final class StonebreakPlugin implements OpenMasonPlugin {

    public static final String ID = "stonebreak";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Stonebreak";
    }

    @Override
    public Set<String> requires() {
        return Set.of(PluginManager.CORE_ID);
    }

    @Override
    public void register(PluginContext context) {
        ServiceRegistry services = context.services();
        // The SBO/SBE/SBT asset kinds: file types, codecs, editor/export windows, menus (OpenMason#88).
        new com.stonebreak.openmason.editor.StonebreakEditors(services).register(context);
        // Game data in the SBO/SBE editor and export windows (#431).
        StonebreakAssetSections.register(context);

        StonebreakMcpTools.all().forEach(context.mcpTools()::register);
        context.guideTopics().register(StonebreakMcpTools.assetsTopic());
        context.knowledgePacks().register(conventionsPack());

        ViewportController viewport = services.find(ViewportController.class).orElse(null);
        StonebreakItemContent items = new StonebreakItemContent(() -> viewport);
        context.viewportContent().register(items);
        // Held items in the Animation / Animation Graph previews, on the game's own grips (#462).
        com.stonebreak.openmason.item.StonebreakHeldItems heldItems = new com.stonebreak.openmason.item.StonebreakHeldItems();
        context.heldItems().register(heldItems);
        context.lifecycle().register(new LifecycleListener() {
            @Override
            public void shuttingDown() {
                items.close();
                heldItems.close();
            }
        });
        // The checkout the target reads and writes (Preferences > Stonebreak), applied before anything
        // resolves the target.
        StonebreakResources resources = StonebreakResources.install(StonebreakResources.defaultSettingsFile());
        context.preferencePages().register(new StonebreakPreferencePage(resources));
        context.gameTargets().register(StonebreakGameTarget.create());
        // Shipped FX: .omfx systems export (and deploy) as self-contained .sbfx (#435).
        context.fxExporters().register(com.stonebreak.openmason.fx.SbfxExport.target());
        // ...and the shipped ones are known to the SBO/SBE editors' FX bindings check and picker.
        context.fxCatalogSources().register(com.stonebreak.openmason.fx.SbfxCatalog.source());
        // The stone screens' surfaces, symbols and ItemSlot (#384) for the UI editor and preview. The
        // engine also finds them as a service when the game module is on the boot layer; registering
        // here covers a plugin loaded in its own module layer (idempotent either way).
        UiThemes.register(new StonebreakUiTheme());
        context.templates().register(StonebreakGameTarget.newBiomeTemplate());
    }

    /** Stonebreak's scale, facing, clip-name and asset-data conventions for agents. */
    static KnowledgePack conventionsPack() {
        // The opener is written here, so the lookup runs in this module (resources are encapsulated).
        return new KnowledgePack("stonebreak_conventions",
                ResourceText.of(StonebreakPlugin.class::getResourceAsStream, "/openmason/kb/stonebreak_conventions.md"));
    }
}
