package com.stonebreak.rendering.models.entities;

import com.openmason.engine.entity.model.EntityAsset;
import com.openmason.engine.rig.CendaRig;
import com.openmason.engine.rig.Rig;
import com.openmason.engine.rig.RigJoint;
import com.stonebreak.mobs.sbe.BodyMounts;
import com.stonebreak.mobs.sbe.GameSbeAssets;
import com.stonebreak.player.PlayerCharacter;
import com.stonebreak.player.animation.PlayerBodyAnimator;
import com.stonebreak.player.animation.PlayerPoseInputs;
import com.stonebreak.player.appearance.AppearanceMounts;
import com.stonebreak.player.appearance.CosmeticCatalog;
import com.stonebreak.player.appearance.PlayerAppearance;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The outfit's garments (cosmetics v2) are skinned models over a copy of the player's skeleton, drawn with the body's
 * palette: every catalog garment's bones map onto SB_Player's joints of the same id and name, and a posed body dresses
 * its appearance in the skin its garments cover.
 */
class GarmentRendererTest {

    @BeforeAll
    static void needsNative() {
        assumeTrue(CendaRig.isAvailable(), () -> "native rig: " + CendaRig.unavailableReason());
    }

    @Test
    void everyGarmentFitsThePlayersSkeleton() {
        CosmeticCatalog catalog = CosmeticCatalog.get();
        EntityAsset body = PlayerCharacter.get().asset();
        List<RigJoint> bodyJoints = body.geometryFor(EntityAsset.DEFAULT_VARIANT).rig().rig().joints();
        for (CosmeticCatalog.Slot slot : catalog.garmentSlots()) {
            for (CosmeticCatalog.Item item : catalog.itemsFor(slot.name())) {
                EntityAsset garment = GameSbeAssets.loadAttachableResource(item.asset());
                Rig rig = garment.geometryFor(EntityAsset.DEFAULT_VARIANT).rig().rig();
                int[] map = GarmentRenderer.jointMap(garment, EntityAsset.DEFAULT_VARIANT, body);
                assertNotNull(map, item.id() + " does not fit the player's skeleton");
                assertEquals(rig.jointCount(), map.length);
                int bones = 0;
                for (int i = 0; i < map.length; i++) {
                    RigJoint j = rig.joints().get(i);
                    if (j.kind() != RigJoint.Kind.BONE) continue;
                    bones++;
                    assertEquals(j.id(), bodyJoints.get(map[i]).id(), item.id() + " bone " + j.name());
                    assertEquals(j.name(), bodyJoints.get(map[i]).name());
                }
                assertEquals(72, bones, item.id() + " carries the whole skeleton");
            }
        }
    }

    @Test
    void aPosedBodyHidesTheSkinItsGarmentsCover() {
        BodyMounts mounts = new BodyMounts();
        AppearanceMounts.apply(PlayerAppearance.defaults(), mounts);
        try (PlayerBodyAnimator animator = PlayerBodyAnimator.player()) {
            animator.update(1 / 30f, new PlayerPoseInputs().standing(), PlayerBodyAnimator.Events.NONE);
            PosedPlayerBody posed = PosedPlayerBody.of(animator, new Vector3d(), 0f, new Vector3f(1f), mounts);
            assertNotNull(posed);
            assertSame(mounts, posed.mounts());
            assertEquals(Set.of("covered_undershirt", "covered_jacket", "covered_trousers"),
                    posed.appearance().hiddenGroups());
            assertTrue(posed.palette().count() > 0);
            PosedPlayerBody bare = PosedPlayerBody.of(animator, new Vector3d(), 0f, new Vector3f(1f), null);
            assertEquals(Set.of(), bare.appearance().hiddenGroups(), "no garments, nothing hidden");
        }
    }
}
