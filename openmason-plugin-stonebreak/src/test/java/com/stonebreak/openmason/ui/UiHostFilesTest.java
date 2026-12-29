package com.stonebreak.openmason.ui;

import com.openmason.engine.format.omui.UiValue;
import com.openmason.engine.format.omui.UiVocabulary;
import com.openmason.engine.format.omui.io.CanonicalJson;
import com.openmason.engine.ui.runtime.widget.BuiltInWidgets;
import com.openmason.engine.ui.runtime.widget.PropertyDescriptor;
import com.openmason.engine.ui.runtime.widget.WidgetDescriptor;
import com.openmason.engine.ui.theme.UiThemeWidget;
import com.stonebreak.ui.runtime.GameUiHost;
import com.stonebreak.ui.theme.StonebreakUiTheme;
import com.openmason.engine.ui.theme.UiTheme;
import com.openmason.engine.ui.theme.UiThemes;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code META-INF/openmason/ui/host.json} and {@code widgets.json} tell the C++ editor what {@link GameUiHost} offers and which
 * widgets {@link StonebreakUiTheme} adds: it cannot ask the classes. They are written from them, and this fails when they say
 * something else. After changing a contract, a draw provider or a widget:
 * {@code mvn test -pl openmason-plugin-stonebreak -am -Dtest=UiHostFilesTest -Dsurefire.failIfNoSpecifiedTests=false
 * -Dstonebreak.ui.host.write=true}.
 */
class UiHostFilesTest {

    private static final Path FOLDER = Path.of("src", "main", "resources", "META-INF", "openmason", "ui");

    @Test
    void theHostIsTheGames() throws IOException {
        check("host.json", GameUiHost.declaration().host().describe());
    }

    @Test
    void theWidgetsAreTheGames() throws IOException {
        UiTheme theme = UiThemes.compose(UiThemes.neutral(), List.of(new StonebreakUiTheme()));
        List<UiValue> widgets = new ArrayList<>();
        for (UiThemeWidget w : theme.widgets()) {
            WidgetDescriptor d = w.descriptor();
            List<UiValue> properties = new ArrayList<>();
            for (PropertyDescriptor p : d.properties().values()) {
                if (BuiltInWidgets.BOX.property(p.name()) != null) continue; // every widget has it
                Map<String, UiValue> out = new LinkedHashMap<>();
                out.put("name", UiValue.of(p.name()));
                out.put("type", UiValue.of(p.type().wire()));
                if (p.defaultValue() != UiValue.NULL) out.put("default", p.defaultValue());
                if (!p.description().isEmpty()) out.put("description", UiValue.of(p.description()));
                if (!p.keywords().isEmpty()) {
                    out.put("keywords", new UiValue.Arr(p.keywords().stream().sorted().map(k -> (UiValue) UiValue.of(k)).toList()));
                }
                properties.add(new UiValue.Obj(out));
            }
            Map<String, UiValue> out = new LinkedHashMap<>();
            out.put("type", UiValue.of(d.type()));
            out.put("version", UiValue.of(d.version()));
            out.put("description", UiValue.of(d.description()));
            out.put("role", UiValue.of(w.accessibleRole()));
            out.put("acceptsChildren", UiValue.of(d.acceptsChildren()));
            out.put("measured", UiValue.of(d.measured()));
            out.put("drawsProvider", UiValue.of(w.drawsProvider()));
            out.put("properties", new UiValue.Arr(properties));
            widgets.add(new UiValue.Obj(out));
        }
        Map<String, UiValue> aliases = new TreeMap<>();
        new StonebreakUiTheme().widgetAliases().forEach((name, type) -> aliases.put(name, UiValue.of(type)));
        assertEquals(new TreeMap<>(UiVocabulary.widgetAliases()).keySet(), aliases.keySet());
        Map<String, UiValue> all = new LinkedHashMap<>();
        all.put("widgets", new UiValue.Arr(widgets));
        all.put("aliases", new UiValue.Obj(aliases));
        check("widgets.json", new UiValue.Obj(all));
    }

    private static void check(String name, UiValue says) throws IOException {
        String wanted = new String(CanonicalJson.write(says), StandardCharsets.UTF_8).strip() + "\n";
        Path file = FOLDER.resolve(name);
        if (Boolean.getBoolean("stonebreak.ui.host.write")) {
            Files.createDirectories(FOLDER);
            Files.writeString(file, wanted);
        }
        assertEquals(wanted, Files.isRegularFile(file) ? Files.readString(file).replace("\r\n", "\n") : "",
            name + " is not what the game says; see the comment of this test");
    }
}
