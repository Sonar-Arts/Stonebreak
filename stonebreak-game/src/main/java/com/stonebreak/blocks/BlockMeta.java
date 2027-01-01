package com.stonebreak.blocks;

import com.stonebreak.abi.BlocksAbi;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.Scratch;
import com.openmason.engine.model.Facing;


/**
 * The block-meta segment of a cell's state string: data every block can carry beside its own
 * state, owned by the world rather than by the block's subsystem.
 *
 * <p>Format: {@code <payload>^<key>=<value>,<key>=<value>} - the payload is whatever the block's
 * own system writes ({@code chest:grid=...}, {@code furnace:state=Lit;...}, or nothing), the part
 * after {@link #SEP} is the meta. Keys today:
 * <ul>
 *   <li>{@code facing} - which way the block's front points, for blocks whose SBO sets
 *       {@code gameProperties.facing} ({@link SboFacing}). The authored front is -Z
 *       ({@link #AUTHORED_FRONT}: Open Mason models face -Z); absent = unturned.</li>
 *   <li>{@code anim} - the SBO state an animated block shows. Server-owned and always replicated
 *       ({@code World.setBlockAnimState}); the animated block renderer plays its clip.</li>
 * </ul>
 *
 * <p>{@code World.getBlockStateAt} hands block code the payload only, and a payload write keeps
 * the cell's meta, so no subsystem ever parses or drops it. Transport (state echoes, cube streams,
 * saves) carries the whole string: a string that contains {@link #SEP} is the full raw state and
 * replaces the cell's meta when applied. {@code ^} never appears in a payload (item tokens and
 * every state format use {@code : | ; =} and identifiers only).
 *
 * <p>The rules are libstonebreak's ({@code stonebreak/blocks.h}, {@code block_state.cpp}).
 */
public final class BlockMeta {

    /** Separates the payload from the meta. */
    public static final char SEP = '^';
    public static final String FACING = "facing";
    public static final String ANIM = "anim";

    /** Which way an unturned model's front points: every model is authored facing -Z (0 quarter turns). */
    public static final Facing AUTHORED_FRONT = Facing.NORTH;

    private BlockMeta() {
    }

    /** True when {@code raw} carries a meta segment (and so is a full raw state). */
    public static boolean hasMeta(String raw) {
        return raw != null && raw.indexOf(SEP) >= 0;
    }

    /** The payload part: everything before {@link #SEP}; null when empty. */
    public static String payload(String raw) {
        if (raw == null) return null;
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> BlocksAbi.sbg_state_payload(s.of(raw), out, cap));
        }
    }

    /** The meta part after {@link #SEP}; null when there is none (or it is empty). */
    public static String meta(String raw) {
        if (raw == null) return null;
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> BlocksAbi.sbg_state_meta(s.of(raw), out, cap));
        }
    }

    /**
     * {@code raw} as a WHOLE raw state: always carries {@link #SEP}, so applied with {@code World.setBlockStateAt}
     * it replaces the cell's meta even when it has none ({@code "^"} = no state at all, {@code "x^"} = payload x,
     * no meta). What echoes and state presets that mean "exactly this" must use.
     */
    public static String whole(String raw) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> BlocksAbi.sbg_state_whole(s.of(raw), out, cap));
        }
    }

    /** {@code payload} with {@code meta} attached; null when both are empty. */
    public static String compose(String payload, String meta) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> BlocksAbi.sbg_state_compose(s.of(payload), s.of(meta), out, cap));
        }
    }

    /** {@code raw}'s meta on a new payload (a block system rewriting its own state). */
    public static String withPayload(String raw, String newPayload) {
        return compose(payload(newPayload), meta(raw));
    }

    /** One meta value, or null. */
    public static String get(String raw, String key) {
        if (raw == null) return null;
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> BlocksAbi.sbg_state_get(s.of(raw), s.of(key), out, cap));
        }
    }

    /** {@code raw} with {@code key} set to {@code value} (null removes it); other keys keep their order. */
    public static String with(String raw, String key, String value) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> BlocksAbi.sbg_state_with(s.of(raw), s.of(key), s.of(value), out, cap));
        }
    }

    // ---- facing ----------------------------------------------------------------------------------

    /** The stored facing, or null when the cell has none (the authored front). */
    public static Facing facing(String raw) {
        if (raw == null) return null;
        try (Scratch s = Scratch.open()) {
            int facing = BlocksAbi.sbg_state_facing(s.of(raw));
            return facing < 0 ? null : Facing.ofQuarterTurns(facing);
        }
    }

    /** Quarter turns about +Y the stored facing asks for ({@link Facing#quarterTurns()}); 0 without one. */
    public static int quarterTurns(String raw) {
        Facing f = facing(raw);
        return f == null ? 0 : f.quarterTurns();
    }

    /** {@code raw} with its front toward {@code facing}; the authored front (or null) is stored as no facing at all. */
    public static String withFacing(String raw, Facing facing) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> BlocksAbi.sbg_state_with_facing(s.of(raw), facing == null ? GameAbi.SBG_NONE : facing.quarterTurns(), out, cap));
        }
    }

    // ---- animation state -------------------------------------------------------------------------

    /** The animation state the server set, or null. */
    public static String anim(String raw) {
        return get(raw, ANIM);
    }

    /** True when {@code name} can be stored as an anim value. */
    public static boolean isValidAnim(String name) {
        try (Scratch s = Scratch.open()) {
            return BlocksAbi.sbg_state_storable(s.of(name)) != 0;
        }
    }

    /** @throws IllegalArgumentException for a name {@link #isValidAnim} refuses */
    public static String withAnim(String raw, String anim) {
        if (anim != null && !isValidAnim(anim)) {
            throw new IllegalArgumentException("not a storable animation state: '" + anim + "'");
        }
        return with(raw, ANIM, anim);
    }
}
