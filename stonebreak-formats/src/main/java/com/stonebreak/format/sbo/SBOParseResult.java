package com.stonebreak.format.sbo;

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
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * An {@code .sbo} that was read: the engine's file ({@link AssetFile}), with what Java computes on taken out of it - the meshes, faces and
 * materials of its models - and the game's own data. It never changes; everything lies in native memory until it is asked for.
 *
 * <p>The game's blocks and items are read by libstonebreak ({@code stonebreak/content.h}), and one of these is a view of such a file.
 *
 * <p>One about a model (blocks) has {@link #meshData}, {@link #faceMappings}, {@link #materials} and maybe
 * {@link #defaultTexturePng}; one about a texture alone (sprite items) has {@link #embeddedOmtBytes} instead.
 */
public final class SBOParseResult {

    private static final Logger logger = LoggerFactory.getLogger(SBOParseResult.class);

    private final AssetFile file;
    /** By state, and the file's own under null; read when one is asked for. */
    private volatile Map<String, OMOReader.ReadResult> models;
    private volatile Object gameData;

    private SBOParseResult(AssetFile file, Object gameData) {
        this.file = file;
        this.gameData = gameData;
    }

    /**
     * A view of a file that is open already.
     *
     * @param gameData what {@link #gameData} answers; never null
     */
    public static SBOParseResult of(AssetFile file, Object gameData) {
        return new SBOParseResult(file, gameData);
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
        SBOParseResult result = new SBOParseResult(file, null);
        try {
            result.models();
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        return result;
    }

    public static SBOParseResult read(Path sbo) throws IOException {
        return read(Files.readAllBytes(sbo), sbo.toString());
    }

    private Map<String, OMOReader.ReadResult> models() {
        Map<String, OMOReader.ReadResult> made = models;
        if (made != null) return made;
        synchronized (this) {
            if (models != null) return models;
            made = new LinkedHashMap<>();
            if (file.isModel()) {
                OMOReader reader = new OMOReader();
                try {
                    OMOReader.ReadResult own = reader.read(file.content().bytes());
                    made.put(null, own);
                    // In the order of the file: the layers of the block texture array are numbered by it.
                    for (AssetFile.State s : file.states()) {
                        made.put(s.name(), s.name().equals(file.defaultState()) ? own : reader.read(s.content().bytes()));
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            models = made;
            return made;
        }
    }

    private OMOReader.ReadResult model() {
        return models().get(null);
    }

    /**
     * What the game makes of its own data ({@link SBOFormat#GAME_DATA}), made once. What {@code decode} cannot read is logged and
     * as good as not there.
     *
     * @param decode gets the data as JSON, never null
     * @param none   for an object without any
     */
    @SuppressWarnings("unchecked")
    public <T> T gameData(Function<String, T> decode, T none) {
        Object made = gameData;
        if (made == null) {
            made = none;
            try {
                String data = file.json(SBOFormat.GAME_DATA);
                if (data != null) made = decode.apply(data);
            } catch (RuntimeException e) {
                logger.warn("Ignoring the unreadable game data of {}: {}", getObjectId(), e.getMessage());
            }
            gameData = made;
        }
        return (T) made;
    }

    /** The engine's file. */
    public AssetFile file() { return file; }

    public String getObjectId() { return file.id(); }
    public String getObjectName() { return file.name(); }
    /** "block", "item", ... as the file says it. */
    public String getObjectType() { return file.type(); }

    /** Whether it is about a model (blocks, entities) and not about a texture. */
    public boolean isModelBearing() { return file.isModel(); }

    /** Whether it is about a texture alone (sprite items). */
    public boolean isTextureOnly() { return !file.isModel(); }

    // ---- the model it is about; null for a texture ----

    public ParsedMeshData meshData() { return file.isModel() ? model().meshData() : null; }
    public List<ParsedFaceMapping> faceMappings() { return file.isModel() ? model().faceMappings() : null; }
    public List<ParsedMaterialData> materials() { return file.isModel() ? model().materials() : null; }
    /** The model's own texture, or null. */
    public byte[] defaultTexturePng() { return file.isModel() ? model().defaultTextureBytes() : null; }

    // ---- states ----

    /** In the order of the file; empty when it has none. */
    public List<AssetFile.State> states() { return file.states(); }
    public boolean hasStates() { return !file.states().isEmpty(); }
    /** The state that is shown when none is asked for; null when there are none. */
    public String defaultStateName() { return file.defaultState(); }

    /** The models of a block's states by name, in the order of the file. */
    public Map<String, OMOReader.ReadResult> stateOmoData() {
        Map<String, OMOReader.ReadResult> states = new LinkedHashMap<>(models());
        states.remove(null);
        return Collections.unmodifiableMap(states);
    }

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
