package com.stonebreak.openmason;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openmason.api.target.GameTarget;
import com.openmason.main.systems.menus.mainHub.model.ProjectTemplate;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code META-INF/openmason/plugin.json} describes this plugin to the C++ editor (OpenMason #7), the Java classes describe it
 * to the Java one. Until the Java editor retires both must say the same.
 */
class StonebreakManifestTest {

    private static JsonNode json(String name) throws IOException {
        try (InputStream in = StonebreakPlugin.class.getResourceAsStream("/META-INF/openmason/" + name)) {
            assertNotNull(in, name);
            return new ObjectMapper().readTree(in);
        }
    }

    @Test
    void theGameTargetIsTheJavaOne() throws IOException {
        JsonNode manifest = json("plugin.json");
        JsonNode target = manifest.at("/contributes/gameTargets/0");
        GameTarget java = StonebreakGameTarget.create();
        assertEquals(StonebreakPlugin.ID, manifest.path("id").asText());
        assertEquals(java.id(), target.path("id").asText());
        assertEquals(java.displayName(), target.path("name").asText());
        assertEquals(java.defaultNamespace(), target.path("namespace").asText());
        assertEquals(java.assetFilePrefix(), target.path("filePrefix").asText());
        assertEquals(java.legacyDefault(), target.path("legacyDefault").asBoolean());
        assertEquals(java.uiDeploy().content(), target.path("uiContent").asText());
        assertEquals(java.resources().searchPaths(), List.of(target.at("/resources/search").asText()));
        Map<String, String> folders = new TreeMap<>();
        target.path("folders").properties().forEach(e -> folders.put(e.getKey(), e.getValue().asText()));
        assertEquals(new TreeMap<>(java.folders().folders()), folders);
    }

    @Test
    void bothEditorsShareTheCheckoutSetting() throws IOException {
        JsonNode manifest = json("plugin.json");
        JsonNode page = manifest.at("/contributes/preferencePages/0");
        assertEquals(StonebreakResources.defaultSettingsFile().getFileName().toString(), page.path("file").asText());
        String key = manifest.at("/contributes/gameTargets/0/resources/setting/key").asText();
        assertEquals("resources", key);
        assertTrue(json(page.path("schema").asText()).path("properties").has(key));
    }

    @Test
    void theBiomeTemplateIsTheJavaOne() throws IOException {
        JsonNode template = json("plugin.json").at("/contributes/projectTemplates/0");
        ProjectTemplate java = StonebreakGameTarget.newBiomeTemplate();
        assertEquals(java.getId(), template.path("id").asText());
        assertEquals(java.getDescription(), template.path("description").asText());
        assertEquals(java.getOpenOnCreate(), template.path("open").asText());
        List<String> wanted = new ArrayList<>(), models = new ArrayList<>();
        for (ProjectTemplate.TemplateModel m : java.getModels()) {
            wanted.add(m.name() + " " + (m.targetModel() != null ? m.targetModel()
                : m.parts().getFirst().shape().name().toLowerCase(Locale.ROOT)));
        }
        template.path("models").forEach(m -> models.add(m.path("name").asText() + " "
            + (m.has("asset") ? m.path("asset") : m.path("shape")).asText()));
        assertEquals(wanted, models);
    }
}
