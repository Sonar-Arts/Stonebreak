package com.stonebreak.rendering.models.entities;

import com.openmason.engine.rendering.model.draw.ModelAppearance;
import com.openmason.engine.rendering.model.draw.ModelDrawPlan;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        List<RigJoint> bodyJoints = body.geometryFor(EntityAsset.DEFAULT_VARIANT).rig().joints();
        for (CosmeticCatalog.Slot slot : catalog.garmentSlots()) {
            for (CosmeticCatalog.Item item : catalog.itemsFor(slot.name())) {
                EntityAsset garment = GameSbeAssets.loadAttachableResource(item.asset());
                Rig rig = garment.geometryFor(EntityAsset.DEFAULT_VARIANT).rig();
                int[] map = GarmentRenderer.remap(garment, EntityAsset.DEFAULT_VARIANT, body)
                        .orElseThrow(() -> new AssertionError(item.id() + " does not fit the player's skeleton")).joints();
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

    @Test
    void theShirtUnderTheJacketIsHiddenOnlyWhileTheJacketIsWorn() {
        // garments are masked like the body: the undershirt follows the skin, and its part under the jacket
        // (its own covered_jacket group) is not drawn while the jacket is worn - it would come through the
        // jacket in a punch (user 2026-11-29)
        EntityAsset shirt = GameSbeAssets.loadAttachableResource(
                CosmeticCatalog.get().item("LINEN_UNDERSHIRT").asset());
        ModelDrawPlan plan = ModelDrawPlan.of(shirt.geometryFor(EntityAsset.DEFAULT_VARIANT));
        int all = visible(plan.depthRanges(null));
        int dressed = visible(plan.depthRanges(new ModelAppearance().setHiddenGroups(Set.of("covered_jacket"))));
        assertTrue(dressed > 0 && dressed < all * 3 / 4,
                "under the jacket a good part of the shirt is hidden: " + dressed + "/" + all + " drawn");
        assertEquals(all, visible(plan.depthRanges(new ModelAppearance().setHiddenGroups(Set.of("covered_boots")))),
                "a group it lacks hides nothing");

        try (PlayerBodyAnimator animator = PlayerBodyAnimator.player()) {
            animator.update(1 / 30f, new PlayerPoseInputs().standing(), PlayerBodyAnimator.Events.NONE);
            BodyMounts worn = new BodyMounts();
            AppearanceMounts.apply(PlayerAppearance.defaults(), worn);
            assertTrue(GarmentRenderer.hiddenGroups(PosedPlayerBody.of(animator, new Vector3d(), 0f,
                    new Vector3f(1f), worn)).contains("covered_jacket"));
            BodyMounts open = new BodyMounts();
            AppearanceMounts.apply(PlayerAppearance.defaults().withItem("jacket", CosmeticCatalog.NONE), open);
            assertFalse(GarmentRenderer.hiddenGroups(PosedPlayerBody.of(animator, new Vector3d(), 0f,
                    new Vector3f(1f), open)).contains("covered_jacket"), "jacket off: the whole shirt shows");
        }
    }

    private static int visible(int[] ranges) {
        int n = 0;
        for (int i = 1; i < ranges.length; i += 2) n += ranges[i];
        return n;
    }
}
