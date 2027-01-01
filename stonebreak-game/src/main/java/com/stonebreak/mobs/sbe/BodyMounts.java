package com.stonebreak.mobs.sbe;

import com.openmason.engine.cenda.NativeApi;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.SocketSet;
import com.stonebreak.abi.FiguresAbi;
import com.stonebreak.abi.FiguresAbi.sbg_garment;
import com.stonebreak.abi.FiguresAbi.sbg_hung;
import com.stonebreak.abi.FiguresAbi.sbg_mount;
import com.stonebreak.abi.FiguresAbi.sbg_mount_point;
import com.stonebreak.abi.FiguresAbi.sbg_outfit;
import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.Figures;
import com.stonebreak.items.ItemType;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What hangs on one body's sockets (#459): hats, hair, earrings, a goblin's weapon, the held object. Each MOUNT is a
 * two-sided attachment (cenda/socket.h): a host socket by name, an {@code offset}
 * on it and the item's own {@code attach} point ({@code item frame = socket · offset · attach⁻¹}), plus named item
 * POINTS in item space (a torch's flame, a rod's tip, a staff's head). One mount per name; a mount without a visual is
 * not drawn by the attachment pass (the held object, which the held-item pass draws).
 *
 * <p>It also holds the body's GARMENTS ({@link Garment}): skinned clothing that is not hung on a socket but posed with
 * the wearer's own skeleton (the player outfit's shirt, jacket, trousers, ...), and the covered-skin vertex groups
 * they hide on the body ({@link #hiddenGroups()}). Every pass that draws the body draws its garments
 * ({@code GarmentRenderer}).
 *
 * <p>libstonebreak keeps and resolves all of it ({@code sbg_worn}, {@code stonebreak/figures.h}); the records here show what is there. Owned by its body
 * ({@link MountHost}); any thread may change it, the render thread resolves it.
 */
public final class BodyMounts {

    /**
     * One mount.
     *
     * @param name   unique per body (case-insensitive): a look slot ({@code hat}), a socket, {@code held}
     * @param socket the host socket it hangs on
     * @param visual what the attachment pass draws there; null = drawn elsewhere (the held object)
     * @param offset on the socket (null = identity)
     * @param attach the item's attach point, item space (null = its origin)
     * @param points named item points, item space (insertion order kept)
     */
    public record Mount(String name, String socket, AttachmentVisual visual, Matrix4fc offset, Matrix4fc attach,
                        Map<String, Matrix4fc> points) {
        public Mount {
            points = points == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(points));
            offset = offset == null ? null : new Matrix4f(offset);
            attach = attach == null ? null : new Matrix4f(attach);
        }

        /** A mount of {@code visual} straight on {@code socket}, named after it. */
        public static Mount on(String socket, AttachmentVisual visual) {
            return new Mount(socket, socket, visual, null, null, null);
        }
    }

    /**
     * A skinned garment the body wears.
     *
     * @param name    unique per body (case-insensitive): its look slot ({@code jacket})
     * @param asset   the garment model: a skinned mesh over a skeleton whose bones match the wearer's by id or name
     * @param variant its appearance variant
     * @param hides   the body's vertex groups it covers ({@code covered_jacket}), hidden while it is worn
     */
    public record Garment(String name, EntityAsset asset, String variant, Set<String> hides) {
        public Garment {
            hides = hides == null ? Set.of() : Set.copyOf(hides);
        }
    }

    /** All of it at one time; {@code outfit} is its {@code sbg_outfit}. */
    private record Now(MemorySegment outfit, int version, int garmentsVersion, List<Mount> mounts, List<Garment> garments, Set<String> hidden,
                       boolean visuals) {
    }

    private final MemorySegment worn;
    /** What the numbers of the native side stand for, so that a record somebody put here comes back. */
    private Map<Long, Mount> mountsByNumber = new HashMap<>();
    private Map<Long, Garment> garmentsByNumber = new HashMap<>();
    private volatile Now now;

    // Render-thread state.
    private List<Mount> bound = List.of();
    private final MemorySegment hung = sbg_hung.allocate(Arena.ofAuto());

    public BodyMounts() {
        MemorySegment made = FiguresAbi.sbg_worn_create();
        if (made.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        worn = made.reinterpret(Arena.ofAuto(), FiguresAbi::sbg_worn_destroy);
    }

    /** {@code sbg_worn*}; it goes with this object. */
    public MemorySegment handle() {
        return worn;
    }

    private static long check(long number) {
        if (number == GameAbi.SBG_ERROR) throw new IllegalStateException(GameLibrary.error());
        return number;
    }

    /** Sets (or replaces, by name) a mount. */
    public synchronized void put(Mount mount) {
        try (Scratch s = Scratch.open()) {
            MemorySegment m = s.bytes(sbg_mount.BYTES).fill((byte) 0);
            sbg_mount.set_name(m, s.of(mount.name()));
            sbg_mount.set_socket(m, s.of(mount.socket()));
            sbg_mount.set_offset(m, NativeMatrices.of(s, mount.offset()));
            sbg_mount.set_attach(m, NativeMatrices.of(s, mount.attach()));
            MemorySegment points = s.bytes(sbg_mount_point.BYTES * Math.max(1, mount.points().size()));
            int i = 0;
            for (Map.Entry<String, Matrix4fc> p : mount.points().entrySet()) {
                MemorySegment at = points.asSlice(sbg_mount_point.BYTES * i++, sbg_mount_point.BYTES);
                sbg_mount_point.set_name(at, s.of(p.getKey()));
                at.asSlice(sbg_mount_point.at, 64).copyFrom(NativeMatrices.of(s, p.getValue()));
            }
            sbg_mount.set_points(m, points);
            sbg_mount.set_point_count(m, i);
            switch (mount.visual()) {
                case AttachmentVisual.Model v -> {
                    sbg_mount.set_shows(m, FiguresAbi.SBG_SHOWS_FIGURE);
                    sbg_mount.set_figure(m, Figures.of(v.asset()));
                    sbg_mount.set_look(m, s.of(v.variant()));
                }
                case AttachmentVisual.Item v -> {
                    sbg_mount.set_shows(m, FiguresAbi.SBG_SHOWS_ITEM);
                    sbg_mount.set_item(m, v.type().getId());
                    sbg_mount.set_look(m, s.of(v.state()));
                }
                case null -> sbg_mount.set_shows(m, FiguresAbi.SBG_SHOWS_NOTHING);
            }
            mountsByNumber.put(check(FiguresAbi.sbg_worn_hang(worn, m)), mount);
        }
    }

    /** Removes mount {@code name}; true when there was one. */
    public boolean remove(String name) {
        try (Scratch s = Scratch.open()) {
            return GameLibrary.check(FiguresAbi.sbg_worn_unhang(worn, s.of(name))) != 0;
        }
    }

    /** Removes every mount and garment; true when there was any. */
    public boolean clear() {
        return GameLibrary.check(FiguresAbi.sbg_worn_clear(worn)) != 0;
    }

    /** Puts on (or replaces, by name) a garment. */
    public synchronized void putGarment(Garment garment) {
        try (Scratch s = Scratch.open()) {
            MemorySegment g = s.bytes(sbg_garment.BYTES).fill((byte) 0);
            sbg_garment.set_name(g, s.of(garment.name()));
            sbg_garment.set_figure(g, Figures.of(garment.asset()));
            sbg_garment.set_look(g, s.of(garment.variant()));
            sbg_garment.set_hides(g, texts(s, garment.hides()));
            sbg_garment.set_hide_count(g, garment.hides().size());
            garmentsByNumber.put(check(FiguresAbi.sbg_worn_put_on(worn, g)), garment);
        }
    }

    static MemorySegment texts(Scratch s, Set<String> texts) {
        MemorySegment all = s.bytes(ValueLayout.ADDRESS.byteSize() * Math.max(1, texts.size()));
        int i = 0;
        for (String text : texts) all.setAtIndex(ValueLayout.ADDRESS, i++, s.of(text));
        return all;
    }

    /** Takes off garment {@code name}; true when it was worn. */
    public boolean removeGarment(String name) {
        try (Scratch s = Scratch.open()) {
            return GameLibrary.check(FiguresAbi.sbg_worn_take_off(worn, s.of(name))) != 0;
        }
    }

    /** Hot reload: every mount and garment made of a file that changed uses the new model from now on. */
    public void renew() {
        GameLibrary.check(FiguresAbi.sbg_worn_renew(worn, Figures.content()));
        heldKey = null;
    }

    // ── what is there ───────────────────────────────────────────────────────

    private Now now() {
        Now n = now;
        return n != null && n.version == FiguresAbi.sbg_worn_version(worn) ? n : read();
    }

    private synchronized Now read() {
        MemorySegment kept = FiguresAbi.sbg_worn_now(worn);
        if (kept.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        MemorySegment all = kept.reinterpret(sbg_outfit.BYTES, Arena.ofAuto(), FiguresAbi::sbg_outfit_drop);
        int version = sbg_outfit.get_version(all), garmentsVersion = sbg_outfit.get_garments_version(all);
        Now old = now;
        if (old != null && old.version == version) return old;

        Map<Long, Mount> mounts = new LinkedHashMap<>();
        MemorySegment rows = sbg_outfit.get_mounts(all).reinterpret(sbg_mount.BYTES * sbg_outfit.get_mount_count(all));
        boolean visuals = false;
        for (long at = 0; at < rows.byteSize(); at += sbg_mount.BYTES) {
            MemorySegment row = rows.asSlice(at, sbg_mount.BYTES);
            long number = sbg_mount.get_number(row);
            Mount known = mountsByNumber.get(number);
            mounts.put(number, known != null ? known : mount(row));
            visuals |= sbg_mount.get_shows(row) != FiguresAbi.SBG_SHOWS_NOTHING;
        }
        List<Garment> garments;
        Set<String> hidden;
        if (old != null && old.garmentsVersion == garmentsVersion) {
            garments = old.garments;
            hidden = old.hidden;
        } else {
            Map<Long, Garment> by = new LinkedHashMap<>();
            rows = sbg_outfit.get_garments(all).reinterpret(sbg_garment.BYTES * sbg_outfit.get_garment_count(all));
            for (long at = 0; at < rows.byteSize(); at += sbg_garment.BYTES) {
                MemorySegment row = rows.asSlice(at, sbg_garment.BYTES);
                long number = sbg_garment.get_number(row);
                Garment known = garmentsByNumber.get(number);
                by.put(number, known != null ? known : garment(row));
            }
            garmentsByNumber = by;
            garments = List.copyOf(by.values());
            hidden = Set.copyOf(texts(sbg_outfit.get_hidden(all), sbg_outfit.get_hidden_count(all)));
        }
        mountsByNumber = mounts;
        return now = new Now(all, version, garmentsVersion, List.copyOf(mounts.values()), garments, hidden, visuals);
    }

    private static List<String> texts(MemorySegment all, int count) {
        List<String> out = new ArrayList<>(count);
        MemorySegment pointers = all.reinterpret(ValueLayout.ADDRESS.byteSize() * count);
        for (int i = 0; i < count; i++) out.add(NativeApi.text(pointers.getAtIndex(ValueLayout.ADDRESS, i)));
        return out;
    }

    private static EntityAsset asset(MemorySegment figure) {
        FiguresAbi.sbg_figure_keep(figure);
        return Figures.view(figure);
    }

    private static Matrix4fc matrix(MemorySegment at) {
        return at.equals(MemorySegment.NULL) ? null : NativeMatrices.read(at.reinterpret(64), 0, new Matrix4f());
    }

    private static Mount mount(MemorySegment row) {
        String look = NativeApi.text(sbg_mount.get_look(row));
        AttachmentVisual visual = switch (sbg_mount.get_shows(row)) {
            case FiguresAbi.SBG_SHOWS_FIGURE -> new AttachmentVisual.Model(asset(sbg_mount.get_figure(row)), look);
            case FiguresAbi.SBG_SHOWS_ITEM -> new AttachmentVisual.Item(ItemType.getById(sbg_mount.get_item(row)), look);
            default -> null;
        };
        Map<String, Matrix4fc> points = new LinkedHashMap<>();
        int count = sbg_mount.get_point_count(row);
        MemorySegment all = sbg_mount.get_points(row).reinterpret(sbg_mount_point.BYTES * count);
        for (int i = 0; i < count; i++) {
            MemorySegment p = all.asSlice(sbg_mount_point.BYTES * i, sbg_mount_point.BYTES);
            points.put(NativeApi.text(sbg_mount_point.get_name(p)), NativeMatrices.read(p, sbg_mount_point.at, new Matrix4f()));
        }
        return new Mount(NativeApi.text(sbg_mount.get_name(row)), NativeApi.text(sbg_mount.get_socket(row)), visual, matrix(sbg_mount.get_offset(row)),
            matrix(sbg_mount.get_attach(row)), points);
    }

    private static Garment garment(MemorySegment row) {
        return new Garment(NativeApi.text(sbg_garment.get_name(row)), asset(sbg_garment.get_figure(row)), NativeApi.text(sbg_garment.get_look(row)),
            Set.copyOf(texts(sbg_garment.get_hides(row), sbg_garment.get_hide_count(row))));
    }

    /** The garments worn, in the order they were put on (drawn in this order). */
    public List<Garment> garments() {
        return now().garments;
    }

    /** Garment {@code name}, or null. */
    public Garment garment(String name) {
        for (Garment g : garments()) {
            if (g.name().equalsIgnoreCase(name)) return g;
        }
        return null;
    }

    /**
     * The body's vertex groups the worn garments cover (the union of their {@link Garment#hides}): the same
     * immutable instance until the garments change, so a body appearance given it every frame never re-resolves.
     */
    public Set<String> hiddenGroups() {
        return now().hidden;
    }

    /** The current mounts. */
    public List<Mount> list() {
        return now().mounts;
    }

    /** The mount named {@code name}, or null. */
    public Mount get(String name) {
        for (Mount m : list()) {
            if (m.name().equalsIgnoreCase(name)) return m;
        }
        return null;
    }

    /** Whether any mount has a visual for the attachment pass. */
    public boolean hasVisuals() {
        return now().visuals;
    }

    /** What the held mount was last set from (the held-item pass's own bookkeeping), or null. */
    private volatile Object heldKey;

    public Object heldKey() {
        return heldKey;
    }

    public void setHeldKey(Object key) {
        heldKey = key;
    }

    // ── where it is ─────────────────────────────────────────────────────────

    /**
     * Render thread: resolves every mount on {@code palette} (the host posed into it; {@code sockets} = the host's
     * set; {@code pre}/{@code root} as {@link SocketSet#frame}). Returns the mounts in resolve order: their frames
     * stay valid by that index until the next resolve.
     */
    public List<Mount> resolve(SocketSet sockets, JointPalette palette, Matrix4fc pre, Matrix4fc root) {
        Now n = now();
        hung.fill((byte) 0); // nothing, if the call fails
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(FiguresAbi.sbg_worn_resolve(worn, n.outfit, sockets.nativeHandle(), palette == null ? MemorySegment.NULL : palette.nativeSkin(),
                palette == null ? 0 : palette.count(), NativeMatrices.of(s, pre), NativeMatrices.of(s, root), hung));
        }
        return bound = n.mounts;
    }

    private boolean resolved(int index) {
        return index >= 0 && index < sbg_hung.get_mounts(hung)
            && sbg_hung.get_valid(hung).reinterpret(index + 1L).get(ValueLayout.JAVA_BYTE, index) != 0;
    }

    /** Mount {@code index}'s item frame from the last resolve, or null when it did not resolve. */
    public Matrix4f frame(int index, Matrix4f dest) {
        return resolved(index) ? NativeMatrices.read(sbg_hung.get_frames(hung).reinterpret(64L * (index + 1)), 64L * index, dest) : null;
    }

    /** The position of point {@code name} of mount {@code index} from the last resolve, or null. */
    public Vector3f pointPosition(int index, String name, Vector3f dest) {
        if (!resolved(index)) return null;
        int point = sbg_hung.get_first_point(hung).reinterpret(4L * (index + 1)).getAtIndex(ValueLayout.JAVA_INT, index);
        for (String known : bound.get(index).points().keySet()) {
            if (known.equalsIgnoreCase(name)) {
                MemorySegment at = sbg_hung.get_points(hung).reinterpret(64L * (point + 1));
                long o = 64L * point;
                return dest.set(at.get(ValueLayout.JAVA_FLOAT, o + 48), at.get(ValueLayout.JAVA_FLOAT, o + 52), at.get(ValueLayout.JAVA_FLOAT, o + 56));
            }
            point++;
        }
        return null;
    }

    /** Index of mount {@code name} in the last resolve, or -1. */
    public int indexOf(String name) {
        List<Mount> b = bound;
        for (int i = 0; i < b.size(); i++) {
            if (b.get(i).name().equalsIgnoreCase(name)) return i;
        }
        return -1;
    }
}
