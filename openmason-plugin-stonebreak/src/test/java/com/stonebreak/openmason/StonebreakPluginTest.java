package com.stonebreak.openmason;

import com.openmason.api.PluginInfo;
import com.openmason.api.asset.AssetFormatContribution;
import com.openmason.api.files.FileType;
import com.openmason.main.plugins.EditorRegistries;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the plugin brings the Java editor. */
class StonebreakPluginTest {

    @Test
    void itRegistersItsAssetKindsAndTools() {
        EditorRegistries registries = new EditorRegistries();
        new StonebreakPlugin().register(registries.contextFor(
                new PluginInfo(StonebreakPlugin.ID, "Stonebreak", "1.0", Set.of(), false, "test")));

        assertEquals(List.of("sbo", "sbe", "sbt"), registries.assetFormats().all().stream().map(AssetFormatContribution::id).toList());
        assertTrue(registries.assetFormats().all().stream().allMatch(f -> f.codec() != null));
        assertEquals(List.of("sbo", "sbe", "sbt"), registries.fileTypes().all().stream().map(FileType::id).toList());
        for (String group : List.of("stonebreak.assets", "stonebreak.lens")) {
            assertTrue(registries.mcpTools().all().stream().anyMatch(g -> g.id().equals(group)), group);
        }
        assertTrue(registries.guideTopics().all().stream().anyMatch(t -> t.id().equals("assets")));

        // Edited in the C++ editor (OpenMason #211): no window opens here, so no menu and nothing that opens a file.
        assertTrue(registries.menuEntries().all().isEmpty());
        assertTrue(registries.fileOpeners().all().isEmpty());
    }
}
