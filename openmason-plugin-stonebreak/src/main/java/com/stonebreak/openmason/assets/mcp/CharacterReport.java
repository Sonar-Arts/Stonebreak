package com.stonebreak.openmason.assets.mcp;

import com.openmason.engine.character.CharacterDefinition;
import com.openmason.engine.entity.model.EntityModelLoader;
import com.openmason.engine.entity.model.EntityModelSource;
import com.openmason.engine.rig.Rig;
import com.stonebreak.format.sbe.SBEFormat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a character definition ({@code .omchar}, SBE 1.7) says, and whether it fits the skeleton of the model it is
 * embedded with ({@code CharacterDefinition.check}).
 */
record CharacterReport(String profile, int roles, CharacterDefinition.Metrics metrics, List<String> sockets,
                       List<String> errors, List<String> warnings, String unreadable) {

    static CharacterReport of(byte[] character, byte[] model) {
        try (CharacterDefinition def = CharacterDefinition.read(character)) {
            List<String> errors = new ArrayList<>(), warnings = new ArrayList<>();
            if (model != null) {
                Rig rig = EntityModelLoader.build(EntityModelSource.modelOnly("sbe-character-check", model))
                        .geometryFor("Default").rig().rig();
                for (CharacterDefinition.Issue i : def.check(rig)) {
                    String line = i.code() + (i.subject() == null || i.subject().isBlank() ? "" : " " + i.subject())
                            + ": " + i.message();
                    (i.severity() == CharacterDefinition.Severity.ERROR ? errors : warnings).add(line);
                }
            }
            List<String> sockets = new ArrayList<>();
            def.sockets().forEach(s -> sockets.add(s.name()));
            return new CharacterReport(def.profile(), def.roles().size(), def.metrics(), sockets, errors, warnings, null);
        } catch (Exception e) {
            return new CharacterReport(null, 0, null, List.of(), List.of(), List.of(), e.getMessage());
        }
    }

    /** Null when an entity with this character may be saved. */
    String problem() {
        if (unreadable != null) return "Character: " + unreadable;
        return errors.isEmpty() ? null : "Character does not fit the model: " + errors.getFirst();
    }

    /** For {@code sbe_editor_get}; {@code source} is where the definition came from. */
    Map<String, Object> describe(String source) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("file", SBEFormat.CHARACTER_FILENAME);
        out.put("source", source);
        out.put("profile", profile);
        out.put("roles", roles);
        if (metrics != null) {
            out.put("metrics", Map.of("height", metrics.height(), "eyeHeight", metrics.eyeHeight(),
                    "width", metrics.width(), "hipHeight", metrics.hipHeight()));
        }
        out.put("sockets", sockets);
        out.put("errors", errors);
        out.put("warnings", warnings);
        if (unreadable != null) out.put("unreadable", unreadable);
        return out;
    }
}
