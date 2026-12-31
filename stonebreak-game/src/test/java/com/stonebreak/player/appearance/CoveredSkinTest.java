package com.stonebreak.player.appearance;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Which vertex groups of a body a garment hides. */
class CoveredSkinTest {

    @Test
    void garmentNamesMapToCoveredGroups() {
        assertEquals("covered_shirt", CoveredSkin.groupFor(" Shirt "));
        assertNull(CoveredSkin.groupFor(""));
        assertEquals(List.of("covered_shirt", "covered_boots"),
                new ArrayList<>(CoveredSkin.groupsFor(List.of("shirt", "Boots", "SHIRT"))));
        assertEquals(Set.of(), CoveredSkin.groupsFor(null));
    }
}
