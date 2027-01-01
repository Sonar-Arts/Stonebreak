package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockType;

import com.openmason.engine.model.Facing;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenStalagmiteState(int size, boolean hanging, Facing facing) {

    public static final String STATE_PREFIX = "stalagmite:";
    private static final String SBO_STATE_PREFIX = "Stalagmite";

    public FrozenStalagmiteState {
        size = Math.max(1, Math.min(FrozenStalagmite.MAX_SIZE, size));
        facing = facing == null ? FrozenBlockMeta.AUTHORED_FRONT : facing;
    }

    public static FrozenStalagmiteState parse(String raw) {
        if (raw == null) {
            return new FrozenStalagmiteState(1, false, FrozenBlockMeta.AUTHORED_FRONT);
        }
        if (raw.startsWith(STATE_PREFIX)) {
            int size = 1;
            boolean hanging = false;
            Facing facing = FrozenBlockMeta.AUTHORED_FRONT;
            for (String pair : raw.substring(STATE_PREFIX.length()).split(";")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                String key = pair.substring(0, eq).trim();
                String value = pair.substring(eq + 1).trim();
                switch (key) {
                    case "size" -> {
                        try {
                            size = Integer.parseInt(value);
                        } catch (NumberFormatException ignored) {
                            size = 1;
                        }
                    }
                    case "hanging" -> hanging = Boolean.parseBoolean(value);
                    case "facing" -> facing = Facing.parse(value, FrozenBlockMeta.AUTHORED_FRONT);
                    default -> { /* forward-compat */ }
                }
            }
            return new FrozenStalagmiteState(size, hanging, facing);
        }
        if (raw.length() == SBO_STATE_PREFIX.length() + 1 && raw.startsWith(SBO_STATE_PREFIX)) {
            int size = raw.charAt(SBO_STATE_PREFIX.length()) - '0';
            if (size >= 1 && size <= FrozenStalagmite.MAX_SIZE) {
                return new FrozenStalagmiteState(size, false, FrozenBlockMeta.AUTHORED_FRONT);
            }
        }
        return new FrozenStalagmiteState(1, false, FrozenBlockMeta.AUTHORED_FRONT);
    }

    /** The SBO state whose model this size draws. */
    public String sboStateName() {
        return SBO_STATE_PREFIX + size;
    }

    /** +1 when the stalagmite extends upward from its anchor, −1 when it hangs down. */
    public int direction() {
        return hanging ? -1 : 1;
    }

    public FrozenStalagmiteState withSize(int newSize) {
        return new FrozenStalagmiteState(newSize, hanging, facing);
    }

    public String toStateString() {
        return STATE_PREFIX + "size=" + size + ";hanging=" + hanging + ";facing=" + facing.name();
    }

    /**
     * State written at placement: hanging when the underside of a block was clicked, turned to
     * face the way the placer is looking.
     */
    public static FrozenStalagmiteState placed(boolean hanging, float lookX, float lookZ) {
        return new FrozenStalagmiteState(1, hanging, Facing.fromLook(lookX, lookZ));
    }
}
