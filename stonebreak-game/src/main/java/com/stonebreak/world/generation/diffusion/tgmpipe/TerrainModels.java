package com.stonebreak.world.generation.diffusion.tgmpipe;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_model_choice;
import com.stonebreak.abi.TerrainModelAbi.sbg_model_ref;
import com.stonebreak.world.generation.TerrainModelRef;

import java.lang.foreign.MemorySegment;

/**
 * Which terrain models are on this machine: {@code sbg_model_ref_of} of libstonebreak, which also decides which one a world runs
 * ({@link TGMPipe#useWorldModel}). Only looks at files.
 *
 * <p>{@code -Dstonebreak.tgmpipe.model} names the model NEW worlds get (and the terrain mapper previews); saved worlds keep theirs, unless
 * {@code -Dstonebreak.tgmpipe.forceModel=true} (dev A/B).
 */
public final class TerrainModels {

    private TerrainModels() {
    }

    /** The identity new worlds record. */
    public static TerrainModelRef current() {
        return refOf(null);
    }

    /** The identity of the model folder {@code path} (relative to the model's project, or absolute) as it is on disk now. */
    public static TerrainModelRef refOf(String path) {
        try (Scratch s = Scratch.open()) {
            MemorySegment ref = s.bytes(sbg_model_ref.BYTES);
            GameLibrary.check(TerrainModelAbi.sbg_model_ref_of(ModelHost.model(), s.of(path), ref));
            return new TerrainModelRef(NativeApi.text(sbg_model_ref.get_path(ref)), NativeApi.text(sbg_model_ref.get_content_id(ref)));
        }
    }

    /**
     * Which model a world runs, and what the player must be told.
     *
     * @param path    the model folder to run (relative to the model's project, or absolute)
     * @param matches true when that is the world's own model
     * @param notice  a message for the player when it is not (null otherwise)
     */
    public record Choice(String path, boolean matches, String notice) {

        static Choice read(MemorySegment choice) {
            return new Choice(NativeApi.text(sbg_model_choice.get_path(choice)), sbg_model_choice.get_own(choice) != 0,
                NativeApi.text(sbg_model_choice.get_notice(choice)));
        }
    }
}
