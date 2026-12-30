package com.stonebreak.openmason.assets.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.openmason.main.systems.particles.FxCatalog;
import com.stonebreak.format.sbe.SBEFormat;
import com.stonebreak.format.sbe.SBEParser;
import com.stonebreak.format.sbe.SBESerializer;
import com.stonebreak.mobs.sbe.SbeEntityKind;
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
 * The {@code .sbe} an agent has open. The base model, the models and clips of states and variants and the samples are
 * carried through a save as they are; the manifest and the character definition are what changes.
 */
final class SbeDraft implements AssetDraft {

    private static final Logger logger = LoggerFactory.getLogger(SbeDraft.class);

    /** The document as a save writes it (without its character), and what it embeds by the names of the entries. */
    private record Content(SBEFormat.Document doc, Map<String, byte[]> assets) {
    }

    private final Supplier<FxCatalog> fxCatalog;
    private final SBEParser parser = new SBEParser();
    private final SBESerializer serializer = new SBESerializer();

    private Path path;
    private byte[] model;
    private Content content;
    private byte[] character;
    private String characterSource;
    private boolean dirty;

    SbeDraft(Supplier<FxCatalog> fxCatalog) {
        this.fxCatalog = fxCatalog;
    }

    @Override
    public boolean open(String file) {
        try {
            Path opened = Path.of(file);
            SBEParser.RawParse raw = parser.parseRaw(opened);
            SBEFormat.Document doc = raw.manifest();
            content = tidy(doc, raw.stateAssetBytes());
            model = raw.omoBytes();
            character = doc.hasCharacter() ? raw.stateAssetBytes().get(doc.character().filename()) : null;
            characterSource = character == null ? null : "(embedded)";
            path = opened;
            dirty = false;
            return true;
        } catch (IOException e) {
            logger.error("Failed to load SBE {}", file, e);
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
    SBEFormat.Document document() {
        if (content == null) return null;
        return content.doc().withCharacter(character == null ? null
                : new SBEFormat.AssetRef(SBEFormat.CHARACTER_FILENAME, "pending"));
    }

    /** Puts {@code doc} in place of the manifest; the character stays, it is set with {@link #setCharacter} alone. */
    void replace(SBEFormat.Document doc) {
        content = tidy(doc, content.assets());
        dirty = true;
    }

    /** Embeds an {@code .omchar} as the entity's character definition; {@code source} is its file name. */
    void setCharacter(byte[] omchar, String source) {
        character = omchar;
        characterSource = source;
        dirty = true;
    }

    void clearCharacter() {
        if (character == null) return;
        character = null;
        characterSource = null;
        dirty = true;
    }

    @Override
    public Map<String, Object> describe() {
        Map<String, Object> out = AssetExportBuilder.describe(content.doc());
        out.put("character", character == null ? null : CharacterReport.of(character, model).describe(characterSource));
        return out;
    }

    @Override
    public void apply(JsonNode patch) {
        replace(AssetExportBuilder.patchSbe(content.doc(), patch));
    }

    @Override
    public String validate() {
        if (content == null) return "nothing is loaded in the SBE editor";
        String problem = nameProblem("State", "state", content.doc().states().stream().map(SBEFormat.StateEntry::name).toList());
        if (problem == null) {
            problem = nameProblem("Variant", "variant", content.doc().variants().stream().map(SBEFormat.VariantEntry::name).toList());
        }
        if (problem == null) problem = new DraftSounds(content.doc().sounds(), content.assets()).problem();
        if (problem == null) problem = DraftFx.problem(content.doc().fx(), fxCatalog);
        if (problem == null && character != null) problem = CharacterReport.of(character, model).problem();
        return problem;
    }

    private static String nameProblem(String title, String noun, List<String> names) {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < names.size(); i++) {
            if (names.get(i).isBlank()) return title + " " + (i + 1) + " has no name.";
            if (!seen.add(names.get(i))) return "Duplicate " + noun + " name: " + names.get(i);
        }
        return null;
    }

    @Override
    public boolean write(String file) {
        Map<String, byte[]> assets = new LinkedHashMap<>(content.assets());
        if (character != null) assets.put(SBEFormat.CHARACTER_FILENAME, character);
        boolean ok = serializer.exportFromDocument(document(), model, assets, file);
        if (ok) {
            path = Path.of(file);
            dirty = false;
        }
        return ok;
    }

    private static Content tidy(SBEFormat.Document d, Map<String, byte[]> embedded) {
        Map<String, byte[]> assets = new LinkedHashMap<>();
        List<SBEFormat.StateEntry> states = new ArrayList<>();
        for (SBEFormat.StateEntry s : d.states()) {
            String name = s.name().trim();
            // The serializer reads the clip's own name and length from its bytes, not from here.
            states.add(new SBEFormat.StateEntry(name,
                    s.hasModelOverride() ? model(SBEFormat.stateModelPath(name), s.modelOverride(), embedded, assets) : null,
                    s.hasAnimation() && carry(SBEFormat.stateClipPath(name), s.animation().filename(), embedded, assets)
                            ? new SBEFormat.AnimationRef(SBEFormat.stateClipPath(name), "", name, 0f, 30f, false, List.of())
                            : null));
        }
        List<SBEFormat.VariantEntry> variants = new ArrayList<>();
        for (SBEFormat.VariantEntry v : d.variants()) {
            String name = v.name().trim();
            variants.add(new SBEFormat.VariantEntry(name, !v.hasModelOverride() ? null
                    : model(SBEFormat.variantModelPath(name), v.modelOverride(), embedded, assets)));
        }
        DraftSounds sounds = DraftSounds.of(d.sounds(), embedded);
        assets.putAll(sounds.bytes());
        return new Content(new SBEFormat.Document(d.version(), d.objectId().trim(), d.objectName().trim(),
                entityType(d.entityType()), d.objectPack().trim(), d.checksum(), d.author().trim(),
                d.description() == null || d.description().isBlank() ? null : d.description(), d.createdAt(),
                d.omoFilename(), states, variants, sounds.data(), DraftFx.tidy(d.fx()), d.extensions()), assets);
    }

    private static SBEFormat.AssetRef model(String entry, SBEFormat.AssetRef from, Map<String, byte[]> embedded,
                                            Map<String, byte[]> assets) {
        return carry(entry, from.filename(), embedded, assets) ? new SBEFormat.AssetRef(entry, "") : null;
    }

    /** Puts the bytes that lay at {@code from} at {@code entry}; false when there are none. */
    private static boolean carry(String entry, String from, Map<String, byte[]> embedded, Map<String, byte[]> assets) {
        byte[] bytes = embedded.get(from);
        if (bytes == null) return false;
        assets.put(entry, bytes);
        return true;
    }

    /** The type as the game spells it; one nobody knows is the first. */
    private static String entityType(String type) {
        for (SbeEntityKind k : SbeEntityKind.values()) {
            if (k.id().equalsIgnoreCase(type.trim())) return k.id();
        }
        return SbeEntityKind.values()[0].id();
    }
}
