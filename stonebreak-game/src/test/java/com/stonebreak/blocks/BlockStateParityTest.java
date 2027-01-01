package com.stonebreak.blocks;

import com.openmason.engine.model.Facing;
import com.stonebreak.blocks.blueberrybush.BlueberryBushState;
import com.stonebreak.blocks.door.DoorState;
import com.stonebreak.blocks.farming.SoilMoisture;
import com.stonebreak.blocks.farming.WheatStage;
import com.stonebreak.blocks.palisade.PalisadeState;
import com.stonebreak.blocks.slabs.HalfCell;
import com.stonebreak.blocks.slabs.HalfEdit;
import com.stonebreak.blocks.stalagmite.StalagmiteState;
import com.stonebreak.blocks.torch.TorchState;
import com.stonebreak.frozen.FrozenBlockFacing;
import com.stonebreak.frozen.FrozenBlockMeta;
import com.stonebreak.frozen.FrozenBlockRenderState;
import com.stonebreak.frozen.FrozenBlueberryBushState;
import com.stonebreak.frozen.FrozenDoorState;
import com.stonebreak.frozen.FrozenHalfCell;
import com.stonebreak.frozen.FrozenHalfEdit;
import com.stonebreak.frozen.FrozenPalisadeState;
import com.stonebreak.frozen.FrozenSboFacing;
import com.stonebreak.frozen.FrozenSoilMoisture;
import com.stonebreak.frozen.FrozenStalagmiteState;
import com.stonebreak.frozen.FrozenTorchState;
import com.stonebreak.frozen.FrozenWheatStage;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** The texts of block states, which saves and packets have, read and written by libstonebreak and by the Java before it (#479). */
class BlockStateParityTest {

    private static final String[] PIECES = {"^", ",", ";", "=", ":", " ", "facing", "anim", "state", "half", "top", "other", "size", "hanging", "grow", "grid",
        "facing=EAST", "facing=west", "facing= South ", "facing=", "facing=UP", "state=Open", "state=closed", "state=Side", "state=Ripe", "state=Berries_Ripe", "state=berries_unripe",
        "door:", "torch:", "palisade:", "stalagmite:", "blueberry_bush:", "wheat_crop:", "tilled_dirt:", "chest:", "workbench:", "meat_rack:", "furnace:", "leaf:placed", "Stalagmite2", "Stalagmite9",
        "size=2", "size=+3", "size=x", "size=99999999999", "hanging=TRUE", "hanging=no", "grow=12", "grow=-4", "grow= 7", "anim=Open", "anim=Reeled in", "anim=a  b",
        "top=stonebreak:oak_slab", "other=stonebreak:oak_wall", "half=top", "top=stonebreak:stone", "x=1", "wheat_crop:state=Tall", "tilled_dirt:state=Wet", "Lit", "\u00e9"};

    static String random(Random r) {
        if (r.nextInt(12) == 0) return null;
        StringBuilder out = new StringBuilder();
        for (int i = r.nextInt(9); i > 0; i--) out.append(PIECES[r.nextInt(PIECES.length)]).append(r.nextInt(3) == 0 ? ";" : "");
        return out.toString();
    }

    private static BlockType block(Random r) {
        BlockType[] all = {BlockType.CHEST, BlockType.PALISADE, BlockType.OAK_STAIRS, BlockType.STONE, BlockType.OAK_DOOR, BlockType.CAMPFIRE,
            BlockType.getByObjectId("stonebreak:furnace"), HALVES[r.nextInt(HALVES.length)]};
        return all[r.nextInt(all.length)];
    }

    static final BlockType[] HALVES = Arrays.stream(BlockType.values()).filter(BlockType::isPartialBlock).toArray(BlockType[]::new);

    private static Facing facing(Random r) {
        return Facing.values()[r.nextInt(4)];
    }

    @Test
    void anyTextIsReadAndWrittenAlike() {
        Random r = new Random(1);
        for (int i = 0; i < 20000; i++) {
            String a = random(r), b = random(r);
            String key = r.nextBoolean() ? "facing" : PIECES[r.nextInt(PIECES.length)];
            assertEquals(FrozenBlockMeta.hasMeta(a), BlockMeta.hasMeta(a), a);
            assertEquals(FrozenBlockMeta.payload(a), BlockMeta.payload(a), a);
            assertEquals(FrozenBlockMeta.meta(a), BlockMeta.meta(a), a);
            assertEquals(FrozenBlockMeta.whole(a), BlockMeta.whole(a), a);
            assertEquals(FrozenBlockMeta.compose(a, b), BlockMeta.compose(a, b), a + " + " + b);
            assertEquals(FrozenBlockMeta.withPayload(a, b), BlockMeta.withPayload(a, b), a + " + " + b);
            assertEquals(FrozenBlockMeta.get(a, key), BlockMeta.get(a, key), a);
            assertEquals(FrozenBlockMeta.with(a, key, b), BlockMeta.with(a, key, b), a + ": " + key + " = " + b);
            assertEquals(FrozenBlockMeta.facing(a), BlockMeta.facing(a), a);
            assertEquals(FrozenBlockMeta.quarterTurns(a), BlockMeta.quarterTurns(a), a);
            Facing f = r.nextInt(5) == 0 ? null : facing(r);
            assertEquals(FrozenBlockMeta.withFacing(a, f), BlockMeta.withFacing(a, f), a);
            assertEquals(FrozenBlockMeta.anim(a), BlockMeta.anim(a), a);
            assertEquals(FrozenBlockMeta.isValidAnim(b), BlockMeta.isValidAnim(b), b);
            assertEquals(FrozenBlockRenderState.meshVariantKey(a), BlockRenderState.meshVariantKey(a), a);
            assertEquals(FrozenBlockRenderState.facingKey(a, f), BlockRenderState.facingKey(a, f), a);
            assertEquals(FrozenBlockRenderState.affectsMesh(a, b), BlockRenderState.affectsMesh(a, b));

            BlockType type = block(r);
            assertEquals(FrozenBlockFacing.isOrientable(type), BlockFacing.isOrientable(type));
            assertEquals(FrozenBlockFacing.quarterTurns(type, a), BlockFacing.quarterTurns(type, a), type + " " + a);
            assertEquals(FrozenBlockFacing.stateStringFor(type, f == null ? Facing.NORTH : f), BlockFacing.stateStringFor(type, f == null ? Facing.NORTH : f), type + " " + f);
            assertEquals(FrozenBlockFacing.quarterTurnsOfKey(type, a), BlockFacing.quarterTurnsOfKey(type, a), type + " " + a);
            String own = BlockRenderState.meshVariantKey(BlockFacing.stateStringFor(type, facing(r)));
            assertEquals(FrozenBlockFacing.quarterTurnsOfKey(type, own), BlockFacing.quarterTurnsOfKey(type, own), type + " " + own);
            float x = r.nextFloat() - 0.5f, z = r.nextInt(8) == 0 ? x : r.nextFloat() - 0.5f;
            assertEquals(FrozenSboFacing.placedFacing(type, x, z), SboFacing.placedFacing(type, x, z), type + " " + x + " " + z);
        }
    }

    @Test
    void everyBlocksOwnStateIsReadAndWrittenAlike() {
        Random r = new Random(2);
        String[] prefixes = {"door:", "torch:", "palisade:", "stalagmite:", "blueberry_bush:", ""};
        for (int i = 0; i < 20000; i++) {
            String a = r.nextInt(4) == 0 ? random(r) : prefixes[r.nextInt(prefixes.length)] + random(r);
            int x = r.nextInt(2000) - 1000, y = r.nextInt(300) - 100, z = r.nextInt(2000) - 1000;
            FrozenDoorState oldDoor = FrozenDoorState.parse(a);
            DoorState door = DoorState.parse(a);
            assertEquals(oldDoor.toStateString(), door.toStateString(), a);
            assertEquals(oldDoor.toggled().toStateString(), door.toggled().toStateString());
            float[] box = {r.nextFloat(), r.nextFloat(), r.nextFloat(), 1 + r.nextFloat(), 1 + r.nextFloat(), 1 + r.nextFloat()};
            assertArrayEquals(oldDoor.modelBoxToWorld(box, x, y, z), door.modelBoxToWorld(box, x, y, z));
            assertEquals(oldDoor.anchorOffsetX() + " " + oldDoor.anchorOffsetZ() + " " + oldDoor.yawDegrees(), door.anchorOffsetX() + " " + door.anchorOffsetZ() + " " + door.yawDegrees());
            double px = x + r.nextDouble() * 6 - 3, pz = z + r.nextDouble() * 6 - 3;
            assertEquals(FrozenDoorState.placed(px, pz, x, z).toStateString(), DoorState.placed(px, pz, x, z).toStateString());

            FrozenTorchState oldTorch = FrozenTorchState.parse(a);
            TorchState torch = TorchState.parse(a);
            assertEquals(oldTorch.toStateString(), torch.toStateString(), a);
            assertArrayEquals(oldTorch.worldAabb(x, y, z), torch.worldAabb(x, y, z), a);
            assertEquals(oldTorch.emberPosition(x, y, z, new org.joml.Vector3d()), torch.emberPosition(x, y, z, new org.joml.Vector3d()));
            assertEquals(List.of(oldTorch.supportDx(), oldTorch.supportDy(), oldTorch.supportDz()), List.of(torch.supportDx(), torch.supportDy(), torch.supportDz()));
            int nx = r.nextInt(3) - 1, ny = r.nextInt(3) - 1, nz = r.nextInt(3) - 1;
            FrozenTorchState oldPlaced = FrozenTorchState.forPlacementNormal(nx, ny, nz);
            TorchState placed = TorchState.forPlacementNormal(nx, ny, nz);
            assertEquals(oldPlaced == null ? null : oldPlaced.toStateString(), placed == null ? null : placed.toStateString());

            assertEquals(FrozenPalisadeState.parse(a).toStateString(), PalisadeState.parse(a).toStateString(), a);
            Facing[] around = new Facing[9];
            for (int k = 0; k < 9; k++) around[k] = r.nextInt(3) == 0 ? facing(r) : null;
            float lx = r.nextFloat() - 0.5f, lz = r.nextFloat() - 0.5f;
            assertEquals(FrozenPalisadeState.placedBeside(lx, lz, (dx, dz) -> around[(dx + 1) * 3 + dz + 1]).facing(),
                PalisadeState.placedBeside(lx, lz, (dx, dz) -> around[(dx + 1) * 3 + dz + 1]).facing());
            Facing f = facing(r);
            assertArrayEquals(FrozenPalisadeState.leanAlong(f, nx, nz), PalisadeState.leanAlong(f, nx, nz));

            FrozenStalagmiteState oldStone = FrozenStalagmiteState.parse(a);
            assertEquals(oldStone.toStateString(), StalagmiteState.parse(a).toStateString(), a);
            assertEquals(oldStone.withSize(r.nextInt(6)).direction(), StalagmiteState.parse(a).direction());

            FrozenBlueberryBushState oldBush = FrozenBlueberryBushState.parse(a);
            BlueberryBushState bush = BlueberryBushState.parse(a);
            assertEquals(oldBush == null ? null : oldBush.toStateString() + oldBush.toStageString(), bush == null ? null : bush.toStateString() + bush.toStageString(), a);
            assertEquals(String.valueOf(FrozenWheatStage.parse(a)), String.valueOf(WheatStage.parse(a)), a);
            assertEquals(FrozenSoilMoisture.parse(a).name(), SoilMoisture.parse(a).name(), a);
            assertEquals(FrozenSoilMoisture.isWet(a), SoilMoisture.isWet(a), a);
        }
        for (WheatStage s : WheatStage.values()) assertEquals(FrozenWheatStage.valueOf(s.name()).toStateString(), s.toStateString());
        for (SoilMoisture m : SoilMoisture.values()) assertEquals(FrozenSoilMoisture.valueOf(m.name()).toStateString(), m.toStateString());
    }

    private static String text(FrozenHalfCell c) {
        return c == null ? "null" : c.axis() + " " + c.low() + " " + c.high() + " " + c.state() + " " + Arrays.toString(c.box())
            + Arrays.toString(c.breakBox(true)) + Arrays.toString(c.breakBox(false)) + c.breaksWhole();
    }

    private static String text(HalfCell c) {
        return c == null ? "null" : c.axis() + " " + c.low() + " " + c.high() + " " + c.state() + " " + Arrays.toString(c.box())
            + Arrays.toString(c.breakBox(true)) + Arrays.toString(c.breakBox(false)) + c.breaksWhole();
    }

    @Test
    void twoHalvesOfACell() {
        Random r = new Random(3);
        for (int i = 0; i < 20000; i++) {
            BlockType type = r.nextInt(10) == 0 ? BlockType.STONE : HALVES[r.nextInt(HALVES.length)], other = r.nextInt(10) == 0 ? BlockType.DIRT : HALVES[r.nextInt(HALVES.length)];
            String state = switch (r.nextInt(4)) {
                case 0 -> random(r);
                case 1 -> BlockMeta.withFacing(null, facing(r));
                case 2 -> BlockMeta.withFacing((type.isSlab() ? "top=" : "other=") + (r.nextInt(8) == 0 ? "stonebreak:gone" : other.objectId()), facing(r));
                default -> r.nextBoolean() ? HalfCell.UPPER_ONLY : null;
            };
            FrozenHalfCell was = FrozenHalfCell.of(type, state);
            HalfCell is = HalfCell.of(type, state);
            assertEquals(text(was), text(is), type + " " + state);
            if (was != null) {
                assertEquals(text(was.filledBy(other)), text(is.filledBy(other)), type + " " + state + " + " + other);
                assertEquals(text(was.broken(true)), text(is.broken(true)));
                assertEquals(text(was.broken(false)), text(is.broken(false)));
                assertEquals(was.nearest(true) + " " + was.nearest(false) + " " + was.block(), is.nearest(true) + " " + is.nearest(false) + " " + is.block());
            }
            String[] numbers = new String[4];
            for (int k = 0; k < 4; k++) numbers[k] = r.nextInt(3) == 0 ? "0" : String.valueOf(r.nextInt(12) == 0 ? r.nextInt(200000) : (k > 1 && r.nextBoolean() ? type : HALVES[r.nextInt(HALVES.length)]).getId());
            if (r.nextBoolean()) numbers[2] = numbers[0];
            if (r.nextBoolean()) numbers[3] = numbers[1];
            String edit = "half:" + "XYZW".charAt(r.nextInt(16) == 0 ? 3 : r.nextInt(3)) + ":" + numbers[0] + "," + numbers[1] + ">" + numbers[2] + "," + numbers[3] + (r.nextInt(20) == 0 ? " " : "");
            FrozenHalfEdit oldEdit = FrozenHalfEdit.parse(edit);
            HalfEdit newEdit = HalfEdit.parse(edit);
            assertEquals(oldEdit == null ? null : oldEdit + " " + oldEdit.isPlacement() + oldEdit.block(), newEdit == null ? null : newEdit + " " + newEdit.isPlacement() + newEdit.block(), edit);
        }
    }
}
