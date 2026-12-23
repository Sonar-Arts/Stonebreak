package com.stonebreak.mobs.sbe;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityModelLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Registry of SBE-driven entity assets, indexed by SBE {@code objectId}.
 *
 * <p>Mirrors {@code SBOBlockRegistry}: drop a {@code .sbe} file into the
 * {@code sbe/Mobs/} resource folder and {@link #scanAndLoad()} discovers,
 * decodes (via {@link EntityModelLoader}) and registers it under the object id
 * declared in its manifest — no per-entity loader class required.
 *
 * <p>Entities reference their asset by object id (see
 * {@code EntityType.getSbeObjectId()}); the renderer stays entity-blind.
 */
public final class SbeEntityRegistry {

    private static final Logger logger = LoggerFactory.getLogger(SbeEntityRegistry.class);

    /** Resource folders scanned for {@code .sbe} files: creatures, and vehicles (the dinghy). */
    private static final List<String> SBE_RESOURCE_PATHS = List.of("sbe/Mobs", "sbe/Vehicles");

    private static final Map<String, EntityAsset> BY_OBJECT_ID = new LinkedHashMap<>();

    private SbeEntityRegistry() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Discover and load every {@code .sbe} file under {@code sbe/Mobs/} and {@code sbe/Vehicles/},
     * indexing each by its manifest object id. Failures on individual files are
     * logged and skipped. Safe to call again to rescan.
     *
     * @return the number of entities successfully registered
     */
    public static synchronized int scanAndLoad() {
        BY_OBJECT_ID.clear();
        com.stonebreak.audio.EntitySounds.invalidate();
        com.stonebreak.fx.bindings.EntityFx.invalidate();
        com.stonebreak.mobs.entities.ModelBounds.invalidate();
        for (String resourcePath : discover()) {
            try {
                EntityAsset asset = GameSbeAssets.load(resourcePath);
                BY_OBJECT_ID.put(asset.objectId(), asset);
            } catch (RuntimeException e) {
                logger.error("Failed to load SBE file: {}", resourcePath, e);
            }
        }
        logger.info("SBE entity registry: {} entit(ies) loaded from {}",
                BY_OBJECT_ID.size(), SBE_RESOURCE_PATHS);
        return BY_OBJECT_ID.size();
    }

    /**
     * Asset for an SBE object id (e.g. {@code stonebreak:cow}), or {@code null}
     * if none is registered.
     */
    public static EntityAsset get(String objectId) {
        return objectId == null ? null : BY_OBJECT_ID.get(objectId);
    }

    /** Whether an object id is registered. */
    public static boolean contains(String objectId) {
        return objectId != null && BY_OBJECT_ID.containsKey(objectId);
    }

    /** All registered entity assets. */
    public static Collection<EntityAsset> getAll() {
        return Collections.unmodifiableCollection(BY_OBJECT_ID.values());
    }

    /** Number of registered entities. */
    public static int size() {
        return BY_OBJECT_ID.size();
    }

    /**
     * Discover {@code .sbe} files under {@link #SBE_RESOURCE_PATHS}, returning
     * absolute classpath resource paths suitable for {@link EntityModelLoader}.
     * Checks the development filesystem first, then the classpath (incl. JARs).
     */
    private static List<String> discover() {
        List<String> resourcePaths = new ArrayList<>();
        for (String folder : SBE_RESOURCE_PATHS) {
            resourcePaths.addAll(discover(folder));
        }
        return resourcePaths;
    }

    private static List<String> discover(String folder) {
        Set<String> fileNames = new LinkedHashSet<>();
        try {
            Path fsPath = Path.of(folder);
            if (Files.isDirectory(fsPath)) {
                collectSbeNames(fsPath, fileNames);
            }
            if (fileNames.isEmpty()) {
                URI uri = classpathFolderUri(folder);
                if (uri != null) {
                    if ("jar".equals(uri.getScheme())) {
                        try (FileSystem fs = FileSystems.newFileSystem(uri, Collections.emptyMap())) {
                            collectSbeNames(fs.getPath(folder), fileNames);
                        }
                    } else {
                        collectSbeNames(Path.of(uri), fileNames);
                    }
                }
            }
        } catch (IOException | URISyntaxException e) {
            logger.error("Error discovering SBE files", e);
        }

        List<String> resourcePaths = new ArrayList<>(fileNames.size());
        for (String name : fileNames) {
            resourcePaths.add("/" + folder + "/" + name);
        }
        return resourcePaths;
    }

    private static URI classpathFolderUri(String folder) throws URISyntaxException {
        var url = SbeEntityRegistry.class.getClassLoader().getResource(folder);
        return url == null ? null : url.toURI();
    }

    private static void collectSbeNames(Path folder, Set<String> into) throws IOException {
        try (Stream<Path> stream = Files.list(folder)) {
            stream.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".sbe"))
                    .forEach(p -> into.add(p.getFileName().toString()));
        }
    }
}
