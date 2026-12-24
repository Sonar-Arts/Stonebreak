package com.stonebreak.assets;

import com.openmason.engine.entity.model.EntityAsset;
import com.stonebreak.audio.GameSoundLoader;
import com.stonebreak.core.Game;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.fx.sbfx.ShippedFx;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.Player;
import com.stonebreak.player.PlayerLooks;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.ui.runtime.GameUiDocuments;
import com.stonebreak.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Hot reload for development: an asset saved in the source tree shows in the running game. The engine's registry
 * watches the files, reloads what was made from a changed one and everything made from that, and swaps the values on
 * the main thread; this class then makes the game follow, which no asset system can do for it: rebuild block models
 * and re-mesh the world, upload entity models again, restart the FX, give open screens their new document.
 *
 * <p>On when the game runs from compiled classes next to their source tree (the IDE, {@code mvn exec}), off in a
 * packaged game; {@code -Dstonebreak.hotReload=on|off} decides otherwise. A file that does not load keeps its previous
 * version and is reported in the log.
 *
 * <p>Taken over: blocks and items (SBO), entity, clothing and accessory models, FX, sound effects and UI screens with
 * what they use. A restart is still needed for blocks and items that were added, removed or renumbered and for the
 * properties {@code BlockType} and {@code ItemType} copy (name, solidity, hardness, stack size...), and for shaders,
 * music and the JSON data files.
 */
public final class HotReload {

    /** {@code on} / {@code off}; unset = on when running from a source checkout. */
    public static final String PROPERTY = "stonebreak.hotReload";

    private static final Logger LOGGER = LoggerFactory.getLogger(HotReload.class);
    /** How long a file must stay unchanged before it counts as saved, and how often the folder is looked at. */
    private static final int INTERVAL_MILLIS = 300;
    /** Main-thread time per frame for the registry's own work. */
    private static final long BUDGET_NANOS = 2_000_000;

    // What the last reload replaced; filled by the listeners, emptied by apply(). Main thread.
    private static boolean sbos, entities, fx;
    private static final Map<EntityAsset, EntityAsset> models = new IdentityHashMap<>();
    private static final Set<String> files = new LinkedHashSet<>();
    private static final Set<String> screens = new LinkedHashSet<>();

    private HotReload() {
    }

    /** Turns hot reload on if this is a development run. Call before the first asset is used. */
    public static void startIfDevelopment() {
        String mode = System.getProperty(PROPERTY, "auto").trim();
        if (mode.equalsIgnoreCase("off")) return;
        Path resources = sourceResources(mode.equalsIgnoreCase("on"));
        if (resources == null) {
            if (mode.equalsIgnoreCase("on")) LOGGER.warn("Hot reload is off: no source tree of the game's resources found");
            return;
        }
        start(resources);
    }

    static void start(Path resources) {
        GameAssets.startHotReload(resources, INTERVAL_MILLIS);
        GameAssets.REGISTRY.onReload(GameAssets.SBO_CATALOG, (id, old, now) -> sbos = true);
        GameAssets.REGISTRY.onReload(GameAssets.MODELS, (id, old, now) -> {
            if (old != null) models.put(old, now);
        });
        GameAssets.REGISTRY.onReload(GameAssets.ENTITY_CATALOG, (id, old, now) -> entities = true);
        GameAssets.REGISTRY.onReload(GameAssets.FX_CATALOG, (id, old, now) -> fx = true);
        GameAssets.REGISTRY.onReload(GameAssets.FILES, (id, old, now) -> files.add(id));
        GameAssets.REGISTRY.onReload(GameAssets.SCREENS, (id, old, now) -> screens.add(id));
        LOGGER.info("Hot reload: watching {}", resources);
    }

    /** {@code src/main/resources} of the module these classes were compiled in, or null. */
    private static Path sourceResources(boolean asked) {
        URL self = HotReload.class.getResource("HotReload.class");
        if (self != null && self.getProtocol().equals("file")) {
            for (Path p = Path.of(URI.create(self.toString())); p != null; p = p.getParent()) {
                if (p.endsWith("target")) {
                    Path resources = p.resolveSibling("src").resolve("main").resolve("resources");
                    if (Files.isDirectory(resources)) return resources;
                }
            }
        }
        Path checkout = Path.of("stonebreak-game", "src", "main", "resources").toAbsolutePath();
        return asked && Files.isDirectory(checkout) ? checkout : null;
    }

    /** Main thread, once a frame: the registry's work, then whatever a reload asks of the game. */
    public static void frame() {
        GameAssets.REGISTRY.update(BUDGET_NANOS);
        if (sbos || entities || fx || !models.isEmpty() || !files.isEmpty() || !screens.isEmpty()) apply();
    }

    private static void apply() {
        long start = System.nanoTime();
        List<String> done = new ArrayList<>();
        // Taken out first: a step that fails must not run again every frame.
        boolean sbos = HotReload.sbos, entities = HotReload.entities, fx = HotReload.fx;
        Map<EntityAsset, EntityAsset> models = new IdentityHashMap<>(HotReload.models);
        List<String> files = List.copyOf(HotReload.files), screens = List.copyOf(HotReload.screens);
        HotReload.sbos = HotReload.entities = HotReload.fx = false;
        HotReload.models.clear();
        HotReload.files.clear();
        HotReload.screens.clear();

        if (sbos) step(done, "blocks and items", HotReload::applyBlocksAndItems);
        if (entities || !models.isEmpty()) step(done, "models", () -> applyModels(models));
        if (fx) step(done, "FX", HotReload::applyFx);
        if (!files.isEmpty()) step(done, "sounds", () -> files.forEach(f -> GameSoundLoader.reload(Game.getSoundSystem(), f)));
        if (!screens.isEmpty()) step(done, "screens " + screens, () -> GameUiDocuments.reloadOpen(screens));
        LOGGER.info("Hot reload: {} in {} ms", String.join(", ", done), (System.nanoTime() - start) / 1_000_000);
    }

    private static void step(List<String> done, String what, Runnable step) {
        try {
            step.run();
            done.add(what);
        } catch (RuntimeException e) {
            LOGGER.error("Hot reload of {} failed; restart the game to see the change", what, e);
        }
    }

    private static void applyBlocksAndItems() {
        Renderer renderer = Game.getRenderer();
        if (renderer == null) return;
        boolean layersMoved = renderer.reloadBlocksAndItems();
        for (World world : worlds()) world.blockModelsReloaded(layersMoved);
        forEachBody(mounts -> mounts.setHeldKey(null)); // the held item's grip and points may have moved
    }

    private static void applyModels(Map<EntityAsset, EntityAsset> models) {
        if (SbeEntityRegistry.size() > 0) SbeEntityRegistry.scanAndLoad(); // reads the new catalog, drops what was derived
        else AssetCaches.drop(AssetCaches.From.MODELS);
        forEachBody(mounts -> mounts.replaceModels(models));
        World world = Game.getWorld();
        EntityManager living = world == null ? null : world.getEntityManager();
        if (living != null) {
            for (Entity e : living.getAllEntities()) {
                if (e instanceof LivingEntity body) body.restartBodyAnimation();
            }
        }
        Player player = Game.getPlayer();
        if (player != null) player.restartBodyAnimation();
        Renderer renderer = Game.getRenderer();
        if (renderer != null) renderer.getEntityRenderer().modelsReloaded();
    }

    private static void applyFx() {
        ShippedFx.scanAndLoad();
        Renderer renderer = Game.getRenderer();
        if (renderer != null) renderer.restartFx();
    }

    /** Every drawn body's mounts and garments: the player, the entities around it and the look preview. */
    private static void forEachBody(java.util.function.Consumer<com.stonebreak.mobs.sbe.BodyMounts> action) {
        action.accept(PlayerLooks.previewMounts());
        if (Game.getPlayer() != null) action.accept(Game.getPlayer().mounts());
        World world = Game.getWorld();
        EntityManager living = world == null ? null : world.getEntityManager();
        if (living != null) living.getAllEntities().forEach(e -> action.accept(e.mounts()));
    }

    /** The world on screen and, in a game this process hosts, the server's. */
    private static List<World> worlds() {
        List<World> out = new ArrayList<>(2);
        if (Game.getWorld() != null) out.add(Game.getWorld());
        var server = MultiplayerSession.getServer();
        var context = server == null ? null : server.worldContext();
        var level = context == null ? null : context.serverLevel();
        if (level != null && level.world() != null && !out.contains(level.world())) out.add(level.world());
        return out;
    }

    /**
     * What a running game can take of the re-read SBOs {@code now}, given the ones it runs with: the same object ids
     * under the same numeric ids. One that is gone or was renumbered stays as it was, a new one waits for the next
     * start (block and item types are created once), each with a warning.
     */
    public static List<SBOParseResult> replaceable(Collection<SBOParseResult> before, Collection<SBOParseResult> now) {
        Map<String, SBOParseResult> fresh = new LinkedHashMap<>();
        for (SBOParseResult r : now) fresh.put(r.getObjectId(), r);
        List<SBOParseResult> out = new ArrayList<>(before.size());
        for (SBOParseResult old : before) {
            SBOParseResult next = fresh.remove(old.getObjectId());
            SboGameplay.GameProperties was = properties(old), is = next == null ? null : properties(next);
            if (next == null || (is == null ? was != null : was == null || is.numericId() != was.numericId())) {
                LOGGER.warn("Hot reload: {} was {}; it changes with the next start", old.getObjectId(),
                    next == null ? "removed" : "renumbered");
                out.add(old);
                continue;
            }
            if (!Objects.equals(was, is) || !Objects.equals(old.getObjectName(), next.getObjectName())
                || !Objects.equals(old.manifest().rendering(), next.manifest().rendering())) {
                LOGGER.warn("Hot reload: the game properties of {} changed; name, solidity, hardness, stack size and "
                    + "transparency apply from the next start", old.getObjectId());
            }
            out.add(next);
        }
        fresh.keySet().forEach(id -> LOGGER.warn("Hot reload: {} is new; it appears with the next start", id));
        return out;
    }

    private static SboGameplay.GameProperties properties(SBOParseResult sbo) {
        return sbo.manifest() == null ? null : SboGameplay.of(sbo.manifest()).gameProperties();
    }
}
