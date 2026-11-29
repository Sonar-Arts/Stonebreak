package com.stonebreak.player;

import com.openmason.engine.rig.CendaRig;
import com.stonebreak.player.animation.PlayerBodyAnimator;
import com.stonebreak.player.animation.PlayerPoseInputs;
import com.stonebreak.player.appearance.CoveredSkin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The covered-skin hook (OpenMason #172, for the player rebuild #462): the garments a body wears become hidden
 * {@code covered_<garment>} vertex groups on its body's appearance - the one every pass (figure, shadow casters,
 * wireframe) draws with. Shape keys (#171): SB_Player has none, so its body
 * reads back no morph weights and draws with the defaults.
 */
class PlayerBodyCoverSkinTest {

    @BeforeAll
    static void needsNative() {
        assumeTrue(CendaRig.isAvailable(), () -> "native rig: " + CendaRig.unavailableReason());
    }

    @Test
    void theBodyHidesTheCoveredGroupsInItsAppearance() {
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            body.setHiddenGroups(CoveredSkin.groupsFor(java.util.List.of("tunic", "boots")));
            assertEquals(Set.of("covered_tunic", "covered_boots"), body.appearance().hiddenGroups());
            var mask = body.appearance().groupMask();
            body.update(1 / 30f, new PlayerPoseInputs().standing(), PlayerBodyAnimator.Events.NONE);
            assertSame(mask, body.appearance().groupMask(), "posing does not re-resolve the mask");
            body.setHiddenGroups(null);
            assertNull(body.appearance().groupMask());
        }
    }

    @Test
    void theDefaultLookWearsTheWholeOutfitAndHidesTheSkinItCovers() {
        // User 2026-11-29: by default the player wears all of their clothes. The outfit is garments now (cosmetics v2):
        // each worn piece hides its covered skin - so no pose pushes skin through the jacket (user 2026-11-28) - and
        // a piece taken off shows the skin again.
        com.stonebreak.mobs.sbe.BodyMounts mounts = new com.stonebreak.mobs.sbe.BodyMounts();
        com.stonebreak.player.appearance.AppearanceMounts.apply(
                com.stonebreak.player.appearance.PlayerAppearance.defaults(), mounts);
        assertEquals(Set.of("shirt", "jacket", "trousers", "boots", "gloves", "bracers", "belt"),
                mounts.garments().stream().map(com.stonebreak.mobs.sbe.BodyMounts.Garment::name)
                        .collect(java.util.stream.Collectors.toSet()));
        Set<String> outfit = Set.of("covered_jacket", "covered_undershirt", "covered_trousers");
        assertEquals(outfit, mounts.hiddenGroups());
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            assertEquals(Set.of(), body.appearance().hiddenGroups(), "an undressed body hides nothing");
            body.setHiddenGroups(mounts.hiddenGroups());
            org.junit.jupiter.api.Assertions.assertNotNull(body.appearance().groupMask(),
                    "SB_Player carries the outfit's covered_* groups");
        }
        mounts.removeGarment("jacket");
        assertEquals(Set.of("covered_undershirt", "covered_trousers"), mounts.hiddenGroups());
        assertSame(mounts.hiddenGroups(), mounts.hiddenGroups(), "one instance until the garments change");
    }

    @Test
    void aBodyWithoutShapeKeysCarriesNoWeights() {
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            body.update(1 / 30f, new PlayerPoseInputs().standing(), PlayerBodyAnimator.Events.NONE);
            assertNull(body.morphWeights());
            assertNull(body.appearance().morphWeights(), "the renderer draws the defaults");
        }
    }
}
