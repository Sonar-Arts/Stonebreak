package com.stonebreak.openmason.assets.mcp;

import com.openmason.engine.format.fx.FxData;
import com.openmason.engine.format.fx.FxDef;
import com.openmason.engine.format.fx.FxParamValue;
import com.openmason.main.systems.particles.FxCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The FX bindings of a draft: names without the spaces around them, and each value of the kind its FX declares. An FX
 * or a parameter nobody knows is no reason to refuse a save, since the game may ship FX the project does not have.
 */
final class DraftFx {

    private static final Logger logger = LoggerFactory.getLogger(DraftFx.class);

    private DraftFx() {
    }

    /** {@code data} as it is saved; null when nothing is bound. */
    static FxData tidy(FxData data) {
        if (data == null || data.isEmpty()) return null;
        List<FxDef> defs = new ArrayList<>();
        for (FxDef d : data.fx()) {
            Map<String, FxParamValue> params = new LinkedHashMap<>();
            d.params().forEach((name, value) -> params.put(name.trim(), value));
            defs.add(new FxDef(d.event().trim(), d.fx().trim(), d.offsetX(), d.offsetY(), d.offsetZ(), params,
                    d.tintFromTexture()));
        }
        return new FxData(defs);
    }

    /** Null when {@code data} fits the FX that {@code catalog} knows, else the first value of a wrong kind. */
    static String problem(FxData data, Supplier<FxCatalog> catalog) {
        if (data == null) return null;
        FxCatalog known = scan(catalog);
        for (int i = 0; i < data.fx().size(); i++) {
            FxDef d = data.fx().get(i);
            FxCatalog.Entry fx = known.find(d.fx());
            if (fx == null) continue;
            for (Map.Entry<String, FxParamValue> p : d.params().entrySet()) {
                FxCatalog.Param declared = fx.param(p.getKey());
                if (declared != null && declared.components() != p.getValue().size()) {
                    return "FX binding " + (i + 1) + " (" + d.event() + "): '" + declared.name() + "' of " + fx.id()
                            + " is a " + declared.kind() + ", the binding gives a "
                            + FxCatalog.kindName(p.getValue().size()) + ".";
                }
            }
        }
        return null;
    }

    private static FxCatalog scan(Supplier<FxCatalog> catalog) {
        try {
            FxCatalog known = catalog.get();
            if (known != null) return known;
        } catch (RuntimeException e) {
            logger.warn("FX catalog scan failed", e);
        }
        return FxCatalog.empty();
    }
}
