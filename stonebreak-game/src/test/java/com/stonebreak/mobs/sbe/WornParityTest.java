package com.stonebreak.mobs.sbe;

import com.openmason.engine.character.CharacterDefinition;
import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.entity.model.EntityGeometry;
import com.openmason.engine.rig.JointPalette;
import com.openmason.engine.rig.RigPoser;
import com.openmason.engine.rig.SocketSet;
import com.stonebreak.assets.Figures;
import com.stonebreak.assets.GameAssets;
import com.stonebreak.frozen.FrozenBodyMounts;
import com.stonebreak.frozen.FrozenClothing;
import com.stonebreak.frozen.FrozenCoveredSkin;
import com.stonebreak.items.ItemType;
import com.stonebreak.player.PlayerCharacter;
import com.stonebreak.player.appearance.AppearanceMounts;
import com.stonebreak.player.appearance.CosmeticCatalog;
import com.stonebreak.player.appearance.CoveredSkin;
import com.stonebreak.player.appearance.PlayerAppearance;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What bodies wear and carry in libstonebreak against the Java it replaced: what is there, in which order, and where, to the last bit. */
class WornParityTest {

    private static final String[] MODELS = {Clothing.PIRATE_HAT, Clothing.BANDANA, Clothing.GOLD_EARRING};
    private static final String[] SOCKETS = {"Hatzone", "hair", "EARRING", "grip_r", "grip_l", "back", "nowhere"};
    private static final String[] NAMES = {"hat", "HAT", "hair", "held", "Held", "earring", "jacket", "Jacket", "shirt"};

    private static Matrix4f matrix(Random r) {
        return new Matrix4f().translate(r.nextFloat() - 0.5f, r.nextFloat() - 0.5f, r.nextFloat() - 0.5f).rotateXYZ(r.nextFloat() * 6, r.nextFloat() * 6, r.nextFloat() * 6)
            .scale(0.5f + r.nextFloat());
    }

    private static JointPalette pose(EntityGeometry g, Random r) {
        float[] locals = new float[g.rig().jointCount() * 9];
        for (int j = 0; j < g.rig().jointCount(); j++) {
            var joint = g.rig().joints().get(j);
            for (int c = 0; c < 3; c++) {
                locals[j * 9 + c] = joint.pos().get(c);
                locals[j * 9 + 3 + c] = joint.rotDeg().get(c) + r.nextFloat() * 30f;
                locals[j * 9 + 6 + c] = joint.scale().get(c);
            }
        }
        return RigPoser.local().poseLocals(g.rig(), locals, null, new JointPalette());
    }

    @Test
    void whatIsPutOnAndTakenOffIsWhereItWas() throws Exception {
        EntityAsset player = PlayerCharacter.get().asset();
        EntityGeometry body = player.geometryFor(null);
        SocketSet sockets = HostSockets.of(player, null);
        try (CharacterDefinition character = CharacterDefinition.read(player.character()); SocketSet wereSockets = body.sockets(character)) {
            Random r = new Random(3);
            BodyMounts is = new BodyMounts();
            FrozenBodyMounts was = new FrozenBodyMounts();
            List<JointPalette> poses = List.of(pose(body, r), pose(body, r), pose(body, r));
            int resolved = 0, points = 0, garments = 0;
            for (int i = 0; i < 4000; i++) {
                String name = NAMES[r.nextInt(NAMES.length)];
                switch (r.nextInt(8)) {
                    case 0, 1, 2 -> {
                        Map<String, Matrix4fc> at = new LinkedHashMap<>();
                        for (String p : new String[]{"flame", "tip", "Head"}) if (r.nextInt(3) == 0) at.put(p, matrix(r));
                        AttachmentVisual visual = switch (r.nextInt(3)) {
                            case 0 -> new AttachmentVisual.Model(GameSbeAssets.load(MODELS[r.nextInt(3)]), r.nextBoolean() ? "Default" : "Red");
                            case 1 -> new AttachmentVisual.Item(ItemType.STICK, r.nextBoolean() ? null : "drawn");
                            default -> null;
                        };
                        Matrix4f offset = r.nextBoolean() ? null : matrix(r), attach = r.nextBoolean() ? null : matrix(r);
                        String socket = SOCKETS[r.nextInt(SOCKETS.length)];
                        BodyMounts.Mount mount = new BodyMounts.Mount(name, socket, visual, offset, attach, at);
                        is.put(mount);
                        was.put(new FrozenBodyMounts.Mount(name, socket, visual, offset, attach, at));
                        assertSame(mount, is.get(name), "what was put there is what is found there");
                    }
                    case 3 -> assertEquals(was.remove(name), is.remove(name));
                    case 4 -> {
                        EntityAsset model = GameSbeAssets.load(MODELS[r.nextInt(3)]);
                        Set<String> hides = r.nextInt(3) == 0 ? null : Set.of("covered_" + name.toLowerCase(), "covered_arms");
                        is.putGarment(new BodyMounts.Garment(name, model, "Default", hides));
                        was.putGarment(new FrozenBodyMounts.Garment(name, model, "Default", hides));
                    }
                    case 5 -> assertEquals(was.removeGarment(name), is.removeGarment(name));
                    case 6 -> {
                        if (r.nextInt(20) == 0) assertEquals(was.clear(), is.clear());
                    }
                    default -> {
                        Set<String> hidden = is.hiddenGroups();
                        is.put(new BodyMounts.Mount("other", "back", null, null, null, null));
                        was.put(new FrozenBodyMounts.Mount("other", "back", null, null, null, null));
                        assertSame(hidden, is.hiddenGroups(), "the same set until a garment changes");
                    }
                }
                assertEquals(was.list().stream().map(Object::toString).toList(), is.list().stream().map(Object::toString).toList());
                assertEquals(was.garments().stream().map(Object::toString).toList(), is.garments().stream().map(Object::toString).toList());
                assertEquals(was.hiddenGroups(), is.hiddenGroups());
                assertEquals(was.hasVisuals(), is.hasVisuals());
                garments += is.garments().size();

                JointPalette pose = poses.get(r.nextInt(3));
                Matrix4f pre = r.nextInt(4) == 0 ? null : matrix(r), root = r.nextInt(4) == 0 ? null : pre;
                assertEquals(was.resolve(wereSockets, pose, pre, root).size(), is.resolve(sockets, pose, pre, root).size());
                for (int m = -1; m <= is.list().size(); m++) {
                    Matrix4f a = was.frame(m, new Matrix4f()), b = is.frame(m, new Matrix4f());
                    assertEquals(a == null, b == null);
                    if (a != null) same(a, b);
                    resolved += a != null ? 1 : 0;
                    for (String p : new String[]{"FLAME", "tip", "head", "none"}) {
                        Vector3f at = was.pointPosition(m, p, new Vector3f());
                        assertEquals(at, is.pointPosition(m, p, new Vector3f()));
                        points += at != null ? 1 : 0;
                    }
                }
                for (String n : NAMES) assertEquals(was.indexOf(n), is.indexOf(n));
            }
            assertTrue(resolved > 2000 && points > 1000 && garments > 2000, resolved + " " + points + " " + garments);
        }
    }

    private static void same(Matrix4f expected, Matrix4f actual) {
        float[] a = expected.get(new float[16]), b = actual.get(new float[16]);
        for (int i = 0; i < 16; i++) FigureParity.same(a[i], b[i], "number " + i);
    }

    /** Every model that can be worn, and every host's sockets. None that is shipped has a point of its own. */
    @Test
    @Tag("data")
    void everyModelIsWornAndEveryHostHoldsAsBefore() throws Exception {
        int models = 0, own = 0, sockets = 0;
        List<String> paths = new ArrayList<>();
        for (String folder : new String[]{"/sbe/Clothing", "/sbe/Clothing/Outfit", "/sbe/Mobs", "/sbe/Vehicles"}) paths.addAll(GameAssets.list(folder, ".sbe"));
        for (String path : paths) {
            EntityAsset was = FigureParity.byJava(path), is = GameSbeAssets.load(path);
            for (String look : was.variants().keySet()) {
                models++;
                Matrix4f a = FrozenClothing.mountPoint(was, look), b = Clothing.mountPoint(is, look);
                assertEquals(a == null, b == null, path);
                if (a != null) {
                    same(a, b);
                    own++;
                }
                SocketSet there = HostSockets.of(is, look);
                try (CharacterDefinition character = was.hasCharacter() ? CharacterDefinition.read(was.character()) : null) {
                    SocketSet then = character == null ? was.geometryFor(look).sockets() : was.geometryFor(look).sockets(character);
                    assertEquals(then.count(), there.count(), path);
                    for (int i = 0; i < then.count(); i++) assertEquals(then.info(i).toString(), there.info(i).toString(), path);
                    sockets += then.count();
                }
            }
        }
        System.out.println("[WornParityTest] " + models + " looks, " + own + " with a point of their own, " + sockets + " sockets");
        assertTrue(models > 30 && sockets > 20);
    }

    /** A triangle with a socket, and then the point it is worn by. */
    private static byte[] model(String name, float... numbers) throws IOException {
        StringBuilder point = new StringBuilder();
        String[] keys = {"posX", "posY", "posZ", "rotX", "rotY", "rotZ", "scaleX", "scaleY", "scaleZ"};
        for (int i = 0; i < keys.length; i++) point.append(", \"").append(keys[i]).append("\": ").append(numbers[i]);
        String manifest = """
            {"version": "1.7", "objectName": "Hat", "modelType": "cube", "textureFile": "texture.omt",
             "geometry": {"width": 1, "height": 1, "depth": 1, "position": {"x": 0, "y": 0, "z": 0}},
             "mesh": {"vertices": [0,0,0, 1,0,0, 0,1,0], "texCoords": [0,0,1,0,0,1], "indices": [0,1,2], "triangleToFaceId": [0]},
             "attachmentPoints": [{"id": "a", "name": "feather", "posX": 1}, {"id": "b", "name": "%s"%s}]}""".formatted(name, point);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(manifest.getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    @Test
    void aModelIsWornByItsOwnPointAsItWas() throws IOException {
        Random r = new Random(5);
        for (int i = 0; i < 300; i++) {
            float[] n = new float[9];
            for (int k = 0; k < 9; k++) n[k] = k < 3 ? r.nextFloat() * 4 - 2 : k < 6 ? r.nextInt(3) == 0 ? r.nextInt(9) * 90 - 360 : r.nextFloat() * 720 - 360 : r.nextFloat() * 2;
            EntityAsset hat = Figures.read("hat.omo", model(i % 2 == 0 ? "mount" : "Mount", n));
            Matrix4f was = FrozenClothing.mountPoint(hat, null), is = Clothing.mountPoint(hat, null);
            same(was, is);
        }
        assertNull(Clothing.mountPoint(Figures.read("hat.omo", model("other", new float[9])), null));
    }

    @Test
    void whatDoesNotLoadIsNotWorn() {
        BodyMounts mounts = new BodyMounts();
        Clothing.wear(mounts, "hat", "Hatzone", Clothing.PIRATE_HAT, null);
        assertSame(GameSbeAssets.load(Clothing.PIRATE_HAT), ((AttachmentVisual.Model) mounts.get("hat").visual()).asset(),
            "the renderer's model, not another one of the same file");
        Clothing.wear(mounts, "hat", "Hatzone", "/sbe/Clothing/SB_NoSuchHat.sbe", null);
        assertNull(mounts.get("hat"), "nothing of the old one stays");
        for (String g : new String[]{null, "", "  ", " Jacket ", "BOOTS", "a b"}) assertEquals(FrozenCoveredSkin.groupFor(g), CoveredSkin.groupFor(g));
    }

    /** A look on a body, slot by slot, the way the old code put it on. */
    @Test
    void aLookIsPutOnAsItWas() {
        CosmeticCatalog catalog = CosmeticCatalog.get();
        Random r = new Random(9);
        BodyMounts is = new BodyMounts();
        FrozenBodyMounts was = new FrozenBodyMounts();
        is.put(new BodyMounts.Mount("held", "grip_r", null, null, null, null));
        was.put(new FrozenBodyMounts.Mount("held", "grip_r", null, null, null, null));
        List<String> items = new ArrayList<>(List.of("NONE", "no such item"));
        catalog.items().forEach(i -> items.add(i.id()));
        int worn = 0;
        for (int i = 0; i < 60; i++) {
            PlayerAppearance look = PlayerAppearance.defaults();
            for (CosmeticCatalog.Slot slot : catalog.slots()) {
                if (r.nextInt(3) == 0) look = look.withItem(slot.name(), items.get(r.nextInt(items.size())));
            }
            AppearanceMounts.apply(look, is);
            PlayerAppearance whole = look.withDefaults(catalog);
            for (CosmeticCatalog.Slot slot : catalog.slots()) {
                CosmeticCatalog.Item item = catalog.item(whole.item(slot.name()));
                boolean fits = item != null && item.slot().equals(slot.name());
                if (slot.garment()) {
                    if (fits) FrozenClothing.wearGarment(was, slot.name(), item.asset(), item.variant(), FrozenCoveredSkin.groupsFor(item.covers()));
                    else was.removeGarment(slot.name());
                } else if (fits) {
                    FrozenClothing.wear(was, slot.name(), catalog.socketOf(item), item.asset(), item.variant());
                } else {
                    was.remove(slot.name());
                }
            }
            assertEquals(was.list().stream().map(Object::toString).toList(), is.list().stream().map(Object::toString).toList());
            assertEquals(was.garments().stream().map(Object::toString).toList(), is.garments().stream().map(Object::toString).toList());
            assertEquals(was.hiddenGroups(), is.hiddenGroups());
            worn += is.garments().size() + is.list().size();
        }
        assertTrue(worn > 200, worn + " things worn");
    }
}
