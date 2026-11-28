package com.stonebreak.player;

import com.stonebreak.mobs.sbe.GameSbeAssets;
import com.stonebreak.mobs.sbe.BodyMounts;
import java.util.List;
import java.util.stream.Stream;
import com.openmason.engine.entity.model.EntityAsset;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for the Looks-tab hat catalog: option lookup semantics, and
 * that every bundled hat asset actually decodes and the player model actually
 * carries the socket hats mount to — so renaming the socket in Open Mason or
 * moving an asset breaks loudly here instead of silently in-game.
 */
class PlayerLooksTest {

    @Test
    void firstOptionIsBareHead() {
        PlayerLooks.CosmeticOption none = PlayerLooks.HAT_OPTIONS.getFirst();
        assertEquals(PlayerLooks.NO_HAT_ID, none.id());
        assertNull(none.resourcePath());
    }

    @Test
    void optionIdsAreUnique() {
        Set<String> ids = new HashSet<>();
        for (PlayerLooks.CosmeticOption option : allOptions()) {
            if (option.resourcePath() == null) continue;
            assertTrue(ids.add(option.id().toUpperCase()),
                    "duplicate hat id: " + option.id());
        }
    }

    @Test
    void optionForMatchesCaseInsensitivelyAndFallsBackToNone() {
        assertEquals("TOP_HAT", PlayerLooks.optionFor("top_hat").id());
        assertEquals(PlayerLooks.NO_HAT_ID, PlayerLooks.optionFor("no_such_hat").id());
        assertEquals(PlayerLooks.NO_HAT_ID, PlayerLooks.optionFor(null).id());
    }

    @Test
    void everyHatAssetDecodesFromTheClasspath() {
        for (PlayerLooks.CosmeticOption option : allOptions()) {
            if (option.resourcePath() == null) continue;
            EntityAsset asset = GameSbeAssets.loadAttachableResource(option.resourcePath());
            assertNotNull(asset.geometryFor(EntityAsset.DEFAULT_VARIANT),
                    option.id() + " asset has no default geometry: " + option.resourcePath());
            if (option.variant() != null) {
                assertTrue(asset.variants().containsKey(option.variant()),
                        option.id() + " wants variant '" + option.variant() + "' but "
                                + option.resourcePath() + " has " + asset.variants().keySet());
            }
        }
    }

    @Test
    void playerModelHasEverySocketOptionsMountTo() {
        EntityAsset player = GameSbeAssets.loadAttachableResource("/sbe/Mobs/SB_Player.sbe");
        assertNotNull(player.geometryFor(EntityAsset.DEFAULT_VARIANT));
        // The body's sockets as cosmetics mount on them (#459): the OMO points + the character's (the rebuilt player,
        // #462, carries all of its sockets in its .omchar).
        com.openmason.engine.rig.SocketSet sockets =
                com.stonebreak.mobs.sbe.HostSockets.of(player, EntityAsset.DEFAULT_VARIANT);
        Set<String> playerSockets = new HashSet<>();
        for (int i = 0; i < sockets.count(); i++) {
            playerSockets.add(sockets.info(i).name().toUpperCase());
        }
        for (PlayerLooks.CosmeticOption option : allOptions()) {
            if (option.socket() == null) continue;
            assertTrue(playerSockets.contains(option.socket().toUpperCase()),
                    option.id() + " mounts on '" + option.socket()
                            + "' but the player model has no such socket; sockets: " + playerSockets);
        }
    }

    private static List<PlayerLooks.CosmeticOption> allOptions() {
        return Stream.of(PlayerLooks.HAT_OPTIONS, PlayerLooks.HAIR_OPTIONS, PlayerLooks.ACCESSORY_OPTIONS)
                .flatMap(List::stream).toList();
    }

    @Test
    void catalogsKeepHairSeparateFromClothing() {
        assertEquals(List.of("NONE", "TOP_HAT", "PIRATE_HAT",
                        "BANDANA_RED", "BANDANA_BLUE", "BANDANA_GREEN", "BANDANA_BLACK"),
                PlayerLooks.HAT_OPTIONS.stream()
                .map(PlayerLooks.CosmeticOption::id).toList());
        assertEquals(List.of("NONE", "MALE_HAIR_1", "MALE_HAIR_2"), PlayerLooks.HAIR_OPTIONS.stream()
                .map(PlayerLooks.CosmeticOption::id).toList());
        assertEquals("MALE_HAIR_2", PlayerLooks.hairOptionFor("male_hair_2").id());
        assertEquals("NONE", PlayerLooks.hairOptionFor(null).id());
        assertEquals("NONE", PlayerLooks.hairOptionFor("TOP_HAT").id());
        assertEquals("NONE", PlayerLooks.optionFor("MALE_HAIR_1").id());
    }

    @Test
    void hatAndHairCanBeEquippedTogetherAndChangedIndependently() {
        BodyMounts player = new BodyMounts();
        PlayerLooks.applyHat(player, "TOP_HAT");
        var hat = player.list().getFirst();
        PlayerLooks.applyHair(player, "MALE_HAIR_1");
        assertEquals(2, player.list().size());
        assertTrue(player.list().contains(hat));
        PlayerLooks.applyHair(player, "MALE_HAIR_2");
        assertEquals(2, player.list().size());
        assertTrue(player.list().contains(hat));
        var hair = player.get(PlayerLooks.HAIR_MOUNT);
        assertEquals(PlayerLooks.HAIR_SOCKET, hair.socket());
        assertEquals(new com.stonebreak.mobs.sbe.AttachmentVisual.Model(
                        GameSbeAssets.loadAttachableResource(PlayerLooks.hairOptionFor("MALE_HAIR_2").resourcePath())),
                hair.visual());
        PlayerLooks.applyHat(player, "NONE");
        assertEquals(List.of(hair), player.list());
        PlayerLooks.applyHat(player, "TOP_HAT");
        PlayerLooks.applyHair(player, "NONE");
        assertEquals(List.of(hat), player.list());
        PlayerLooks.applyHat(player, "NONE");
        assertTrue(player.list().isEmpty());
    }

    @Test
    void clearingUnknownChoiceLeavesOtherMountsAlone() {
        BodyMounts player = new BodyMounts();
        PlayerLooks.applyHair(player, "MALE_HAIR_1");
        var hair = player.list().getFirst();
        player.put(BodyMounts.Mount.on("test_other_socket", hair.visual()));
        PlayerLooks.applyHat(player, "TOP_HAT");
        PlayerLooks.applyHat(player, "missing_hat");
        assertEquals(2, player.list().size());
        assertNull(player.get(PlayerLooks.HAT_MOUNT));
        assertEquals(hair, player.get(PlayerLooks.HAIR_MOUNT));
    }
}
