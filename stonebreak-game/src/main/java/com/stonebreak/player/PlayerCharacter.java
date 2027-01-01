package com.stonebreak.player;

import com.openmason.engine.character.CharacterDefinition;
import com.openmason.engine.entity.model.EntityAsset;
import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.FiguresAbi.sbg_measures;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.Figures;
import com.stonebreak.mobs.sbe.GameSbeAssets;

import java.lang.foreign.MemorySegment;
import java.util.Optional;

/**
 * The player character (Stonebreak #456): the data asset every player figure is built from - the local body, the
 * first-person view, other players, decoys, previews - in the way Unreal pairs a Character with its data asset. It is
 * {@code SB_Player.sbe}: a re-rigged humanoid whose bones are its skeleton, carrying its {@code .omchar} character
 * definition (SBE 1.7: role map, reference pose, limits, chains, sockets, metrics; made in Open Mason's Character
 * workspace).
 *
 * <p>Proportions come from the asset: the eye height, height, hip height and width are the character's metrics, so
 * the camera, reach and sight origins, name tags, battle framing and fallback figures follow the model. The COLLISION
 * box is not a proportion but a gameplay constant ({@link PlayerConstants#PLAYER_WIDTH} x
 * {@link PlayerConstants#PLAYER_HEIGHT}; {@code HitboxMatchesModelTest} keeps it consistent with the model).
 *
 * <p>Loaded once, on first use, on any thread (the integrated server reads the eye height too). There is no literal
 * fallback: an asset without a character definition that fits its skeleton fails loudly.
 */
public final class PlayerCharacter {

    /** The player asset's object id (SBE {@code objectId}). */
    public static final String ASSET_ID = "stonebreak:Player";
    /** Its game resource path. */
    public static final String ASSET_PATH = "/sbe/Mobs/SB_Player.sbe";

    private static volatile PlayerCharacter instance;

    static {
        com.stonebreak.assets.AssetCaches.onReload(com.stonebreak.assets.AssetCaches.From.MODELS, () -> instance = null);
    }

    private final EntityAsset asset;
    private final float eyeHeight, height, hipHeight, width;
    private volatile CharacterDefinition definition;

    private PlayerCharacter(EntityAsset asset, MemorySegment measures) {
        this.asset = asset;
        this.eyeHeight = sbg_measures.get_eyes(measures);
        this.height = sbg_measures.get_height(measures);
        this.hipHeight = sbg_measures.get_hips(measures);
        this.width = sbg_measures.get_width(measures);
    }

    /** The player character (loaded on first use). */
    public static PlayerCharacter get() {
        PlayerCharacter c = instance;
        if (c == null) {
            synchronized (PlayerCharacter.class) {
                c = instance;
                if (c == null) {
                    c = load(GameSbeAssets.load(ASSET_PATH));
                    instance = c;
                }
            }
        }
        return c;
    }

    /** A player character over {@code asset} (libstonebreak checks its embedded definition against its skeleton). */
    static PlayerCharacter load(EntityAsset asset) {
        try (Scratch s = Scratch.open()) {
            MemorySegment measures = s.bytes(sbg_measures.BYTES);
            GameLibrary.check(FiguresAbi.sbg_figure_measures(Figures.of(asset), measures));
            return new PlayerCharacter(asset, measures);
        }
    }

    public EntityAsset asset() {
        return asset;
    }

    /** The character definition as the engine's Java reads it (roles, reference pose, limits, chains, sockets, metrics). */
    public CharacterDefinition definition() {
        CharacterDefinition d = definition;
        if (d == null) {
            synchronized (this) {
                d = definition;
                if (d == null) {
                    try {
                        definition = d = CharacterDefinition.read(asset.character());
                    } catch (java.io.IOException e) {
                        throw new IllegalStateException(ASSET_PATH + ": unreadable character definition", e);
                    }
                }
            }
        }
        return d;
    }

    /** Eyes above the feet (the camera, reach and sight origin). */
    public float eyeHeight() {
        return eyeHeight;
    }

    /** Top of the head above the feet. */
    public float height() {
        return height;
    }

    /** Hips above the feet. */
    public float hipHeight() {
        return hipHeight;
    }

    /** Shoulder-to-shoulder width. */
    public float width() {
        return width;
    }

    /** A named socket ({@code grip_r}, {@code grip_l}, {@code head}, {@code eyes}, {@code back}, or custom). */
    public Optional<CharacterDefinition.Socket> socket(String name) {
        return definition().sockets().stream().filter(s -> s.name().equals(name)).findFirst();
    }
}
