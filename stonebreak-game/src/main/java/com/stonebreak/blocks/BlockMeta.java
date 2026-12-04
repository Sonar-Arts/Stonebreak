package com.stonebreak.blocks;

import com.stonebreak.blocks.Facing;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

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
 */
public final class BlockMeta {

    /** Separates the payload from the meta. */
    public static final char SEP = '^';
    public static final String FACING = "facing";
    public static final String ANIM = "anim";

    /** Which way an unturned model's front points: Open Mason authors every model facing -Z. */
    public static final Facing AUTHORED_FRONT = Facing.NORTH;

    /** What an anim value may be: an SBO state name (words of identifier characters). */
    private static final Pattern SAFE_VALUE =
            Pattern.compile("(?=.{1,32}$)[A-Za-z0-9_.-]+(?: [A-Za-z0-9_.-]+)*");

    private BlockMeta() {
    }

    /** True when {@code raw} carries a meta segment (and so is a full raw state). */
    public static boolean hasMeta(String raw) {
        return raw != null && raw.indexOf(SEP) >= 0;
    }

    /** The payload part: everything before {@link #SEP}; null when empty. */
    public static String payload(String raw) {
        if (raw == null) return null;
        int sep = raw.indexOf(SEP);
        String p = sep < 0 ? raw : raw.substring(0, sep);
        return p.isEmpty() ? null : p;
    }

    /** The meta part after {@link #SEP}; null when there is none (or it is empty). */
    public static String meta(String raw) {
        if (raw == null) return null;
        int sep = raw.indexOf(SEP);
        if (sep < 0 || sep == raw.length() - 1) return null;
        return raw.substring(sep + 1);
    }

    /**
     * {@code raw} as a WHOLE raw state: always carries {@link #SEP}, so applied with {@code World.setBlockStateAt}
     * it replaces the cell's meta even when it has none ({@code "^"} = no state at all, {@code "x^"} = payload x,
     * no meta). What echoes and state presets that mean "exactly this" must use.
     */
    public static String whole(String raw) {
        if (raw == null) return String.valueOf(SEP);
        return hasMeta(raw) ? raw : raw + SEP;
    }

    /** {@code payload} with {@code meta} attached; null when both are empty. */
    public static String compose(String payload, String meta) {
        boolean noPayload = payload == null || payload.isEmpty();
        if (meta == null || meta.isEmpty()) {
            return noPayload ? null : payload;
        }
        return (noPayload ? "" : payload) + SEP + meta;
    }

    /** {@code raw}'s meta on a new payload (a block system rewriting its own state). */
    public static String withPayload(String raw, String newPayload) {
        return compose(payload(newPayload), meta(raw));
    }

    /** One meta value, or null. */
    public static String get(String raw, String key) {
        String meta = meta(raw);
        if (meta == null) return null;
        for (String pair : meta.split(",")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(key)) {
                String v = pair.substring(eq + 1);
                return v.isEmpty() ? null : v;
            }
        }
        return null;
    }

    /** {@code raw} with {@code key} set to {@code value} (null removes it); other keys keep their order. */
    public static String with(String raw, String key, String value) {
        Map<String, String> pairs = parse(meta(raw));
        if (value == null) {
            pairs.remove(key);
        } else {
            pairs.put(key, value);
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : pairs.entrySet()) {
            if (!sb.isEmpty()) sb.append(',');
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return compose(payload(raw), sb.toString());
    }

    private static Map<String, String> parse(String meta) {
        Map<String, String> pairs = new LinkedHashMap<>();
        if (meta == null) return pairs;
        for (String pair : meta.split(",")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && eq < pair.length() - 1) {
                pairs.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
        return pairs;
    }

    // ---- facing ----------------------------------------------------------------------------------

    /** The stored facing, or null when the cell has none (the authored SOUTH). */
    public static Facing facing(String raw) {
        String v = get(raw, FACING);
        if (v == null) return null;
        for (Facing f : Facing.values()) {
            if (f.name().equals(v)) return f;
        }
        return null;
    }

    /** Quarter turns about +Y the stored facing asks for; 0 without one. */
    public static int quarterTurns(String raw) {
        return turnsOf(facing(raw));
    }

    /**
     * Quarter turns about +Y (JOML {@code rotateY}, as the stamps and the renderer turn) that bring the authored
     * front ({@link #AUTHORED_FRONT}) round to {@code front}; 0 for null. THE conversion from a stored facing.
     */
    public static int turnsOf(Facing front) {
        return front == null ? 0 : Math.floorMod(front.quarterTurns() - AUTHORED_FRONT.quarterTurns(), 4);
    }

    /** The front a model turned {@code quarterTurns} points along (inverse of {@link #turnsOf}). */
    public static Facing frontOf(int quarterTurns) {
        return Facing.ofQuarterTurns(AUTHORED_FRONT.quarterTurns() + quarterTurns);
    }

    /** {@code raw} with its front toward {@code facing}; the authored front (or null) is stored as no facing at all. */
    public static String withFacing(String raw, Facing facing) {
        return with(raw, FACING, turnsOf(facing) == 0 ? null : facing.name());
    }

    // ---- animation state -------------------------------------------------------------------------

    /** The animation state the server set, or null. */
    public static String anim(String raw) {
        return get(raw, ANIM);
    }

    /** True when {@code name} can be stored as an anim value. */
    public static boolean isValidAnim(String name) {
        return name != null && SAFE_VALUE.matcher(name).matches();
    }

    /** @throws IllegalArgumentException for a name {@link #isValidAnim} refuses */
    public static String withAnim(String raw, String anim) {
        if (anim != null && !isValidAnim(anim)) {
            throw new IllegalArgumentException("not a storable animation state: '" + anim + "'");
        }
        return with(raw, ANIM, anim);
    }
}
