package com.stonebreak.player;

import com.openmason.engine.rig.CendaRig;
import com.stonebreak.player.animation.PlayerBodyAnimator;
import com.stonebreak.player.animation.PlayerPoseInputs;
import com.stonebreak.player.appearance.CoveredSkin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The covered-skin hook (OpenMason #172, for the player rebuild #462): the garments a body wears become hidden
 * {@code covered_<garment>} vertex groups on its body's appearance - the one every pass (figure, shadow casters,
 * wireframe) draws with - kept across a lazily (re)created body. Shape keys (#171): SB_Player has none, so its body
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
            body.setHiddenGroups(CoveredSkin.groupsFor(List.of("tunic", "boots")));
            assertEquals(Set.of("covered_tunic", "covered_boots"), body.appearance().hiddenGroups());
            var mask = body.appearance().groupMask();
            body.update(1 / 30f, new PlayerPoseInputs().standing(), PlayerBodyAnimator.Events.NONE);
            assertSame(mask, body.appearance().groupMask(), "posing does not re-resolve the mask");
            body.setHiddenGroups(null);
            assertNull(body.appearance().groupMask());
        }
    }

    @Test
    void everyPlayerBodyHidesTheBaseOutfitsCoveredSkin() {
        // User 2026-11-28 ("in third person, back clips with back of the player's jacket"): the always-worn outfit's
        // covered skin is hidden by default - on a new body, on the local player's lazily created body, and on top of
        // any garment coverSkin adds - so no pose pushes skin through the jacket.
        Set<String> base = Set.of("covered_jacket", "covered_undershirt", "covered_trousers");
        assertEquals(base, CoveredSkin.wornGroups(null));
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            assertEquals(base, body.appearance().hiddenGroups());
            org.junit.jupiter.api.Assertions.assertNotNull(body.appearance().groupMask(),
                    "SB_Player carries the base outfit's covered_* groups");
        }
        PlayerBodyAnimation animation = new PlayerBodyAnimation();
        animation.animate(1 / 30f, (short) 0, 0f, false, 0f, 0f, 0, 0f, PlayerBodyAnimator.Events.NONE);
        try (PlayerBodyAnimator body = animation.animator()) {
            assertEquals(base, body.appearance().hiddenGroups());
        }
        Set<String> withHat = CoveredSkin.wornGroups(List.of("hood"));
        assertEquals(4, withHat.size());
        assertEquals(true, withHat.containsAll(base) && withHat.contains("covered_hood"), "garments add to the outfit");
    }

    @Test
    void aBodyWithoutShapeKeysCarriesNoWeights() {
        try (PlayerBodyAnimator body = PlayerBodyAnimator.player()) {
            body.update(1 / 30f, new PlayerPoseInputs().standing(), PlayerBodyAnimator.Events.NONE);
            assertNull(body.morphWeights());
            assertNull(body.appearance().morphWeights(), "the renderer draws the defaults");
        }
    }

    @Test
    void theLocalBodyKeepsItsCoveredSkinAcrossCreation() {
        PlayerBodyAnimation animation = new PlayerBodyAnimation();
        animation.setHiddenGroups(CoveredSkin.groupsFor(List.of("shirt")));
        assertNull(animation.animator(), "no body before the first tick");
        animation.animate(1 / 30f, (short) 0, 0f, false, 0f, 0f, 0, 0f, PlayerBodyAnimator.Events.NONE);
        try (PlayerBodyAnimator body = animation.animator()) {
            assertEquals(Set.of("covered_shirt"), body.appearance().hiddenGroups());
        }
    }
}
