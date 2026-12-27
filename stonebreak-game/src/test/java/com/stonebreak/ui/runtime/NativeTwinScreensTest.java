package com.stonebreak.ui.runtime;

import com.openmason.engine.ui.fidelity.NativeTwin;
import com.openmason.engine.ui.hosting.UiDocuments;
import com.openmason.engine.ui.masonry.textures.MTextureCache;
import com.openmason.engine.ui.paint.Typeface;
import com.openmason.engine.ui.runtime.UiMetrics;
import com.openmason.engine.ui.runtime.paint.UiDocumentView;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every shipped screen in the native UI core and the Java one, side by side (OpenMason #5). */
class NativeTwinScreensTest {

    @TestFactory
    Stream<DynamicTest> bothRuntimesAgree() throws Exception {
        return ShippedScreensTest.screenIds().stream().map(id -> DynamicTest.dynamicTest(id, () -> compare(id)));
    }

    private static void compare(String id) throws Exception {
        Typeface face = GameUiResources.loadTypeface();
        MTextureCache textures = new MTextureCache();
        UiDocumentView view = UiDocuments.open(GameUiDocuments.readScreen(id), GameUiAssets.sources(Map.of()), textures,
            () -> face, Map.of());
        try {
            for (UiMetrics m : List.of(UiMetrics.of(1920, 1080, 1), UiMetrics.of(1280, 720, 0.75f),
                UiMetrics.of(1921, 1081, 1.25f))) {
                try (NativeTwin twin = new NativeTwin(view.instance().document(), view.instance().context())) {
                    assertEquals(List.of(), twin.run(m, 20, 11));
                    assertTrue(twin.comparisons() > 0);
                }
            }
        } finally {
            view.close();
            face.close();
        }
    }
}
