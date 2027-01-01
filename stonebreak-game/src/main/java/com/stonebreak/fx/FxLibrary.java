package com.stonebreak.fx;

import com.openmason.engine.rendering.particles.FxSystem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The FX systems this game ships (Stonebreak#435/#436), resolvable by the ids asset bindings use: the SBFX
 * {@code objectId} ({@code stonebreak:block_debris}) and the bare system id ({@code block_debris}). Immutable;
 * built once from the loaded {@code .sbfx} files.
 */
public final class FxLibrary {

    private static final Logger logger = LoggerFactory.getLogger(FxLibrary.class);

    /** No FX at all (no assets loaded yet, or a test). */
    public static final FxLibrary EMPTY = new FxLibrary(List.of());

    private final List<FxSystem> systems;
    private final Map<String, FxSystem> byId = new LinkedHashMap<>();

    public FxLibrary(Collection<FxSystem> systems) {
        this.systems = List.copyOf(systems);
        for (FxSystem fx : this.systems) {
            if (byId.containsKey(fx.objectId())) {
                logger.warn("FX {} is shipped twice; keeping the first", fx.objectId());
                continue;
            }
            byId.put(fx.objectId(), fx);
            byId.putIfAbsent(fx.id(), fx);
        }
    }

    /** The system an asset binding names ({@code objectId} or bare id), or null when the game ships none. */
    public FxSystem find(String id) {
        return id == null ? null : byId.get(id);
    }

    public List<FxSystem> systems() {
        return systems;
    }

    public int size() {
        return systems.size();
    }
}
