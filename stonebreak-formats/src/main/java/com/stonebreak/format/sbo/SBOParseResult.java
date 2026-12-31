package com.stonebreak.format.sbo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.openmason.engine.format.container.AssetFile;
import com.openmason.engine.format.fx.FxData;
import com.openmason.engine.format.mesh.ParsedFaceMapping;
import com.openmason.engine.format.mesh.ParsedMaterialData;
import com.openmason.engine.format.mesh.ParsedMeshData;
import com.openmason.engine.format.omo.OMOReader;
import com.openmason.engine.format.sound.SoundData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * An {@code .sbo} that was read: the engine's file ({@link AssetFile}), with what the game computes on taken out of it - the meshes,
 * faces and materials of its models, and the game's own data. It never changes; everything else lies in native memory until it is
 * asked for.
 *
 * <p>One about a model (blocks) has {@link #meshData}, {@link #faceMappings}, {@link #materials} and maybe
 * {@link #defaultTexturePng}; one about a texture alone (sprite items) has {@link #embeddedOmtBytes} instead.
 */
public final class SBOParseResult {

    private static final Logger logger = LoggerFactory.getLogger(SBOParseResult.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AssetFile file;
    private final OMOReader.ReadResult model;
    private final Map<String, OMOReader.ReadResult> stateModels;
    private final SBOFormat.Rendering rendering;
    private volatile Object gameData;

    private SBOParseResult(AssetFile file) throws IOException {
        this.file = file;
        OMOReader reader = new OMOReader();
        model = file.isModel() ? reader.read(file.content().bytes()) : null;
        // In the order of the file: the layers of the block texture array are numbered by it.
        Map<String, OMOReader.ReadResult> states = new LinkedHashMap<>();
        if (file.isModel()) {
            for (AssetFile.State s : file.states()) {
                states.put(s.name(), s.name().equals(file.defaultState()) ? model : reader.read(s.content().bytes()));
            }
        }
        stateModels = Collections.unmodifiableMap(states);
        rendering = rendering(file);
    }

    /**
     * Reads one.
     *
     * @param name what to call it in messages
     * @throws IOException what is wrong with it. A wrong checksum is only logged.
     */
    public static SBOParseResult read(byte[] sbo, String name) throws IOException {
        AssetFile file = SBOFormat.format().read(sbo, name, false);
        if (file.notes() != null) logger.warn("{}: {}", name, file.notes());
        SBOParseResult result = new SBOParseResult(file);
        logger.debug("Read {} ({}): {} states", file.name(), file.id(), file.states().size());
        return result;
    }

    public static SBOParseResult read(Path sbo) throws IOException {
        return read(Files.readAllBytes(sbo), sbo.toString());
    }

    /** Files before 1.11 have it among the game's properties. */
    private static SBOFormat.Rendering rendering(AssetFile file) throws IOException {
        String said = file.json("/rendering");
        if (said == null) said = file.json(SBOFormat.GAME_DATA + "/gameProperties");
        JsonNode r = parse(said);
        return r.isObject() ? new SBOFormat.Rendering(r.hasNonNull("renderLayer") ? r.get("renderLayer").asText() : null,
                r.path("transparent").asBoolean()) : SBOFormat.Rendering.DEFAULT;
    }

    private static JsonNode parse(String json) throws JsonProcessingException {
        return json == null ? MissingNode.getInstance() : JSON.readTree(json);
    }

    /**
     * What the game makes of its own data ({@link SBOFormat#GAME_DATA}), made once. What {@code decode} cannot read is logged and
     * as good as not there.
     *
     * @param decode gets the data, never null
     * @param none   for an object without any
     */
    @SuppressWarnings("unchecked")
    public <T> T gameData(Function<JsonNode, T> decode, T none) {
        Object made = gameData;
        if (made == null) {
            made = none;
            try {
                JsonNode data = parse(file.json(SBOFormat.GAME_DATA));
                if (!data.isMissingNode()) made = decode.apply(data);
            } catch (JsonProcessingException | RuntimeException e) {
                logger.warn("Ignoring the unreadable game data of {}: {}", getObjectId(), e.getMessage());
            }
            gameData = made;
        }
        return (T) made;
    }

    public String getObjectId() { return file.id(); }
    public String getObjectName() { return file.name(); }
    /** "block", "item", ... as the file says it. */
    public String getObjectType() { return file.type(); }

    public SBOFormat.Rendering rendering() { return rendering; }

    /** Whether it is about a model (blocks, entities) and not about a texture. */
    public boolean isModelBearing() { return file.isModel(); }

    /** Whether it is about a texture alone (sprite items). */
    public boolean isTextureOnly() { return !file.isModel(); }

    // ---- the model it is about; null for a texture ----

    public ParsedMeshData meshData() { return model == null ? null : model.meshData(); }
    public List<ParsedFaceMapping> faceMappings() { return model == null ? null : model.faceMappings(); }
    public List<ParsedMaterialData> materials() { return model == null ? null : model.materials(); }
    /** The model's own texture, or null. */
    public byte[] defaultTexturePng() { return model == null ? null : model.defaultTextureBytes(); }

    // ---- states ----

    /** In the order of the file; empty when it has none. */
    public List<AssetFile.State> states() { return file.states(); }
    public boolean hasStates() { return !file.states().isEmpty(); }
    /** The state that is shown when none is asked for; null when there are none. */
    public String defaultStateName() { return file.defaultState(); }

    /** The models of a block's states by name, in the order of the file. */
    public Map<String, OMOReader.ReadResult> stateOmoData() { return stateModels; }

    /** A copy of the {@code .omo} of a state, or null. */
    public byte[] stateOmoBytes(String state) {
        return file.isModel() ? bytes(content(state)) : null;
    }

    /** Whether any state has a clip. */
    public boolean hasAnimations() { return file.states().stream().anyMatch(s -> s.clip() != null); }

    /** A copy of the {@code .omanim} of a state, or null. */
    public byte[] clipBytesFor(String state) {
        AssetFile.State s = file.state(state);
        return s == null ? null : bytes(s.clip());
    }

    // ---- pictures, and the models made of them ----

    /** A copy of the {@code .omt} a sprite item is about, or null. */
    public byte[] embeddedOmtBytes() { return file.isModel() ? null : file.content().bytes(); }

    /** A copy of the {@code .omt} of a state, or null. */
    public byte[] stateOmtBytes(String state) {
        return file.isModel() ? null : bytes(content(state));
    }

    /** Whether the sprite or any state's has a model of its own. */
    public boolean hasMesh() { return file.mesh() != null || file.states().stream().anyMatch(s -> s.mesh() != null); }

    /**
     * A copy of the {@code .omo} made of the picture shown in {@code state}, or null. It follows the picture: without a state, or for one
     * nobody declared, it is the default one's; a declared state has exactly its own and never the default one, which is
     * another picture.
     */
    public byte[] meshBytesFor(String state) {
        AssetFile.State declared = state == null || state.isBlank() ? null : file.state(state);
        return bytes(declared == null ? file.mesh() : declared.mesh());
    }

    // ---- what plays on its events ----

    /** Null when there are none. */
    public SoundData sounds() { return file.sounds(); }
    /** Null when there are none. */
    public FxData fx() { return file.fx(); }
    /** A copy of an embedded sample by the name of its entry, or null. */
    public byte[] soundBytesFor(String filename) { return file.sample(filename); }

    private AssetFile.Entry content(String state) {
        AssetFile.State s = file.state(state);
        return s == null ? null : s.content();
    }

    private static byte[] bytes(AssetFile.Entry entry) { return entry == null ? null : entry.bytes(); }
}
