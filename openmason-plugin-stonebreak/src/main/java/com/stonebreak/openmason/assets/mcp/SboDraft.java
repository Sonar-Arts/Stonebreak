package com.stonebreak.openmason.assets.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.openmason.main.systems.particles.FxCatalog;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.format.sbo.SBOParser;
import com.stonebreak.format.sbo.SBOSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The {@code .sbo} an agent has open. Models, textures, clips, samples and generated meshes are carried through a save
 * as they are; the manifest is what changes.
 */
final class SboDraft implements AssetDraft {

    private static final Logger logger = LoggerFactory.getLogger(SboDraft.class);
    private static final List<String> RENDER_LAYERS = List.of("OPAQUE", "CUTOUT", "TRANSLUCENT");

    /**
     * The document as a save writes it, with the bytes that go with it.
     *
     * @param defaultBytes the model or texture of the object itself, which is also the default state's
     * @param states       each state's model or texture by its name
     * @param clips        the clips of the states that have one, by the state's name
     */
    private record Content(SBOFormat.Document doc, byte[] defaultBytes, Map<String, byte[]> states,
                           Map<String, byte[]> clips, Map<String, byte[]> sounds) {
    }

    private final Supplier<FxCatalog> fxCatalog;
    private final SBOParser parser = new SBOParser();
    private final SBOSerializer serializer = new SBOSerializer();

    private Path path;
    private Content content;
    /** Generated meshes are written back as they were read; {@code sbo_item_mesh} makes new ones. */
    private byte[] mesh;
    private Map<String, byte[]> stateMeshes = Map.of();
    private boolean dirty;

    SboDraft(Supplier<FxCatalog> fxCatalog) {
        this.fxCatalog = fxCatalog;
    }

    @Override
    public boolean open(String file) {
        try {
            Path opened = Path.of(file);
            SBOParser.RawParse raw = parser.parseRaw(opened);
            content = tidy(raw.manifest(), raw.defaultBytes(), raw.stateBytes(), raw.stateClipBytes(), raw.soundBytes());
            mesh = raw.meshBytes();
            stateMeshes = raw.stateMeshBytes();
            path = opened;
            dirty = false;
            return true;
        } catch (IOException e) {
            logger.error("Failed to load SBO {}", file, e);
            return false;
        }
    }

    @Override
    public boolean has() {
        return content != null;
    }

    @Override
    public boolean dirty() {
        return dirty;
    }

    @Override
    public Path path() {
        return path;
    }

    /** The manifest as it would be saved, or null. */
    SBOFormat.Document document() {
        return content == null ? null : content.doc();
    }

    /** Puts {@code doc} in place of the manifest; what it embeds is found under the names {@link #document()} has. */
    void replace(SBOFormat.Document doc) {
        content = tidy(doc, content.defaultBytes(), content.states(), content.clips(), content.sounds());
        dirty = true;
    }

    @Override
    public Map<String, Object> describe() {
        return AssetExportBuilder.describe(content.doc());
    }

    @Override
    public void apply(JsonNode patch) {
        replace(AssetExportBuilder.patchSbo(content.doc(), patch));
    }

    @Override
    public String validate() {
        if (content == null) return "nothing is loaded in the SBO editor";
        String problem = stateProblem();
        if (problem == null) problem = new DraftSounds(content.doc().sounds(), content.sounds()).problem();
        if (problem == null) problem = DraftFx.problem(content.doc().fx(), fxCatalog);
        return problem != null ? problem : DraftGameData.problem(content.doc());
    }

    private String stateProblem() {
        Set<String> names = new HashSet<>();
        List<SBOFormat.StateEntry> states = content.doc().states();
        for (int i = 0; i < states.size(); i++) {
            String name = states.get(i).name();
            if (name.isBlank()) return "State " + (i + 1) + " has no name.";
            if (!names.add(name)) return "Duplicate state name: " + name;
            byte[] bytes = content.states().get(name);
            if (bytes == null || bytes.length == 0) return "State '" + name + "' has no asset bytes.";
        }
        return null;
    }

    @Override
    public boolean write(String file) {
        boolean ok = serializer.exportFromDocument(content.doc(), content.defaultBytes(), content.states(),
                content.clips(), content.sounds(), mesh, stateMeshes, file);
        if (ok) {
            path = Path.of(file);
            dirty = false;
        }
        return ok;
    }

    private static Content tidy(SBOFormat.Document d, byte[] defaultBytes, Map<String, byte[]> stateBytes,
                                Map<String, byte[]> clipBytes, Map<String, byte[]> soundBytes) {
        List<SBOFormat.StateEntry> states = new ArrayList<>();
        Map<String, byte[]> bytes = new LinkedHashMap<>(), clips = new LinkedHashMap<>();
        String defaultState = d.states().isEmpty() ? null : d.states().getFirst().name().trim();
        for (SBOFormat.StateEntry s : d.states()) {
            String name = s.name().trim();
            boolean isDefault = s.name().equals(d.defaultStateName());
            if (isDefault) defaultState = name;
            byte[] own = stateBytes == null ? null : stateBytes.get(s.name());
            bytes.put(name, own == null && isDefault ? defaultBytes : own);
            byte[] clip = s.hasAnimation() && clipBytes != null ? clipBytes.get(s.name()) : null;
            boolean moves = clip != null && clip.length > 0;
            if (moves) clips.put(name, clip);
            states.add(entry(name, d.isModelBearing(), moves, moves && s.animation().loop()));
        }
        byte[] placed = defaultState == null ? null : bytes.get(defaultState);
        DraftSounds sounds = DraftSounds.of(d.sounds(), soundBytes);
        SBOFormat.Document doc = new SBOFormat.Document(d.version(), d.objectId().trim(), d.objectName().trim(),
                objectType(d.objectType()), d.objectPack().trim(), d.checksum(), d.author().trim(),
                d.description() == null || d.description().isBlank() ? null : d.description(), d.createdAt(),
                d.omoFilename(), d.textureFilename(),
                new SBOFormat.Rendering(renderLayer(d.rendering().renderLayer()), d.rendering().transparent()),
                states, defaultState, sounds.data(), DraftFx.tidy(d.fx()), d.extensions(), d.mesh());
        return new Content(DraftGameData.tidy(doc), placed != null ? placed : defaultBytes, bytes, clips, sounds.bytes());
    }

    /** A state's entry; the serializer reads file sizes, checksums and the clip's length from the bytes, not from here. */
    private static SBOFormat.StateEntry entry(String name, boolean model, boolean moves, boolean loop) {
        String file = SBOFormat.STATES_DIR_PREFIX + name + "/"
                + (model ? SBOFormat.EMBEDDED_OMO_FILENAME : SBOFormat.EMBEDDED_OMT_FILENAME);
        return new SBOFormat.StateEntry(name, file, model, "", !moves ? null
                : new SBOFormat.AnimationRef(SBOFormat.stateClipPath(name), "", null, 0f, 0f, loop, List.of()));
    }

    /** The type as the format spells it; one nobody knows is a block. */
    private static String objectType(String type) {
        for (SBOFormat.ObjectType t : SBOFormat.ObjectType.values()) {
            if (t.getId().equalsIgnoreCase(type)) return t.getId();
        }
        return SBOFormat.ObjectType.BLOCK.getId();
    }

    private static String renderLayer(String layer) {
        return RENDER_LAYERS.contains(layer) ? layer : RENDER_LAYERS.getFirst();
    }
}
