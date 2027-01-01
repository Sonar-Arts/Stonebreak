package com.stonebreak.frozen;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.format.sbo.SBOParseResult;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Locale;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenRendering(String renderLayer, boolean transparent) {
    public static final FrozenRendering DEFAULT = new FrozenRendering("OPAQUE", false);

    public FrozenRendering {
        renderLayer = renderLayer == null || renderLayer.isBlank() ? "OPAQUE" : renderLayer.trim().toUpperCase(Locale.ROOT);
    }

    /** Files before 1.11 have it among the game's properties. */
    public static FrozenRendering of(SBOParseResult sbo) {
        String said = sbo.file().json("/rendering");
        if (said == null) said = sbo.file().json(SBOFormat.GAME_DATA + "/gameProperties");
        try {
            JsonNode r = said == null ? MissingNode.getInstance() : new ObjectMapper().readTree(said);
            return r.isObject() ? new FrozenRendering(r.hasNonNull("renderLayer") ? r.get("renderLayer").asText() : null,
                    r.path("transparent").asBoolean()) : DEFAULT;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
